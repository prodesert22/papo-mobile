package chat.papo.mobile.data.ws

import chat.papo.mobile.core.DiagnosticLog
import chat.papo.mobile.core.log
import chat.papo.mobile.data.api.PapoClient
import chat.papo.mobile.voice.VoiceSignal
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

enum class WsState { Disconnected, Connecting, Connected, Unauthorized }

/** Uma conexão de tempo real aberta, só com o que o [WsClient] usa dela; os testes põem outra no lugar. */
internal interface WsLink {
    val incoming: ReceiveChannel<Frame>

    suspend fun send(text: String)

    suspend fun close()
}

/** Abre uma conexão ou lança o motivo de não ter aberto. */
internal fun interface WsConnector {
    suspend fun open(): WsLink
}

/**
 * Conexão de tempo real de uma conta. Mantém o WebSocket aberto com heartbeat e reconecta com espera crescente. A cada
 * (re)conexão [connections] muda, sinal para quem consome ressincronizar o que perdeu.
 *
 * A sessão não é conferida por REST a cada falha (regra 15): o servidor recusa o handshake de um token vencido com 401, e
 * esse 401 passa pelo [PapoClient], que renova o cookie em `/auth/refresh` e repete o handshake. Se a renovação disser
 * que a sessão acabou, o cookie some e o laço para em [WsState.Unauthorized]. Qualquer outra falha, inclusive a
 * renovação que não respondeu, é passageira: o laço espera e tenta de novo.
 *
 * Ligar, desligar e apressar só mudam o que se quer ([wanted]); um único laço, dono da conexão, obedece. Assim um
 * [stop] que ainda não terminou nunca desfaz o [start] que veio depois dele.
 */
class WsClient internal constructor(
    private val scope: CoroutineScope,
    private val connector: WsConnector,
    /** Há sessão para apresentar? Sem ela (cookie apagado) não adianta tentar. */
    private val hasSession: () -> Boolean,
    private val heartbeatInterval: Duration = 25.seconds,
    private val silenceTimeout: Duration = 70.seconds,
    /** Quanto uma tentativa de abrir pode levar; cobre o que o cliente HTTP não limita (a resolução do nome, por exemplo). */
    private val connectTimeout: Duration = 30.seconds,
    /** Conexão que durou menos que isto não zera a espera crescente: o servidor que aceita e derruba não vira um laço apertado. */
    private val stableAfter: Duration = 10.seconds,
    private val backoff: (failures: Int) -> Duration = ::defaultBackoff,
    private val log: DiagnosticLog? = null,
    private val clock: TimeSource.WithComparableMarks = TimeSource.Monotonic,
) : VoiceSignal {
    constructor(
        client: PapoClient,
        scope: CoroutineScope,
        heartbeatInterval: Duration = 25.seconds,
        silenceTimeout: Duration = 70.seconds,
        log: DiagnosticLog? = null,
    ) : this(
        scope = scope,
        connector = KtorConnector(client),
        hasSession = { client.cookies.get() != null },
        heartbeatInterval = heartbeatInterval,
        silenceTimeout = silenceTimeout,
        log = log,
    )

    private val _events = MutableSharedFlow<WsEvent>(extraBufferCapacity = 512)
    override val events: SharedFlow<WsEvent> = _events.asSharedFlow()

    private val _state = MutableStateFlow(WsState.Disconnected)
    override val state: StateFlow<WsState> = _state.asStateFlow()

    private val _connections = MutableStateFlow(0)

    /**
     * Quantas vezes a conexão abriu. Quem ressincroniza a cada reconexão observa isto, e não o [state]: um `StateFlow`
     * só entrega o último valor, então quem está ocupado enquanto o estado vai de `Connected` a `Connected` passando
     * por uma queda nunca fica sabendo dela.
     */
    val connections: StateFlow<Int> = _connections.asStateFlow()

    /** O que se quer do tempo real: ligado ou não; [round] muda para o laço recomeçar do zero. */
    private data class Wanted(val on: Boolean, val round: Int)

    private val wanted = MutableStateFlow(Wanted(on = false, round = 0))
    private var link: WsLink? = null

    init {
        // O único dono do laço: uma mudança em [wanted] cancela a rodada em curso e só então começa a seguinte.
        scope.launch {
            wanted.collectLatest { want ->
                if (want.on) run() else _state.value = WsState.Disconnected
            }
        }
    }

    /** Liga o tempo real. Com ele já ligado não faz nada, a não ser que o laço tenha parado por sessão vencida: aí recomeça. */
    fun start() {
        val ended = _state.value == WsState.Unauthorized
        val begins = !wanted.value.on || ended
        log.log { "start: ${if (begins) "starting" else "already on (${_state.value})"}" }
        wanted.update { if (!it.on || ended) Wanted(on = true, round = it.round + 1) else it }
    }

    /** Desliga o tempo real (app em segundo plano); o [state] passa a [WsState.Disconnected] assim que a conexão fecha. */
    fun stop() {
        log.log { "stop: ${if (wanted.value.on) "stopping" else "already off"}" }
        wanted.update { if (it.on) it.copy(on = false) else it }
    }

    /**
     * O usuário pediu para reconectar: a tentativa em curso, ou a espera até a próxima, recomeça agora. Sem efeito com
     * a conexão de pé, com a sessão vencida ([WsState.Unauthorized]) ou com o tempo real desligado (segundo plano), que
     * só o [start] religa.
     */
    fun reconnectNow() {
        val current = _state.value
        if (current == WsState.Connected || current == WsState.Unauthorized) return
        log.log { "reconnect now: ${if (wanted.value.on) "trying again" else "off, ignored"}" }
        wanted.update { if (it.on) it.copy(round = it.round + 1) else it }
    }

    /** Envia um comando; devolve false se não há conexão. */
    override suspend fun send(command: WsCommand): Boolean {
        val current = link ?: return false
        return try {
            current.send(WsCommand.encode(command))
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }

    private suspend fun run() {
        var failures = 0
        while (scope.isActive) {
            if (!hasSession()) {
                log.log { "no session: stopped until sign-in" }
                _state.value = WsState.Unauthorized
                return
            }
            _state.value = WsState.Connecting
            val began = clock.markNow()
            var openedAt: ComparableTimeMark? = null
            var opened: WsLink? = null
            try {
                log.log { "connecting (failures so far: $failures)" }
                opened = withTimeoutOrNull(connectTimeout) { connector.open() }
                if (opened == null) {
                    log.log { "connect: no answer in ${connectTimeout.inWholeSeconds} s" }
                } else {
                    link = opened
                    openedAt = clock.markNow()
                    log.log { "connected in ${began.elapsedNow().inWholeMilliseconds} ms" }
                    _connections.update { it + 1 }
                    _state.value = WsState.Connected
                    val end = pump(opened)
                    log.log { "closed after ${openedAt.elapsedNow().inWholeSeconds} s: $end" }
                }
            } catch (e: CancellationException) {
                link = null
                // Desligado ou recomeçando: fecha o que estava aberto. O estado fica com quem pediu.
                opened?.let { closeQuietly(it) }
                throw e
            } catch (e: Exception) {
                val after = (openedAt ?: began).elapsedNow().inWholeMilliseconds
                log.log { "${if (openedAt == null) "connect failed" else "connection lost"} after $after ms: ${describe(e)}" }
            }
            link = null
            opened?.let { closeQuietly(it) }
            _state.value = WsState.Disconnected

            // Só a conexão que ficou de pé zera a espera; a que o servidor aceita e derruba conta como falha.
            val stable = openedAt?.let { it.elapsedNow() >= stableAfter } == true
            failures = if (stable) 0 else failures + 1
            if (!hasSession()) continue // a renovação disse que a sessão acabou: o começo do laço para
            val wait = backoff(failures)
            log.log { "next attempt in ${wait.inWholeMilliseconds} ms" }
            delay(wait)
        }
    }

    /** Lê a conexão até ela fechar e devolve por quê, para o diagnóstico. Uma falha de rede sai como exceção. */
    private suspend fun pump(link: WsLink): String = coroutineScope {
        var lastReceived = clock.markNow()
        var silent = false
        val heartbeat = launch {
            while (isActive) {
                delay(heartbeatInterval)
                if (lastReceived.elapsedNow() > silenceTimeout) {
                    silent = true
                    link.close()
                    return@launch
                }
                link.send(WsCommand.encode(WsCommand.Heartbeat))
            }
        }
        try {
            for (frame in link.incoming) {
                lastReceived = clock.markNow()
                if (frame is Frame.Text) WsEvent.parse(frame.readText())?.let { _events.emit(it) }
            }
        } finally {
            heartbeat.cancel()
        }
        if (silent) "server silent for more than ${silenceTimeout.inWholeSeconds} s" else "closed by the server or the network"
    }

    /**
     * Fecha a conexão sem deixar o erro subir. Roda até o fim mesmo com o laço cancelado (é assim que o desligar chega
     * aqui): uma conexão que ficasse aberta sem dono manteria a conta online no servidor. O limite cobre a conexão que
     * já não responde.
     */
    private suspend fun closeQuietly(link: WsLink) = withContext(NonCancellable) {
        withTimeoutOrNull(CLOSE_TIMEOUT) {
            try {
                link.close()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    /** O erro para o diagnóstico: a classe e, se for a recusa do handshake, o código HTTP. Nunca a mensagem inteira (regra 5). */
    private fun describe(e: Throwable): String {
        val status = e.message?.let { HANDSHAKE_STATUS.find(it) }?.groupValues?.get(1)
        return (e::class.simpleName ?: "error") + (status?.let { " (handshake refused: http $it)" } ?: "")
    }

    private companion object {
        /** O OkHttp e o Ktor dizem "... but was 401" (um deles com aspas) quando o servidor não aceita o upgrade. */
        val HANDSHAKE_STATUS = Regex("""but was '?(\d{3})""")

        val CLOSE_TIMEOUT = 2.seconds
    }
}

/** Espera antes da tentativa seguinte: 2 s, 4 s, 8 s, 16 s e daí 30 s, mais um pouco ao acaso para os clientes não baterem juntos. */
private fun defaultBackoff(failures: Int): Duration {
    val base = (1 shl failures.coerceIn(1, 5)).coerceAtMost(30)
    return base.seconds + Random.nextInt(0, 1000).milliseconds
}

/** A conexão de verdade: o WebSocket do cliente HTTP da conta, com o cookie dela. */
private class KtorConnector(private val client: PapoClient) : WsConnector {
    override suspend fun open(): WsLink {
        // O handshake roda no escopo do cliente HTTP, como o Ktor já faz por dentro: cancelar quem espera não o
        // interrompe. Por isso a espera fica separada dele, para o caso de quem espera desistir (ver abaixo). O
        // resultado vem embrulhado porque uma falha solta nesse escopo encerraria o cliente inteiro.
        val pending = client.http.async {
            runCatching {
                client.http.webSocketSession(client.server.webSocketUrl) {
                    client.cookieHeader()?.let { header(HttpHeaders.Cookie, it) }
                }
            }
        }
        val result = try {
            pending.await()
        } catch (e: CancellationException) {
            // Quem esperava desistiu (desligou, recomeçou ou passou do tempo), mas a conexão ainda pode abrir: se
            // abrir, é fechada, senão ficaria de pé sem dono, com o servidor achando a conta online.
            client.http.launch { pending.await().getOrNull()?.close() }
            throw e
        }
        return KtorLink(result.getOrThrow())
    }
}

private class KtorLink(private val session: DefaultClientWebSocketSession) : WsLink {
    override val incoming: ReceiveChannel<Frame> get() = session.incoming

    override suspend fun send(text: String) = session.send(Frame.Text(text))

    override suspend fun close() = session.close()
}

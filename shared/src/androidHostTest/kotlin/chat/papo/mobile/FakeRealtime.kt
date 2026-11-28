package chat.papo.mobile

import chat.papo.mobile.data.ws.WsClient
import chat.papo.mobile.data.ws.WsConnector
import chat.papo.mobile.data.ws.WsLink
import io.ktor.websocket.Frame
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Tempo real de mentira: o teste decide se a tentativa de conectar abre, falha ou fica sem resposta, e quando a conexão
 * aberta cai. Cada tentativa é contada em [attempts]; cada conexão que abriu fica em [links].
 */
internal class FakeRealtime {
    val attempts = AtomicInteger()
    val links = CopyOnWriteArrayList<FakeLink>()

    /** Com isto, a tentativa falha com o que a função devolver. */
    @Volatile
    var failure: (() -> Throwable)? = null

    /** Com isto, a tentativa fica sem resposta até ele completar. */
    @Volatile
    var gate: CompletableDeferred<Unit>? = null

    /** Há sessão para apresentar? Falso é o cookie apagado pela renovação que disse que a sessão acabou. */
    @Volatile
    var session = true

    val connector = WsConnector {
        attempts.incrementAndGet()
        gate?.await()
        failure?.let { throw it() }
        FakeLink().also { links += it }
    }

    /** A conexão aberta mais nova. */
    val link: FakeLink get() = links.last()

    /** Um [WsClient] sobre este tempo real. A espera entre tentativas é [backoff] (por padrão, tantos segundos quantas falhas). */
    fun client(
        scope: CoroutineScope,
        clock: TimeSource.WithComparableMarks = TimeSource.Monotonic,
        backoff: (Int) -> Duration = { it.seconds },
    ) = WsClient(scope = scope, connector = connector, hasSession = { session }, backoff = backoff, clock = clock)
}

/** Uma conexão de mentira: guarda o que o cliente mandou e entrega o que o teste disser que o servidor mandou. */
internal class FakeLink : WsLink {
    private val frames = Channel<Frame>(Channel.UNLIMITED)
    override val incoming: ReceiveChannel<Frame> get() = frames

    val sent = CopyOnWriteArrayList<String>()

    @Volatile
    var closed = false
        private set

    override suspend fun send(text: String) {
        sent += text
    }

    override suspend fun close() {
        closed = true
        frames.close()
    }

    /** O servidor mandou [text]. */
    fun receive(text: String) {
        frames.trySend(Frame.Text(text))
    }

    /** A conexão caiu: sem [cause] o servidor fechou; com ela, a rede falhou. */
    fun drop(cause: Throwable? = null) {
        frames.close(cause)
    }
}

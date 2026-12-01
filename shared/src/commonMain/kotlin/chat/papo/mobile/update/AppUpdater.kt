package chat.papo.mobile.update

import chat.papo.mobile.core.crypto.toHex
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.io.readByteArray

/** Em que ponto está a atualização; o popup desenha um de cada vez. */
sealed interface UpdateStage {
    /** Buscando e conferindo os dados da versão. */
    data object Loading : UpdateStage

    /** As notas estão na tela, à espera de "Atualizar". */
    data object Offered : UpdateStage

    /** [percent] do APK já foi gravado na sessão. */
    data class Downloading(val percent: Int) : UpdateStage

    /** O APK foi baixado e conferido, e espera "Instalar". */
    data object Ready : UpdateStage

    /** A sessão está com o sistema, que pede a confirmação; "Instalar" reabre a tela dele. */
    data object Confirming : UpdateStage

    data class Failed(val problem: UpdateProblem) : UpdateStage
}

/** O que o popup lê. [offer] só existe depois de conferida, e é a de [version]. */
data class UpdaterState(
    val version: String? = null,
    val offer: UpdateOffer? = null,
    val stage: UpdateStage = UpdateStage.Loading,
    /** O popup está na tela. */
    val open: Boolean = false,
)

/**
 * Baixa e instala uma versão nova do app, a que o [UpdateCheck] achou. A segurança não depende do GitHub: o `update.json` da
 * release precisa ter a assinatura da chave com que este app foi assinado (senão as notas não aparecem e o APK nem é pedido),
 * o APK precisa ter o tamanho e o SHA-256 que estão nele, e o Android ainda confere a assinatura do APK e pede a confirmação da
 * pessoa, sempre. Os bytes do APK vão direto para a sessão de instalação do sistema, sem arquivo do app (regra 8).
 *
 * Como o [UpdateCheck], usa um cliente HTTP próprio, sem cookies, fora do `PapoClient` (regras 4 e 15), com um `User-Agent`
 * genérico. Os endereços são montados aqui, e os redirecionamentos, seguidos um a um, só vão aonde [isTrustedDownloadUrl]
 * deixa. Nada se repete sozinho: depois de uma falha, quem tenta de novo é a pessoa. Com o aviso desligado nada é pedido.
 *
 * As funções públicas são chamadas na thread de [scope], que precisa ser uma só: todo o estado muda nela, e a rede e a sessão
 * ficam em [io]. O dono (o `AppGraph`) chama [close]; o [engine] continua dele.
 */
class AppUpdater(
    engine: HttpClientEngine,
    private val installer: UpdateInstaller,
    private val installedCode: Long,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    /** A opção "Avisar de novas versões". */
    private val enabled: () -> Boolean,
    /** Há uma chamada em curso, que a instalação derrubaria. */
    private val inCall: () -> Boolean,
    /** O app está na tela e desbloqueado: a confirmação do sistema pode abrir sozinha. */
    private val onScreen: () -> Boolean,
) {
    private val http = HttpClient(engine) {
        expectSuccess = false
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = CONNECT_TIMEOUT_MILLIS
            socketTimeoutMillis = SOCKET_TIMEOUT_MILLIS
            requestTimeoutMillis = REQUEST_TIMEOUT_MILLIS
        }
    }

    private val _state = MutableStateFlow(UpdaterState())
    val state: StateFlow<UpdaterState> = _state.asStateFlow()

    /** A busca dos dados ou o download em curso; só um por vez. */
    private var job: Job? = null

    /** A sessão baixada e conferida que ainda não foi entregue ao sistema. */
    private var ready: UpdateSession? = null

    /** A sessão que está com o sistema. */
    private var committed: Int? = null

    /** A versão cuja busca sozinha já rodou neste processo; ela não se repete (a pessoa ainda pode abrir o popup). */
    private var preparedVersion: String? = null

    init {
        scope.launch { installer.events.collect(::onEvent) }
    }

    /** Busca os dados de [version] sem abrir o popup, uma vez por processo, para ele poder abrir sozinho já com as notas. */
    fun prepare(version: String) {
        if (!enabled() || preparedVersion == version || _state.value.open) return
        preparedVersion = version
        fetch(version)
    }

    /** Busca os dados de [version], se ainda não os tem nem os está buscando, sem abrir o popup: a tela Atualizações mostra as notas. */
    fun fetch(version: String) {
        if (!enabled()) return
        val current = _state.value
        val loading = current.version == version && current.stage == UpdateStage.Loading && job?.isActive == true
        if (current.offer?.version != version && !loading) load(version)
    }

    /** Abre o popup de [version] e busca os dados dela, se ainda não os tem. */
    fun open(version: String) {
        if (!enabled()) return
        fetch(version)
        _state.update { it.copy(open = true) }
    }

    /** Fecha o popup. Um APK já baixado e conferido continua pronto para "Instalar"; um download em curso se cancela antes, com [cancel]. */
    fun dismiss() {
        if (_state.value.stage is UpdateStage.Downloading) return
        _state.update { it.copy(open = false) }
    }

    /** "Tentar de novo": refaz a etapa que falhou. */
    fun retry() {
        val current = _state.value
        val failed = current.stage as? UpdateStage.Failed ?: return
        if (!failed.problem.canRetry || !enabled()) return
        if (current.offer == null) load(current.version ?: return) else start()
    }

    /** "Atualizar": baixa o APK, confere e, se o app está na tela, pede a confirmação do sistema. Sem efeito numa chamada. */
    fun start() {
        val current = _state.value
        val offer = current.offer ?: return
        val startable = current.stage == UpdateStage.Offered || (current.stage as? UpdateStage.Failed)?.problem?.canRetry == true
        if (!startable || !enabled() || inCall()) return
        replaceJob(UpdateStage.Downloading(0)) {
            ready = download(offer)
            _state.update { it.copy(stage = UpdateStage.Ready) }
            if (onScreen()) install()
        }
    }

    /** "Cancelar": para o download e descarta o que foi baixado. */
    fun cancel() {
        if (_state.value.stage !is UpdateStage.Downloading) return
        job?.cancel()
        _state.update { it.copy(stage = UpdateStage.Offered) }
    }

    /** "Instalar": entrega o APK conferido ao sistema ou, se ele já espera a confirmação, reabre a tela dela. Sem efeito numa chamada. */
    fun install() {
        if (inCall()) return
        when (_state.value.stage) {
            UpdateStage.Ready -> commit()
            UpdateStage.Confirming -> committed?.let(installer::showConfirmation)
            else -> {}
        }
    }

    fun close() = http.close()

    private fun commit() {
        val session = ready ?: return
        ready = null
        // Antes de entregar: o sistema pode responder antes de `commit` voltar.
        committed = session.id
        _state.update { it.copy(stage = UpdateStage.Confirming) }
        scope.launch {
            try {
                withContext(io) { session.commit() }
            } catch (e: UpdateException) {
                withContext(NonCancellable + io) { session.abandon() }
                if (committed == session.id) fail(e.problem)
            }
        }
    }

    private fun onEvent(event: InstallEvent) {
        if (event.sessionId != committed) return
        when (event) {
            // Fora da tela, ou numa chamada que começou no meio, a confirmação espera a pessoa tocar em "Instalar".
            is InstallEvent.NeedsConfirmation -> if (onScreen() && !inCall()) installer.showConfirmation(event.sessionId)
            is InstallEvent.Failed -> fail(event.problem)
        }
    }

    private fun fail(problem: UpdateProblem) {
        committed = null
        _state.update { it.copy(stage = UpdateStage.Failed(problem)) }
    }

    /** Busca os dados de [version], esquecendo o que se sabia de outra versão (e descartando o APK dela, se já estava baixado). */
    private fun load(version: String) {
        val stale = ready
        ready = null
        committed = null
        _state.update { UpdaterState(version = version, open = it.open) }
        replaceJob(UpdateStage.Loading) {
            stale?.let { withContext(NonCancellable + io) { it.abandon() } }
            val offer = withContext(io) { fetchOffer(version) }
            _state.update { it.copy(offer = offer, stage = UpdateStage.Offered) }
        }
    }

    /** Passa a [stage] e roda [work] no lugar da tarefa em curso, que acaba (e descarta a sessão dela) antes de [work] começar. */
    private fun replaceJob(stage: UpdateStage, work: suspend () -> Unit) {
        val previous = job
        previous?.cancel()
        _state.update { it.copy(stage = stage) }
        job = scope.launch {
            previous?.join()
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Cancelada no meio da falha: o estado já é o de quem a cancelou.
                currentCoroutineContext().ensureActive()
                // O que não é [UpdateException] é da rede (conexão, TLS, tempo esgotado): a plataforma só lança essa.
                fail((e as? UpdateException)?.problem ?: UpdateProblem.Network)
            }
        }
    }

    private suspend fun fetchOffer(version: String): UpdateOffer {
        val manifest = get(updateFileUrl(version, MANIFEST)) { readSmall(it, MAX_MANIFEST_BYTES) }
        val signature = get(updateFileUrl(version, "$MANIFEST.sig")) { readSmall(it, MAX_SIGNATURE_BYTES) }
        // A assinatura vem antes de qualquer leitura do conteúdo.
        if (!installer.isSignedLikeThisApp(manifest, signature)) throw UpdateException(UpdateProblem.Untrusted)
        return parseUpdateManifest(manifest, version, installer.packageName, installedCode, installer.abis)
    }

    /** Baixa o APK de [offer] para uma sessão nova e a devolve com o conteúdo conferido; em qualquer outro caso a sessão é descartada. */
    private suspend fun download(offer: UpdateOffer): UpdateSession {
        var unfinished: UpdateSession? = null
        try {
            val done = withContext(io) {
                val session = installer.openSession(offer.apk.size)
                unfinished = session
                get(offer.apk.url, unlimited = true) { response -> copy(response, offer.apk.size, session) }
                if (session.finish().toHex() != offer.apk.sha256) throw UpdateException(UpdateProblem.Corrupted)
                session
            }
            unfinished = null
            return done
        } finally {
            // Também quando o cancelamento chega entre o fim do download e a volta para cá.
            unfinished?.let { withContext(NonCancellable + io) { it.abandon() } }
        }
    }

    private suspend fun copy(response: HttpResponse, size: Long, session: UpdateSession) {
        val declared = response.contentLength()
        if (declared != null && declared != size) throw UpdateException(UpdateProblem.Corrupted)
        val channel = response.bodyAsChannel()
        val buffer = ByteArray(CHUNK_BYTES)
        var received = 0L
        while (true) {
            val count = channel.readAvailable(buffer)
            if (count < 0) break
            received += count
            // Confere antes de gravar: a resposta pode mentir no tamanho ou não o dizer.
            if (received > size) throw UpdateException(UpdateProblem.Corrupted)
            session.write(buffer, count)
            val percent = (received * 100 / size).toInt()
            // Só muda o estado de um download que segue valendo: depois de "Cancelar" ele já voltou para a oferta.
            _state.update { if (it.stage is UpdateStage.Downloading) it.copy(stage = UpdateStage.Downloading(percent)) else it }
        }
        if (received != size) throw UpdateException(UpdateProblem.Corrupted)
    }

    private suspend fun readSmall(response: HttpResponse, limit: Int): ByteArray {
        val bytes = response.bodyAsChannel().readRemaining(limit + 1L).readByteArray()
        if (bytes.size > limit) throw UpdateException(UpdateProblem.Untrusted)
        return bytes
    }

    private class Reply<T>(val redirect: String?, val value: T?)

    /** A resposta 200 de [url] lida por [read], seguindo no máximo [MAX_REDIRECTS] redirecionamentos a endereços permitidos. */
    private suspend fun <T : Any> get(url: String, unlimited: Boolean = false, read: suspend (HttpResponse) -> T): T {
        var target = url
        repeat(MAX_REDIRECTS + 1) {
            if (!isTrustedDownloadUrl(target)) throw UpdateException(UpdateProblem.Untrusted)
            val reply = http.prepareGet(target) {
                header(HttpHeaders.UserAgent, USER_AGENT)
                // Sem compressão: o tamanho declarado é o do arquivo.
                header(HttpHeaders.AcceptEncoding, "identity")
                // O download leva o tempo que a rede pedir; quem o interrompe é a falta de dados ou a pessoa.
                if (unlimited) timeout { requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS }
            }.execute { response ->
                when (response.status.value) {
                    200 -> Reply(null, read(response))
                    301, 302, 303, 307, 308 -> Reply(response.headers[HttpHeaders.Location] ?: throw UpdateException(UpdateProblem.Network), null)
                    404 -> throw UpdateException(UpdateProblem.Unavailable)
                    else -> throw UpdateException(UpdateProblem.Network)
                }
            }
            target = reply.redirect ?: return checkNotNull(reply.value)
        }
        throw UpdateException(UpdateProblem.Network)
    }

    private companion object {
        const val MANIFEST = "update.json"
        const val MAX_MANIFEST_BYTES = 64 * 1024

        /** Uma assinatura RSA tem o tamanho da chave: 512 bytes com 4096 bits. */
        const val MAX_SIGNATURE_BYTES = 1024
        const val MAX_REDIRECTS = 3
        const val CHUNK_BYTES = 64 * 1024
        const val CONNECT_TIMEOUT_MILLIS = 15_000L
        const val SOCKET_TIMEOUT_MILLIS = 30_000L
        const val REQUEST_TIMEOUT_MILLIS = 30_000L
        const val USER_AGENT = "Papo-Mobile"
    }
}

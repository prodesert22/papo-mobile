package chat.papo.mobile.update

import chat.papo.mobile.core.AppVersion
import chat.papo.mobile.core.ProjectRepository
import chat.papo.mobile.security.AppPrefs
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.io.readByteArray
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock

/** Uma versão final mais nova que a instalada: [version] (`X.Y.Z`). */
data class AvailableUpdate(val version: String)

/** O que a última consulta deste processo achou; null no estado enquanto nenhuma rodou. */
enum class UpdateOutcome { Newer, UpToDate, Failed }

/**
 * Quando lembrar de novo de uma versão que a pessoa ainda não instalou: o popup abre sozinho outra vez, e a faixa fechada
 * volta. Uma versão mais nova que a última lembrada avisa sempre, seja qual for a escolha. [id] é o que fica gravado.
 */
enum class UpdateReminder(val id: String) {
    /** A cada abertura do zero (não na volta do segundo plano). É o padrão. */
    EveryOpen("open"),

    /** Ao abrir o app ou voltar a ele, um dia depois do último lembrete. */
    Daily("day"),

    /** Como [Daily], uma semana depois. */
    Weekly("week"),

    /** Só uma vez: o popup não volta sozinho, nem a faixa fechada, até sair uma versão mais nova. */
    OncePerVersion("version"),
    ;

    companion object {
        /** A escolha gravada como [id]; o que não é uma delas (ou não está gravado) vale [EveryOpen]. */
        fun fromId(id: String?): UpdateReminder = entries.firstOrNull { it.id == id } ?: EveryOpen
    }
}

/**
 * O que a interface lê do aviso de nova versão. [update] vale mesmo com o aviso desligado (é o que se sabe de consultas
 * anteriores); quem desenha usa [banner] e [showDot], que já levam a opção e a escolha da pessoa em conta.
 */
data class UpdateState(
    /** A opção "Avisar de novas versões"; ligada por padrão. */
    val enabled: Boolean,
    val update: AvailableUpdate?,
    val reminder: UpdateReminder = UpdateReminder.EveryOpen,
    /** A pessoa fechou a faixa para a versão de [update], e ainda não é hora de lembrar de novo. */
    val dismissed: Boolean = false,
    /** A pessoa já viu a versão de [update] (abriu a tela Atualizações ou a Sobre, ou fechou a faixa). */
    val seen: Boolean = false,
    /** A versão de [update] já foi lembrada (o popup abriu ou a faixa foi fechada), e ainda não é hora de lembrar de novo. */
    val prompted: Boolean = false,
    val checking: Boolean = false,
    val outcome: UpdateOutcome? = null,
) {
    /** A faixa do topo da lista: a versão nova, enquanto o aviso está ligado e a faixa não foi fechada. */
    val banner: AvailableUpdate? get() = update?.takeIf { enabled && !dismissed }

    /** O ponto no ícone de configurações. */
    val showDot: Boolean get() = enabled && update != null && !seen

    /** A versão cujo popup ainda vai abrir sozinho; [reminder] diz quando ele volta. */
    val toPrompt: AvailableUpdate? get() = update?.takeIf { enabled && !prompted }
}

/**
 * Avisa que há uma versão nova do app. Consulta a última release final do repositório no GitHub ([ProjectRepository]) e
 * compara com a versão instalada. Só descobre a versão: quem confere, baixa e instala é o [AppUpdater].
 *
 * Não é um servidor Papo: usa um cliente HTTP próprio, sem cookies, fora do `PapoClient` e do limite de pedidos dos
 * servidores das contas (regras 4 e 15). Nada de conta, sessão ou aparelho vai no pedido, só um `User-Agent` genérico. O
 * GitHub é tratado como fonte não confiável: o corpo tem teto de tamanho e a tag precisa estar no formato de versão.
 *
 * Frequência: no máximo uma consulta por hora, com `If-None-Match`, cada vez que o app é aberto do zero ([onOpened]) ou volta para
 * a tela ([onForeground]). Nesses dois momentos também se vê se é hora de lembrar de novo ([UpdateReminder]), o que não
 * depende da consulta nem a muda.
 * Falha de rede, 403, 429 ou qualquer outra resposta não repete: espera a próxima janela. [checkNow] ignora a janela, e
 * ainda assim é um pedido só. Com a opção desligada nenhum pedido sai.
 *
 * Tudo fica em [AppPrefs] (não é dado de conta). O dono (o `AppGraph`) chama [close], que fecha o cliente; o [engine]
 * continua dele.
 */
class UpdateCheck(
    engine: HttpClientEngine,
    private val prefs: AppPrefs,
    /** O `versionName` instalado. Fora do formato (uma compilação sem versão), nunca há versão mais nova a anunciar. */
    installed: String,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val installedVersion = AppVersion.parse(installed)
    private val userAgent = installedVersion?.let { "Papo-Mobile/$it" } ?: "Papo-Mobile"

    private val http = HttpClient(engine) {
        expectSuccess = false
        install(HttpTimeout) {
            connectTimeoutMillis = CONNECT_TIMEOUT_MILLIS
            socketTimeoutMillis = SOCKET_TIMEOUT_MILLIS
            requestTimeoutMillis = REQUEST_TIMEOUT_MILLIS
        }
    }

    private val running = Mutex()

    private val _state = MutableStateFlow(build(null))
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /**
     * O app voltou para a tela: lembra de novo, se já é hora, e consulta se a última consulta tem uma hora ou mais. O [Job]
     * termina com a consulta (ou sem ela).
     */
    fun onForeground(): Job = comeBack(opened = false)

    /**
     * O app foi aberto do zero (o processo é novo; não é a volta do segundo plano): como [onForeground], e é a hora de lembrar
     * de novo para quem escolheu [UpdateReminder.EveryOpen]. Sem efeito na consulta com o aviso desligado.
     */
    fun onOpened(): Job = comeBack(opened = true)

    private fun comeBack(opened: Boolean): Job {
        if (isReminderDue(opened)) {
            prefs.putString(PREF_DISMISSED, null)
            prefs.putString(PREF_PROMPTED, null)
            publish()
        }
        return scope.launch(io) { check(force = false) }
    }

    /** "Verificar agora": uma consulta, mesmo dentro da janela. Sem efeito com o aviso desligado ou outra consulta em curso. */
    fun checkNow(): Job = scope.launch(io) { check(force = true) }

    fun setEnabled(enabled: Boolean) {
        prefs.putString(PREF_ENABLED, if (enabled) "1" else "0")
        publish()
    }

    /** Passa a valer [reminder]: conta do último lembrete, e se aplica na próxima vez que o app abrir ou voltar para a tela. */
    fun setReminder(reminder: UpdateReminder) {
        prefs.putString(PREF_REMINDER, reminder.id)
        publish()
    }

    /**
     * Fecha a faixa da versão que está nela, até a hora de lembrar de novo ou uma versão ainda mais nova. Conta como lembrete: o
     * popup dessa versão também não abre sozinho até lá.
     */
    fun dismiss() {
        val version = knownUpdate()?.version ?: return
        prefs.putString(PREF_DISMISSED, version)
        prefs.putString(PREF_SEEN, version)
        markPrompted(version)
    }

    /** A pessoa viu a versão nova (abriu a tela Atualizações ou a Sobre): tira o ponto do ícone, e deixa a faixa como está. */
    fun markSeen() {
        val version = knownUpdate()?.version ?: return
        prefs.putString(PREF_SEEN, version)
        publish()
    }

    /** O popup de [version] abriu: não abre de novo sozinho para ela até a hora de lembrar, que conta de agora. */
    fun markPrompted(version: String) {
        prefs.putString(PREF_PROMPTED, version)
        prefs.putString(PREF_REMINDED_AT, nowMillis().toString())
        publish()
    }

    fun close() = http.close()

    private suspend fun check(force: Boolean) {
        // A trava vem antes da conferência da janela: duas chamadas juntas não passam as duas pela conferência.
        if (!running.tryLock()) return
        try {
            // Sem versão instalada que se compare (compilação sem `versionName`) a resposta não teria uso: nem pergunta.
            if (installedVersion == null || !isEnabled() || (!force && !due())) return
            // A janela conta a tentativa, não o sucesso: uma falha espera a próxima hora em vez de repetir a cada abertura.
            prefs.putString(PREF_CHECKED_AT, nowMillis().toString())
            _state.update { it.copy(checking = true, outcome = null) }
            val ok = try {
                apply(fetch(prefs.getString(PREF_ETAG)))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            val outcome = when {
                !ok -> UpdateOutcome.Failed
                knownUpdate() != null -> UpdateOutcome.Newer
                else -> UpdateOutcome.UpToDate
            }
            _state.update { build(it).copy(outcome = outcome) }
        } finally {
            _state.update { it.copy(checking = false) }
            running.unlock()
        }
    }

    private fun isEnabled() = prefs.getString(PREF_ENABLED) != "0"

    private fun reminder() = UpdateReminder.fromId(prefs.getString(PREF_REMINDER))

    private fun isReminderDue(opened: Boolean): Boolean = when (reminder()) {
        UpdateReminder.EveryOpen -> opened
        UpdateReminder.Daily -> hasPassed(PREF_REMINDED_AT, DAY_MILLIS)
        UpdateReminder.Weekly -> hasPassed(PREF_REMINDED_AT, 7 * DAY_MILLIS)
        UpdateReminder.OncePerVersion -> false
    }

    private fun due(): Boolean = hasPassed(PREF_CHECKED_AT, WINDOW_MILLIS)

    /** Se já passaram [millis] desde a hora gravada em [pref]; sem hora gravada, sim. */
    private fun hasPassed(pref: String, millis: Long): Boolean {
        val last = prefs.getString(pref)?.toLongOrNull() ?: return true
        val now = nowMillis()
        // O relógio voltou para antes da hora gravada: sem isto a espera iria até o relógio alcançá-la.
        return now < last || now - last >= millis
    }

    private sealed interface Reply {
        data object NotModified : Reply

        data object Rejected : Reply

        class Release(val tag: String, val etag: String?) : Reply
    }

    private suspend fun fetch(etag: String?): Reply = http.prepareGet(ProjectRepository.LATEST_RELEASE_API) {
        header(HttpHeaders.Accept, "application/vnd.github+json")
        header("X-GitHub-Api-Version", API_VERSION)
        header(HttpHeaders.UserAgent, userAgent)
        if (etag != null) header(HttpHeaders.IfNoneMatch, etag)
    }.execute { response ->
        when {
            response.status == HttpStatusCode.NotModified -> Reply.NotModified
            response.status != HttpStatusCode.OK -> Reply.Rejected
            (response.contentLength() ?: 0L) > MAX_BODY_BYTES -> Reply.Rejected
            else -> {
                val bytes = response.bodyAsChannel().readRemaining(MAX_BODY_BYTES + 1L).readByteArray()
                if (bytes.size > MAX_BODY_BYTES) {
                    Reply.Rejected
                } else {
                    val release = Wire.decodeFromString(ReleaseDto.serializer(), bytes.decodeToString())
                    Reply.Release(release.tagName, response.headers[HttpHeaders.ETag])
                }
            }
        }
    }

    /** Guarda o que a resposta trouxe; devolve se a consulta valeu (uma resposta recusada não vale, e não muda nada). */
    private fun apply(reply: Reply): Boolean = when (reply) {
        Reply.Rejected -> false
        Reply.NotModified -> true
        is Reply.Release -> {
            // Só versão final entra: a API de "latest" não devolve beta, e uma tag fora do formato é ignorada.
            val version = AppVersion.parse(reply.tag)?.takeIf { !it.isBeta }
            prefs.putString(PREF_LATEST, version?.toString())
            prefs.putString(PREF_ETAG, reply.etag?.takeIf(::isPlainHeaderValue))
            true
        }
    }

    /** A versão final guardada, se é mais nova que a instalada. Reconfere a cada leitura: a instalada pode ter mudado. */
    private fun knownUpdate(): AvailableUpdate? {
        val current = installedVersion ?: return null
        val latest = prefs.getString(PREF_LATEST)?.let(AppVersion::parse)?.takeIf { !it.isBeta && it > current } ?: return null
        return AvailableUpdate(latest.toString())
    }

    private fun build(old: UpdateState?): UpdateState {
        val update = knownUpdate()
        return UpdateState(
            enabled = isEnabled(),
            update = update,
            reminder = reminder(),
            dismissed = update != null && prefs.getString(PREF_DISMISSED) == update.version,
            seen = update != null && prefs.getString(PREF_SEEN) == update.version,
            prompted = update != null && prefs.getString(PREF_PROMPTED) == update.version,
            checking = old?.checking ?: false,
            outcome = old?.outcome,
        )
    }

    private fun publish() = _state.update { build(it) }

    @Serializable
    private class ReleaseDto(@SerialName("tag_name") val tagName: String)

    private companion object {
        const val PREF_ENABLED = "update.enabled"
        const val PREF_CHECKED_AT = "update.checked_at"
        const val PREF_ETAG = "update.etag"
        const val PREF_LATEST = "update.latest"
        const val PREF_DISMISSED = "update.dismissed"
        const val PREF_SEEN = "update.seen"
        const val PREF_PROMPTED = "update.prompted"
        const val PREF_REMINDER = "update.reminder"

        /** Quando o popup abriu ou a faixa foi fechada pela última vez: de onde contam o dia e a semana do [UpdateReminder]. */
        const val PREF_REMINDED_AT = "update.reminded_at"
        const val DAY_MILLIS = 24L * 60 * 60 * 1000

        /** Uma consulta por hora fica longe do limite do GitHub para pedidos sem login (60 por hora por endereço). */
        const val WINDOW_MILLIS = 60L * 60 * 1000
        const val CONNECT_TIMEOUT_MILLIS = 10_000L
        const val SOCKET_TIMEOUT_MILLIS = 10_000L
        const val REQUEST_TIMEOUT_MILLIS = 20_000L

        /** O JSON de uma release com notas longas passa de 100 KiB; 1 MiB é folga e ainda protege a memória. */
        const val MAX_BODY_BYTES = 1024 * 1024
        const val API_VERSION = "2022-11-28"

        val Wire = Json { ignoreUnknownKeys = true }
    }
}

/** O ETag volta no cabeçalho `If-None-Match`: só ASCII imprimível e curto, para o texto que veio de fora não sair adulterado. */
private fun isPlainHeaderValue(value: String): Boolean = value.length in 1..200 && value.all { it.code in 0x20..0x7E }

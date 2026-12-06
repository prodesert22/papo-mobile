package chat.papo.mobile.account

import chat.papo.mobile.data.api.DisplayConfig
import chat.papo.mobile.data.api.NotificationsConfig
import chat.papo.mobile.data.api.PapoJson
import chat.papo.mobile.data.api.UserConfig
import chat.papo.mobile.data.api.WhoamiSettings
import chat.papo.mobile.data.db.account.MetaQueries
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

/**
 * As preferências da conta que o servidor guarda (`settings.config` do `whoami`, gravadas por `PUT /users/settings`): tema,
 * notificações e exibição. Valem só para esta conta (regra 4) e acompanham a pessoa nos outros clientes Papo.
 *
 * O último valor conhecido fica na tabela `meta` do banco cifrado da conta (chave [KEY]), para a conta abrir já com ele, sem
 * rede. Quando a sessão começa ([start]), uma leitura do servidor o atualiza, no máximo uma vez por [READ_INTERVAL]: as rotas
 * de `/auth` têm limite apertado (regra 15).
 *
 * Uma mudança ([update]) vale já na tela e sai depois de [sendDelay] sem outra, agrupando toques seguidos. Como o `PUT`
 * troca o config inteiro, o envio lê antes o que o servidor tem e aplica sobre isso só os campos que a pessoa mudou aqui
 * ([mergeChanges]): o que outro cliente gravou nos demais campos não é desfeito, mesmo que a leitura da abertura tenha falhado.
 * A mudança ainda não enviada fica guardada junto, e sai na próxima abertura se a sessão fechar antes (o app bloqueou). Se o
 * envio falha, nada é repetido sozinho: o valor volta ao último que o servidor confirmou e [failed] avisa a tela.
 */
class AccountSettings(
    private val meta: MetaQueries,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val fetch: suspend () -> WhoamiSettings,
    private val send: suspend (UserConfig) -> WhoamiSettings,
    private val sendDelay: Duration = SEND_DELAY,
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val _config = MutableStateFlow(UserConfig())

    /** O que vale agora nesta conta: o padrão do servidor até a primeira leitura. */
    val config: StateFlow<UserConfig> = _config.asStateFlow()

    private val _failed = MutableStateFlow(false)

    /** O último envio falhou e o valor voltou ao do servidor; a tela mostra o aviso e o limpa com [clearFailure]. */
    val failed: StateFlow<Boolean> = _failed.asStateFlow()

    /** O que está guardado: o último valor que o servidor confirmou, quando foi lido e a mudança ainda não enviada. */
    private var stored = Stored()
    private var sending: Job? = null
    private val lock = Mutex()

    /** A leitura do que estava guardado terminou: a do servidor só vem depois dela, para não ser desfeita por ela. */
    private val loaded = CompletableDeferred<Unit>()
    private var started = false

    init {
        scope.launch {
            val saved = try {
                decode(withContext(io) { meta.get(KEY).executeAsOneOrNull() })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null // um banco ilegível não impede a conta de abrir: vale o padrão até o servidor responder
            }
            lock.withLock {
                if (saved != null) {
                    // Uma mudança feita aqui antes desta leitura vale sobre o que estava pendente.
                    val pending = stored.pending ?: saved.pending
                    stored = saved.copy(pending = pending)
                    _config.value = pending?.wanted ?: saved.config
                }
            }
            loaded.complete(Unit)
        }
    }

    /**
     * Começa a sessão: envia a mudança que ficou pendente da sessão anterior (o envio já lê o servidor) ou, sem ela, lê o que
     * o servidor tem, se a última leitura tem mais de [READ_INTERVAL]. Quem é dono da sessão chama ao começá-la.
     */
    fun start() {
        if (started) return
        started = true
        scope.launch {
            loaded.await()
            val (pending, readAt) = lock.withLock { stored.pending to stored.readAtMillis }
            val now = nowMillis()
            when {
                pending != null -> schedule(Duration.ZERO)
                // Nunca lido, lido há mais de [READ_INTERVAL] ou um relógio que voltou: lê.
                readAt == 0L || now - readAt >= READ_INTERVAL.inWholeMilliseconds || now < readAt -> refresh()
            }
        }
    }

    /** Lê o que o servidor tem. Falhas (rede, 429) passam: vale o guardado, e a próxima abertura da sessão lê de novo. */
    private suspend fun refresh() {
        val remote = try {
            fetch()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        }
        lock.withLock {
            accept(remote)
            store()
        }
    }

    /**
     * Toma [remote] como o que o servidor tem, se não for mais velho que o já conhecido: uma leitura que começou antes de um
     * envio e respondeu depois dele não o desfaz. Um servidor sem preferências gravadas responde a versão 0 com o padrão, o
     * que também não apaga o guardado. Chamar com [lock].
     */
    private fun accept(remote: WhoamiSettings) {
        stored = stored.copy(readAtMillis = nowMillis())
        if (remote.version < stored.version || (remote.version == 0 && stored.version > 0)) return
        stored = stored.copy(version = remote.version, config = remote.config)
        if (stored.pending == null) _config.value = remote.config
    }

    /** Muda as preferências: vale já; o envio sai depois de [sendDelay] sem outra mudança. */
    fun update(transform: (UserConfig) -> UserConfig) {
        val current = _config.value
        val next = transform(current)
        if (next == current) return
        _config.value = next
        _failed.value = false
        // A base é o que a pessoa via antes da primeira mudança ainda não enviada: só o que difere dela é dela.
        stored = stored.copy(pending = Pending(stored.pending?.base ?: current, next))
        schedule(sendDelay)
    }

    private fun schedule(wait: Duration) {
        sending?.cancel()
        sending = scope.launch {
            lock.withLock { store() } // guardada já: se a sessão fechar na espera, sai na próxima
            delay(wait)
            sendPending()
        }
    }

    private suspend fun sendPending() {
        val pending = lock.withLock { stored.pending } ?: return
        val result = try {
            val remote = fetch()
            val merged = lock.withLock {
                accept(remote)
                mergeChanges(pending.base, pending.wanted, stored.config)
            }
            send(merged)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null // 429, recusa ou rede: não repete sozinho (regra 15)
        }
        lock.withLock {
            if (result != null) {
                stored = stored.copy(readAtMillis = nowMillis())
                if (result.version >= stored.version) stored = stored.copy(version = result.version, config = result.config)
            }
            // Outra mudança chegou durante o envio: ela terá o próprio envio, com esta junto.
            if (stored.pending !== pending) {
                store()
                return@withLock
            }
            stored = stored.copy(pending = null)
            _config.value = stored.config
            if (result == null) _failed.value = true
            store()
        }
    }

    fun clearFailure() {
        _failed.value = false
    }

    /** Grava [stored]. Chamar com [lock]. */
    private suspend fun store() {
        val value = stored
        try {
            withContext(io) { meta.put(KEY, PapoJson.encodeToString(Stored.serializer(), value)) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Vale nesta sessão; a próxima leitura do servidor grava de novo.
        }
    }

    /** Uma mudança feita aqui ainda não confirmada: o que a pessoa via antes ([base]) e o que ela quer ([wanted]). */
    @Serializable
    internal data class Pending(val base: UserConfig, val wanted: UserConfig)

    @Serializable
    internal data class Stored(
        val version: Int = 0,
        val config: UserConfig = UserConfig(),
        val readAtMillis: Long = 0,
        val pending: Pending? = null,
    )

    companion object {
        const val KEY = "user.settings"
        val SEND_DELAY = 800.milliseconds

        /** De quanto em quanto tempo a abertura da sessão relê o servidor; o envio sempre relê. */
        val READ_INTERVAL = 1.hours

        internal fun decode(raw: String?): Stored? =
            raw?.let { runCatching { PapoJson.decodeFromString(Stored.serializer(), it) }.getOrNull() }
    }
}

/** [remote] com os campos em que [wanted] difere de [base]: as mudanças feitas aqui, sobre o que o servidor tem. */
fun mergeChanges(base: UserConfig, wanted: UserConfig, remote: UserConfig): UserConfig {
    fun <T> pick(b: T, w: T, r: T): T = if (w != b) w else r
    val bn = base.notifications
    val wn = wanted.notifications
    val rn = remote.notifications
    val bd = base.display
    val wd = wanted.display
    val rd = remote.display
    return UserConfig(
        theme = pick(base.theme, wanted.theme, remote.theme),
        notifications = NotificationsConfig(
            enabled = pick(bn.enabled, wn.enabled, rn.enabled),
            messagePreview = pick(bn.messagePreview, wn.messagePreview, rn.messagePreview),
            sound = pick(bn.sound, wn.sound, rn.sound),
            mentions = pick(bn.mentions, wn.mentions, rn.mentions),
        ),
        display = DisplayConfig(
            fontSize = pick(bd.fontSize, wd.fontSize, rd.fontSize),
            messageDensity = pick(bd.messageDensity, wd.messageDensity, rd.messageDensity),
            showTimestamps = pick(bd.showTimestamps, wd.showTimestamps, rd.showTimestamps),
            showAvatars = pick(bd.showAvatars, wd.showAvatars, rd.showAvatars),
        ),
    )
}

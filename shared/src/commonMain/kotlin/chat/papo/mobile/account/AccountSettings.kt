package chat.papo.mobile.account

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
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * As preferências da conta que o servidor guarda (`settings.config` do `whoami`, gravadas por `PUT /users/settings`): tema,
 * notificações e exibição. Valem só para esta conta (regra 4) e acompanham a pessoa na web e no TUI.
 *
 * O último valor conhecido fica na tabela `meta` do banco cifrado da conta (chave [KEY]), para a conta abrir já com ele, sem
 * rede. Quando a sessão começa ([start]), uma leitura do servidor o atualiza: uma só, porque as rotas de `/auth` têm limite
 * apertado (regra 15). Uma mudança ([update]) vale já na tela e sai depois de [sendDelay] sem outra, agrupando toques seguidos; se o envio
 * falha, nada é repetido sozinho: o valor volta ao último que o servidor confirmou e [failed] avisa a tela.
 */
class AccountSettings(
    private val meta: MetaQueries,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val fetch: suspend () -> WhoamiSettings,
    private val send: suspend (UserConfig) -> WhoamiSettings,
    private val sendDelay: Duration = SEND_DELAY,
) {
    private val _config = MutableStateFlow(UserConfig())

    /** O que vale agora nesta conta: o padrão do servidor até a primeira leitura. */
    val config: StateFlow<UserConfig> = _config.asStateFlow()

    private val _failed = MutableStateFlow(false)

    /** O último envio falhou e o valor voltou ao do servidor; a tela mostra o aviso e o limpa com [clearFailure]. */
    val failed: StateFlow<Boolean> = _failed.asStateFlow()

    /** O último valor que o servidor confirmou (ou o guardado, antes de ele responder). */
    private var confirmed = Stored()

    /** Há uma mudança local ainda não confirmada: a leitura do servidor não a desfaz. */
    private var dirty = false
    private var sending: Job? = null
    private val lock = Mutex()

    /** A leitura do que estava guardado terminou: a do servidor só vem depois dela, para não ser desfeita por ela. */
    private val loaded = CompletableDeferred<Unit>()
    private var started = false

    init {
        scope.launch {
            val stored = try {
                decode(withContext(io) { meta.get(KEY).executeAsOneOrNull() })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null // um banco ilegível não impede a conta de abrir: vale o padrão até o servidor responder
            }
            lock.withLock {
                if (stored != null) {
                    confirmed = stored
                    if (!dirty) _config.value = stored.config
                }
            }
            loaded.complete(Unit)
        }
    }

    /** Lê uma vez o que o servidor tem, depois do que estava guardado. Quem é dono da sessão chama ao começá-la. */
    fun start() {
        if (started) return
        started = true
        scope.launch {
            loaded.await()
            refresh()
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
            // Um servidor sem preferências gravadas responde a versão 0 com o padrão; o que estava guardado não é apagado por isso.
            if (remote.version == 0 && confirmed.version > 0) return
            confirmed = Stored(remote.version, remote.config)
            if (!dirty) _config.value = remote.config
            store(confirmed)
        }
    }

    /** Muda as preferências: vale já; o envio sai depois de [sendDelay] sem outra mudança. */
    fun update(transform: (UserConfig) -> UserConfig) {
        val next = transform(_config.value)
        if (next == _config.value) return
        _config.value = next
        dirty = true
        _failed.value = false
        sending?.cancel()
        sending = scope.launch {
            delay(sendDelay)
            val wanted = _config.value
            val result = try {
                send(wanted)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null // 429, recusa ou rede: não repete sozinho (regra 15)
            }
            lock.withLock {
                // Outra mudança chegou durante o envio: ela terá o próprio envio.
                if (_config.value != wanted) return@withLock
                dirty = false
                if (result == null) {
                    _config.value = confirmed.config
                    _failed.value = true
                } else {
                    confirmed = Stored(result.version, result.config)
                    _config.value = result.config
                    store(confirmed)
                }
            }
        }
    }

    fun clearFailure() {
        _failed.value = false
    }

    private suspend fun store(value: Stored) {
        try {
            withContext(io) { meta.put(KEY, PapoJson.encodeToString(Stored.serializer(), value)) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Vale nesta sessão; a próxima leitura do servidor grava de novo.
        }
    }

    @Serializable
    internal data class Stored(val version: Int = 0, val config: UserConfig = UserConfig())

    companion object {
        const val KEY = "user.settings"
        val SEND_DELAY = 800.milliseconds

        internal fun decode(raw: String?): Stored? =
            raw?.let { runCatching { PapoJson.decodeFromString(Stored.serializer(), it) }.getOrNull() }
    }
}

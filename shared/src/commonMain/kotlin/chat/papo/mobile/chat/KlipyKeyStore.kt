package chat.papo.mobile.chat

import kotlinx.coroutines.NonCancellable
import chat.papo.mobile.account.SettingRows
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** O resultado de [KlipyKeyStore.save]. */
enum class KlipyKeySave { Saved, Malformed, Refused, Unreachable }

/**
 * A chave da API da KLIPY que a pessoa colocou no app, para buscar GIFs e figurinhas com a conta dela na KLIPY (no lugar da
 * chave que veio na compilação, ou num app compilado sem chave). Vale no app inteiro, não por conta: a KLIPY não tem nada a ver
 * com os servidores Papo.
 *
 * Fica na tabela `app_setting` do registro cifrado ([rows], chave [KEY]), nunca num arquivo ou preferência sem cifra (regra 8),
 * e sai com o "apagar dados locais" e com a chave mestra invalidada, como o resto do registro. Com a tela desbloqueada ela é lida
 * e entregue ao [client]; o bloqueio a tira dele ([forget], também quando a sessão fica aberta para as notificações em segundo
 * plano, que não buscam GIFs) e o desbloqueio a lê de novo ([reload]); [close] a tira quando a sessão fecha. Nunca vai para um
 * log nem para uma mensagem de erro (regra 5), e a tela não a mostra de volta: só diz que há uma.
 */
class KlipyKeyStore(
    private val rows: SettingRows,
    private val client: KlipyClient,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
) {
    private val _own = MutableStateFlow(false)

    /** Se a pessoa tem uma chave sua guardada. */
    val own: StateFlow<Boolean> = _own.asStateFlow()

    private val lock = Mutex()

    /** Muda a cada [save], [remove] e [forget]: uma leitura que começou antes de um deles não o desfaz. Só com [lock]. */
    private var generation = 0

    init {
        reload()
    }

    /** Lê a chave guardada e a entrega ao [client]: ao abrir a sessão e ao desbloquear a tela de novo. */
    fun reload() {
        scope.launch {
            val started = lock.withLock { generation }
            val saved = try {
                withContext(io) { rows.get(KEY) }?.let(::cleanKlipyKey)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null // um registro ilegível deixa a chave da compilação valendo
            }
            lock.withLock {
                if (generation != started) return@withLock
                client.setUserKey(saved)
                _own.value = saved != null
            }
        }
    }

    /** A tela trancou: a chave sai da memória do cliente; a guardada volta em [reload]. */
    suspend fun forget() {
        lock.withLock {
            generation++
            client.setUserKey(null)
        }
    }

    /**
     * Confere [raw] com a KLIPY e, se ela aceita, guarda e passa a usar. Uma chave fora do formato não vai à rede; uma que a
     * KLIPY recusa, ou que não deu para conferir (rede, limite), não é guardada e a chave em uso continua a mesma.
     */
    suspend fun save(raw: String): KlipyKeySave {
        val key = cleanKlipyKey(raw) ?: return KlipyKeySave.Malformed
        when (client.check(key)) {
            KlipyKeyCheck.Valid -> Unit
            KlipyKeyCheck.Invalid -> return KlipyKeySave.Refused
            KlipyKeyCheck.Unreachable -> return KlipyKeySave.Unreachable
        }
        // Sair da tela no meio não deixa a chave gravada sem estar em uso: a gravação e a troca vão juntas até o fim.
        withContext(NonCancellable) {
            lock.withLock {
                generation++
                withContext(io) { rows.put(KEY, key) }
                client.setUserKey(key)
                _own.value = true
            }
        }
        return KlipyKeySave.Saved
    }

    /** Apaga a chave da pessoa: volta a valer a da compilação, se houver. */
    suspend fun remove() {
        withContext(NonCancellable) {
            lock.withLock {
                generation++
                withContext(io) { rows.remove(KEY) }
                client.setUserKey(null)
                _own.value = false
            }
        }
    }

    /** A sessão fechou (o app bloqueou): a chave sai da memória do cliente; a guardada volta no próximo desbloqueio. */
    fun close() {
        client.setUserKey(null)
    }

    companion object {
        const val KEY = "klipy.api_key"
    }
}

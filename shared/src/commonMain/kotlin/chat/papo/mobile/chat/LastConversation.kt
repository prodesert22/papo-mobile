package chat.papo.mobile.chat

import chat.papo.mobile.data.db.account.MetaQueries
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

/** O que se sabe da última conversa gravada de uma conta. */
sealed interface LastRead {
    /** O banco ainda não foi lido. */
    data object Loading : LastRead

    /** A conversa gravada, ou nula se não há uma (ou se o valor guardado é inútil). */
    data class Known(val id: String?) : LastRead
}

/**
 * A última conversa (canal ou conversa direta) que o painel abriu numa conta, para o app voltar a ela ao abrir de novo.
 * Fica na tabela `meta` do banco cifrado da conta, chave `panel.last`, então não sai do aparelho nem se mistura entre
 * contas, e some com a conta. Só o id: a mensagem em que a conversa abriu não se guarda.
 *
 * A leitura começa ao criar e o valor vai para [state]; [save] atualiza [state] na hora e grava depois, uma gravação por
 * vez e só do valor mais novo. Sem gravar o que já está no banco. Use de uma thread só, como o resto do [ChatStore].
 */
class LastConversation(
    private val meta: MetaQueries,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
) {
    private val _state = MutableStateFlow<LastRead>(LastRead.Loading)
    val state: StateFlow<LastRead> = _state.asStateFlow()

    private val lock = Mutex()

    /** O que o banco guarda; só vale (e só se mexe) com a [lock], e só depois da leitura ou da primeira gravação. */
    private var inDb: String? = null

    init {
        scope.launch {
            lock.withLock {
                val stored = try {
                    decode(withContext(io) { meta.get(KEY).executeAsOneOrNull() })
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null // a conversa lembrada é um conforto: sem ela o app abre como sem nada guardado
                }
                inDb = stored
                // Se a conversa já mudou antes de a leitura terminar, vale a mais nova.
                _state.compareAndSet(LastRead.Loading, LastRead.Known(stored))
            }
        }
    }

    /** [id] passa a ser a última conversa da conta. Um id inútil, ou o que já é a última, não faz nada. */
    fun save(id: String) {
        if (!isValid(id) || _state.value == LastRead.Known(id)) return
        _state.value = LastRead.Known(id)
        scope.launch { lock.withLock { write(id) } }
    }

    private suspend fun write(id: String) {
        // Uma conversa mais nova já tem a gravação dela esperando a vez; e o que o banco já tem não se grava de novo.
        if (_state.value != LastRead.Known(id) || inDb == id) return
        try {
            withContext(io) { meta.put(KEY, id) }
            inDb = id
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Se o banco falhou, o valor volta a ser tentado na próxima conversa que se abrir.
        }
    }

    internal companion object {
        const val KEY = "panel.last"

        /** Ids de canal são UUIDs (36); mais que isso é lixo. */
        private const val MAX_ID = 64

        fun isValid(id: String) = id.isNotEmpty() && id.length <= MAX_ID

        /** A conversa guardada em [value], ou nula se não há valor ou se ele não serve. */
        fun decode(value: String?): String? = value?.takeIf(::isValid)
    }
}

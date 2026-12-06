package chat.papo.mobile.account

import chat.papo.mobile.data.api.PapoJson
import chat.papo.mobile.data.db.account.MetaQueries
import chat.papo.mobile.data.db.registry.SettingQueries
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
import kotlinx.serialization.Serializable
import kotlin.io.encoding.Base64

/**
 * A imagem de fundo das conversas de uma conta: os bytes já reduzidos ([image], WebP) e quanto o fundo é coberto pela cor do
 * tema ([dim], de 0 a [ChatBackgroundStore.MAX_DIM]) para o texto continuar legível. [version] muda a cada imagem nova, para
 * quem a decodifica saber quando trocar sem comparar os bytes.
 */
class ChatBackground(val image: ByteArray, val dim: Float, val version: Int)

/** Uma tabela chave-valor de um banco cifrado, onde o fundo fica guardado. */
interface SettingRows {
    fun get(key: String): String?

    fun put(key: String, value: String)

    fun remove(key: String)
}

/** A tabela `meta` do banco cifrado de uma conta. */
fun MetaQueries.asRows(): SettingRows = object : SettingRows {
    override fun get(key: String) = this@asRows.get(key).executeAsOneOrNull()

    override fun put(key: String, value: String) {
        this@asRows.put(key, value)
    }

    override fun remove(key: String) {
        this@asRows.remove(key)
    }
}

/** A tabela `app_setting` do registro cifrado, para o que vale no app inteiro. */
fun SettingQueries.asRows(): SettingRows = object : SettingRows {
    override fun get(key: String) = this@asRows.get(key).executeAsOneOrNull()

    override fun put(key: String, value: String) {
        this@asRows.put(key, value)
    }

    override fun remove(key: String) {
        this@asRows.remove(key)
    }
}

/**
 * Um fundo das conversas: o de uma conta, na tabela `meta` do banco cifrado dela (não vale para outra conta, regra 4, e some
 * com ela), ou o do app inteiro, na tabela `app_setting` do registro cifrado, que vale onde a conta não tem o seu. Os dois saem
 * no "apagar dados locais" e com a chave mestra invalidada (regra 8). A chave é [KEY]; sem imagem não há linha.
 *
 * [loaded] diz se a primeira leitura terminou; antes dela [state] é nulo como se não houvesse imagem.
 */
class ChatBackgroundStore(
    private val rows: SettingRows,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
) {
    private val _state = MutableStateFlow<ChatBackground?>(null)
    val state: StateFlow<ChatBackground?> = _state.asStateFlow()

    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    /** Uma gravação por vez, sempre do valor mais novo. */
    private val writeLock = Mutex()
    private var version = 0

    init {
        scope.launch {
            val stored = try {
                withContext(io) { decode(rows.get(KEY)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null // um banco ilegível deixa a conversa sem fundo, não sem tela
            }
            if (!_loaded.value) {
                _state.value = stored?.let { ChatBackground(it.first, it.second, ++version) }
                _loaded.value = true
            }
        }
    }

    /** Troca a imagem (já reduzida) mantendo o escurecimento, ou a tira com null. */
    fun setImage(image: ByteArray?) {
        val dim = _state.value?.dim ?: DEFAULT_DIM
        _state.value = image?.let { ChatBackground(it, dim, ++version) }
        _loaded.value = true
        persist()
    }

    /**
     * Quanto a cor do tema cobre a imagem, de 0 a [MAX_DIM]; vale já na tela. Sem imagem não há o que mudar. Com [save] falso
     * (enquanto o dedo arrasta o controle) nada é gravado: a gravação regrava a imagem inteira, então ela espera [saveDim].
     */
    fun setDim(dim: Float, save: Boolean = true) {
        val current = _state.value ?: return
        val clamped = dim.coerceIn(0f, MAX_DIM)
        if (clamped == current.dim) return
        _state.value = ChatBackground(current.image, clamped, current.version)
        if (save) persist()
    }

    /** Grava o escurecimento que está valendo (o fim do arraste do controle). */
    fun saveDim() {
        if (_state.value != null) persist()
    }

    private fun persist() {
        scope.launch {
            writeLock.withLock {
                val latest = _state.value
                try {
                    withContext(io) {
                        if (latest == null) rows.remove(KEY) else rows.put(KEY, encode(latest.image, latest.dim))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Vale nesta sessão; a próxima mudança grava de novo.
                }
            }
        }
    }

    @Serializable
    private data class Stored(val image: String, val dim: Float = DEFAULT_DIM)

    companion object {
        const val KEY = "ui.chat_background"
        const val DEFAULT_DIM = 0.5f
        const val MAX_DIM = 0.85f

        /** O lado maior com que a imagem é guardada: cobre a tela de um celular com folga, em poucas centenas de KiB. */
        const val MAX_PX = 1440

        internal fun encode(image: ByteArray, dim: Float): String =
            PapoJson.encodeToString(Stored.serializer(), Stored(Base64.encode(image), dim))

        /** A imagem e o escurecimento guardados; null sem linha ou com uma ilegível. */
        internal fun decode(raw: String?): Pair<ByteArray, Float>? {
            raw ?: return null
            return runCatching {
                val stored = PapoJson.decodeFromString(Stored.serializer(), raw)
                Base64.decode(stored.image) to stored.dim.coerceIn(0f, MAX_DIM)
            }.getOrNull()
        }
    }
}

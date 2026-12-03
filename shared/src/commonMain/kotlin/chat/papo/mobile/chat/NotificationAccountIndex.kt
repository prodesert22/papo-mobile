package chat.papo.mobile.chat

import chat.papo.mobile.account.ServerUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlin.concurrent.Volatile
import kotlin.io.encoding.Base64

/**
 * Onde o índice das contas para as notificações se guarda, cifrado (a plataforma). Um arquivo só, com a chave própria dele, que
 * não exige a digital (ver [NotificationAccountIndex]). Quem usa o serializa; aqui só entram e saem bytes em claro.
 */
interface NotificationCacheStore {
    /**
     * O que foi gravado por último, já decifrado. Nulo sem arquivo; com um arquivo adulterado ou cuja chave se perdeu, ele é
     * apagado e o resultado é nulo. Se agora não dá para ler (o aparelho está trancado e a chave só abre destrancado) lança uma
     * exceção e o arquivo fica: vazio e ilegível não são a mesma coisa para quem grava em cima.
     */
    suspend fun read(): ByteArray?

    /** Troca, de uma vez só, o conteúdo gravado por [content]. Falha se não deu para gravar. */
    suspend fun write(content: ByteArray)

    /** Apaga o arquivo e a chave. Pequeno e rápido: não é suspenso para o apagamento dos dados locais poder chamá-lo. */
    fun delete()
}

/** Reduz uma imagem ao tamanho que o índice e as notificações guardam ([NotificationAccountIndex.MAX_IMAGE_BYTES] no máximo). */
fun interface AvatarShrinker {
    /** A imagem reduzida (lado de uns 128 px, codificada de novo), ou nulo se [image] não é legível. */
    suspend fun shrink(image: ByteArray): ByteArray?
}

/** Uma conta como o índice a recebe: [server] é o [ServerUrl.value]; [icon] é o ícone do servidor original, sem reduzir. */
class IndexedAccountInput(val accountId: String, val server: String, val userId: String, val username: String, val icon: ByteArray?)

/** O que o [chat.papo.mobile.account.AccountManager] entrega ao índice e o que ele esquece. */
interface NotificationAccounts {
    /** As contas de agora (as de que a pessoa não saiu): trocam a lista inteira. Sem efeito se o conteúdo das notificações está escondido. */
    suspend fun sync(accounts: List<IndexedAccountInput>)

    /** Esquece a conta [accountId] (ela saiu do app). */
    suspend fun forgetAccount(accountId: String)
}

/** A imagem guardada, já reduzida. [sourceStamp] identifica a original de que veio, para não reduzi-la nem gravá-la de novo. */
@Serializable
class CachedImage(
    @Serializable(with = Base64Bytes::class) val bytes: ByteArray,
    val sourceStamp: Long,
) {
    override fun equals(other: Any?): Boolean = other is CachedImage && sourceStamp == other.sourceStamp && bytes.size == other.bytes.size

    override fun hashCode(): Int = sourceStamp.hashCode()
}

/** Uma conta do índice: o endereço do servidor ([ServerUrl.value]), o id e o `@usuário` da conta e o ícone do servidor, reduzido. */
@Serializable
data class IndexedAccount(val server: String, val userId: String, val username: String, val icon: CachedImage? = null)

@Serializable
private class IndexFile(val version: Int, val accounts: Map<String, IndexedAccount> = emptyMap())

/** A conta local de um push: o id dela, o que o índice guarda e se há mais de uma conta no aparelho (só então o `@usuário` aparece). */
class IndexedMatch(val accountId: String, val account: IndexedAccount, val multipleAccounts: Boolean)

/**
 * O índice das contas para as notificações: o mínimo para um push sair, com o app bloqueado (sem sessão nem chave mestra, que só
 * a digital abre), na conta certa e com o ícone do servidor. O resto (os nomes do servidor, do canal e de quem escreveu, e o
 * endereço da foto) vem no próprio push. Exceção às regras 7 e 8, por decisão do mantenedor.
 *
 * Guarda, por conta local, só o endereço do servidor, o id e o `@usuário` da conta e o ícone do servidor ([MAX_IMAGE_BYTES] no
 * máximo; um maior não é guardado). Nunca nomes de servidores, canais ou pessoas, fotos de outras pessoas, texto ou ids de
 * mensagem, cookies nem tokens. Quem o enche é o [chat.papo.mobile.account.AccountManager], com a lista de contas do registro
 * que já está na memória, sem pedido novo.
 *
 * Nada entra com o conteúdo das notificações escondido ([allowed] falso), e [wipe] o apaga todo. O conteúdo fica na memória depois
 * da primeira leitura (ler e decifrar o arquivo a cada push custaria um uso do Keystore por mensagem). Toda mudança é gravada logo,
 * por inteiro; se a gravação falha (aparelho trancado, disco cheio) o que está na memória segue valendo e a próxima tenta de novo.
 */
class NotificationAccountIndex(
    private val store: NotificationCacheStore,
    private val shrinker: AvatarShrinker,
    private val io: CoroutineDispatcher,
    /** Falso com o conteúdo escondido, sem permissão de notificar ou sem push: o índice não é enchido nem lido. */
    private val allowed: () -> Boolean,
) : NotificationAccounts {
    private val mutex = Mutex()

    /** As contas, lidas do arquivo na primeira vez que alguém precisa; nulo antes disso. Só muda com [mutex] (e em [wipeNow]). */
    @Volatile
    private var accounts: Map<String, IndexedAccount>? = null

    /** A última gravação falhou: a próxima entrega grava mesmo sem mudança. */
    private var dirty = false

    override suspend fun sync(accounts: List<IndexedAccountInput>) {
        if (!allowed()) return
        mutex.withLock {
            val old = load()
            val next = LinkedHashMap<String, IndexedAccount>()
            for (input in accounts) {
                if (!NotificationOpen.isSafeId(input.accountId) || !NotificationOpen.isSafeId(input.userId) || !isServerUrl(input.server)) continue
                val before = old[input.accountId]
                next[input.accountId] = IndexedAccount(input.server, input.userId, notificationName(input.username, ""), imageOf(before?.icon, input.icon))
            }
            if (next == old && !dirty) return
            this.accounts = next
            persist(next)
        }
    }

    override suspend fun forgetAccount(accountId: String) {
        mutex.withLock {
            val all = try {
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Sem poder ler o arquivo não há como tirar só esta conta: é um índice, e ele inteiro sai.
                accounts = emptyMap()
                dirty = false
                return deleteFile()
            }
            if (accountId !in all) return
            val next = all - accountId
            accounts = next
            persist(next)
        }
    }

    /** Esquece tudo e apaga o arquivo e a chave: o conteúdo das notificações foi escondido. */
    suspend fun wipe() {
        mutex.withLock {
            accounts = emptyMap()
            dirty = false
            deleteFile()
        }
    }

    /**
     * Como [wipe], já, sem esperar quem escreve, para o apagamento dos dados locais, que não é suspenso e acontece com as sessões
     * fechando (ninguém mais entrega). Uma entrega que já estivesse gravando só terminaria depois do apagamento.
     */
    fun wipeNow() {
        accounts = emptyMap()
        dirty = false
        store.delete()
    }

    /**
     * A conta local de [userId] no servidor [server] ([ServerUrl.value]), ou nulo se nenhuma conta do aparelho é essa (o mesmo id
     * em outro servidor é outra pessoa, regra 4). Sem [allowed], ou se o arquivo não abre, nulo.
     */
    suspend fun find(server: String, userId: String): IndexedMatch? = read { all ->
        all.entries.firstOrNull { it.value.server == server && it.value.userId == userId }
            ?.let { IndexedMatch(it.key, it.value, all.size > 1) }
    }

    /** Alguma conta do aparelho é do servidor [server]? É o que deixa pedir a foto a um servidor `http` (ver [pushAvatarRequest]). */
    suspend fun knowsServer(server: String): Boolean = read { all -> all.values.any { it.server == server } } ?: false

    /** O que o índice tem agora, para os testes. */
    internal suspend fun snapshot(): Map<String, IndexedAccount> = mutex.withLock { load() }

    private suspend fun <T> read(block: (Map<String, IndexedAccount>) -> T?): T? {
        if (!allowed()) return null
        return try {
            mutex.withLock { block(load()) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null // o arquivo não abriu: o push sai sem o que o índice diria; nada vai para o registro (regra 5)
        }
    }

    /**
     * Chamado com [mutex] preso. Se o arquivo não pode ser lido agora (aparelho trancado), a exceção sobe e nada fica lembrado: o
     * vazio de agora não pode valer como o conteúdo, e a próxima entrega apagaria o que o arquivo tem.
     */
    private suspend fun load(): Map<String, IndexedAccount> {
        accounts?.let { return it }
        val read = store.read()
        // Um conteúdo que não se lê (versão desconhecida, como o cache de antes, ou lixo) vale como vazio e é apagado.
        val parsed = read?.let(::decode)
        if (read != null && parsed == null) deleteFile()
        return (parsed ?: emptyMap()).also { accounts = it }
    }

    private suspend fun persist(all: Map<String, IndexedAccount>) {
        if (all.isEmpty()) {
            dirty = false
            return deleteFile()
        }
        dirty = true
        try {
            store.write(Json.encodeToString(IndexFile.serializer(), IndexFile(VERSION, all)).encodeToByteArray())
            dirty = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Fica na memória e a próxima entrega tenta de novo; nada vai para o registro (regra 5).
        }
    }

    private suspend fun deleteFile() = withContext(io) { store.delete() }

    private fun decode(bytes: ByteArray): Map<String, IndexedAccount>? = try {
        Json.decodeFromString(IndexFile.serializer(), bytes.decodeToString()).takeIf { it.version == VERSION }?.accounts
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    /** A imagem que fica: a de antes, se [input] é a mesma original ou não vale (ilegível, grande demais); senão a nova, reduzida. */
    private suspend fun imageOf(old: CachedImage?, input: ByteArray?): CachedImage? {
        if (input == null) return null
        val stamp = stampOf(input)
        if (old != null && old.sourceStamp == stamp) return old
        val small = shrinker.shrink(input)?.takeIf { it.isNotEmpty() && it.size <= MAX_IMAGE_BYTES } ?: return old
        return CachedImage(small, stamp)
    }

    companion object {
        /** O ícone reduzido (uns 128 px, WebP) costuma ter poucos KB; o que passa disso não é guardado. */
        const val MAX_IMAGE_BYTES = 12 * 1024

        /** 1 era o cache com nomes e fotos de autores; ao abrir, ele não decodifica e é apagado. */
        private const val VERSION = 2

        /** [url] é um endereço de servidor como o app o guarda ([ServerUrl.parse] o devolve igual). */
        internal fun isServerUrl(url: String): Boolean = (ServerUrl.parse(url) as? ServerUrl.Parsed.Ok)?.url?.value == url

        /** Um selo barato da imagem original, só para saber se ela mudou: tamanho e hash. */
        internal fun stampOf(image: ByteArray): Long = (image.size.toLong() shl 32) or (image.contentHashCode().toLong() and 0xffffffffL)
    }
}

/** Os bytes de uma imagem como texto base64 no arquivo (o JSON não tem bytes). */
internal object Base64Bytes : KSerializer<ByteArray> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("chat.papo.mobile.chat.Base64Bytes", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: ByteArray) = encoder.encodeString(Base64.encode(value))

    override fun deserialize(decoder: Decoder): ByteArray = Base64.decode(decoder.decodeString())
}

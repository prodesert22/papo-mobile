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
import kotlin.time.Instant

/**
 * Onde o cache das notificações guarda o que sabe, cifrado (a plataforma). Um arquivo só, com a chave própria do cache, que não
 * exige a digital (ver [NotificationCache]). Quem usa o serializa; aqui só entram e saem bytes em claro.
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

/**
 * De onde um push sem sessão busca a imagem pública de quem escreveu: a rota sem cookie do servidor [server] (usuário ou webhook) ou
 * uma CDN da lista fixa ([AvatarSource.External]). Nulo se não há imagem; lança se a busca falhou.
 */
fun interface PushAvatarSource {
    suspend fun of(server: ServerUrl, source: AvatarSource): ByteArray?
}

/** Reduz a imagem de quem escreveu ao tamanho que o cache guarda ([NotificationCache.MAX_IMAGE_BYTES] no máximo). */
fun interface AvatarShrinker {
    /** A imagem reduzida (lado de uns 128 px, codificada de novo), ou nulo se [image] não é legível. */
    suspend fun shrink(image: ByteArray): ByteArray?
}

/**
 * O que quem monta notificações entrega ao [NotificationCache] e o que ele esquece. Tudo é por conta (regra 4): o que uma conta
 * entrega nunca vale para outra, e o mesmo id em outro servidor é outra coisa.
 */
interface NotificationMemory {
    /** Junta [update] ao que se sabe da conta [accountId]; sem efeito se o conteúdo das notificações está escondido. */
    suspend fun update(accountId: String, update: NotificationCacheUpdate)

    /** Esquece tudo o que se sabe da conta [accountId] (a conta saiu do app). */
    suspend fun forgetAccount(accountId: String)
}

/**
 * O nome e o ícone do servidor como a notificação os mostra, mais o `@usuário` da conta e o endereço do servidor ([url], o
 * [ServerUrl.value]), de onde um push sem sessão busca a imagem pública de quem escreveu. [icon] é a imagem original, sem reduzir.
 */
class CachedServerInput(val name: String, val username: String, val icon: ByteArray?, val url: String? = null)

/** Uma conversa: o canal, ou a conversa direta (e então [peerId] é a outra pessoa e [name] o nome dela). */
class CachedConversationInput(val kind: ConversationKind, val name: String, val peerId: String?)

/**
 * Quem escreve. [key] é o [authorKeyOf] (`u:<usuário>` ou `w:<webhook>/<nome>`); [pushName] é o nome que o servidor põe no título
 * do push (o nome de usuário, ou o nome que o webhook diz ser); [displayName] é como o app o mostra. [image] é a original.
 * [channelId] é o canal em que o autor escreveu; só vale para um webhook (ver [CachedAuthor.channelId]).
 */
class CachedAuthorInput(val key: String, val pushName: String, val displayName: String, val image: ByteArray?, val channelId: String? = null)

/**
 * Uma entrega ao cache. Com [replaceConversations] a lista de [conversations] é a lista inteira da conta e troca a anterior (a
 * conversa que saiu da lista sai do cache); sem ele as conversas entram sem apagar as outras.
 */
class NotificationCacheUpdate(
    val server: CachedServerInput? = null,
    val conversations: Map<String, CachedConversationInput> = emptyMap(),
    val replaceConversations: Boolean = false,
    val authors: List<CachedAuthorInput> = emptyList(),
)

/** A imagem guardada, já reduzida. [sourceStamp] identifica a original de que veio, para não reduzi-la nem gravá-la de novo. */
@Serializable
class CachedImage(
    @Serializable(with = Base64Bytes::class) val bytes: ByteArray,
    val sourceStamp: Long,
) {
    override fun equals(other: Any?): Boolean = other is CachedImage && sourceStamp == other.sourceStamp && bytes.size == other.bytes.size

    override fun hashCode(): Int = sourceStamp.hashCode()
}

@Serializable
data class CachedServer(
    val name: String,
    val username: String,
    val icon: CachedImage? = null,
    /** O endereço do servidor ([ServerUrl.value]); nulo num arquivo de antes dele, até a sessão o entregar. */
    val url: String? = null,
)

@Serializable
data class CachedConversation(val kind: ConversationKind, val name: String, val peerId: String? = null)

@Serializable
data class CachedAuthor(
    val pushName: String,
    val displayName: String,
    val image: CachedImage? = null,
    /** Quando o app viu este autor pela última vez (milissegundos); define quem sai primeiro quando o cache enche. */
    val seenAt: Long,
    /**
     * O canal em que este webhook escreveu por último; nulo para um usuário e num arquivo de antes dele. A ponte do Discord cria um
     * webhook por pessoa em cada canal, todos com o nome dela: num push que não diz o webhook, é o canal que separa.
     */
    val channelId: String? = null,
)

/** O que o cache sabe de uma conta; nada aqui vale para outra. */
@Serializable
data class CachedAccount(
    val server: CachedServer? = null,
    val conversations: Map<String, CachedConversation> = emptyMap(),
    val authors: Map<String, CachedAuthor> = emptyMap(),
)

@Serializable
private class CacheFile(val version: Int, val accounts: Map<String, CachedAccount> = emptyMap())

/** O que o cache achou para um push: a conta única que conhece o canal, o servidor, a conversa e, se achou, quem escreveu. */
class CachedPush(
    val accountId: String,
    val server: CachedServer,
    /** Há mais de uma conta no cache: só então o `@usuário` entra na notificação. */
    val multipleAccounts: Boolean,
    val conversation: CachedConversation,
    /** A chave de quem escreveu ([authorKeyOf]) e o que se sabe dele; nulos se o título do push não aponta uma pessoa só. */
    val authorKey: String?,
    val author: CachedAuthor?,
    /** A outra pessoa de uma conversa direta, se o cache a conhece. */
    val peer: CachedAuthor?,
)

/**
 * O cache das notificações: o mínimo que uma notificação de push precisa para sair com nome e foto quando o app está bloqueado e,
 * por isso, sem sessão e sem a chave mestra (que só a digital abre). Exceção às regras 7 e 8, por decisão do mantenedor.
 *
 * Guarda, por conta, só o que as notificações já mostram e o endereço do servidor: o nome, o ícone e o endereço do servidor e o
 * `@usuário`; de cada conversa o tipo e o nome do canal (ou o id e o nome da outra pessoa de uma conversa direta); de quem escreve
 * o nome que o servidor põe no título do push, o nome de exibição e uma imagem reduzida. Nunca texto de mensagem, cookie, token nem
 * id de mensagem. Quem o enche é a sessão, ao montar ou refazer uma notificação e a partir das listas que já tem na memória
 * ([NotificationCacheFeeder]), sem pedido novo; e o push sem sessão ([detailOf]), que o lê e, quando sabe quem escreveu e o cache
 * não tem a imagem dessa pessoa, a busca na rota pública do servidor guardado (sem cookie) e a guarda. O endereço do servidor e
 * essa busca são decisão do mantenedor: o que é sensível é o conteúdo das conversas, que nunca entra.
 *
 * Limites: [MAX_AUTHORS] autores e [MAX_CONVERSATIONS] conversas por conta; cada imagem com [MAX_IMAGE_BYTES] no máximo (a que
 * passa disso não é guardada); [MAX_TOTAL_IMAGE_BYTES] de imagens no total, e o que passa sai pelos autores vistos há mais tempo.
 * Só entra autor com nome, e o que vem de fora é limpo como o texto das notificações.
 *
 * Nada entra com o conteúdo das notificações escondido ([allowed] falso), e [wipe] o apaga todo. O conteúdo fica na memória depois
 * da primeira leitura: o processo já guarda coisa mais sensível enquanto uma sessão vive, e ler e decifrar o arquivo a cada
 * pedido custaria um uso do Keystore por mensagem. Toda mudança é gravada logo, por inteiro; se a gravação falha (aparelho
 * trancado, disco cheio) o que está na memória segue valendo e a próxima entrega tenta de novo.
 */
class NotificationCache(
    private val store: NotificationCacheStore,
    private val shrinker: AvatarShrinker,
    private val io: CoroutineDispatcher,
    /** Falso com o conteúdo escondido, sem permissão de notificar ou sem push: o cache não é enchido nem lido. */
    private val allowed: () -> Boolean,
    private val nowMillis: () -> Long,
) : NotificationMemory {
    private val mutex = Mutex()

    /** As contas, lidas do arquivo na primeira vez que alguém precisa; nulo antes disso. Só muda com [mutex] (e em [wipeNow]). */
    @Volatile
    private var accounts: Map<String, CachedAccount>? = null

    /** A última gravação falhou: a próxima entrega grava mesmo sem mudança. */
    private var dirty = false

    override suspend fun update(accountId: String, update: NotificationCacheUpdate) {
        if (!allowed()) return
        mutex.withLock {
            val all = load()
            val old = all[accountId] ?: CachedAccount()
            var entry = old
            val now = nowMillis()
            update.server?.let { entry = entry.copy(server = serverOf(entry.server, it)) }
            if (update.conversations.isNotEmpty() || update.replaceConversations) entry = entry.copy(conversations = conversationsOf(entry.conversations, update))
            if (update.authors.isNotEmpty()) entry = entry.copy(authors = authorsOf(entry.authors, update.authors, now))
            val changed = entry != old
            if (!changed && !dirty) return
            val next = trim(if (entry == CachedAccount()) all - accountId else all + (accountId to entry))
            accounts = next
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
                // Sem poder ler o arquivo não há como tirar só esta conta: é um cache, e ele inteiro sai.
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
     * O que o cache sabe do push de [channelId] com [title] no título: a conta que conhece o canal (só uma; nenhuma, ou mais de
     * uma, e nada é devolvido: um push não diz de que conta é, e o mesmo id em outro servidor é outra conversa, regra 4) e,
     * entre os autores dela, o de [authorKey] quando o push diz quem escreveu, ou senão o único com esse nome no push. Sem
     * [allowed] devolve nulo.
     */
    suspend fun lookup(channelId: String, title: String, authorKey: String? = null): CachedPush? {
        if (!allowed()) return null
        return mutex.withLock {
            val all = load()
            val (accountId, account) = all.entries.filter { channelId in it.value.conversations }.singleOrNull()?.toPair() ?: return@withLock null
            val server = account.server ?: return@withLock null
            val conversation = account.conversations.getValue(channelId)
            val peerKey = conversation.peerId?.takeIf { conversation.kind == ConversationKind.Dm }?.let { "u:$it" }
            val peer = peerKey?.let(account.authors::get)
            val (key, author) = when {
                peerKey != null && peer != null -> peerKey to peer
                // O push diz quem escreveu: vale só ele, mesmo sem nada guardado (outro autor de mesmo nome não serve).
                authorKey != null -> authorKey to account.authors[authorKey]
                else -> {
                    val name = notificationName(title, "")
                    val named = account.authors.entries.filter { name.isNotEmpty() && it.value.pushName == name }
                    authorNamed(named, channelId)?.toPair() ?: (null to null)
                }
            }
            CachedPush(accountId, server, all.size > 1, conversation, key, author, peer)
        }
    }

    /**
     * O autor de [named] (os do cache com o nome do título do push) que escreveu um push de [channelId] que não diz quem foi: o único
     * com esse nome; senão o webhook com esse nome que escreveu neste canal; senão, se todos são webhooks (a mesma pessoa, que a
     * ponte do Discord põe num webhook por canal), o visto por último que tem foto. Nulo se nada disso desempata (um usuário e um
     * webhook com o mesmo nome).
     */
    private fun authorNamed(named: List<Map.Entry<String, CachedAuthor>>, channelId: String): Map.Entry<String, CachedAuthor>? {
        if (named.size <= 1) return named.singleOrNull()
        named.filter { it.key.startsWith(WEBHOOK_PREFIX) && it.value.channelId == channelId }.singleOrNull()?.let { return it }
        if (!named.all { it.key.startsWith(WEBHOOK_PREFIX) }) return null
        return named.filter { it.value.image != null }.maxByOrNull { it.value.seenAt }
    }

    /** O que o cache tem agora, para os testes conferirem os limites. */
    internal suspend fun snapshot(): Map<String, CachedAccount> = mutex.withLock { load() }

    /**
     * O push refeito com o que o cache sabe (a notificação de um push sem sessão), ou nulo se ele não conhece a conversa; se a
     * leitura falha o resultado é nulo.
     *
     * Quando o cache não tem a imagem de quem escreveu e sabe de onde ela vem (o push diz quem escreveu, ou é a outra pessoa de uma
     * conversa direta), ela é pedida a [avatars] (a rota pública do servidor guardado, sem cookie, ou uma CDN da lista fixa) e
     * guardada, para o próximo push dessa pessoa não pedir de novo. Sem o endereço do servidor no cache, sem [avatars] ou com a
     * busca falhando, o push sai como o cache sabe.
     */
    suspend fun detailOf(push: PushNotification, texts: NotificationTexts, avatars: PushAvatarSource? = null): PushDetail? {
        val cached = try {
            lookup(push.channelId, push.title, push.authorKey)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null // o arquivo não abriu: o push fica como chegou; nada vai para o registro (regra 5)
        } ?: return null
        val found = avatars?.let { withFetchedAvatar(push, cached, it) } ?: cached
        return pushDetailFromCache(push, found, texts, nowMillis())
    }

    /**
     * [found] com a imagem de quem escreveu buscada em [avatars] e guardada, ou nulo se não há o que buscar (o cache já tem a
     * imagem, não se sabe quem escreveu, falta o endereço do servidor) ou a busca não trouxe nada.
     */
    private suspend fun withFetchedAvatar(push: PushNotification, found: CachedPush, avatars: PushAvatarSource): CachedPush? {
        if (found.author?.image != null) return null
        val peerKey = found.conversation.peerId?.takeIf { found.conversation.kind == ConversationKind.Dm }?.let { "u:$it" }
        // Numa conversa direta quem escreve é a outra pessoa, mesmo num servidor que não diz no push quem escreveu.
        val key = found.authorKey ?: peerKey ?: return null
        val isPeer = key == peerKey
        val source = when {
            key == push.authorKey -> push.authorSource
            isPeer -> found.conversation.peerId?.let(AvatarSource::User)
            else -> null
        } ?: return null
        val server = found.server.url?.takeIf(::isServerUrl)?.let(::ServerUrl) ?: return null
        val image = try {
            avatars.of(server, source)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null // rede, 429, servidor fora: o push sai sem a imagem; nada vai para o registro (regra 5)
        }?.takeIf { it.isNotEmpty() } ?: return null
        val pushName = found.author?.pushName ?: push.title
        val displayName = found.author?.displayName ?: if (isPeer) found.conversation.name else push.text.author
        try {
            update(found.accountId, NotificationCacheUpdate(authors = listOf(CachedAuthorInput(key, pushName, displayName, image, push.channelId))))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Não guardou: esta notificação sai com a imagem mesmo assim, e o próximo push a pede de novo (no ritmo de [avatars]).
        }
        val author = CachedAuthor(pushName, displayName, CachedImage(image, stampOf(image)), nowMillis(), push.channelId.takeIf { key.startsWith(WEBHOOK_PREFIX) })
        return CachedPush(
            accountId = found.accountId,
            server = found.server,
            multipleAccounts = found.multipleAccounts,
            conversation = found.conversation,
            authorKey = key,
            author = author,
            peer = if (isPeer) author else found.peer,
        )
    }

    /**
     * Chamado com [mutex] preso. Se o arquivo não pode ser lido agora (aparelho trancado), a exceção sobe e nada fica lembrado: o
     * vazio de agora não pode valer como o conteúdo, e a próxima entrega apagaria o que o arquivo tem.
     */
    private suspend fun load(): Map<String, CachedAccount> {
        accounts?.let { return it }
        val read = store.read()
        // Um conteúdo que não se lê (versão desconhecida, lixo) vale como vazio e é apagado: o cache se refaz sozinho.
        val parsed = read?.let(::decode)
        if (read != null && parsed == null) deleteFile()
        return (parsed ?: emptyMap()).also { accounts = it }
    }

    private suspend fun persist(all: Map<String, CachedAccount>) {
        if (all.isEmpty()) {
            dirty = false
            return deleteFile()
        }
        dirty = true
        try {
            store.write(Json.encodeToString(CacheFile.serializer(), CacheFile(VERSION, all)).encodeToByteArray())
            dirty = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Fica na memória e a próxima entrega tenta de novo; o motivo pode trazer nomes, e não vai para o registro (regra 5).
        }
    }

    private suspend fun deleteFile() = withContext(io) { store.delete() }

    private fun decode(bytes: ByteArray): Map<String, CachedAccount>? = try {
        Json.decodeFromString(CacheFile.serializer(), bytes.decodeToString()).takeIf { it.version == VERSION }?.accounts
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private suspend fun serverOf(old: CachedServer?, input: CachedServerInput): CachedServer? {
        val name = notificationName(input.name, "")
        if (name.isEmpty()) return old
        val url = input.url?.takeIf(::isServerUrl) ?: old?.url
        return CachedServer(name, notificationName(input.username, ""), imageOf(old?.icon, input.icon), url)
    }

    private fun conversationsOf(old: Map<String, CachedConversation>, update: NotificationCacheUpdate): Map<String, CachedConversation> {
        val added = LinkedHashMap<String, CachedConversation>()
        for ((id, input) in update.conversations) {
            if (!NotificationOpen.isSafeId(id)) continue
            val name = notificationName(input.name, "")
            if (name.isEmpty()) continue
            val peer = input.peerId?.takeIf { input.kind == ConversationKind.Dm && NotificationOpen.isSafeId(it) }
            if (input.kind == ConversationKind.Dm && peer == null) continue
            added[id] = CachedConversation(input.kind, name, peer)
        }
        if (update.replaceConversations) return added.entries.take(MAX_CONVERSATIONS).associate { it.key to it.value }
        // Sem trocar a lista: o que já estava continua onde estava, e o que passa do limite sai pelo mais antigo.
        val merged = LinkedHashMap(old)
        for ((id, conversation) in added) {
            if (merged[id] == conversation) continue
            merged.remove(id)
            merged[id] = conversation
        }
        while (merged.size > MAX_CONVERSATIONS) merged.remove(merged.keys.first())
        return merged
    }

    private suspend fun authorsOf(old: Map<String, CachedAuthor>, inputs: List<CachedAuthorInput>, now: Long): Map<String, CachedAuthor> {
        val merged = LinkedHashMap(old)
        for (input in inputs.take(MAX_AUTHORS)) {
            if (input.key.length > MAX_KEY || !isAuthorKey(input.key)) continue
            val pushName = notificationName(input.pushName, "")
            val displayName = notificationName(input.displayName, "")
            if (pushName.isEmpty() || displayName.isEmpty()) continue
            val before = merged[input.key]
            val image = imageOf(before?.image, input.image)
            // Os nomes de usuário são únicos no servidor: quem tinha este nome e outra chave o largou (trocou de nome).
            if (input.key.startsWith(USER_PREFIX)) merged.entries.removeAll { it.key != input.key && it.key.startsWith(USER_PREFIX) && it.value.pushName == pushName }
            // Entregar o mesmo autor de novo não grava nada, a não ser de tempos em tempos, para ele não parecer esquecido.
            // Só um webhook guarda o canal (a ponte cria um por canal); um usuário escreve em todos, e regravaria a cada um.
            val channelId = if (input.key.startsWith(WEBHOOK_PREFIX)) input.channelId ?: before?.channelId else null
            val unchanged = before != null && before.pushName == pushName && before.displayName == displayName && before.image == image &&
                before.channelId == channelId
            val seenAt = if (before != null && unchanged && now - before.seenAt < TOUCH_AFTER_MILLIS) before.seenAt else now
            merged[input.key] = CachedAuthor(pushName, displayName, image, seenAt, channelId)
        }
        return merged
    }

    /** A imagem que fica: a de antes, se [input] é a mesma original ou não vale (ilegível, grande demais); senão a nova, reduzida. */
    private suspend fun imageOf(old: CachedImage?, input: ByteArray?): CachedImage? {
        if (input == null) return old
        val stamp = stampOf(input)
        if (old != null && old.sourceStamp == stamp) return old
        val small = shrinker.shrink(input)?.takeIf { it.isNotEmpty() && it.size <= MAX_IMAGE_BYTES } ?: return old
        return CachedImage(small, stamp)
    }

    /** Os autores além do limite de cada conta saem, e as imagens além do limite total também, pelos vistos há mais tempo. */
    private fun trim(all: Map<String, CachedAccount>): Map<String, CachedAccount> {
        var trimmed = all.mapValues { (_, account) ->
            if (account.authors.size <= MAX_AUTHORS) account else account.copy(authors = account.authors.entries.sortedWith(OLDEST_FIRST).drop(account.authors.size - MAX_AUTHORS).associate { it.key to it.value })
        }
        var bytes = trimmed.values.sumOf(::imageBytes)
        if (bytes <= MAX_TOTAL_IMAGE_BYTES) return trimmed
        val oldest = trimmed.flatMap { (id, account) -> account.authors.filter { it.value.image != null }.map { Triple(id, it.key, it.value) } }
            .sortedWith(compareBy({ it.third.seenAt }, { it.first }, { it.second }))
        for ((id, key, author) in oldest) {
            if (bytes <= MAX_TOTAL_IMAGE_BYTES) break
            bytes -= author.image?.bytes?.size ?: 0
            trimmed = trimmed + (id to trimmed.getValue(id).let { it.copy(authors = it.authors - key) })
        }
        return trimmed
    }

    private fun imageBytes(account: CachedAccount): Int =
        (account.server?.icon?.bytes?.size ?: 0) + account.authors.values.sumOf { it.image?.bytes?.size ?: 0 }

    companion object {
        /** Autores guardados por conta; chega para quem escreve nas conversas que notificam. */
        const val MAX_AUTHORS = 40

        /** Conversas guardadas por conta. */
        const val MAX_CONVERSATIONS = 300

        /** A imagem reduzida (uns 128 px, WebP) costuma ter poucos KB; a que passa disso não é guardada. */
        const val MAX_IMAGE_BYTES = 12 * 1024

        /** O total de imagens de todas as contas: o arquivo, que se decifra inteiro a cada push, fica na casa de um MB. */
        const val MAX_TOTAL_IMAGE_BYTES = 1024 * 1024

        /** Depois deste tempo, entregar de novo o mesmo autor renova o "visto por último" (e grava). */
        const val TOUCH_AFTER_MILLIS = 6 * 60 * 60 * 1000L

        /** O tamanho da chave de autor (webhook com nome longo); passou disso, o autor não entra. */
        private const val MAX_KEY = 200

        private const val VERSION = 1
        private const val USER_PREFIX = "u:"
        private const val WEBHOOK_PREFIX = "w:"

        private val OLDEST_FIRST = compareBy<Map.Entry<String, CachedAuthor>>({ it.value.seenAt }, { it.key })

        /** [url] é um endereço de servidor como o app o guarda ([ServerUrl.parse] o devolve igual). */
        private fun isServerUrl(url: String): Boolean = (ServerUrl.parse(url) as? ServerUrl.Parsed.Ok)?.url?.value == url

        /** A chave tem o formato de [authorKeyOf] com ids no formato dos do servidor. */
        private fun isAuthorKey(key: String): Boolean = when {
            key.startsWith(USER_PREFIX) -> NotificationOpen.isSafeId(key.removePrefix(USER_PREFIX))
            key.startsWith(WEBHOOK_PREFIX) -> NotificationOpen.isSafeId(key.removePrefix(WEBHOOK_PREFIX).substringBefore('/')) && '/' in key
            else -> false
        }

        /** Um selo barato da imagem original, só para saber se ela mudou: tamanho e hash. */
        internal fun stampOf(image: ByteArray): Long = (image.size.toLong() shl 32) or (image.contentHashCode().toLong() and 0xffffffffL)
    }
}

/**
 * O push refeito com o que o cache sabe ([CachedPush]), no mesmo padrão de [pushDetailOf]: título `Servidor #canal` (ou o servidor,
 * numa conversa direta), ícone grande (servidor, ou a foto da pessoa numa conversa direta) e a linha de quem escreveu, com o nome de exibição e a
 * foto quando o título do push aponta uma pessoa só. Sem ela, o autor é o nome do título, como o push chegou, sem foto. O texto é o
 * que o servidor mandou, limpo ([notificationPreview]): sem os nomes da conta não há como desfazer menções.
 */
fun pushDetailFromCache(push: PushNotification, found: CachedPush, texts: NotificationTexts, nowMillis: Long): PushDetail {
    val conversation = found.conversation
    val kind = conversation.kind
    val info = NotificationAccountInfo(
        serverName = found.server.name,
        serverIcon = found.server.icon?.let { NotificationAvatar(it.bytes) },
        username = found.server.username,
        multipleAccounts = found.multipleAccounts,
    )
    val fallback = if (kind == ConversationKind.Dm) conversation.name else push.text.author
    val author = notificationName(found.author?.displayName, "").ifEmpty { notificationName(fallback, texts.unknownUser) }
    val key = found.authorKey ?: conversation.peerId?.let { "u:$it" }
    val heading = notificationHeading(kind, conversation.name, info)
    return PushDetail(
        accountId = found.accountId,
        kind = kind,
        heading = heading.title,
        subText = heading.subText,
        largeIcon = largeIconFor(kind, found.accountId, info, conversation.name, conversation.peerId, found.peer?.image?.let { NotificationAvatar(it.bytes) }),
        line = NotificationLine(
            author = author,
            text = notificationPreview(push.text.text, texts.labels.unknownContent),
            at = Instant.fromEpochMilliseconds(push.sentAtMillis ?: nowMillis),
            authorKey = key,
            avatar = found.author?.image?.let { NotificationAvatar(it.bytes) },
        ),
        selfName = texts.you,
    )
}

/** Os bytes de uma imagem como texto base64 no arquivo do cache (o JSON não tem bytes). */
internal object Base64Bytes : KSerializer<ByteArray> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("chat.papo.mobile.chat.Base64Bytes", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: ByteArray) = encoder.encodeString(Base64.encode(value))

    override fun deserialize(decoder: Decoder): ByteArray = Base64.decode(decoder.decodeString())
}

package chat.papo.mobile.chat

import chat.papo.mobile.data.api.MessageDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * De onde vem a imagem de quem escreveu uma mensagem: o usuário, o webhook (pelo caminho do próprio webhook) ou uma CDN da lista
 * fixa de [externalAvatarUrl] ([url] já conferido).
 */
sealed interface AvatarSource {
    data class User(val userId: String) : AvatarSource

    data class Webhook(val webhookId: String) : AvatarSource

    data class External(val url: String) : AvatarSource
}

/**
 * A regra de quem tem imagem pedida, a mesma para a notificação que o app monta com o tempo real ([NotificationDispatcher]) e para
 * a do push ([PushSenderResolver]). Mensagem de webhook vale com o caminho do próprio webhook ([webhookAvatarId], pedido ao servidor
 * da conta) ou com o endereço de uma CDN da lista fixa ([externalAvatarUrl]); qualquer outro endereço não é pedido, e o autor do
 * webhook não se confunde com um usuário. As demais, com [authorId]. Sem nenhum dos dois, o autor não se identifica (nulo).
 */
fun avatarSourceOf(authorId: String?, webhookId: String?, avatarUrl: String?): AvatarSource? {
    if (webhookId != null) {
        webhookAvatarId(webhookId, avatarUrl)?.let { return AvatarSource.Webhook(it) }
        return externalAvatarUrl(avatarUrl)?.let(AvatarSource::External)
    }
    return authorId?.let(AvatarSource::User)
}

/**
 * Quem escreveu, de um jeito que não muda de uma mensagem para outra: o webhook e o nome que a ponte diz ser, ou o usuário.
 * Duas linhas com a mesma chave são da mesma pessoa ([NotificationLine.authorKey]). Nulo se o autor não se identifica.
 */
fun authorKeyOf(authorId: String?, webhookId: String?, externalName: String?): String? = when {
    webhookId != null -> "w:$webhookId/${externalName.orEmpty()}"
    authorId != null -> "u:$authorId"
    else -> null
}

/** A imagem de [source] pelo mesmo caminho de sempre (cache de mídia cifrado da conta, depois o servidor dela). */
suspend fun AuthorAvatars.of(source: AvatarSource): ByteArray? = when (source) {
    is AvatarSource.User -> ofUser(source.userId)
    is AvatarSource.Webhook -> ofWebhook(source.webhookId)
    is AvatarSource.External -> ofExternal(source.url)
}

/**
 * O que uma conta sabe, da memória, da conversa de um push: canal ou conversa direta, o nome dela ([name]: o canal sem o `#`,
 * ou a pessoa), o outro lado de uma conversa direta ([peerId]) e o que a notificação diz da conta ([info]).
 */
data class PushConversation(
    val accountId: String,
    val kind: ConversationKind,
    val name: String,
    val peerId: String?,
    val info: NotificationAccountInfo,
)

/**
 * O push refeito com o que se sabe da conversa na conta [accountId], no padrão das notificações que o app monta: o título da
 * conversa ([heading]: `Servidor #canal`, ou o servidor numa conversa direta), o ícone grande (foto do servidor, ou da pessoa numa conversa direta) e a linha
 * de quem escreveu, com nome e foto. Só vive na memória e vai para a notificação: nada dele é guardado.
 */
data class PushDetail(
    /** A conta local do push; nula num push sem sessão de uma conta que o índice não acha (ver [PushWithoutSession]). */
    val accountId: String?,
    val kind: ConversationKind,
    val heading: String,
    val subText: String?,
    val largeIcon: NotificationIcon,
    val line: NotificationLine,
    /** Como o próprio usuário aparece nas respostas dadas pela notificação ("Você"). */
    val selfName: String,
)

/**
 * Monta o [PushDetail] de [push]. O autor vem da linha da caixa ([row], quando há): o nome que a conta conhece
 * ([userName]) ou o do autor externo do webhook, com a foto de [avatar] (pedida por [source]). Sem a linha, vale quem o push diz
 * que escreveu ([PushNotification.authorKey]), com o nome que a conta conhece ou o que o push traz ([PushNotification.authorName]);
 * num servidor que não diz quem escreveu, numa conversa direta o autor é a outra pessoa e num canal vale o nome que o servidor pôs
 * no título do push, sem foto. O texto é o que o
 * servidor mandou na prévia, sem o nome do autor ([PushNotification.text]), como as mensagens do app: sem marcação e com as
 * menções pelo nome. Nunca lê mais que o push e o que [conversation] já traz.
 *
 * Um push de mensagem sem texto (só anexo ou embed) chega com o texto vazio. Com [parts], a mensagem como o servidor a tem, a
 * linha diz o que foi enviado ([notificationText]) e leva a miniatura [image] (a de [previewAttachment], se veio); sem [parts], ou
 * se a mensagem já não tem anexo nem embed, a linha diz só que veio algo sem texto ([AttachmentLabels.unknownContent]). Com texto,
 * a miniatura [image] vai antes dele, numa linha só dela com o rótulo do anexo ([NotificationLine.imageLabel]).
 */
fun pushDetailOf(
    push: PushNotification,
    conversation: PushConversation,
    row: NotificationItem?,
    texts: NotificationTexts,
    userName: (String) -> String?,
    source: AvatarSource?,
    avatar: NotificationAvatar?,
    nowMillis: Long,
    parts: MessageParts? = null,
    image: NotificationImage? = null,
): PushDetail {
    val kind = conversation.kind
    val known = if (row != null) row.authorId?.let(userName) ?: row.externalAuthor?.name else push.authorId?.let(userName) ?: push.authorName
    val fallback = if (row == null && kind == ConversationKind.Dm) conversation.name else push.text.author
    val author = notificationName(known, "").ifEmpty { notificationName(fallback, texts.unknownUser) }
    val key = if (row != null) {
        authorKeyOf(row.authorId, row.webhookId, row.externalAuthor?.name)
    } else {
        push.authorKey ?: conversation.peerId?.let { "u:$it" }
    }
    val peerAvatar = avatar.takeIf { kind == ConversationKind.Dm && source == conversation.peerId?.let(AvatarSource::User) }
    val heading = notificationHeading(kind, conversation.name, conversation.info)
    val withoutText = push.text.text.isBlank()
    val described = parts?.takeIf { withoutText && (it.attachments.isNotEmpty() || it.embeds.isNotEmpty()) }
    val text = when {
        described != null -> notificationText(null, described.attachments, described.embeds, userName, texts)
        withoutText -> texts.labels.unknownContent
        // O servidor corta o texto do push em 512 caracteres.
        else -> notificationText(push.text.text, emptyList(), emptyList(), userName, texts, cut = true)
    }
    // Com texto, a miniatura vai antes da legenda, numa linha só dela.
    val imageLabel = if (withoutText || parts == null) null else captionImageLabel(push.text.text, parts.attachments, userName, texts, cut = true)
    val picture = image.takeIf { described != null || imageLabel != null }
    return PushDetail(
        accountId = conversation.accountId,
        kind = kind,
        heading = heading.title,
        subText = heading.subText,
        largeIcon = largeIconFor(kind, conversation.accountId, conversation.info, conversation.name, conversation.peerId, peerAvatar),
        line = NotificationLine(
            author = author,
            text = text,
            at = Instant.fromEpochMilliseconds(push.sentAtMillis ?: nowMillis),
            authorKey = key,
            avatar = avatar,
            image = picture,
            imageLabel = imageLabel.takeIf { picture != null },
        ),
        selfName = texts.you,
    )
}

/** O que uma conta dá para refazer o push de uma conversa dela. */
interface PushSenderAccount {
    /**
     * A linha da caixa de notificações da mensagem de [push], ou nulo se não há (o nível "todas" do servidor não cria linha, e
     * então o push não traz `notification_id`). Pode custar um pedido ao servidor; falha se o pedido falha.
     */
    suspend fun rowOf(push: PushNotification): NotificationItem?

    /** A imagem de [source], ou nulo se não tem. */
    suspend fun avatar(source: AvatarSource): ByteArray?

    /**
     * A mensagem de [push] como o servidor a tem (anexos e embeds), para dizer o que um push sem texto trouxe; nulo se a conta não
     * a acha. O push só traz o texto, e `message_content` da caixa também. Custa um pedido ao servidor; falha se o pedido falha.
     */
    suspend fun partsOf(push: PushNotification): MessageParts? = null

    /** A miniatura do anexo [attachmentId] da mensagem de [push], ou nulo se não tem. */
    suspend fun thumbnail(push: PushNotification, attachmentId: String): ByteArray? = null

    /** A conversa [channelId] como a conta a conhece, ou nulo se ela não a conhece (ou não a lê). */
    fun conversationOf(channelId: String): PushConversation?

    /** O nome de exibição do usuário [userId], se a conta o conhece. */
    fun userName(userId: String): String?

    /** Os textos que as notificações da conta escrevem sozinhas (regra 10). */
    val texts: NotificationTexts
}

/**
 * A conta de uma sessão aberta como fonte do que um push pede: a caixa de notificações (a linha já na memória e, se o push
 * diz que ela existe e não está lá, um pedido só das linhas mais novas, [fetchNewest], o mesmo que a caixa faz, sem repetir:
 * regra 15), as imagens ([avatars]) e a conversa ([directory], o mesmo catálogo do [NotificationDispatcher]). A caixa em si
 * não muda: a sessão a relê quando precisar.
 */
class InboxPushSender(
    private val accountId: String,
    private val inbox: InboxView,
    private val fetchNewest: suspend () -> List<NotificationItem>,
    private val avatars: AuthorAvatars,
    private val directory: ConversationDirectory,
    private val info: () -> NotificationAccountInfo,
    override val texts: NotificationTexts,
    /** As mensagens mais novas do canal, num pedido só (o mesmo da conversa), para achar a de um push sem texto; nulo sem ele. */
    private val newest: (suspend (channelId: String) -> List<MessageDto>)? = null,
    /** As miniaturas dos anexos, pelo cache de mídia cifrado da conta; nulo sem elas. */
    private val thumbnails: AttachmentThumbnails? = null,
) : PushSenderAccount {
    override suspend fun rowOf(push: PushNotification): NotificationItem? {
        inbox.state.value.items.firstOrNull { it.messageId == push.messageId }?.let { return it }
        // O servidor só manda o id da linha quando a criou; sem ele o pedido não acharia nada.
        if (push.notificationId == null) return null
        return fetchNewest().firstOrNull { it.messageId == push.messageId }
    }

    override suspend fun avatar(source: AvatarSource): ByteArray? = avatars.of(source)

    override suspend fun partsOf(push: PushNotification): MessageParts? {
        val message = newest?.invoke(push.channelId)?.firstOrNull { it.id == push.messageId } ?: return null
        return MessageParts(message.content, message.attachments, message.embeds)
    }

    override suspend fun thumbnail(push: PushNotification, attachmentId: String): ByteArray? = thumbnails?.of(push.messageId, attachmentId)

    override fun conversationOf(channelId: String): PushConversation? {
        // Como o despachante: uma conversa direta primeiro; só então um canal que a conta lê.
        directory.dm(channelId)?.let {
            return PushConversation(accountId, ConversationKind.Dm, notificationName(directory.userName(it.userId), texts.unknownUser), it.userId, info())
        }
        val channel = directory.channel(channelId) ?: return null
        return PushConversation(accountId, ConversationKind.Channel, notificationName(channel.name, ""), null, info())
    }

    override fun userName(userId: String): String? = directory.userName(userId)
}

/** As contas de uma sessão aberta, como a busca de quem escreveu um push precisa delas. Quem a implementa é o [AppGraph][chat.papo.mobile.AppGraph]. */
interface PushSenderAccounts {
    /** Os ids das contas desta sessão que conhecem a conversa [conversationId] (pelo banco da conta). */
    suspend fun accountsWith(conversationId: String): List<String>

    /** A conta [accountId], ou nulo se ela não tem sessão aqui. */
    fun account(accountId: String): PushSenderAccount?

    /** Espera, com teto, a conta ler do banco dela o que a busca consulta (ver [ActionAccounts.awaitReady]). */
    suspend fun awaitReady(accountId: String, conversationId: String)
}

/** O que a busca precisa do bloqueio do app e das sessões; as mesmas três perguntas das ações de notificação ([ActionEnvironment]). */
interface PushSenderEnvironment {
    /** O bloqueio do app está ligado: só a digital abre a sessão. */
    val lockEnabled: Boolean

    /** A sessão que atende agora (a da tela ou a mantida atrás do bloqueio); nula sem sessão. */
    fun serving(): PushSenderAccounts?

    /** Abre a sessão sem a pessoa, só com o bloqueio desligado, e a deixa sem tempo real se ninguém o vê. Nulo se não abriu. */
    suspend fun openWithoutUser(): PushSenderAccounts?
}

/**
 * Refaz o push de uma conversa com o que uma sessão sabe dela ([PushDetail]), depois de o push já estar na barra (nada aqui
 * atrasa ou perde um push). O push traz só o canal e a mensagem, então:
 *  1. só há sessão sem a pessoa: aberta, ou aberta sem a pessoa com o bloqueio desligado ([actionAccess]). Com o bloqueio
 *     ligado e sem sessão o banco, o cookie e o cache de mídia da conta só abrem com a digital (regras 7 e 8) e não se lê nada
 *     deles; o push fica como chegou, ou refeito só com o que ele traz ([withoutSession], ver abaixo);
 *  2. a conta é a única do aparelho que conhece o canal (regra 4); nenhuma, ou mais de uma, e o push fica como chegou;
 *  3. a conversa é a que a conta conhece; o autor é o da linha da caixa dessa conta com `message_id` do push (sem ela, o que o
 *     push diz, [PushNotification.authorSource]), e
 *     [avatarSourceOf] diz de onde vem a imagem, com a regra do despachante: só uma CDN da lista fixa, nunca outro endereço de terceiro. Sem a linha ou
 *     sem a imagem (falha, 429, autor sem foto) o push é refeito do mesmo jeito, só sem o que faltou.
 *
 * Um push custa, no máximo, um pedido da caixa (só se o push diz que a linha existe) e um da imagem (o cache de mídia da conta
 * responde sem pedido a imagem que já tem), sem repetir nenhum. Um push sem texto (só anexo ou embed) custa mais dois: um pedido
 * das mensagens mais novas do canal, para saber o que a mensagem tem, e um da miniatura do anexo (só se [images] deixa). Um push com
 * texto só custa esses dois se [images] deixa, para a miniatura de uma foto com legenda; sem ela não pede nenhum dos dois. O
 * trabalho roda no [scope] (o do grafo, que é o dono) e tem
 * [limit] no total, abrir a sessão incluído: quem chama só espera. Se estoura o teto, os pushes dos próximos [STALL_PAUSE] não
 * buscam nada, para uma rede parada não atrasar, um a um, os pushes seguintes (o serviço do FCM os entrega numa thread só).
 *
 * [enabled] diz se vale buscar: não vale com o conteúdo das notificações escondido nem sem permissão de notificar.
 *
 * Exceção ao passo 1, por decisão do mantenedor: sem nenhuma sessão ao alcance, [withoutSession] ([PushWithoutSession]) refaz o
 * push com o que ele mesmo traz (os nomes do servidor, do canal e de quem escreveu), o ícone do servidor que o
 * [NotificationAccountIndex] guarda e a imagem pública de quem escreveu, pedida sem cookie. Com uma sessão ao alcance ele não é
 * usado: o que a sessão sabe é sempre mais novo.
 */
class PushSenderResolver(
    private val env: PushSenderEnvironment,
    private val scope: CoroutineScope,
    private val enabled: () -> Boolean,
    private val limit: Duration = LIMIT,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    /** O push refeito sem sessão, só com o que ele traz; nulo onde não há, e então o push fica como chegou. */
    private val withoutSession: (suspend (PushNotification) -> PushDetail?)? = null,
    /** A notificação pode levar a miniatura de um anexo ([SystemNotifier.imagesAllowed])? Senão a miniatura nem é pedida. */
    private val images: () -> Boolean = { false },
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    /** Quando a última busca estourou o teto; só mexe quem roda no [scope] (a thread do grafo). */
    private var stalledAt: TimeMark? = null

    private class Found(val detail: PushDetail?)

    /** O push refeito, ou nulo (sem sessão, conversa desconhecida, falha, teto): o push fica como chegou. Só o cancelamento é lançado. */
    suspend fun detailOf(push: PushNotification): PushDetail? {
        if (!enabled()) return null
        return scope.async { lookup(push) }.await()
    }

    private suspend fun lookup(push: PushNotification): PushDetail? {
        if (stalledAt?.let { it.elapsedNow() < STALL_PAUSE } == true) return null
        val started = timeSource.markNow()
        return try {
            // Abrir a sessão é local e não se interrompe no meio: o teto só vale para o que vem depois.
            val accounts = reach() ?: return withTimeoutOrNull(limit - started.elapsedNow()) { withoutSession?.invoke(push) }
            val found = withTimeoutOrNull(limit - started.elapsedNow()) { Found(find(accounts, push)) }
            if (found == null) stalledAt = timeSource.markNow()
            found?.detail
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null // a plataforma ou a conta falhou: o push fica como saiu; nada vai para o registro (regra 5)
        }
    }

    private suspend fun reach(): PushSenderAccounts? {
        val serving = env.serving()
        return when (actionAccess(sessionOpen = serving != null, lockEnabled = env.lockEnabled, canPrompt = false)) {
            ActionAccess.UseSession -> serving
            ActionAccess.OpenWithoutUser -> env.openWithoutUser()
            ActionAccess.Unlock, ActionAccess.OpenApp -> null
        }
    }

    private suspend fun find(accounts: PushSenderAccounts, push: PushNotification): PushDetail? {
        val accountId = accounts.accountsWith(push.channelId).distinct().singleOrNull() ?: return null
        val account = accounts.account(accountId) ?: return null
        accounts.awaitReady(accountId, push.channelId)
        val conversation = account.conversationOf(push.channelId) ?: return null
        // O que o push diz vem de fora: a linha tem de ser da mesma conversa.
        val row = optional { account.rowOf(push) }?.takeIf { it.channelId == push.channelId }
        // Sem texto, o que a mensagem tem é a linha; com texto, vale saber se a notificação pode levar a miniatura do anexo.
        val parts = if (push.text.text.isBlank() || images()) optional { account.partsOf(push) } else null
        // Quem escreveu: a linha da caixa, o que o push diz (um servidor que o manda) ou, numa conversa direta, a outra pessoa.
        val source = if (row != null) {
            avatarSourceOf(row.authorId, row.webhookId, row.externalAuthor?.avatarUrl)
        } else {
            push.authorSource ?: conversation.peerId?.takeIf { push.authorKey == null }?.let(AvatarSource::User)
        }
        val avatar = source?.let { optional { account.avatar(it) } }?.let(::NotificationAvatar)
        val preview = parts?.let { previewAttachment(it.attachments) }
        val image = if (preview != null && images()) optional { account.thumbnail(push, preview.id) }?.let(::notificationImageOf) else null
        return pushDetailOf(push, conversation, row, account.texts, account::userName, source, avatar, nowMillis(), parts, image)
    }

    /** O que falha (rede, 429, imagem recusada) vira ausência: o push sai sem aquilo. O cancelamento segue adiante. */
    private suspend fun <T> optional(block: suspend () -> T?): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    companion object {
        /** O tempo total da busca depois de o push sair; cabe no prazo que o Firebase dá ao serviço. */
        val LIMIT = 8.seconds

        /** Depois de um estouro do teto, por quanto tempo os pushes seguintes não buscam. */
        val STALL_PAUSE = 60.seconds
    }
}

/**
 * O push refeito só com o que ele traz, para um push sem sessão (o app bloqueado), no mesmo padrão de [pushDetailOf]: título
 * `Servidor #canal` (ou o servidor, numa conversa direta), com os nomes que o servidor mandou; ícone grande, o do servidor que o
 * índice guarda para a conta [account] (ou as iniciais), ou a foto da pessoa numa conversa direta; e a linha de quem escreveu, com
 * o nome de exibição e a foto ([avatar]). O texto é o que o servidor mandou, limpo ([notificationPreview]): sem os nomes da conta
 * não há como desfazer menções. Nulo se o push não traz os nomes (servidor sem `PUBLIC_URL`, antigo, ou `PUSH_PREVIEW=hidden`):
 * então ele fica como chegou.
 */
fun pushDetailFromPush(push: PushNotification, account: IndexedMatch?, avatar: NotificationAvatar?, texts: NotificationTexts, nowMillis: Long): PushDetail? {
    val serverName = push.serverName ?: return null
    val kind = push.kind ?: return null
    val author = notificationName(push.authorName ?: push.text.author, texts.unknownUser)
    val name = if (kind == ConversationKind.Dm) author else push.channelName ?: return null
    val info = NotificationAccountInfo(
        serverName = serverName,
        serverIcon = account?.account?.icon?.let { NotificationAvatar(it.bytes) },
        username = account?.account?.username.orEmpty(),
        multipleAccounts = account?.multipleAccounts == true && account.account.username.isNotEmpty(),
    )
    val heading = notificationHeading(kind, name, info)
    val peerId = push.authorId.takeIf { kind == ConversationKind.Dm }
    return PushDetail(
        accountId = account?.accountId,
        kind = kind,
        heading = heading.title,
        subText = heading.subText,
        // Sem conta conhecida, as iniciais do servidor levam a cor do próprio endereço dele.
        largeIcon = largeIconFor(kind, account?.accountId ?: push.serverUrl ?: serverName, info, name, peerId, avatar.takeIf { kind == ConversationKind.Dm }),
        line = NotificationLine(
            author = author,
            text = notificationPreview(push.text.text, texts.labels.unknownContent),
            at = Instant.fromEpochMilliseconds(push.sentAtMillis ?: nowMillis),
            authorKey = push.authorKey,
            avatar = avatar,
        ),
        selfName = texts.you,
    )
}

/**
 * O push sem sessão ([PushSenderResolver]): acha a conta do aparelho pelo par (`server_url`, `recipient_id`) no [index], pede a
 * imagem de quem escreveu a [avatars] (só o endereço que [pushAvatarRequest] aceita) e monta o [pushDetailFromPush]. A imagem é
 * opcional: sem ela (falha, sem foto, endereço recusado) o push sai com a inicial.
 */
class PushWithoutSession(
    private val index: NotificationAccountIndex,
    private val avatars: PushAuthorAvatars,
    private val texts: suspend () -> NotificationTexts,
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    suspend fun detailOf(push: PushNotification): PushDetail? {
        if (push.serverName == null || push.kind == null) return null
        val account = push.serverUrl?.let { server -> push.recipientId?.let { index.find(server, it) } }
        val request = pushAvatarRequest(push) { server -> account?.account?.server == server || index.knowsServer(server) }
        val avatar = request?.let { avatars.of(it) }?.let(::NotificationAvatar)
        return pushDetailFromPush(push, account, avatar, texts(), nowMillis())
    }
}

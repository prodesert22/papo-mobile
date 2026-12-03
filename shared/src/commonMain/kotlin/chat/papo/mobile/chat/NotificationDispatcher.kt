package chat.papo.mobile.chat

import chat.papo.mobile.core.parseInstant
import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.data.api.EmbedDto
import chat.papo.mobile.data.ws.WsEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel as KChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Onde o despachante acha as conversas e os nomes da conta; só o que a conta pode ler. */
interface ConversationDirectory {
    /** O canal [id], se a conta o lê; nulo para uma categoria, um canal que ela não vê ou um id desconhecido. */
    fun channel(id: String): Channel?

    /** A conversa direta [id], se existe. */
    fun dm(id: String): Dm?

    /** O nome de exibição do usuário [id], se o app o conhece. */
    fun userName(id: String): String?

    /** O nome de usuário de [id] (o que o servidor põe no título do push), se o app o conhece; sem ele o autor não vai para o [NotificationCache]. */
    fun username(id: String): String? = null
}

/**
 * De onde o despachante tira a imagem de quem escreveu: o que o app já carrega para a conversa, pelo cache de mídia
 * cifrado da conta. Só busca fora do servidor da conta numa CDN da lista fixa de [externalAvatarUrl]. Devolve nulo quando o autor
 * não tem imagem; pode demorar, e quem chama não espera por ela além de [NotificationDispatcher.AVATAR_WAIT].
 */
interface AuthorAvatars {
    /** A imagem do usuário [userId], ou nulo se ele não tem ou o app não o conhece. */
    suspend fun ofUser(userId: String): ByteArray?

    /** A imagem do webhook [webhookId] (já conferido por [webhookAvatarId]), ou nulo se ele não tem. */
    suspend fun ofWebhook(webhookId: String): ByteArray?

    /** A imagem de uma CDN da lista fixa ([url] já conferido por [externalAvatarUrl]), ou nulo se não há. */
    suspend fun ofExternal(url: String): ByteArray?
}

/**
 * De onde o despachante tira a miniatura de um anexo (foto, GIF ou capa de vídeo): o cache de mídia cifrado da conta, o mesmo
 * nome que a conversa usa, e só então o servidor dela, num pedido só e sem repetir (regra 15). Pode demorar, e quem chama não
 * espera por ela além de [NotificationDispatcher.AVATAR_WAIT]. Lança se o pedido falha; um anexo que o servidor diz bloqueado
 * (410) fica marcado como tal na conversa, como em qualquer outro pedido da miniatura.
 */
fun interface AttachmentThumbnails {
    /** A miniatura do anexo [attachmentId] da mensagem [messageId], ou nulo se não há. */
    suspend fun of(messageId: String, attachmentId: String): ByteArray?
}

/**
 * Decide, para uma conta, quais mensagens que chegam pelo WebSocket viram notificação do sistema, e mantém a
 * notificação de cada conversa em dia (a tira quando a conversa é aberta, lida ou apagada). Há um por [AccountSession]
 * e ele só conhece a conta dele: o mesmo id de conversa em outra conta é outra coisa (regra 4).
 *
 * As regras são as de [shouldNotify] e [shouldNotifyDm]; o que este tipo acrescenta é saber o [MessageKind]. O servidor
 * é quem diz se uma mensagem é gatilho (menção, resposta, `@everyone`): isso está na linha da caixa, que só existe
 * depois do `new_notification` e da leitura seguinte da caixa. Por isso a decisão espera, sem pedir nada à rede (regra
 * 15; é a leitura da própria caixa que traz a linha):
 * 1. a menção a este usuário no texto da mensagem já basta, e não se espera;
 * 2. senão espera até [ANNOUNCE_WINDOW] o `new_notification` da mensagem; sem ele, a mensagem é comum;
 * 3. com ele, espera até [INBOX_READ_WAIT] a leitura da caixa que começa depois dele e usa a linha da mensagem se ela
 *    veio; sem linha (nível "todas" no servidor manda um id efêmero) ou com a leitura falha, a mensagem é comum.
 * Conversas diretas notificam toda mensagem, então não esperam. Nada espera quando nenhum tipo de mensagem notificaria
 * (nível Nada, conversa aberta, sem permissão).
 *
 * Decidido que a mensagem notifica, a imagem de quem a escreveu é pedida a [avatars] e se espera por ela até
 * [AVATAR_WAIT]; sem ela a notificação sai do mesmo jeito, com a inicial. O pedido segue no escopo da sessão depois
 * do prazo, então a mensagem seguinte do mesmo autor já a encontra no cache.
 *
 * A imagem que chega depois do prazo troca a notificação sem tocar de novo (a troca respeita [MIN_UPDATE_INTERVAL]).
 *
 * Uma mensagem sem texto é descrita pelo que traz ([notificationText]: "📷 Foto", o título do embed). Quando o [notifier] deixa
 * ([SystemNotifier.imagesAllowed]), a miniatura do primeiro anexo que pode aparecer ([previewAttachment]) é pedida a [thumbnails]
 * junto com a imagem do autor e dentro do mesmo prazo ([AVATAR_WAIT]); a que chega depois também troca a notificação sem tocar.
 * Sem texto a miniatura fica no lugar do rótulo; com texto ela vai antes dele, numa linha só dela ([captionImageLabel]), como no Discord.
 * Um anexo que a moderação marca como sensível ou bloqueado depois de a notificação sair a refaz sem a imagem e com o texto
 * genérico, e os embeds que chegam depois ([WsEvent.EmbedsUpdated]) dão o título à linha de uma mensagem só de embed.
 *
 * Tudo roda no escopo da sessão, numa thread só, como o [ChatStore]. As chamadas ao [notifier] saem por uma fila, na
 * ordem em que foram decididas, para uma retirada nunca ser desfeita por uma notificação que ainda estava saindo; e
 * uma conversa troca de notificação no máximo uma vez por [MIN_UPDATE_INTERVAL]: o que chega nesse tempo vira uma
 * troca só, com tudo. A lista das últimas mensagens vive só na memória e começa vazia a cada sessão. O texto das
 * mensagens nunca vai para um registro (regra 5).
 *
 * É também quem atende as ações da notificação desta conta ([perform]): "Marcar como lida" e "Responder". A resposta
 * entra na notificação como "Você", sem tocar; se não sair, a linha dela diz isso. Quem chega aqui já passou pelo
 * [routeNotificationAction], que não deixa nada agir com o app bloqueado.
 */
class NotificationDispatcher(
    private val accountId: String,
    private val userId: String,
    /** O nome da conta como está agora (o usuário pode trocar o rótulo): servidor e `@usuário`. */
    private val accountLabel: () -> String,
    /** O que a notificação diz da conta (nome e ícone do servidor, `@usuário`), lido a cada troca. */
    private val account: () -> NotificationAccountInfo,
    /** O que a conta faz por "Marcar como lida" e "Responder". */
    private val actions: ConversationActions,
    private val events: Flow<WsEvent>,
    private val readMarks: Flow<ReadMark>,
    private val inbox: InboxView,
    private val prefs: NotificationPrefs,
    private val directory: ConversationDirectory,
    private val avatars: AuthorAvatars,
    /** O canal que está na tela agora. */
    private val viewing: StateFlow<String?>,
    /** As menções não lidas de uma conversa (as de canal ou as mensagens não lidas de uma conversa direta). */
    private val mentionCount: (conversationId: String) -> Int,
    private val notifier: SystemNotifier,
    private val texts: NotificationTexts,
    private val scope: CoroutineScope,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    /** O relógio do aparelho, só para dar hora à resposta do próprio usuário. */
    private val clock: () -> Instant = { Clock.System.now() },
    /** Onde as notificações montadas deixam o que um push sem sessão precisará (ver [NotificationCache]); nulo onde a plataforma não tem. */
    private val memory: NotificationMemory? = null,
    /** De onde vêm as miniaturas dos anexos; nulo onde não se mostram (a notificação fica só com o texto). */
    private val thumbnails: AttachmentThumbnails? = null,
) : AccountNotificationActions {
    private class Tracked(
        val messageId: String,
        val createdUs: Long?,
        /** O instante da mensagem como o servidor o mandou (ISO 8601), que a leitura registra; nulo na resposta do usuário. */
        val createdAt: String?,
        var line: NotificationLine,
        /** Entra na contagem de menções da notificação (menção, resposta, `@everyone` não suprimido, conversa direta). */
        val counted: Boolean,
        /** O que abrir ao tocar; nulo na resposta do próprio usuário, que não é uma mensagem a abrir. */
        val target: NotificationTarget?,
        /** O que a mensagem tem, para refazer a linha quando a moderação ou os embeds mudam; nulo na resposta do próprio usuário. */
        var parts: MessageParts? = null,
        /** O anexo de que [NotificationLine.image] é a miniatura; nulo sem imagem. */
        var imageFor: String? = null,
    )

    /** A miniatura do anexo [attachmentId], já lida: só vale enquanto [previewAttachment] ainda o aponta. */
    private class FetchedImage(val attachmentId: String, val image: NotificationImage)

    private class Conversation(val kind: ConversationKind, var title: String) {
        val tracked = ArrayList<Tracked>()

        /** A imagem de cada autor ([NotificationLine.authorKey]) que aparece nas últimas linhas; o resto se solta a cada troca. */
        val avatars = HashMap<String, NotificationAvatar>()

        /** O outro lado de uma conversa direta, para a foto do ícone grande. */
        var peerId: String? = null
        var lastPost: TimeMark? = null
        var scheduled: Job? = null

        /** Chegou mensagem desde a última troca: a próxima toca. Só a troca por foto, resposta ou volta fica quieta. */
        var alertNext = false
    }

    /** Uma mensagem esperando a decisão: [announced] recebe a leitura da caixa a esperar quando o `new_notification` chega. */
    private class Pending {
        val announced = CompletableDeferred<Long>()
        var deleted = false

        /** Os embeds que chegaram (`message_embeds_update`) e o estado de moderação de cada anexo (`attachment_moderation_update`) enquanto a decisão esperava. */
        var embeds: List<EmbedDto> = emptyList()
        val moderation = HashMap<String, String>()
    }

    private val conversations = HashMap<String, Conversation>()
    private val pending = HashMap<String, Pending>()
    private val outbox = KChannel<suspend () -> Unit>(KChannel.UNLIMITED)
    private var started = false

    /** A foto da própria conta, para o "Você" das respostas; pedida uma vez, na primeira resposta dada pela notificação. */
    private var selfAvatar: NotificationAvatar? = null
    private var selfAvatarAsked = false

    /** Começa a ouvir. Chame antes de o WebSocket ligar, para não perder o primeiro evento. */
    fun start() {
        if (started) return
        started = true
        scope.launch { for (job in outbox) runSafely(job) }
        scope.launch { events.collect(::onEvent) }
        scope.launch { readMarks.collect(::onReadMark) }
        scope.launch {
            viewing.collect { id ->
                if (id != null) {
                    cancel(id)
                    cancelPushes(id)
                }
            }
        }
        scope.launch { inbox.state.collect { onInbox(it) } }
    }

    private fun onEvent(event: WsEvent) {
        when (event) {
            is WsEvent.MessageCreated -> onMessage(event)
            is WsEvent.NewNotification -> event.messageId?.let { pending[it]?.announced?.complete(inbox.readsStarted.value + 1) }
            is WsEvent.MessageDeleted -> onDeleted(event)
            is WsEvent.EmbedsUpdated -> onEmbeds(event)
            is WsEvent.AttachmentModeration -> onModeration(event)
            else -> Unit
        }
    }

    private fun onMessage(event: WsEvent.MessageCreated) {
        if (event.authorId == userId) return
        val entry = Pending()
        pending[event.id] = entry
        scope.launch {
            try {
                process(event, entry)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // O conteúdo da mensagem é de fora e a plataforma pode falhar: uma mensagem que não deu para tratar fica
                // sem notificação, e não derruba o app nem as seguintes.
            } finally {
                pending.remove(event.id)
            }
        }
    }

    private suspend fun process(event: WsEvent.MessageCreated, entry: Pending) {
        val dm = directory.dm(event.channelId)
            ?: if (directory.channel(event.channelId) == null) awaitDm(event.channelId) else null
        if (dm != null) {
            fun allowed() = shouldNotifyDm(prefs.effectiveForDm(dm.id), conversationOpen = isOpen(dm.id), permissionGranted = notifier.isPermissionGranted())
            if (!allowed()) return
            val started = timeSource.markNow()
            val request = requestImage(event, entry)
            val avatar = avatarOf(dm.id, event)
            val image = awaitImage(dm.id, event.id, request, started)
            // A espera pela imagem deixa a conversa mudar (aberta, silenciada) ou a mensagem ser apagada.
            if (entry.deleted || !allowed()) return
            track(dm.id, ConversationKind.Dm, notificationName(directory.userName(dm.userId), texts.unknownUser), event, entry, row = null, counted = true, avatar, image, peerId = dm.userId)
            return
        }
        val channel = directory.channel(event.channelId) ?: return
        if (!canNotifyAnything(channel.id)) return
        val (kind, row) = kindOf(event, entry)
        if (entry.deleted || !allowed(channel.id, kind)) return
        val started = timeSource.markNow()
        val request = requestImage(event, entry)
        val avatar = avatarOf(channel.id, event)
        val image = awaitImage(channel.id, event.id, request, started)
        if (entry.deleted || !allowed(channel.id, kind)) return
        track(
            channel.id, ConversationKind.Channel, notificationName(channel.name, ""), event, entry, row,
            counted = countsAsMention(kind, prefs.effectiveFor(channel.id)), avatar, image, peerId = null,
        )
    }

    /** Os anexos de [event] com a moderação que chegou enquanto a decisão esperava ([Pending.moderation]). */
    private fun moderated(event: WsEvent.MessageCreated, entry: Pending): List<AttachmentDto> {
        if (entry.moderation.isEmpty()) return event.attachments
        return event.attachments.map { attachment -> entry.moderation[attachment.id]?.let { attachment.copy(moderationStatus = it) } ?: attachment }
    }

    /** A miniatura pedida de um anexo, e de qual. */
    private class ImageRequest(val attachmentId: String, val result: Deferred<NotificationImage?>)

    /**
     * Pede a miniatura do anexo de [event] que pode aparecer ([previewAttachment]), no escopo da sessão: passado o prazo o pedido
     * segue e a imagem que chegar troca a notificação ([adoptLateImage]). Nulo sem de onde pedir, sem anexo que valha ou quando o
     * [notifier] não mostraria a imagem (conteúdo escondido, app bloqueado): então nada é pedido (regra 15).
     */
    private fun requestImage(event: WsEvent.MessageCreated, entry: Pending): ImageRequest? {
        val source = thumbnails ?: return null
        if (!notifier.imagesAllowed()) return null
        val attachment = previewAttachment(moderated(event, entry)) ?: return null
        val result = scope.async {
            try {
                source.of(event.id, attachment.id)?.let(::notificationImageOf)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null // sem miniatura (rede, 429, anexo bloqueado): a notificação sai só com o texto
            }
        }
        return ImageRequest(attachment.id, result)
    }

    /** A miniatura de [request], esperando só o que sobra de [AVATAR_WAIT] desde [started] (junto com a imagem do autor, não depois). */
    private suspend fun awaitImage(conversationId: String, messageId: String, request: ImageRequest?, started: TimeMark): FetchedImage? {
        request ?: return null
        val image = withTimeoutOrNull((AVATAR_WAIT - started.elapsedNow()).coerceAtLeast(Duration.ZERO)) { request.result.await() }
        if (image == null && request.result.isActive) scope.launch { adoptLateImage(conversationId, messageId, request) }
        return image?.let { FetchedImage(request.attachmentId, it) }
    }

    /** A miniatura chegou depois de a notificação sair: entra nela, sem tocar, se a mensagem ainda a mostra e o anexo ainda pode aparecer. */
    private suspend fun adoptLateImage(conversationId: String, messageId: String, request: ImageRequest) {
        val image = request.result.await() ?: return
        val item = conversations[conversationId]?.tracked?.firstOrNull { it.messageId == messageId } ?: return
        if (previewAttachment(item.parts?.attachments.orEmpty())?.id != request.attachmentId || item.line.image == image) return
        item.line = item.line.copy(image = image, imageLabel = imageLabelOf(item.parts))
        item.imageFor = request.attachmentId
        schedulePost(conversationId)
    }

    /** Tudo é lido de novo a cada espera: a conversa pode ter sido aberta, ou o canal silenciado, nesse tempo. */
    private fun allowed(channelId: String, kind: MessageKind): Boolean =
        shouldNotify(kind, prefs.effectiveFor(channelId), conversationOpen = isOpen(channelId), permissionGranted = notifier.isPermissionGranted())

    /**
     * A imagem de quem escreveu [event], esperando [AVATAR_WAIT] no máximo. Só se pede o que o app já pede para a conversa:
     * o avatar do usuário, ou o do webhook quando o endereço é o do próprio webhook ([webhookAvatarId]); qualquer outro
     * endereço fica sem imagem. Sem o que pedir, ou se a conversa já tem a imagem deste autor, não espera.
     */
    private suspend fun avatarOf(conversationId: String, event: WsEvent.MessageCreated): NotificationAvatar? {
        val key = authorKeyOf(event) ?: return null
        conversations[conversationId]?.avatars?.get(key)?.let { return it }
        // Mensagem de webhook só vale com o caminho do próprio webhook; as demais, com o autor.
        val source = avatarSourceOf(event.authorId, event.webhookId, event.externalAuthor?.avatarUrl) ?: return null
        // No escopo da sessão, não no desta mensagem: passado o prazo o pedido termina e deixa a imagem no cache.
        val request = scope.async {
            try {
                avatars.of(source)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null // sem imagem (rede, imagem recusada pelo cache): a notificação sai com a inicial
            }
        }
        val image = withTimeoutOrNull(AVATAR_WAIT) { request.await() }
        // Passado o prazo o pedido segue, e a imagem que chegar depois troca a notificação sem tocar.
        if (image == null && request.isActive) scope.launch { adoptLateAvatar(conversationId, key, request) }
        return image?.let(::NotificationAvatar)
    }

    /** A imagem de [key] chegou depois de a notificação sair: entra nela e na seguinte, sem tocar, se a conversa ainda a mostra. */
    private suspend fun adoptLateAvatar(conversationId: String, key: String, request: Deferred<ByteArray?>) {
        val avatar = request.await()?.let(::NotificationAvatar) ?: return
        val conversation = conversations[conversationId] ?: return
        if (conversation.tracked.none { it.line.authorKey == key } || conversation.avatars[key] == avatar) return
        conversation.avatars[key] = avatar
        schedulePost(conversationId)
    }

    /** Webhook: o id dele e o nome de quem a ponte diz ser; usuário: o id. Sem nenhum dos dois, o autor não se identifica. */
    private fun authorKeyOf(event: WsEvent.MessageCreated): String? = authorKeyOf(event.authorId, event.webhookId, event.externalAuthor?.name)

    /**
     * Uma conversa direta fechada (ou nova) só volta a existir no app com o `dm_update`, que o servidor manda logo depois
     * do `message`. Para uma conversa que o app ainda não conhece, espera até [ANNOUNCE_WINDOW] que ela apareça como
     * conversa direta; olha só a memória, sem pedir nada à rede. Devolve nulo se ela virou canal ou não apareceu.
     */
    private suspend fun awaitDm(conversationId: String): Dm? = withTimeoutOrNull(ANNOUNCE_WINDOW) {
        var dm = directory.dm(conversationId)
        while (dm == null && directory.channel(conversationId) == null) {
            delay(DIRECTORY_POLL)
            dm = directory.dm(conversationId)
        }
        dm
    }

    /** Alguma mensagem deste canal notificaria, qualquer que seja o tipo dela? Senão, não adianta esperar para saber o tipo. */
    private fun canNotifyAnything(channelId: String): Boolean {
        val effective = prefs.effectiveFor(channelId)
        val open = isOpen(channelId)
        val granted = notifier.isPermissionGranted()
        return MessageKind.entries.any { shouldNotify(it, effective, conversationOpen = open, permissionGranted = granted) }
    }

    private suspend fun kindOf(event: WsEvent.MessageCreated, entry: Pending): Pair<MessageKind, NotificationItem?> {
        if (userId in mentionedIds(event.content.orEmpty())) return MessageKind.Mention to inbox.rowOf(event.id)
        inbox.rowOf(event.id)?.let { return kindOfRow(it) to it }
        val readToWait = withTimeoutOrNull(ANNOUNCE_WINDOW) { entry.announced.await() } ?: return MessageKind.Plain to null
        withTimeoutOrNull(INBOX_READ_WAIT) { inbox.readsFinished.first { it >= readToWait } }
        val row = inbox.rowOf(event.id)
        return (row?.let(::kindOfRow) ?: MessageKind.Plain) to row
    }

    private fun kindOfRow(row: NotificationItem): MessageKind = classify(row, userId, isDm = false).toMessageKind()

    private fun isOpen(conversationId: String): Boolean = viewing.value == conversationId

    private fun track(
        conversationId: String,
        kind: ConversationKind,
        title: String,
        event: WsEvent.MessageCreated,
        entry: Pending,
        row: NotificationItem?,
        counted: Boolean,
        avatar: NotificationAvatar?,
        fetched: FetchedImage?,
        peerId: String?,
    ) {
        val conversation = conversations.getOrPut(conversationId) { Conversation(kind, title) }
        conversation.title = title
        conversation.peerId = peerId
        val authorKey = authorKeyOf(event)
        if (avatar != null && authorKey != null) conversation.avatars[authorKey] = avatar
        if (conversation.tracked.any { it.messageId == event.id }) return
        val author = notificationName(directory.userName(event.authorId.orEmpty()) ?: event.externalAuthor?.name, texts.unknownUser)
        val parts = MessageParts(event.content, moderated(event, entry), entry.embeds)
        // A moderação pode ter marcado o anexo como sensível durante a espera: então a miniatura já lida não vale.
        val image = fetched?.takeIf { previewAttachment(parts.attachments)?.id == it.attachmentId }
        val line = NotificationLine(
            author = author,
            text = notificationText(parts.content, parts.attachments, parts.embeds, directory::userName, texts),
            at = parseInstant(event.createdAt),
            authorKey = authorKey,
            image = image?.image,
            imageLabel = image?.let { imageLabelOf(parts) },
        )
        // A linha da caixa tem o instante da notificação, um pouco depois do da mensagem: é o que acha a mensagem fora do que está guardado.
        val target = row?.let { NotificationTarget(event.id, it.createdAt, approximate = true) }
            ?: NotificationTarget(event.id, event.createdAt, approximate = false)
        conversation.tracked += Tracked(event.id, isoMicros(event.createdAt), event.createdAt, line, counted, target, parts, image?.attachmentId)
        conversation.alertNext = true
        addSorted(conversation)
        schedulePost(conversationId)
    }

    /** Uma mensagem que esperou a caixa pode ser decidida depois de uma mais nova: a ordem é a do envio, não a da decisão. */
    private fun addSorted(conversation: Conversation) {
        conversation.tracked.sortWith(compareBy({ it.createdUs ?: Long.MAX_VALUE }, { it.messageId }))
        if (conversation.tracked.size > MAX_TRACKED) conversation.tracked.removeAt(0)
    }

    private fun onDeleted(event: WsEvent.MessageDeleted) {
        pending[event.id]?.deleted = true
        val conversation = conversations[event.channelId] ?: return
        if (conversation.tracked.removeAll { it.messageId == event.id }) refreshOrCancel(event.channelId, conversation)
    }

    /** Os embeds de uma mensagem chegaram: a linha de uma mensagem só de embed passa a dizer o título dele; as demais não mudam. */
    private fun onEmbeds(event: WsEvent.EmbedsUpdated) {
        pending[event.messageId]?.embeds = event.embeds
        val item = trackedItem(event.channelId, event.messageId) ?: return
        val parts = item.parts?.takeIf { it.embeds != event.embeds } ?: return
        item.parts = parts.copy(embeds = event.embeds)
        refreshLine(event.channelId, item)
    }

    /**
     * A moderação decidiu sobre um anexo: um anexo sensível ou bloqueado sai da notificação (sem imagem, e a linha volta ao texto
     * genérico), mesmo que a notificação já estivesse na barra. Uma decisão que chega enquanto a mensagem ainda espera vale quando ela sai.
     */
    private fun onModeration(event: WsEvent.AttachmentModeration) {
        pending[event.messageId]?.moderation?.put(event.attachmentId, event.status)
        val item = trackedItem(event.channelId, event.messageId) ?: return
        val parts = item.parts?.takeIf { p -> p.attachments.any { it.id == event.attachmentId && it.moderationStatus != event.status } } ?: return
        item.parts = parts.copy(attachments = parts.attachments.map { if (it.id == event.attachmentId) it.copy(moderationStatus = event.status) else it })
        refreshLine(event.channelId, item)
    }

    /** O rótulo da miniatura de uma mensagem com texto ([captionImageLabel]); nulo sem texto, quando a miniatura fica no lugar do rótulo. */
    private fun imageLabelOf(parts: MessageParts?): String? =
        parts?.let { captionImageLabel(it.content, it.attachments, directory::userName, texts) }

    private fun trackedItem(conversationId: String, messageId: String): Tracked? =
        conversations[conversationId]?.tracked?.firstOrNull { it.messageId == messageId }

    /** Refaz a linha de [item] com o que a mensagem tem agora, e troca a notificação (sem tocar) se algo mudou. */
    private fun refreshLine(conversationId: String, item: Tracked) {
        val parts = item.parts ?: return
        val text = notificationText(parts.content, parts.attachments, parts.embeds, directory::userName, texts)
        val keepImage = item.imageFor != null && previewAttachment(parts.attachments)?.id == item.imageFor
        val image = item.line.image.takeIf { keepImage }
        val line = item.line.copy(text = text, image = image, imageLabel = image?.let { imageLabelOf(parts) })
        if (line == item.line) return
        if (!keepImage) item.imageFor = null
        item.line = line
        schedulePost(conversationId)
    }

    private fun onReadMark(mark: ReadMark) {
        // Os pushes da conversa saem a cada leitura: a marca deles não tem a hora da mensagem para comparar com a leitura,
        // e quem lê está no fim da conversa.
        cancelPushes(mark.channelId)
        // Sem nada guardado desta sessão a notificação pode ser de antes (o app travou e voltou): a leitura a tira.
        val conversation = conversations[mark.channelId] ?: return cancel(mark.channelId)
        val markAt = mark.createdAt?.let(::isoMicros)?.let { MessagePosition(it, mark.messageId) }
        val changed = conversation.tracked.removeAll { item ->
            item.messageId == mark.messageId || (markAt != null && item.createdUs != null && MessagePosition(item.createdUs, item.messageId) <= markAt)
        }
        if (changed) refreshOrCancel(mark.channelId, conversation)
    }

    private fun onInbox(state: InboxState) {
        if (conversations.isEmpty()) return
        val read = state.items.filter { it.read }.mapTo(HashSet()) { it.messageId }
        if (read.isEmpty()) return
        for ((id, conversation) in conversations.entries.toList()) {
            if (conversation.tracked.removeAll { it.messageId in read }) refreshOrCancel(id, conversation)
        }
    }

    /** Sem mensagem a mostrar não há notificação: as respostas do próprio usuário não ficam sozinhas. */
    private fun refreshOrCancel(conversationId: String, conversation: Conversation) {
        if (conversation.tracked.all { it.target == null }) cancel(conversationId) else schedulePost(conversationId)
    }

    /** Tira as notificações de push da conversa que o Android mostrou sozinho, com o app fora da tela. */
    private fun cancelPushes(conversationId: String) {
        outbox.trySend { notifier.cancelPushes(accountId, conversationId) }
    }

    private fun cancel(conversationId: String) {
        conversations.remove(conversationId)?.scheduled?.cancel()
        outbox.trySend { notifier.cancelConversation(accountId, conversationId) }
    }

    /** Troca a notificação já, ou, se a última troca foi há menos de [MIN_UPDATE_INTERVAL], quando esse tempo passar. */
    private fun schedulePost(conversationId: String) {
        val conversation = conversations[conversationId] ?: return
        if (conversation.scheduled != null) return
        val wait = conversation.lastPost?.let { MIN_UPDATE_INTERVAL - it.elapsedNow() }
        if (wait == null || !wait.isPositive()) {
            enqueuePost(conversationId, conversation)
            return
        }
        conversation.scheduled = scope.launch {
            delay(wait)
            conversation.scheduled = null
            enqueuePost(conversationId, conversation)
        }
    }

    private fun enqueuePost(conversationId: String, conversation: Conversation) {
        // O que abre ao tocar é a mensagem mais nova de quem escreveu, não a resposta do próprio usuário.
        val target = conversation.tracked.lastOrNull { it.target != null }?.target ?: return
        val lines = conversation.tracked.takeLast(MAX_LINES).map {
            it.line.copy(avatar = it.line.authorKey?.let(conversation.avatars::get), messageId = it.messageId)
        }
        conversation.avatars.keys.retainAll(lines.mapNotNullTo(HashSet()) { it.authorKey })
        // A sessão guarda até MAX_TRACKED mensagens, mas só as últimas aparecem: as miniaturas das outras não ficam na memória.
        for (older in conversation.tracked.dropLast(MAX_LINES)) {
            if (older.line.image != null) {
                older.line = older.line.copy(image = null)
                older.imageFor = null
            }
        }
        val info = account()
        val heading = notificationHeading(conversation.kind, conversation.title, info)
        val peer = conversation.peerId
        val notification = ConversationNotification(
            accountId = accountId,
            accountLabel = accountLabel(),
            conversationId = conversationId,
            kind = conversation.kind,
            title = conversation.title,
            messages = lines,
            mentionCount = maxOf(mentionCount(conversationId), conversation.tracked.count { it.counted }),
            target = target,
            heading = heading.title,
            subText = heading.subText,
            largeIcon = largeIconFor(conversation.kind, accountId, info, conversation.title, peer, peer?.let { conversation.avatars["u:$it"] }),
            selfName = texts.you,
            canReply = actions.canReply(conversationId, conversation.kind),
            alert = conversation.alertNext,
            selfAvatar = selfAvatar,
        )
        conversation.alertNext = false
        conversation.lastPost = timeSource.markNow()
        outbox.trySend { notifier.post(notification) }
        remember(conversationId, conversation, lines, info)
    }

    /**
     * Deixa no cache das notificações o que esta notificação mostra e um push sem sessão vai precisar: o servidor, a conversa e
     * quem escreveu (com a imagem, se a tem). Fora da fila de notificações, para não atrasar a próxima; o cache não regrava o que
     * não mudou. Uma falha aqui não muda nada na notificação.
     */
    private fun remember(conversationId: String, conversation: Conversation, lines: List<NotificationLine>, info: NotificationAccountInfo) {
        val memory = memory ?: return
        val update = NotificationCacheUpdate(
            server = CachedServerInput(info.serverName, info.username, info.serverIcon?.image, info.serverUrl),
            conversations = mapOf(conversationId to CachedConversationInput(conversation.kind, conversation.title, conversation.peerId)),
            authors = lines.mapNotNull { cachedAuthorOf(it, conversationId) }.distinctBy { it.key },
        )
        scope.launch {
            try {
                memory.update(accountId, update)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // O cache é um extra: o conteúdo é de fora e a plataforma pode falhar; nada disto vai para o registro (regra 5).
            }
        }
    }

    /**
     * Quem escreveu [line], como o cache o guarda. O título de um push é o nome de usuário (ou o nome do webhook), não o nome de
     * exibição que a linha mostra: sem o nome de usuário conhecido, o autor não entra.
     */
    private fun cachedAuthorOf(line: NotificationLine, conversationId: String): CachedAuthorInput? {
        val key = line.authorKey?.takeUnless { line.fromMe } ?: return null
        val pushName = if (key.startsWith("u:")) directory.username(key.removePrefix("u:")) else line.author
        return pushName?.let { CachedAuthorInput(key, it, line.author, line.avatar?.image, conversationId) }
    }

    /** Chame no escopo da sessão (a mesma thread do resto): as ações mexem no que o despachante guarda. */
    override suspend fun perform(action: NotificationAction): NotificationActionOutcome {
        if (action.accountId != accountId) return NotificationActionOutcome.Ignored
        return when (action) {
            is NotificationAction.MarkRead -> markRead(action)
            is NotificationAction.Reply -> reply(action)
        }
    }

    /**
     * Marca a conversa como lida até a mensagem mais nova que a notificação mostra e a tira, com um pedido só. A
     * notificação some já, e se o pedido falha ela volta sem tocar; nada é repetido (regra 15). Sem nada guardado desta
     * sessão (a notificação é de antes) vale a mensagem que a ação trouxe, e a notificação sai quando a leitura passa.
     */
    private suspend fun markRead(action: NotificationAction.MarkRead): NotificationActionOutcome {
        val id = action.conversationId
        val conversation = conversations[id]
        val newest = conversation?.tracked?.lastOrNull { it.target != null }
        val fallback = action.target
        val messageId = newest?.messageId ?: fallback?.messageId ?: return NotificationActionOutcome.Ignored
        // O instante da linha da caixa é um pouco depois do da mensagem: só o exato vai na marca de leitura.
        val createdAt = newest?.createdAt ?: fallback?.takeUnless { it.approximate }?.createdAt
        if (conversation != null) {
            // Um envio agendado traria a notificação de volta no meio do pedido.
            conversation.scheduled?.cancel()
            conversation.scheduled = null
            outbox.trySend { notifier.cancelConversation(accountId, id) }
        }
        return try {
            actions.markRead(id, messageId, createdAt)
            // O ChatStore também avisa; fazer aqui garante a notificação fora mesmo se ele já tinha a conversa por lida.
            onReadMark(ReadMark(id, messageId, createdAt))
            NotificationActionOutcome.Done
        } catch (e: CancellationException) {
            restore(id)
            throw e
        } catch (_: Exception) {
            restore(id)
            NotificationActionOutcome.Failed
        }
    }

    /** A notificação volta com o que a conversa guarda, sem tocar. */
    private fun restore(conversationId: String) {
        if (conversations[conversationId] != null) schedulePost(conversationId)
    }

    /**
     * Envia o texto como mensagem comum pela fila de envio da conta e o põe na notificação como "Você", sem tocar. Confere
     * de novo a permissão (ela pode ter mudado desde que a notificação saiu) e o tamanho; a resposta que não é enviada deixa
     * na notificação uma linha que diz isso, sem repetir o texto. Se a entrega falha depois, a linha passa a dizer o mesmo.
     */
    private fun reply(action: NotificationAction.Reply): NotificationActionOutcome {
        val id = action.conversationId
        val conversation = conversations[id]
        val kind = conversation?.kind ?: conversationKind(id)
        if (kind == null) {
            cancel(id)
            failPushes(id)
            return NotificationActionOutcome.Ignored
        }
        if (!actions.canReply(id, kind) || !fitsMessage(action.text)) {
            addOwnLine(id, conversation, texts.replyFailed, "reply:rejected:${clock().toEpochMilliseconds()}")
            failPushes(id)
            return NotificationActionOutcome.Rejected
        }
        val localId = actions.reply(id, action.text)
        val ownId = "reply:$localId"
        addOwnLine(id, conversation, action.text, ownId)
        scope.launch { watchDelivery(id, ownId, localId) }
        return NotificationActionOutcome.Done
    }

    private fun conversationKind(conversationId: String): ConversationKind? = when {
        directory.dm(conversationId) != null -> ConversationKind.Dm
        directory.channel(conversationId) != null -> ConversationKind.Channel
        else -> null
    }

    /** A linha do próprio usuário na notificação de [conversation]; sem ela (nada desta sessão) a notificação antiga só sai. */
    private fun addOwnLine(conversationId: String, conversation: Conversation?, text: String, ownId: String) {
        if (conversation == null) return cancel(conversationId)
        // Logo depois da linha mais nova, na ordem do servidor e não na do relógio do aparelho, que pode destoar dele.
        val at = (conversation.tracked.maxOfOrNull { it.createdUs ?: 0L } ?: 0L) + 1
        conversation.tracked += Tracked(ownId, at, null, NotificationLine(texts.you, text, clock(), fromMe = true), counted = false, target = null)
        addSorted(conversation)
        schedulePost(conversationId)
        askSelfAvatar()
    }

    /**
     * Pede a foto da própria conta, uma vez por sessão: o mesmo pedido da imagem do usuário na conversa, que costuma já
     * estar no cache. Quando chega, as notificações com resposta do usuário são trocadas sem tocar. Sem foto (a conta não
     * tem, ou o pedido falhou) o "Você" fica com a inicial.
     */
    private fun askSelfAvatar() {
        if (selfAvatarAsked) return
        selfAvatarAsked = true
        scope.launch {
            val image = try {
                avatars.ofUser(userId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } ?: return@launch
            selfAvatar = NotificationAvatar(image)
            for ((id, conversation) in conversations) {
                if (conversation.tracked.any { it.line.fromMe }) schedulePost(id)
            }
        }
    }

    private suspend fun watchDelivery(conversationId: String, ownId: String, localId: String) {
        val delivered = try {
            actions.awaitSent(localId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        if (delivered) {
            // A resposta saiu: os pushes da conversa, que ela respondeu, já não dizem nada.
            cancelPushes(conversationId)
            return
        }
        failPushes(conversationId)
        val item = conversations[conversationId]?.tracked?.firstOrNull { it.messageId == ownId } ?: return
        item.line = item.line.copy(text = texts.replyFailed)
        schedulePost(conversationId)
    }

    /**
     * Uma resposta dada pelo botão de um push não saiu: o push fica na barra, agora com o texto de falha e o campo de
     * resposta de novo livre. O push não é uma conversa que o despachante acompanha (não há linha a trocar), então quem
     * o repõe é o [notifier].
     */
    private fun failPushes(conversationId: String) {
        outbox.trySend { notifier.restoreConversation(accountId, conversationId, texts.replyFailed) }
    }

    /** Uma falha do sistema ao mostrar ou tirar uma notificação não derruba a fila; nada do conteúdo vai para o registro. */
    private suspend fun runSafely(job: suspend () -> Unit) {
        try {
            job()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private fun InboxView.rowOf(messageId: String): NotificationItem? = state.value.items.firstOrNull { it.messageId == messageId }

    companion object {
        /** Quanto se espera o `new_notification` de uma mensagem antes de dá-la por comum. */
        val ANNOUNCE_WINDOW = 1500.milliseconds

        /** Quanto se espera pela imagem de quem escreveu antes de notificar sem ela. */
        val AVATAR_WAIT = 2.seconds

        /** De quanto em quanto se olha se uma conversa direta ainda desconhecida já apareceu. */
        val DIRECTORY_POLL = 100.milliseconds

        /** Quanto se espera a leitura da caixa que vem depois do `new_notification` (ela começa cerca de 1 s depois dele). */
        val INBOX_READ_WAIT = 3.seconds

        /** O intervalo mínimo entre duas trocas da notificação de uma conversa. */
        val MIN_UPDATE_INTERVAL = 1.seconds

        /** Quantas mensagens a notificação mostra. */
        const val MAX_LINES = 5

        /** Quantas mensagens a sessão guarda de cada conversa para contar menções e saber quais já foram lidas. */
        private const val MAX_TRACKED = 50
    }
}

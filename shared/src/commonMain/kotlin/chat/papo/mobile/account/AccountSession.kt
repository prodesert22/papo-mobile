package chat.papo.mobile.account

import chat.papo.mobile.chat.DoubleTapEmojiStore
import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.media.jpegSize
import chat.papo.mobile.media.exifOrientation
import chat.papo.mobile.media.TURN_MAX_BYTES
import chat.papo.mobile.media.TURN_HEAD_BYTES
import chat.papo.mobile.media.HttpRangeFetch
import chat.papo.mobile.media.decodeTurn
import chat.papo.mobile.media.encodeTurn
import chat.papo.mobile.media.thumbnailTurnFromHead
import chat.papo.mobile.media.attachmentTurnKey
import chat.papo.mobile.media.ImageTurn
import chat.papo.mobile.media.LocalThumbnails
import app.cash.sqldelight.db.SqlDriver
import chat.papo.mobile.chat.AccessStore
import chat.papo.mobile.chat.AccountNotificationActions
import chat.papo.mobile.chat.AttachmentThumbnails
import chat.papo.mobile.chat.AuthorAvatars
import chat.papo.mobile.chat.AvatarFreshness
import chat.papo.mobile.chat.BlockList
import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.ChannelNotificationLevels
import chat.papo.mobile.chat.ChatStore
import chat.papo.mobile.chat.ConversationActions
import chat.papo.mobile.chat.ConversationDirectory
import chat.papo.mobile.chat.ConversationKind
import chat.papo.mobile.chat.Dm
import chat.papo.mobile.chat.Drafts
import chat.papo.mobile.chat.EmojiCatalog
import chat.papo.mobile.chat.EmojiMarkStore
import chat.papo.mobile.chat.ExternalAvatarClient
import chat.papo.mobile.chat.ExternalAvatars
import chat.papo.mobile.chat.MentionBadges
import chat.papo.mobile.chat.InboxPushSender
import chat.papo.mobile.chat.LastConversation
import chat.papo.mobile.chat.MessageRetention
import chat.papo.mobile.chat.PushSenderAccount
import chat.papo.mobile.chat.readableChannels
import chat.papo.mobile.chat.toItem
import chat.papo.mobile.chat.NotificationAccountInfo
import chat.papo.mobile.chat.NotificationDispatcher
import chat.papo.mobile.chat.NotificationInbox
import chat.papo.mobile.chat.NotificationPrefs
import chat.papo.mobile.chat.ProfileCache
import chat.papo.mobile.chat.RecentEmojis
import chat.papo.mobile.chat.RecentSearchFilters
import chat.papo.mobile.chat.SystemNotifications
import chat.papo.mobile.chat.WebhookAvatars
import chat.papo.mobile.chat.avatarMediaName
import chat.papo.mobile.chat.profileStamp
import chat.papo.mobile.chat.replyDelivered
import chat.papo.mobile.chat.sendAllowed
import chat.papo.mobile.core.DiagnosticLog
import chat.papo.mobile.data.api.AdminApi
import chat.papo.mobile.data.api.AuthApi
import chat.papo.mobile.data.api.ChatApi
import chat.papo.mobile.data.api.PapoClient
import chat.papo.mobile.data.api.PushApi
import chat.papo.mobile.data.db.account.AccountDb
import chat.papo.mobile.data.ws.WsClient
import chat.papo.mobile.data.ws.WsEvent
import chat.papo.mobile.media.MediaCache
import chat.papo.mobile.media.VideoPosterExtractor
import chat.papo.mobile.media.VideoPosters
import chat.papo.mobile.media.attachmentThumbKey
import chat.papo.mobile.media.guardGone
import chat.papo.mobile.push.PushRegistration
import chat.papo.mobile.push.PushTokens
import chat.papo.mobile.voice.StoredVoiceVolumes
import chat.papo.mobile.voice.VoiceVolumes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge

/** Depois de uma conferência de avatar que falhou, quanto esperar antes de tentar de novo a da mesma pessoa. */
private val AVATAR_RETRY_AFTER = 5.minutes

/** Banco e cache de mídia de uma conta, já abertos com as chaves dela. */
class AccountResources(val driver: SqlDriver, val media: MediaCache)

/** Tudo o que pertence a uma conta enquanto o app está desbloqueado. Nada é compartilhado entre contas. */
class AccountSession(
    val accountId: String,
    val userId: String,
    val client: PapoClient,
    val scope: CoroutineScope,
    resources: AccountResources,
    io: CoroutineDispatcher,
    background: CoroutineDispatcher = io,
    posterExtractor: VideoPosterExtractor? = null,
    /** Onde as notificações do sistema aparecem; nulo onde a plataforma não tem (e então a conta não notifica fora do app). */
    notifications: SystemNotifications? = null,
    /** O nome da conta nas notificações (servidor e `@usuário`), lido a cada notificação porque o rótulo pode mudar. */
    accountLabel: () -> String = { accountId },
    /** O que as notificações dizem da conta (servidor, ícone, `@usuário`), lido a cada troca como o rótulo. */
    accountInfo: () -> NotificationAccountInfo = { NotificationAccountInfo(accountId, null, accountId, multipleAccounts = false) },
    /** O token de push do aparelho; nulo onde a plataforma não tem push, e então a conta não registra o aparelho. */
    pushTokens: PushTokens? = null,
    /** O registro de push já nasce suspenso: a opção "Notificações em segundo plano" está ligada (ver [PushRegistration]). */
    pushSuspended: Boolean = false,
    /** Diagnóstico do tempo real desta conta; nulo onde a plataforma não tem um. */
    realtimeLog: DiagnosticLog? = null,
    /**
     * O cliente das imagens de avatar de CDNs fora do servidor (um só do app, de quem é o dono); nulo onde não há, e então esses
     * autores ficam com as iniciais.
     */
    externalAvatarClient: ExternalAvatarClient? = null,
    /** O tempo real desta conta; os testes põem um com a conexão sob controle. */
    val ws: WsClient = WsClient(client, scope, log = realtimeLog),
) {
    private val driver = resources.driver
    val media: MediaCache = resources.media

    /** As miniaturas que o app gera para as imagens grandes que o servidor deixou sem uma; as gerações são desta sessão. */
    val localThumbnails = LocalThumbnails(media, scope)
    val auth = AuthApi(client)
    val api = ChatApi(client)
    /** As rotas de administração do servidor desta conta; quem as mostra confere as permissões (`adminAreas`). */
    val admin = AdminApi(client, userId)
    /** Fila das capas de vídeo desta conta: uma extração por vez, pelo cliente dela. */
    val videoPosters = VideoPosters(client, posterExtractor)
    private val db = AccountDb(driver)
    /** Os emojis que a pessoa favoritou e os que ocultou no seletor; no banco cifrado da conta. */
    val emojiMarks = EmojiMarkStore(db.metaQueries, scope, io)

    /** O emoji do toque duplo só nesta conta (pode ser um do servidor); sem ele, vale o do app. */
    val doubleTapEmoji = DoubleTapEmojiStore(db.metaQueries, scope, io)
    val emojis = EmojiCatalog(api, media, db.metaQueries, scope, io, background, onFullRead = { existing ->
        emojiMarks.keepCustom(existing)
        doubleTapEmoji.keepCustom(existing)
    })
    val recentEmojis = RecentEmojis(db.metaQueries, scope, io)
    val drafts = Drafts(db.metaQueries, scope, io)
    /** A última conversa que o painel abriu nesta conta; a abertura do app volta a ela. No banco cifrado da conta. */
    val lastConversation = LastConversation(db.metaQueries, scope, io)
    /** O volume de cada pessoa nas chamadas desta conta; no banco cifrado dela, sem ir ao servidor. */
    val voiceVolumes: VoiceVolumes = StoredVoiceVolumes(db.metaQueries, scope, io)
    val recentSearches = RecentSearchFilters()
    /** O tema só deste servidor, se a conta tiver um; no banco cifrado dela. */
    val theme = ServerThemeStore(db.metaQueries, scope, io)

    /**
     * O giro que a miniatura de [attachment] (da mensagem [messageId]) precisa para ficar em pé (ver [thumbnailTurnFromHead]):
     * só um JPEG com miniatura deitada pode ser uma foto de retrato que o servidor não endireitou. Lê o começo do original
     * uma vez, pelo cliente da conta e com Range: [TURN_HEAD_BYTES] bastam na maioria das fotos; só com uma orientação de
     * retrato e o quadro com as medidas mais adiante (blocos grandes antes dele) lê até [TURN_MAX_BYTES]. A resposta fica
     * num byte no cache cifrado, com as mídias da mensagem. Uma falha não se repete por um tempo (como os avatares) e um 410
     * marca o anexo como bloqueado ([guardGone]); quem chama trata a exceção.
     */
    suspend fun thumbnailTurn(messageId: String, attachment: AttachmentDto): ImageTurn? {
        if (!attachment.mimeType.lowercase().startsWith("image/jpeg")) return null
        val width = attachment.thumbnailWidth ?: return null
        val height = attachment.thumbnailHeight ?: return null
        if (width <= height) return null
        val code = media.get(attachmentTurnKey(attachment.id), holdFailures = true) {
            guardGone(messageId, attachment.id) {
                val source = HttpRangeFetch(client, api.attachmentUrl(attachment.id))
                var head = source.fetch(0, TURN_HEAD_BYTES - 1)
                if (exifOrientation(head) in 5..8 && jpegSize(head) == null && head.size >= TURN_HEAD_BYTES) {
                    head = source.fetch(0, TURN_MAX_BYTES - 1)
                }
                // Sem as medidas até aqui a resposta é "não girar": guardada, para não baixar o começo da foto toda vez.
                byteArrayOf(encodeTurn(thumbnailTurnFromHead(head, width, height)))
            }
        } ?: return null
        return code.firstOrNull()?.let(::decodeTurn)
    }

    /** A imagem de fundo das conversas desta conta, se houver; no banco cifrado dela. */
    val chatBackground = ChatBackgroundStore(db.metaQueries.asRows(), scope, io)

    /** As preferências que o servidor guarda desta conta (tema, notificações, exibição), lidas uma vez ao abrir a sessão. */
    val settings = AccountSettings(db.metaQueries, scope, io, fetch = { auth.whoami().settings }, send = auth::updateSettings)

    /** Dono do servidor, cargos e entradas por canal desta conta; o `ChatStore` o lê e o atualiza. */
    val permissions = AccessStore(db.metaQueries, api, scope, io, server = auth::server)
    val chat = ChatStore(userId, db, api, ws, scope, io, permissions, retention = MessageRetention(db, io, media))

    /** Quando cada avatar foi visto no servidor; é o que decide se ele precisa ser pedido de novo. No banco cifrado da conta. */
    val avatarFreshness = AvatarFreshness(db.metaQueries, scope, io)
    private val avatarChecksLock = Mutex()
    private val avatarChecking = HashSet<String>()
    private val avatarCheckFailed = HashMap<String, TimeMark>()

    /**
     * O avatar de [userId] na versão que o app conhece, do servidor; null se ele não tem foto. Quem não tem foto e foi conferido há
     * menos de uma hora ([AvatarFreshness]) não é perguntado de novo. É a busca que o cache de mídia faz quando não tem a imagem.
     */
    suspend fun fetchAvatar(userId: String): ByteArray? {
        val version = chat.users.value[userId]?.avatarVersion
        if (version != null && avatarFreshness.recent(userId, version)?.none == true) return null
        val bytes = api.avatar(userId)
        if (version != null) avatarFreshness.note(userId, version, none = bytes == null)
        return bytes
    }

    /**
     * Confere com o servidor, em segundo plano, o avatar de [userId] que está na tela, se a última conferência tem uma hora ou mais
     * ([AvatarFreshness]); senão não faz nada. A foto guardada continua à vista: se a do servidor é outra, ela entra no cache com o
     * nome da próxima versão antes de a versão subir ([ChatStore.avatarReplaced]), e a tela troca sem piscar; se a pessoa tirou a
     * foto, a versão sobe e voltam as iniciais; se o pedido falha, fica a que estava, e só se tenta de novo depois de
     * [AVATAR_RETRY_AFTER]. Um pedido por vez para cada pessoa, pelo `PapoClient` da conta (regra 15).
     */
    fun revalidateAvatar(userId: String) {
        scope.launch {
            val claimed = avatarChecksLock.withLock {
                val failed = avatarCheckFailed[userId]
                when {
                    userId in avatarChecking -> false
                    failed != null && failed.elapsedNow() < AVATAR_RETRY_AFTER -> false
                    else -> avatarChecking.add(userId)
                }
            }
            if (!claimed) return@launch
            try {
                checkAvatar(userId)
            } finally {
                withContext(NonCancellable) { avatarChecksLock.withLock { avatarChecking.remove(userId) } }
            }
        }
    }

    private suspend fun checkAvatar(userId: String) {
        val version = chat.users.value[userId]?.avatarVersion ?: return
        if (avatarFreshness.recent(userId, version) != null) return
        // Sem a foto no cache, quem a mostra já a busca do servidor ([fetchAvatar]), e essa busca conta como conferência.
        val shown = media.peek(avatarMediaName(userId, version)) ?: return
        val fresh = try {
            api.avatar(userId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            avatarChecksLock.withLock { avatarCheckFailed[userId] = TimeSource.Monotonic.markNow() }
            return
        }
        avatarChecksLock.withLock { avatarCheckFailed.remove(userId) }
        settleAvatar(userId, version, fresh, shown)
    }

    /**
     * O servidor acabou de mostrar o avatar de [userId] ([fresh], null sem foto), na [version] que o app conhecia: igual ao que está
     * guardado ([shown]), só conta como conferido; diferente, entra no cache com o nome da próxima versão antes de a versão subir
     * ([ChatStore.avatarReplaced]), e a tela troca sem piscar.
     */
    private suspend fun settleAvatar(userId: String, version: Long, fresh: ByteArray?, shown: ByteArray?) {
        if (fresh?.contentEquals(shown) == true || (fresh == null && shown == null)) {
            avatarFreshness.note(userId, version, none = fresh == null)
            return
        }
        chat.avatarReplaced(userId) { next ->
            if (fresh != null) media.put(avatarMediaName(userId, next), fresh)
            avatarFreshness.note(userId, next, none = fresh == null)
        }
    }
    /**
     * Os eventos do tempo real mais os `message_delete` que o servidor não repetiu e uma leitura do histórico provou
     * ([ChatStore.reconciledDeletions]): quem guarda cópia de uma mensagem a tira dos dois do mesmo jeito.
     */
    private val messageEvents: Flow<WsEvent> = merge(ws.events, chat.reconciledDeletions)
    /** O nível de notificação que o servidor guarda por canal; é o que vale nos canais sincronizados. */
    private val channelLevels = ChannelNotificationLevels(api, db.chatQueries, userId, chat.channels, chat::reloadChannels, scope, io, chat::requestRefresh)
    /** Silêncio, supressão e nível das notificações desta conta; ficam no banco cifrado dela (o nível sincronizado, no servidor). */
    val notificationPrefs = NotificationPrefs(db.metaQueries, scope, io, channelLevels)
    /** Caixa de notificações desta conta, só em memória; as contagens de menção saem dela. */
    val inbox = NotificationInbox(userId, api, messageEvents, ws.connections, chat.readMarks, chat::storedPositions, scope)
    /** O número de menções por canal, por conversa direta e no total, já com a supressão aplicada. */
    val mentions = MentionBadges(
        userId, inbox.state, chat.dms, combine(chat.channels, chat.access) { list, access -> readableChannels(list, access, userId) },
        notificationPrefs, scope,
    )
    /** Avatares dos webhooks: um pedido ao servidor por sessão, depois o cache de mídia cifrado da conta. */
    val webhookAvatars = WebhookAvatars(api, media, scope)
    /** Avatares de autores de webhook numa CDN da lista fixa, no cache de mídia cifrado desta conta; nulo sem cliente. */
    val externalAvatars: ExternalAvatars? = externalAvatarClient?.let { ExternalAvatars(it, media) }
    /** A imagem de quem escreve: o mesmo nome e o mesmo pedido da imagem do usuário na conversa; o cache de mídia da conta a guarda cifrada. */
    private val authorAvatars = object : AuthorAvatars {
        override suspend fun ofUser(userId: String): ByteArray? {
            val user = chat.users.value[userId] ?: return null
            return media.get(avatarMediaName(userId, user.avatarVersion), holdFailures = true) { fetchAvatar(userId) }
        }

        override suspend fun ofWebhook(webhookId: String): ByteArray? = webhookAvatars.get(webhookId)

        override suspend fun ofExternal(url: String): ByteArray? = externalAvatars?.get(url)
    }

    /**
     * A miniatura de um anexo para a notificação: o mesmo nome e o mesmo pedido da miniatura na conversa, então o cache de mídia
     * cifrado da conta a guarda e a conversa a acha depois sem pedir. Uma falha não se repete por um tempo (`holdFailures`).
     */
    private val attachmentThumbnails = AttachmentThumbnails { messageId, attachmentId ->
        guardGone(messageId, attachmentId) {
            media.get(attachmentThumbKey(attachmentId), holdFailures = true) { api.attachmentThumbnail(attachmentId) }
        }
    }

    /** Onde as notificações desta conta acham as conversas e os nomes; só o que a conta pode ler. */
    private val directory = object : ConversationDirectory {
        override fun channel(id: String): Channel? = readableChannels(chat.channels.value, chat.access.value, userId).firstOrNull { it.id == id }
        override fun dm(id: String): Dm? = chat.dms.value.firstOrNull { it.id == id }
        override fun userName(id: String): String? = chat.users.value[id]?.displayName
    }

    /**
     * A conversa e o autor de um push, achados na memória desta conta, na caixa dela e no cache de imagens dela; ver
     * [PushSenderResolver]. Nulo onde a plataforma não notifica.
     */
    val pushSender: PushSenderAccount? = notifications?.let { system ->
        InboxPushSender(
            accountId, inbox, { api.notifications(userId).notifications.map { it.toItem() } }, authorAvatars, directory, accountInfo, system.texts,
            newest = { channelId -> api.messages(channelId, limit = NEWEST_FOR_PUSH).messages },
            thumbnails = attachmentThumbnails,
        )
    }

    /** O que as ações das notificações fazem nesta conta: a leitura e a fila de envio são do `ChatStore` dela. */
    private val conversationActions = object : ConversationActions {
        override fun canReply(conversationId: String, kind: ConversationKind): Boolean =
            sendAllowed(chat.access.value, userId, conversationId, isDm = kind == ConversationKind.Dm)

        override suspend fun markRead(conversationId: String, messageId: String, createdAt: String?) =
            chat.markRead(conversationId, messageId, createdAt)

        // Uma mensagem comum, sem resposta citada nem anexo: a mesma fila do compositor.
        override fun reply(conversationId: String, content: String): String = chat.enqueue(conversationId, content, null, emptyList())

        override suspend fun awaitSent(localId: String): Boolean =
            chat.outbox.map { replyDelivered(it, localId) }.filterNotNull().first()
    }

    /** Decide quais mensagens do tempo real viram notificação do sistema; só existe se a plataforma notifica. */
    private val dispatcher = notifications?.let { system ->
        NotificationDispatcher(
            accountId = accountId,
            userId = userId,
            accountLabel = accountLabel,
            account = accountInfo,
            actions = conversationActions,
            events = messageEvents,
            readMarks = chat.readMarks,
            inbox = inbox,
            prefs = notificationPrefs,
            directory = directory,
            avatars = authorAvatars,
            viewing = chat.viewingChannel,
            mentionCount = { id -> mentions.mentions.value.let { it.perChannel[id] ?: it.perDm[id] ?: 0 } },
            notifier = system.notifier,
            texts = system.texts,
            scope = scope,
            serverPrefs = { settings.config.value.notifications },
            thumbnails = attachmentThumbnails,
        )
    }

    /** Quem atende "Marcar como lida" e "Responder" das notificações desta conta; nulo onde a plataforma não notifica. */
    val notificationActions: AccountNotificationActions? get() = dispatcher
    /** O registro do aparelho para push no servidor desta conta; só existe se a plataforma tem push. */
    val push: PushRegistration? = pushTokens?.let { tokens ->
        PushRegistration(
            PushApi(client), tokens, db.metaQueries, scope, io, startSuspended = pushSuspended, hasSession = { client.cookies.get() != null },
        )
    }
    /** Quem esta conta bloqueou; a lista é desta sessão e não vale para outra conta. */
    val blocks = BlockList(api, db.chatQueries, ws.state, scope, io)
    /** Perfis lidos nesta sessão; a leitura vale enquanto a presença, o apelido e o avatar do usuário não mudam. */
    /**
     * Abrir um perfil também confere o avatar: a foto que vem nele é comparada com a guardada e, se mudou, entra no lugar dela na
     * conversa e no perfil ([settleAvatar]), mesmo dentro da hora de [AvatarFreshness].
     */
    val profiles = ProfileCache(
        api,
        media,
        scope,
        background,
        stampOf = { id -> profileStamp(chat.users.value[id], chat.presence.value[id]) },
        onAvatar = { id, version, bytes -> settleAvatar(id, version, bytes, media.peek(avatarMediaName(id, version))) },
    )

    private var started = false

    /** Liga a sincronização e o tempo real. Sem efeito se a sessão já expirou. */
    fun start() {
        if (client.cookies.get() == null) return
        if (!started) {
            started = true
            // Antes do WebSocket: o primeiro evento não pode passar sem quem o escute.
            dispatcher?.start()
            emojis.follow(ws.events)
            chat.start()
            blocks.start()
            inbox.start()
            // Uma vez por sessão: com o app indo e voltando da frente só o tempo real religa (regra 15).
            push?.start()
            settings.start()
        } else {
            ws.start()
        }
    }

    /** Desliga o tempo real (app em segundo plano). O que está no banco continua disponível. */
    fun pause() = ws.stop()

    fun close() {
        scope.cancel()
        client.close()
        runCatching { driver.close() }
    }
}

/** Quantas mensagens o pedido que acha a de um push sem texto traz: o push é da mais nova, ou de uma das últimas se outras chegaram. */
private const val NEWEST_FOR_PUSH = 5

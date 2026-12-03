package chat.papo.mobile

import chat.papo.mobile.chat.ActionVariant
import chat.papo.mobile.chat.AttachmentThumbnails
import chat.papo.mobile.chat.AuthorAvatars
import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.ChannelType
import chat.papo.mobile.chat.ConversationActions
import chat.papo.mobile.chat.ConversationDirectory
import chat.papo.mobile.chat.ConversationKind
import chat.papo.mobile.chat.ConversationNotification
import chat.papo.mobile.chat.Dm
import chat.papo.mobile.chat.InboxState
import chat.papo.mobile.chat.InboxView
import chat.papo.mobile.chat.Mute
import chat.papo.mobile.chat.NotificationAccountInfo
import chat.papo.mobile.chat.NotificationAction
import chat.papo.mobile.chat.NotificationActionOutcome
import chat.papo.mobile.chat.NotificationAvatar
import chat.papo.mobile.chat.NotificationDispatcher
import chat.papo.mobile.chat.NotificationIcon
import chat.papo.mobile.chat.NotificationItem
import chat.papo.mobile.chat.NotificationLevel
import chat.papo.mobile.chat.NotificationPrefs
import chat.papo.mobile.chat.NotificationTarget
import chat.papo.mobile.chat.PushDetail
import chat.papo.mobile.chat.PushNotification
import chat.papo.mobile.chat.ReadMark
import chat.papo.mobile.chat.SystemNotifier
import chat.papo.mobile.chat.pushTagPrefix
import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.data.api.EmbedDto
import chat.papo.mobile.data.api.ExternalAuthorDto
import chat.papo.mobile.data.db.account.AccountDb
import chat.papo.mobile.data.ws.WsEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val ANA = "u-ana"

/**
 * A decisão de notificar o sistema, sobre uma caixa e um notificador falsos e o relógio virtual. Nada aqui usa a rede:
 * a caixa falsa diz quando uma leitura "começou" e "terminou", que é o que o despachante espera dela.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NotificationDispatcherTest {
    private val me = "abcdef01-1111-4111-8111-111111111111"
    private val ana = ANA
    private val mention = "oi @mention(<@$me>) tudo bem?"
    private val window = NotificationDispatcher.ANNOUNCE_WINDOW + 1.milliseconds

    private sealed interface Call {
        data class Post(val notification: ConversationNotification) : Call
        data class Cancel(val accountId: String, val conversationId: String) : Call
    }

    /** O notificador de mentira: guarda o que foi pedido, na ordem. */
    private class FakeNotifier : SystemNotifier {
        var granted = true

        /** A plataforma mostra miniaturas agora (conteúdo visível e app desbloqueado). */
        var images = true
        val calls = ArrayList<Call>()
        val posts: List<ConversationNotification> get() = calls.filterIsInstance<Call.Post>().map { it.notification }

        override fun isPermissionGranted(): Boolean = granted
        override fun imagesAllowed(): Boolean = images
        override suspend fun post(notification: ConversationNotification) {
            calls += Call.Post(notification)
        }

        override fun cancelConversation(accountId: String, conversationId: String) {
            calls += Call.Cancel(accountId, conversationId)
        }

        /** As conversas cujos pushes foram tirados, à parte das chamadas acima. */
        val pushCancels = ArrayList<Pair<String, String>>()

        override fun cancelPushes(accountId: String, conversationId: String) {
            pushCancels += accountId to conversationId
        }

        /** As conversas repostas depois de uma resposta que não saiu, com o texto de falha que os pushes passam a mostrar. */
        val restores = ArrayList<Triple<String?, String, String?>>()

        override suspend fun postPush(push: PushNotification, variant: ActionVariant) = Unit
        override suspend fun refinePush(push: PushNotification, detail: PushDetail) = Unit
        override fun moveActionsToUnlock() = Unit

        override fun restoreConversation(accountId: String?, conversationId: String, failure: String?) {
            restores += Triple(accountId, conversationId, failure)
        }

        override fun cancelAccount(accountId: String) = Unit
        override fun removeAccount(accountId: String) = Unit
    }

    /** A caixa de mentira: as linhas e os contadores de leitura andam por quem chama. */
    private class FakeInbox : InboxView {
        val box = MutableStateFlow(InboxState(loaded = true))
        val started = MutableStateFlow(0L)
        val finished = MutableStateFlow(0L)
        override val state: StateFlow<InboxState> = box
        override val readsStarted: StateFlow<Long> = started
        override val readsFinished: StateFlow<Long> = finished

        /** Uma leitura inteira que traz [rows] (as já lidas ficam como estão). */
        fun read(vararg rows: NotificationItem) {
            started.value += 1
            box.value = box.value.copy(items = rows.toList())
            finished.value += 1
        }
    }

    private class Directory : ConversationDirectory {
        val channels = HashMap<String, Channel>()
        val dms = HashMap<String, Dm>()
        val names = HashMap<String, String>()
        val usernames = HashMap<String, String>()

        /** O canal que faz a consulta falhar, como uma plataforma ou um conteúdo que dá erro. */
        var failOn: String? = null
        override fun channel(id: String): Channel? {
            check(id != failOn) { "falha de mentira" }
            return channels[id]
        }
        override fun dm(id: String): Dm? = dms[id]
        override fun userName(id: String): String? = names[id]
        override fun username(id: String): String? = usernames[id]
    }

    /** As imagens de mentira: o que cada pedido pediu, quanto demora e se falha. */
    private class FakeAvatars : AuthorAvatars {
        val users = HashMap<String, ByteArray>()
        val webhooks = HashMap<String, ByteArray>()
        val externals = HashMap<String, ByteArray>()
        val requests = ArrayList<String>()
        var wait = Duration.ZERO
        var failure: Exception? = null

        override suspend fun ofUser(userId: String): ByteArray? {
            requests += "user:$userId"
            return answer(users[userId])
        }

        override suspend fun ofWebhook(webhookId: String): ByteArray? {
            requests += "webhook:$webhookId"
            return answer(webhooks[webhookId])
        }

        override suspend fun ofExternal(url: String): ByteArray? {
            requests += "external:$url"
            return answer(externals[url])
        }

        private suspend fun answer(image: ByteArray?): ByteArray? {
            delay(wait)
            failure?.let { throw it }
            return image
        }
    }

    /** As miniaturas de mentira: o que cada pedido pediu, quanto demora e se falha. */
    private class FakeThumbnails : AttachmentThumbnails {
        val images = HashMap<String, ByteArray>()
        val requests = ArrayList<String>()
        var wait = Duration.ZERO
        var failure: Exception? = null

        override suspend fun of(messageId: String, attachmentId: String): ByteArray? {
            requests += "$messageId/$attachmentId"
            delay(wait)
            failure?.let { throw it }
            return images[attachmentId]
        }
    }

    /** O que a conta faz por uma ação: guarda os pedidos, e cada resposta e leitura pode ser prendida ou falhar. */
    private class FakeActions : ConversationActions {
        /** As conversas em que a conta pode responder com certeza. */
        val replyable = hashSetOf("c1", "d1")
        val reads = ArrayList<Triple<String, String, String?>>()
        val replies = ArrayList<Pair<String, String>>()
        var readFailure: Exception? = null

        /** Enquanto houver, a leitura espera por ele: o pedido está no ar. */
        var readGate: CompletableDeferred<Unit>? = null
        private val outcomes = HashMap<String, CompletableDeferred<Boolean>>()

        override fun canReply(conversationId: String, kind: ConversationKind): Boolean = conversationId in replyable

        override suspend fun markRead(conversationId: String, messageId: String, createdAt: String?) {
            reads += Triple(conversationId, messageId, createdAt)
            readGate?.await()
            readFailure?.let { throw it }
        }

        override fun reply(conversationId: String, content: String): String {
            replies += conversationId to content
            return "local-${replies.size}"
        }

        override suspend fun awaitSent(localId: String): Boolean = outcome(localId).await()

        /** Diz como terminou o envio de [localId]. */
        fun finish(localId: String, delivered: Boolean) = outcome(localId).complete(delivered)

        private fun outcome(localId: String) = outcomes.getOrPut(localId) { CompletableDeferred() }
    }

    private class Fixture(scope: TestScope, db: AccountDb, val accountId: String, val me: String, val notifier: FakeNotifier) {
        val events = MutableSharedFlow<WsEvent>(extraBufferCapacity = 64)
        val marks = MutableSharedFlow<ReadMark>(extraBufferCapacity = 64)
        val inbox = FakeInbox()
        val directory = Directory()
        val avatars = FakeAvatars()
        val thumbnails = FakeThumbnails()
        val actions = FakeActions()
        val memory = RecordingMemory()
        val viewing = MutableStateFlow<String?>(null)
        var unread = HashMap<String, Int>()
        var account = NotificationAccountInfo("Servidor", serverIcon = null, username = "eu", multipleAccounts = false)
        var label = "Servidor · @eu"
        val prefs = NotificationPrefs(db.metaQueries, scope.backgroundScope, StandardTestDispatcher(scope.testScheduler)) {
            Instant.fromEpochMilliseconds(1_700_000_000_000) + scope.testScheduler.currentTime.milliseconds
        }
        val dispatcher = NotificationDispatcher(
            accountId = accountId,
            userId = me,
            accountLabel = { label },
            account = { account },
            actions = actions,
            events = events,
            readMarks = marks,
            inbox = inbox,
            prefs = prefs,
            directory = directory,
            avatars = avatars,
            viewing = viewing,
            mentionCount = { unread[it] ?: 0 },
            notifier = notifier,
            texts = testTexts(),
            thumbnails = thumbnails,
            scope = scope.backgroundScope,
            timeSource = scope.testScheduler.timeSource,
            clock = { Instant.fromEpochMilliseconds(1_800_000_000_000) + scope.testScheduler.currentTime.milliseconds },
            memory = memory,
        )

        init {
            directory.channels["c1"] = Channel("c1", "geral", ChannelType.Text, 0, null, null, null, null, null, null, null, null)
            directory.dms["d1"] = Dm("d1", ANA, null, null, null, 0)
            directory.names[ANA] = "Ana"
            directory.usernames[ANA] = "ana"
        }

        fun send(event: WsEvent) {
            events.tryEmit(event)
        }
    }

    private fun TestScope.fixture(accountId: String = "conta-a", notifier: FakeNotifier = FakeNotifier(), me: String = this@NotificationDispatcherTest.me): Fixture {
        val f = Fixture(this, AccountDb(TestResources.driver()), accountId, me, notifier)
        f.dispatcher.start()
        runCurrent()
        return f
    }

    private fun message(
        id: String,
        channel: String = "c1",
        author: String? = ana,
        content: String? = "oi",
        attachments: List<AttachmentDto> = emptyList(),
        at: String = "2026-01-01T10:00:00Z",
        external: ExternalAuthorDto? = null,
        webhook: String? = null,
    ) = WsEvent.MessageCreated(id, channel, author, webhook, external, content, null, attachments, at)

    private fun announce(messageId: String) = WsEvent.NewNotification("n-$messageId", ana, messageId, "oi")

    private fun row(messageId: String, channel: String = "c1", content: String = "oi", read: Boolean = false) = NotificationItem(
        "n-$messageId", messageId, channel, ana, null, null, content, read, "2026-01-01T10:00:01Z",
    )

    // Menção

    @Test
    fun mencaoNoTextoNotificaNaHoraSemEsperar() = runTest {
        val f = fixture()

        f.send(message("m1", content = mention))
        runCurrent()

        val post = f.notifier.posts.single()
        assertEquals("conta-a", post.accountId)
        assertEquals("c1", post.conversationId)
        assertEquals(ConversationKind.Channel, post.kind)
        assertEquals("geral", post.title)
        assertEquals("Servidor · @eu", post.accountLabel)
        assertEquals(1, post.mentionCount)
        assertEquals("Ana", post.messages.single().author)
        assertEquals("oi @usuário tudo bem?", post.messages.single().text)
        assertEquals(false, post.target.approximate)
        assertEquals("m1", post.target.messageId)
    }

    @Test
    fun mencaoNotificaComOCanalSilenciadoEComONivelDoServidorEmSoMencoes() = runTest {
        val f = fixture()
        f.prefs.updateChannel("c1") { it.copy(mute = Mute(null)) }
        f.prefs.updateServer { it.copy(mute = Mute(null)) }

        f.send(message("m1", content = mention))
        runCurrent()

        assertEquals(1, f.notifier.posts.size)
    }

    @Test
    fun mencaoComONivelNadaNaoNotificaENemEspera() = runTest {
        val f = fixture()
        f.prefs.updateServer { it.copy(sync = false, level = NotificationLevel.Nothing) }

        f.send(message("m1", content = mention))
        runCurrent()
        advanceTimeBy(10_000)
        runCurrent()

        assertTrue(f.notifier.calls.isEmpty())
    }

    @Test
    fun mencaoSuprimidaNaoNotifica() = runTest {
        val f = fixture()
        f.prefs.updateServer { it.copy(suppressMentions = true) }

        f.send(message("m1", content = mention))
        runCurrent()

        assertTrue(f.notifier.posts.isEmpty())
    }

    @Test
    fun mencaoAOutraPessoaNaoEMencaoMinha() = runTest {
        val f = fixture()

        f.send(message("m1", content = "oi @mention(<@12345678-1111-4111-8111-111111111111>)"))
        runCurrent()
        advanceTimeBy(window)
        runCurrent()

        assertTrue(f.notifier.posts.isEmpty())
    }

    // Resposta e @everyone, pelo que o servidor diz na linha da caixa

    @Test
    fun respostaPelaLinhaDaCaixaNotificaEGuardaOInstanteDaLinhaParaAbrirAMensagem() = runTest {
        val f = fixture()

        f.send(message("m1", content = "concordo"))
        f.send(announce("m1"))
        runCurrent()
        assertTrue(f.notifier.posts.isEmpty(), "ainda espera a leitura da caixa")
        f.inbox.read(row("m1", content = "concordo"))
        runCurrent()

        val post = f.notifier.posts.single()
        assertEquals(1, post.mentionCount)
        assertEquals(true, post.target.approximate)
        assertEquals("2026-01-01T10:00:01Z", post.target.createdAt)
    }

    @Test
    fun everyoneNotificaMasSuprimidoNao() = runTest {
        val f = fixture()
        f.send(message("m1", content = "aviso @everyone"))
        f.send(announce("m1"))
        runCurrent()
        f.inbox.read(row("m1", content = "aviso @everyone"))
        runCurrent()
        assertEquals(1, f.notifier.posts.size)

        f.prefs.updateServer { it.copy(suppressEveryone = true) }
        f.send(message("m2", content = "aviso @everyone"))
        f.send(announce("m2"))
        runCurrent()
        f.inbox.read(row("m2", content = "aviso @everyone"), row("m1", content = "aviso @everyone"))
        runCurrent()
        advanceTimeBy(5_000)
        runCurrent()

        assertEquals(1, f.notifier.posts.size, "o segundo @everyone foi suprimido")
    }

    @Test
    fun linhaJaPresenteNaCaixaDecideSemEsperar() = runTest {
        val f = fixture()
        f.inbox.read(row("m1", content = "concordo"))

        f.send(message("m1", content = "concordo"))
        runCurrent()

        assertEquals(1, f.notifier.posts.size)
    }

    // Mensagem comum

    @Test
    fun mensagemComumNaoNotificaComSoMencoes() = runTest {
        val f = fixture()

        f.send(message("m1"))
        runCurrent()
        advanceTimeBy(window)
        runCurrent()

        assertTrue(f.notifier.posts.isEmpty())
    }

    @Test
    fun mensagemComumNotificaComNivelTodasSoDoAparelhoDepoisDaJanela() = runTest {
        val f = fixture()
        f.prefs.updateChannel("c1") { it.copy(sync = false, level = NotificationLevel.All) }

        f.send(message("m1"))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.ANNOUNCE_WINDOW - 100.milliseconds)
        runCurrent()
        assertTrue(f.notifier.posts.isEmpty(), "dentro da janela ainda espera o new_notification")
        advanceTimeBy(200.milliseconds)
        runCurrent()

        val post = f.notifier.posts.single()
        assertEquals(0, post.mentionCount, "mensagem comum não conta como menção")
        assertEquals(false, post.target.approximate)
    }

    @Test
    fun mensagemComumComCanalSilenciadoNaoNotificaMesmoComTodas() = runTest {
        val f = fixture()
        f.prefs.updateChannel("c1") { it.copy(sync = false, level = NotificationLevel.All, mute = Mute(null)) }

        f.send(message("m1"))
        runCurrent()
        advanceTimeBy(window)
        runCurrent()

        assertTrue(f.notifier.posts.isEmpty())
    }

    @Test
    fun newNotificationEfemeroSemLinhaViraMensagemComum() = runTest {
        val f = fixture()
        f.prefs.updateChannel("c1") { it.copy(sync = false, level = NotificationLevel.All) }

        f.send(message("m1"))
        f.send(announce("m1"))
        runCurrent()
        f.inbox.read() // a leitura que veio depois do evento não tem a linha: o id era efêmero
        runCurrent()

        val post = f.notifier.posts.single()
        assertEquals(0, post.mentionCount)
    }

    @Test
    fun newNotificationEfemeroSemLinhaNaoNotificaComSoMencoes() = runTest {
        val f = fixture()

        f.send(message("m1"))
        f.send(announce("m1"))
        runCurrent()
        f.inbox.read()
        runCurrent()
        advanceTimeBy(window)
        runCurrent()

        assertTrue(f.notifier.posts.isEmpty())
    }

    @Test
    fun leituraDaCaixaQueNuncaTerminaTemLimiteEAMensagemViraComum() = runTest {
        val f = fixture()
        f.prefs.updateChannel("c1") { it.copy(sync = false, level = NotificationLevel.All) }

        f.send(message("m1"))
        f.send(announce("m1"))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.INBOX_READ_WAIT - 1.milliseconds)
        runCurrent()
        assertTrue(f.notifier.posts.isEmpty())
        advanceTimeBy(2.milliseconds)
        runCurrent()

        assertEquals(1, f.notifier.posts.size)
    }

    @Test
    fun leituraQueJaEstavaEmAndamentoNaoServeParaOEvento() = runTest {
        val f = fixture()
        f.prefs.updateChannel("c1") { it.copy(sync = false, level = NotificationLevel.All) }
        f.inbox.started.value = 1 // uma leitura começou antes do evento

        f.send(message("m1", content = "concordo"))
        f.send(announce("m1"))
        runCurrent()
        f.inbox.finished.value = 1 // ela termina sem a linha, que o servidor criou depois de a pedir
        runCurrent()
        assertTrue(f.notifier.posts.isEmpty(), "espera a leitura seguinte")
        f.inbox.read(row("m1", content = "concordo")) // começa a 2, termina a 2
        runCurrent()

        assertEquals(1, f.notifier.posts.single().mentionCount)
    }

    // Quem não notifica

    @Test
    fun minhaMensagemNaoNotifica() = runTest {
        val f = fixture()

        f.send(message("m1", author = me, content = mention))
        runCurrent()
        advanceTimeBy(window)
        runCurrent()

        assertTrue(f.notifier.calls.isEmpty())
    }

    @Test
    fun conversaAbertaNaoNotifica() = runTest {
        val f = fixture()
        f.viewing.value = "c1"
        runCurrent()
        f.notifier.calls.clear()

        f.send(message("m1", content = mention))
        runCurrent()

        assertTrue(f.notifier.posts.isEmpty())
    }

    @Test
    fun conversaAbertaDuranteAEsperaCancelaANotificacao() = runTest {
        val f = fixture()
        f.send(message("m1", content = "concordo"))
        f.send(announce("m1"))
        runCurrent()

        f.viewing.value = "c1"
        runCurrent()
        f.inbox.read(row("m1", content = "concordo"))
        runCurrent()

        assertTrue(f.notifier.posts.isEmpty())
    }

    @Test
    fun canalQueAContaNaoLeNaoNotifica() = runTest {
        val f = fixture()
        f.directory.channels.remove("c1")

        f.send(message("m1", content = mention))
        runCurrent()

        assertTrue(f.notifier.posts.isEmpty())
    }

    @Test
    fun semPermissaoDoSistemaNaoNotificaENemEspera() = runTest {
        val f = fixture()
        f.notifier.granted = false

        f.send(message("m1", content = mention))
        runCurrent()

        assertTrue(f.notifier.posts.isEmpty())
    }

    @Test
    fun mensagemApagadaDuranteAEsperaNaoNotifica() = runTest {
        val f = fixture()
        f.send(message("m1", content = "concordo"))
        f.send(announce("m1"))
        runCurrent()

        f.send(WsEvent.MessageDeleted("m1", "c1"))
        runCurrent()
        f.inbox.read(row("m1", content = "concordo"))
        runCurrent()

        assertTrue(f.notifier.posts.isEmpty())
    }

    // Conversa direta

    @Test
    fun mensagemDiretaNotificaNaHoraComONomeDaPessoaNoTitulo() = runTest {
        val f = fixture()
        f.unread["d1"] = 2

        f.send(message("m1", channel = "d1"))
        runCurrent()

        val post = f.notifier.posts.single()
        assertEquals(ConversationKind.Dm, post.kind)
        assertEquals("Ana", post.title)
        assertEquals(2, post.mentionCount)
    }

    @Test
    fun conversaDiretaSilenciadaNaoNotifica() = runTest {
        val f = fixture()
        f.prefs.updateDm("d1") { it.copy(mute = Mute(null)) }

        f.send(message("m1", channel = "d1"))
        runCurrent()

        assertTrue(f.notifier.posts.isEmpty())
    }

    @Test
    fun silenciarOServidorNaoCalaAConversaDireta() = runTest {
        val f = fixture()
        f.prefs.updateServer { it.copy(sync = false, mute = Mute(null), level = NotificationLevel.Nothing) }

        f.send(message("m1", channel = "d1"))
        runCurrent()

        assertEquals(1, f.notifier.posts.size)
    }

    @Test
    fun conversaDiretaAbertaNaoNotifica() = runTest {
        val f = fixture()
        f.viewing.value = "d1"
        runCurrent()

        f.send(message("m1", channel = "d1"))
        runCurrent()

        assertTrue(f.notifier.posts.isEmpty())
    }

    @Test
    fun conversaDiretaQueSoApareceDepoisDaMensagemNotifica() = runTest {
        // Uma conversa direta fechada volta com o `dm_update`, que o servidor manda depois do `message`.
        val f = fixture()

        f.send(message("m1", channel = "d3"))
        runCurrent()
        assertTrue(f.notifier.posts.isEmpty())

        advanceTimeBy(300)
        f.directory.dms["d3"] = Dm("d3", ANA, null, null, null, 0)
        advanceTimeBy(200)
        runCurrent()

        assertEquals(ConversationKind.Dm, f.notifier.posts.single().kind)
    }

    @Test
    fun conversaQueNuncaApareceNaoNotifica() = runTest {
        val f = fixture()

        f.send(message("m1", channel = "x9"))
        advanceTimeBy(5_000)
        runCurrent()

        assertTrue(f.notifier.posts.isEmpty())
    }

    @Test
    fun conversaDiretaDeUsuarioDesconhecidoUsaONomeGenerico() = runTest {
        val f = fixture()
        f.directory.dms["d2"] = Dm("d2", "u-novo", null, null, null, 0)

        f.send(message("m1", channel = "d2", author = "u-novo"))
        runCurrent()

        assertEquals("usuário", f.notifier.posts.single().title)
    }

    // Texto

    @Test
    fun mensagemSoComAnexoViraAnexoENuncaMostraONomeDoArquivo() = runTest {
        val f = fixture()
        val sensivel = AttachmentDto(id = "a1", fileName = "segredo.png", mimeType = "image/png", moderationStatus = "sensitive")

        f.send(message("m1", channel = "d1", content = null, attachments = listOf(sensivel)))
        runCurrent()

        assertEquals("Anexo", f.notifier.posts.single().messages.single().text)
    }

    @Test
    fun mencaoNoTextoViraONomeDeExibicaoEOMarkdownSai() = runTest {
        val f = fixture()
        f.directory.names[me] = "Eu Mesmo"

        f.send(message("m1", content = "**oi** @mention(<@$me>), veja [isto](https://exemplo.test)"))
        runCurrent()

        assertEquals("oi @Eu Mesmo, veja isto", f.notifier.posts.single().messages.single().text)
    }

    @Test
    fun autorDeWebhookUsaONomeExterno() = runTest {
        val f = fixture()

        f.send(message("m1", channel = "d1", author = null, external = ExternalAuthorDto(name = "Robô")))
        runCurrent()

        assertEquals("Robô", f.notifier.posts.single().messages.single().author)
    }

    @Test
    fun umaFalhaNaDecisaoNaoDerrubaAsMensagensSeguintes() = runTest {
        val f = fixture()
        f.directory.channels["c2"] = Channel("c2", "outro", ChannelType.Text, 0, null, null, null, null, null, null, null, null)
        f.directory.failOn = "c2"

        f.send(message("m1", channel = "c2", content = mention))
        runCurrent()
        f.send(message("m2", channel = "c1", content = mention))
        runCurrent()

        assertEquals(listOf("c1"), f.notifier.posts.map { it.conversationId })
    }

    @Test
    fun asLinhasSaemNaOrdemDeEnvioMesmoQuandoADecisaoFoiOutra() = runTest {
        val f = fixture()
        f.prefs.updateChannel("c1") { it.copy(sync = false, level = NotificationLevel.All) }

        // A primeira espera a janela da caixa; a segunda é uma menção no texto e decide na hora.
        f.send(message("m1", content = "primeira", at = "2026-01-01T10:00:00Z"))
        f.send(message("m2", content = mention, at = "2026-01-01T10:00:01Z"))
        runCurrent()
        advanceTimeBy(window)
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        val last = f.notifier.posts.last()
        assertEquals(listOf("primeira", "oi @usuário tudo bem?"), last.messages.map { it.text })
        assertEquals("m2", last.target.messageId)
    }

    // Atualização: várias mensagens, no máximo uma troca por segundo

    @Test
    fun duasMensagensNoMesmoSegundoViramUmaTrocaSoComAsDuas() = runTest {
        val f = fixture()

        f.send(message("m1", channel = "d1", content = "um"))
        runCurrent()
        advanceTimeBy(300.milliseconds)
        f.send(message("m2", channel = "d1", content = "dois", at = "2026-01-01T10:00:02Z"))
        runCurrent()
        assertEquals(1, f.notifier.posts.size, "a troca espera o intervalo")
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        assertEquals(2, f.notifier.posts.size)
        assertEquals(listOf("um", "dois"), f.notifier.posts.last().messages.map { it.text })
        assertEquals("m2", f.notifier.posts.last().target.messageId)
    }

    @Test
    fun cadaLinhaDaNotificacaoLevaOIdDaMensagemParaOPushSaberQueElaJaFoiAvisada() = runTest {
        val f = fixture()

        f.send(message("m1", channel = "d1", content = "um"))
        runCurrent()
        advanceTimeBy(300.milliseconds)
        f.send(message("m2", channel = "d1", content = "dois", at = "2026-01-01T10:00:02Z"))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        assertEquals(listOf("m1", "m2"), f.notifier.posts.last().messages.map { it.messageId })
    }

    @Test
    fun aMesmaMensagemEntregueDeNovoNaoViraOutraLinhaNemTocaDeNovo() = runTest {
        val f = fixture()
        f.send(message("m1", channel = "d1", content = "um"))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()
        val posts = f.notifier.posts.size

        // O WebSocket que chega depois de um push que já pôs a mensagem na notificação traz a mesma mensagem.
        f.send(message("m1", channel = "d1", content = "um"))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        assertEquals(posts, f.notifier.posts.size, "nada novo a mostrar")
        assertEquals(listOf("m1"), f.notifier.posts.last().messages.map { it.messageId })
    }

    @Test
    fun aNotificacaoLevaSoAsUltimasMensagens() = runTest {
        val f = fixture()

        for (n in 1..7) {
            f.send(message("m$n", channel = "d1", content = "msg $n"))
            runCurrent()
            advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
            runCurrent()
        }

        assertEquals((3..7).map { "msg $it" }, f.notifier.posts.last().messages.map { it.text })
        assertEquals(7, f.notifier.posts.last().mentionCount)
    }

    @Test
    fun oRotuloDaContaVaiComACadaTroca() = runTest {
        val f = fixture()
        f.send(message("m1", channel = "d1"))
        runCurrent()

        f.label = "Outro nome · @eu"
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        f.send(message("m2", channel = "d1"))
        runCurrent()

        assertEquals("Outro nome · @eu", f.notifier.posts.last().accountLabel)
    }

    @Test
    fun amesmaMensagemDuasVezesNaoRepeteALinha() = runTest {
        val f = fixture()

        f.send(message("m1", channel = "d1"))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        f.send(message("m1", channel = "d1"))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        assertEquals(1, f.notifier.posts.size)
        assertEquals(1, f.notifier.posts.single().messages.size)
    }

    // Tirar ou trocar a notificação

    @Test
    fun abrirAConversaTiraANotificacaoMesmoSemNadaGuardado() = runTest {
        val f = fixture()

        f.viewing.value = "c1"
        runCurrent()

        assertEquals(listOf<Call>(Call.Cancel("conta-a", "c1")), f.notifier.calls)
    }

    @Test
    fun leituraAteAUltimaMensagemTiraANotificacao() = runTest {
        val f = fixture()
        f.send(message("m1", channel = "d1"))
        runCurrent()

        f.marks.tryEmit(ReadMark("d1", "m1", "2026-01-01T10:00:00Z"))
        runCurrent()

        assertEquals(Call.Cancel("conta-a", "d1"), f.notifier.calls.last())
    }

    @Test
    fun leituraDeUmaMensagemMaisAntigaTrocaANotificacaoSoComAsNovas() = runTest {
        val f = fixture()
        f.send(message("m1", channel = "d1", content = "velha", at = "2026-01-01T10:00:00Z"))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        f.send(message("m2", channel = "d1", content = "nova", at = "2026-01-01T10:05:00Z"))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        f.marks.tryEmit(ReadMark("d1", "m1", "2026-01-01T10:00:00Z"))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        val last = f.notifier.posts.last()
        assertEquals(listOf("nova"), last.messages.map { it.text })
        assertFalse(f.notifier.calls.any { it is Call.Cancel })
    }

    @Test
    fun cadaLeituraTiraOsPushesDaConversaMesmoSobrandoMensagemNaNotificacaoDoApp() = runTest {
        val f = fixture()
        f.send(message("m1", channel = "d1", content = "velha", at = "2026-01-01T10:00:00Z"))
        f.send(message("m2", channel = "d1", content = "nova", at = "2026-01-01T10:05:00Z"))
        runCurrent()

        f.marks.tryEmit(ReadMark("d1", "m1", "2026-01-01T10:00:00Z"))
        runCurrent()
        f.marks.tryEmit(ReadMark("c1", "m9", null))
        runCurrent()

        assertEquals(listOf("conta-a" to "d1", "conta-a" to "c1"), f.notifier.pushCancels)
    }

    @Test
    fun abrirAConversaTiraOsPushesDela() = runTest {
        val f = fixture()

        f.viewing.value = "c1"
        runCurrent()

        assertEquals(listOf("conta-a" to "c1"), f.notifier.pushCancels)
    }

    @Test
    fun aMarcaDoPushDeUmaConversaComecaPeloCanal() {
        assertEquals("papo:c1:", pushTagPrefix("c1"))
        assertTrue("papo:c1:m1".startsWith(pushTagPrefix("c1")))
        assertFalse("papo:c10:m1".startsWith(pushTagPrefix("c1")))
    }

    @Test
    fun leituraDeCanalSemNadaGuardadoDestaSessaoTiraANotificacaoAntiga() = runTest {
        val f = fixture()

        f.marks.tryEmit(ReadMark("c1", "m9", null))
        runCurrent()

        assertEquals(listOf<Call>(Call.Cancel("conta-a", "c1")), f.notifier.calls)
    }

    @Test
    fun leituraSemInstanteSoCobreAPropriaMensagem() = runTest {
        val f = fixture()
        f.send(message("m1", channel = "d1", content = "um"))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        f.send(message("m2", channel = "d1", content = "dois", at = "2026-01-01T10:05:00Z"))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        f.marks.tryEmit(ReadMark("d1", "m2", null))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        assertEquals(listOf("um"), f.notifier.posts.last().messages.map { it.text })
    }

    @Test
    fun apagarAMensagemTiraANotificacaoQuandoEraAUnica() = runTest {
        val f = fixture()
        f.send(message("m1", channel = "d1"))
        runCurrent()

        f.send(WsEvent.MessageDeleted("m1", "d1"))
        runCurrent()

        assertEquals(Call.Cancel("conta-a", "d1"), f.notifier.calls.last())
    }

    @Test
    fun apagarUmaMensagemDeOutraConversaNaoMexe() = runTest {
        val f = fixture()
        f.send(message("m1", channel = "d1"))
        runCurrent()
        val before = f.notifier.calls.size

        f.send(WsEvent.MessageDeleted("m1", "c1"))
        f.send(WsEvent.MessageDeleted("m-outra", "d1"))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        assertEquals(before, f.notifier.calls.size)
    }

    @Test
    fun caixaMarcadaComoLidaTiraANotificacao() = runTest {
        val f = fixture()
        f.send(message("m1", content = "concordo"))
        f.send(announce("m1"))
        runCurrent()
        f.inbox.read(row("m1", content = "concordo"))
        runCurrent()
        assertEquals(1, f.notifier.posts.size)

        f.inbox.box.value = f.inbox.box.value.copy(items = listOf(row("m1", content = "concordo", read = true)))
        runCurrent()

        assertEquals(Call.Cancel("conta-a", "c1"), f.notifier.calls.last())
    }

    @Test
    fun caixaLidaDeOutraMensagemNaoMexeNaNotificacao() = runTest {
        val f = fixture()
        f.send(message("m1", channel = "d1"))
        runCurrent()
        val before = f.notifier.calls.size

        f.inbox.box.value = f.inbox.box.value.copy(items = listOf(row("m-outra", channel = "d1", read = true)))
        runCurrent()

        assertEquals(before, f.notifier.calls.size)
    }

    @Test
    fun cancelamentoDepoisDeUmaTrocaPendenteNaoDeixaANotificacaoVoltar() = runTest {
        val f = fixture()
        f.send(message("m1", channel = "d1"))
        runCurrent()
        f.send(message("m2", channel = "d1", at = "2026-01-01T10:01:00Z"))
        runCurrent() // a troca da segunda ficou para daqui a 1 s

        f.viewing.value = "d1"
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL * 3)
        runCurrent()

        assertEquals(1, f.notifier.posts.size)
        assertEquals(Call.Cancel("conta-a", "d1"), f.notifier.calls.last())
    }

    // Contas separadas

    @Test
    fun duasContasDoMesmoServidorFicamSeparadas() = runTest {
        val notifier = FakeNotifier()
        val a = fixture("conta-a", notifier)
        val b = fixture("conta-b", notifier, me = "fedcba98-2222-4222-8222-222222222222")

        // O mesmo id de canal nas duas: só a conta que recebeu o evento notifica.
        a.send(message("m1", content = mention))
        runCurrent()
        assertEquals(listOf("conta-a"), notifier.posts.map { it.accountId })

        // A menção a uma conta não é menção à outra.
        b.send(message("m2", content = mention))
        runCurrent()
        advanceTimeBy(window)
        runCurrent()
        assertEquals(listOf("conta-a"), notifier.posts.map { it.accountId })

        // Abrir o canal numa conta só tira a notificação dela.
        a.viewing.value = "c1"
        runCurrent()
        assertEquals(Call.Cancel("conta-a", "c1"), notifier.calls.last())
        assertTrue(notifier.calls.none { it is Call.Cancel && it.accountId == "conta-b" })
    }

    @Test
    fun comecarDuasVezesNaoDuplicaAsNotificacoes() = runTest {
        val f = fixture()
        f.dispatcher.start()
        runCurrent()

        f.send(message("m1", channel = "d1"))
        runCurrent()

        assertEquals(1, f.notifier.posts.size)
    }

    // Imagem de quem escreveu

    private val image = byteArrayOf(1, 2, 3)
    private val discordAvatar = "https://cdn.discordapp.com/avatars/123456789012345678/0123456789abcdef0123456789abcdef.png"

    @Test
    fun mensagemDeUsuarioLevaAImagemDele() = runTest {
        val f = fixture()
        f.avatars.users[ana] = image

        f.send(message("m1", content = mention))
        runCurrent()

        val line = f.notifier.posts.single().messages.single()
        assertEquals(NotificationAvatar(image), line.avatar)
        assertEquals("u:$ana", line.authorKey)
        assertEquals(listOf("user:$ana"), f.avatars.requests)
    }

    @Test
    fun conversaDiretaLevaAImagemDeQuemEscreveu() = runTest {
        val f = fixture()
        f.avatars.users[ana] = image

        f.send(message("m1", channel = "d1"))
        runCurrent()

        assertEquals(NotificationAvatar(image), f.notifier.posts.single().messages.single().avatar)
    }

    @Test
    fun mensagemDeWebhookLevaAImagemDoWebhookPeloCaminhoDoServidor() = runTest {
        val f = fixture()
        f.avatars.webhooks["wh-1"] = image

        f.send(message("m1", author = null, content = mention, webhook = "wh-1", external = ExternalAuthorDto("Robô", "/webhooks/wh-1/avatar")))
        runCurrent()

        val line = f.notifier.posts.single().messages.single()
        assertEquals("Robô", line.author)
        assertEquals(NotificationAvatar(image), line.avatar)
        assertEquals("w:wh-1/Robô", line.authorKey)
        assertEquals(listOf("webhook:wh-1"), f.avatars.requests)
    }

    @Test
    fun mensagemDeWebhookComImagemNaCdnDaListaLevaAImagemDela() = runTest {
        val f = fixture()
        f.avatars.externals["$discordAvatar?size=128"] = image

        f.send(message("m1", author = null, content = mention, webhook = "wh-1", external = ExternalAuthorDto("Robô", "$discordAvatar?size=128")))
        runCurrent()

        val line = f.notifier.posts.single().messages.single()
        assertEquals(NotificationAvatar(image), line.avatar)
        assertEquals("w:wh-1/Robô", line.authorKey)
        // O pedido leva o endereço já conferido, o mesmo que dá nome à imagem no cache.
        assertEquals(listOf("external:$discordAvatar?size=128"), f.avatars.requests)
    }

    @Test
    fun webhookComImagemNaCdnDaListaMasSemRespostaNotificaComAInicial() = runTest {
        val f = fixture()
        f.avatars.failure = java.io.IOException("sem rede")

        f.send(message("m1", author = null, content = mention, webhook = "wh-1", external = ExternalAuthorDto("Robô", discordAvatar)))
        runCurrent()

        assertNull(f.notifier.posts.single().messages.single().avatar)
        assertEquals(listOf("external:$discordAvatar"), f.avatars.requests)
    }

    @Test
    fun webhookComEnderecoDeTerceiroNaoPedeImagemENotificaNaHoraSemElaEmRelogioParado() = runTest {
        val f = fixture()
        f.avatars.webhooks["wh-1"] = image
        f.avatars.wait = 10.seconds

        f.send(message("m1", author = null, content = mention, webhook = "wh-1", external = ExternalAuthorDto("Robô", "https://outro.site/a.png")))
        runCurrent()

        assertNull(f.notifier.posts.single().messages.single().avatar)
        assertTrue(f.avatars.requests.isEmpty())
    }

    @Test
    fun webhookComCaminhoDeOutroWebhookOuSemEnderecoNaoPedeImagem() = runTest {
        val f = fixture()

        f.send(message("m1", author = null, content = mention, webhook = "wh-1", external = ExternalAuthorDto("Robô", "/webhooks/wh-2/avatar")))
        f.send(message("m2", author = null, content = mention, webhook = "wh-1", external = ExternalAuthorDto("Robô", null), at = "2026-01-01T10:00:01Z"))
        f.send(message("m3", author = null, content = mention, webhook = "wh-1", external = null, at = "2026-01-01T10:00:02Z"))
        runCurrent()
        advanceTimeBy(window)
        runCurrent()

        assertTrue(f.avatars.requests.isEmpty())
        assertTrue(f.notifier.posts.isNotEmpty())
        assertTrue(f.notifier.posts.last().messages.all { it.avatar == null })
    }

    @Test
    fun autorSemIdentidadeNaoPedeImagem() = runTest {
        val f = fixture()

        f.send(message("m1", channel = "d1", author = null, external = ExternalAuthorDto(name = "Robô")))
        runCurrent()

        val line = f.notifier.posts.single().messages.single()
        assertNull(line.authorKey)
        assertNull(line.avatar)
        assertTrue(f.avatars.requests.isEmpty())
    }

    @Test
    fun imagemQueDemoraNotificaSemElaQuandoOPrazoAcaba() = runTest {
        val f = fixture()
        f.avatars.users[ana] = image
        f.avatars.wait = 10.seconds

        f.send(message("m1", content = mention))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.AVATAR_WAIT - 1.milliseconds)
        runCurrent()
        assertTrue(f.notifier.posts.isEmpty(), "ainda dentro do prazo da imagem")

        advanceTimeBy(1.milliseconds)
        runCurrent()

        val line = f.notifier.posts.single().messages.single()
        assertNull(line.avatar)
        assertEquals("u:$ana", line.authorKey)
    }

    @Test
    fun imagemQueChegaDentroDoPrazoVaiNaNotificacao() = runTest {
        val f = fixture()
        f.avatars.users[ana] = image
        f.avatars.wait = NotificationDispatcher.AVATAR_WAIT - 1.milliseconds

        f.send(message("m1", content = mention))
        runCurrent()
        assertTrue(f.notifier.posts.isEmpty())
        advanceTimeBy(NotificationDispatcher.AVATAR_WAIT)
        runCurrent()

        assertEquals(NotificationAvatar(image), f.notifier.posts.single().messages.single().avatar)
    }

    @Test
    fun falhaAoBuscarAImagemNotificaSemElaNaHora() = runTest {
        val f = fixture()
        f.avatars.failure = java.io.IOException("sem rede")

        f.send(message("m1", content = mention))
        runCurrent()

        assertNull(f.notifier.posts.single().messages.single().avatar)
    }

    @Test
    fun autorSemImagemNoServidorNotificaSemElaNaHora() = runTest {
        val f = fixture()

        f.send(message("m1", content = mention))
        runCurrent()

        assertNull(f.notifier.posts.single().messages.single().avatar)
        assertEquals(listOf("user:$ana"), f.avatars.requests)
    }

    @Test
    fun aImagemDeUmAutorEPedidaUmaVezPorConversaEVaiEmTodasAsLinhasDele() = runTest {
        val f = fixture()
        f.avatars.users[ana] = image

        f.send(message("m1", content = mention))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        f.send(message("m2", content = mention, at = "2026-01-01T10:00:01Z"))
        runCurrent()

        val post = f.notifier.posts.last()
        assertEquals(2, post.messages.size)
        assertTrue(post.messages.all { it.avatar == NotificationAvatar(image) && it.authorKey == "u:$ana" })
        assertEquals(1, f.avatars.requests.size)
    }

    @Test
    fun mensagemApagadaEnquantoEsperaAImagemNaoNotifica() = runTest {
        val f = fixture()
        f.avatars.users[ana] = image
        f.avatars.wait = 1.seconds

        f.send(message("m1", content = mention))
        runCurrent()
        f.send(WsEvent.MessageDeleted("m1", "c1"))
        advanceTimeBy(1.seconds)
        runCurrent()

        assertTrue(f.notifier.posts.isEmpty())
    }

    @Test
    fun mensagemDeConversaDiretaApagadaEnquantoEsperaAImagemNaoNotifica() = runTest {
        val f = fixture()
        f.avatars.users[ana] = image
        f.avatars.wait = 1.seconds

        f.send(message("m1", channel = "d1"))
        runCurrent()
        f.send(WsEvent.MessageDeleted("m1", "d1"))
        advanceTimeBy(1.seconds)
        runCurrent()

        assertTrue(f.notifier.posts.isEmpty())
    }

    @Test
    fun conversaDiretaAbertaEnquantoEsperaAImagemNaoNotifica() = runTest {
        val f = fixture()
        f.avatars.users[ana] = image
        f.avatars.wait = 1.seconds

        f.send(message("m1", channel = "d1"))
        runCurrent()
        f.viewing.value = "d1"
        advanceTimeBy(1.seconds)
        runCurrent()

        assertTrue(f.notifier.posts.isEmpty())
    }

    @Test
    fun canalAbertoEnquantoEsperaAImagemNaoNotifica() = runTest {
        val f = fixture()
        f.avatars.users[ana] = image
        f.avatars.wait = 1.seconds

        f.send(message("m1", content = mention))
        runCurrent()
        f.viewing.value = "c1"
        advanceTimeBy(1.seconds)
        runCurrent()

        assertTrue(f.notifier.posts.isEmpty())
    }

    // Servidor, título e ícone grande

    @Test
    fun canalTemOServidorNoTituloESemTextoPequenoComUmaContaSo() = runTest {
        val f = fixture()

        f.send(message("m1", content = mention))
        runCurrent()

        val post = f.notifier.posts.single()
        assertEquals("Servidor #geral", post.heading)
        assertNull(post.subText)
        assertEquals("geral", post.title)
    }

    @Test
    fun canalComMaisDeUmaContaPoeOUsuarioNoTextoPequeno() = runTest {
        val f = fixture()
        f.account = f.account.copy(multipleAccounts = true)

        f.send(message("m1", content = mention))
        runCurrent()

        assertEquals("@eu", f.notifier.posts.single().subText)
    }

    @Test
    fun conversaDiretaTemOServidorNoTituloEAPessoaComoQuemEscreveu() = runTest {
        val f = fixture()

        f.send(message("m1", channel = "d1"))
        runCurrent()

        val post = f.notifier.posts.single()
        assertEquals("Servidor", post.heading)
        assertNull(post.subText)
        assertEquals("Ana", post.messages.single().author)
    }

    @Test
    fun conversaDiretaComMaisDeUmaContaTemOUsuarioNoTextoPequeno() = runTest {
        val f = fixture()
        f.account = f.account.copy(multipleAccounts = true)

        f.send(message("m1", channel = "d1"))
        runCurrent()

        assertEquals("@eu", f.notifier.posts.single().subText)
    }

    @Test
    fun oServidorDoTituloEOLidoAgoraACadaTroca() = runTest {
        val f = fixture()
        f.send(message("m1", content = mention))
        runCurrent()

        f.account = f.account.copy(serverName = "Trabalho")
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        f.send(message("m2", content = mention, at = "2026-01-01T10:00:01Z"))
        runCurrent()

        assertEquals("Trabalho #geral", f.notifier.posts.last().heading)
    }

    @Test
    fun iconeGrandeDoCanalESemImagemAsIniciaisDoServidor() = runTest {
        val f = fixture()

        f.send(message("m1", content = mention))
        runCurrent()

        assertEquals(NotificationIcon.Initials("Servidor", "conta-a"), f.notifier.posts.single().largeIcon)
    }

    @Test
    fun iconeGrandeDoCanalEOIconeDoServidorQuandoHa() = runTest {
        val f = fixture()
        f.account = f.account.copy(serverIcon = NotificationAvatar(image))

        f.send(message("m1", content = mention))
        runCurrent()

        assertEquals(NotificationIcon.Image(NotificationAvatar(image)), f.notifier.posts.single().largeIcon)
    }

    @Test
    fun iconeGrandeDaConversaDiretaEAFotoDaPessoa() = runTest {
        val f = fixture()
        f.avatars.users[ana] = image

        f.send(message("m1", channel = "d1"))
        runCurrent()

        assertEquals(NotificationIcon.Image(NotificationAvatar(image)), f.notifier.posts.single().largeIcon)
    }

    @Test
    fun iconeGrandeDaConversaDiretaSemFotoESaoAsIniciaisDaPessoa() = runTest {
        val f = fixture()

        f.send(message("m1", channel = "d1"))
        runCurrent()

        assertEquals(NotificationIcon.Initials("Ana", ana), f.notifier.posts.single().largeIcon)
    }

    // Foto que chega depois

    @Test
    fun fotoQueChegaDepoisDoPrazoTrocaANotificacaoSemTocar() = runTest {
        val f = fixture()
        f.avatars.users[ana] = image
        f.avatars.wait = 5.seconds

        f.send(message("m1", content = mention))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.AVATAR_WAIT)
        runCurrent()
        val first = f.notifier.posts.single()
        assertNull(first.messages.single().avatar)
        assertTrue(first.alert, "a mensagem nova toca")

        advanceTimeBy(5.seconds)
        runCurrent()

        assertEquals(2, f.notifier.posts.size)
        val second = f.notifier.posts.last()
        assertEquals(NotificationAvatar(image), second.messages.single().avatar)
        assertFalse(second.alert, "só a foto mudou: não toca de novo")
    }

    @Test
    fun fotoQueChegaDepoisAtualizaTambemOIconeGrandeDaConversaDireta() = runTest {
        val f = fixture()
        f.avatars.users[ana] = image
        f.avatars.wait = 5.seconds

        f.send(message("m1", channel = "d1"))
        runCurrent()
        advanceTimeBy(5.seconds)
        runCurrent()

        assertEquals(NotificationIcon.Initials("Ana", ana), f.notifier.posts.first().largeIcon)
        assertEquals(NotificationIcon.Image(NotificationAvatar(image)), f.notifier.posts.last().largeIcon)
    }

    @Test
    fun fotoQueChegaDepoisRespeitaOIntervaloMinimoEntreTrocas() = runTest {
        val f = fixture()
        f.avatars.users[ana] = image
        f.avatars.wait = NotificationDispatcher.AVATAR_WAIT + 500.milliseconds

        f.send(message("m1", content = mention))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.AVATAR_WAIT + 500.milliseconds)
        runCurrent()
        assertEquals(1, f.notifier.posts.size, "a foto chegou 0,5 s depois da notificação: a troca espera")

        advanceTimeBy(500.milliseconds)
        runCurrent()

        assertEquals(2, f.notifier.posts.size)
        assertEquals(NotificationAvatar(image), f.notifier.posts.last().messages.single().avatar)
    }

    @Test
    fun fotoQueChegaDepoisDeALeituraTirarAConversaNaoRefazAnotificacao() = runTest {
        val f = fixture()
        f.avatars.users[ana] = image
        f.avatars.wait = 5.seconds
        f.send(message("m1", content = mention))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.AVATAR_WAIT)
        runCurrent()
        f.marks.tryEmit(ReadMark("c1", "m1", "2026-01-01T10:00:00Z"))
        runCurrent()

        advanceTimeBy(5.seconds)
        runCurrent()

        assertEquals(1, f.notifier.posts.size)
        assertEquals(Call.Cancel("conta-a", "c1"), f.notifier.calls.last())
    }

    @Test
    fun fotoQueNaoChegaNuncaNaoTrocaANotificacao() = runTest {
        val f = fixture()
        f.avatars.wait = 5.seconds // o autor não tem imagem no servidor: o pedido termina sem nada

        f.send(message("m1", content = mention))
        runCurrent()
        advanceTimeBy(10.seconds)
        runCurrent()

        assertEquals(1, f.notifier.posts.size)
    }

    // "Marcar como lida"

    /** Uma leitura pedida ao servidor: conversa, mensagem e o instante que foi junto (nulo se não foi). */
    private fun read(conversation: String, message: String, createdAt: String?) = Triple(conversation, message, createdAt)

    private fun TestScope.twoMessages(f: Fixture) {
        f.send(message("m1", content = mention))
        f.send(message("m2", content = mention, at = "2026-01-01T10:00:05Z"))
        runCurrent()
    }

    @Test
    fun marcarComoLidaVaiAteAMaisNovaDaNotificacaoComUmPedidoSoETiraANotificacao() = runTest {
        val f = fixture()
        twoMessages(f)
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        val outcome = f.dispatcher.perform(NotificationAction.markRead("conta-a", "c1", null, null, false)!!)
        runCurrent()

        assertEquals(NotificationActionOutcome.Done, outcome)
        assertEquals(listOf(read("c1", "m2", "2026-01-01T10:00:05Z")), f.actions.reads)
        assertEquals(Call.Cancel("conta-a", "c1"), f.notifier.calls.last())
    }

    @Test
    fun marcarComoLidaUsaOInstanteExatoDaMensagemENaoODaLinhaDaCaixa() = runTest {
        val f = fixture()
        f.inbox.read(row("m1", content = "concordo"))
        f.send(message("m1", content = "concordo"))
        runCurrent()
        assertTrue(f.notifier.posts.single().target.approximate)

        f.dispatcher.perform(NotificationAction.markRead("conta-a", "c1", null, null, false)!!)

        assertEquals(listOf(read("c1", "m1", "2026-01-01T10:00:00Z")), f.actions.reads)
    }

    @Test
    fun marcarComoLidaTiraANotificacaoJaEEnquantoOPedidoEstaNoAr() = runTest {
        val f = fixture()
        f.send(message("m1", content = mention))
        runCurrent()
        val gate = CompletableDeferred<Unit>()
        f.actions.readGate = gate

        val outcome = CompletableDeferred<NotificationActionOutcome>()
        launch { outcome.complete(f.dispatcher.perform(NotificationAction.markRead("conta-a", "c1", null, null, false)!!)) }
        runCurrent()

        assertEquals(Call.Cancel("conta-a", "c1"), f.notifier.calls.last())
        assertFalse(outcome.isCompleted)
        gate.complete(Unit)
        runCurrent()
        assertEquals(NotificationActionOutcome.Done, outcome.await())
        assertEquals(1, f.notifier.posts.size, "nada volta depois de lida")
    }

    @Test
    fun depoisDeMarcadaComoLidaUmaMensagemNovaAbreUmaNotificacaoSoComEla() = runTest {
        val f = fixture()
        twoMessages(f)
        f.dispatcher.perform(NotificationAction.markRead("conta-a", "c1", null, null, false)!!)
        runCurrent()

        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        f.send(message("m3", content = mention, at = "2026-01-01T10:00:09Z"))
        runCurrent()

        assertEquals(listOf("oi @usuário tudo bem?"), f.notifier.posts.last().messages.map { it.text })
        assertEquals("m3", f.notifier.posts.last().target.messageId)
    }

    @Test
    fun marcarComoLidaQueFalhaFazANotificacaoVoltarSemTocarESemRepetirOPedido() = runTest {
        val f = fixture()
        twoMessages(f)
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()
        val before = f.notifier.posts.last()
        f.actions.readFailure = java.io.IOException("sem rede")

        val outcome = f.dispatcher.perform(NotificationAction.markRead("conta-a", "c1", null, null, false)!!)
        runCurrent()
        advanceTimeBy(60.seconds)
        runCurrent()

        assertEquals(NotificationActionOutcome.Failed, outcome)
        assertEquals(1, f.actions.reads.size, "regra 15: nada é repetido sozinho")
        val back = f.notifier.posts.last()
        assertEquals(before.messages, back.messages)
        assertFalse(back.alert, "a notificação volta sem tocar")
        assertEquals(1, f.notifier.calls.count { it is Call.Cancel })
    }

    @Test
    fun marcarComoLidaCanceladaNoMeioTambemFazANotificacaoVoltarSemTocar() = runTest {
        val f = fixture()
        f.send(message("m1", content = mention))
        runCurrent()
        f.actions.readGate = CompletableDeferred() // o pedido nunca termina
        val job = launch { f.dispatcher.perform(NotificationAction.markRead("conta-a", "c1", null, null, false)!!) }
        runCurrent()

        job.cancel()
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        assertEquals(2, f.notifier.posts.size)
        assertFalse(f.notifier.posts.last().alert)
    }

    @Test
    fun marcarComoLidaSemNadaDestaSessaoUsaAMensagemQueABotaoTrouxe() = runTest {
        val f = fixture()
        val target = NotificationTarget("m9", "2026-01-01T09:00:00Z", approximate = false)

        val outcome = f.dispatcher.perform(NotificationAction.MarkRead("conta-a", "c1", target))
        runCurrent()

        assertEquals(NotificationActionOutcome.Done, outcome)
        assertEquals(listOf(read("c1", "m9", "2026-01-01T09:00:00Z")), f.actions.reads)
        assertEquals(Call.Cancel("conta-a", "c1"), f.notifier.calls.last())
    }

    @Test
    fun marcarComoLidaSemNadaDestaSessaoNaoPassaOInstanteAproximado() = runTest {
        val f = fixture()
        val target = NotificationTarget("m9", "2026-01-01T09:00:01Z", approximate = true)

        f.dispatcher.perform(NotificationAction.MarkRead("conta-a", "c1", target))

        assertEquals(listOf(read("c1", "m9", null)), f.actions.reads)
    }

    @Test
    fun marcarComoLidaSemNadaDestaSessaoENemMensagemNaoFazNada() = runTest {
        val f = fixture()

        val outcome = f.dispatcher.perform(NotificationAction.MarkRead("conta-a", "c1", null))

        assertEquals(NotificationActionOutcome.Ignored, outcome)
        assertTrue(f.actions.reads.isEmpty())
    }

    @Test
    fun acaoDeOutraContaNaoFazNada() = runTest {
        val f = fixture()
        f.send(message("m1", content = mention))
        runCurrent()

        val read = f.dispatcher.perform(NotificationAction.MarkRead("conta-b", "c1", null))
        val reply = f.dispatcher.perform(NotificationAction.Reply("conta-b", "c1", "oi"))
        runCurrent()

        assertEquals(NotificationActionOutcome.Ignored, read)
        assertEquals(NotificationActionOutcome.Ignored, reply)
        assertTrue(f.actions.reads.isEmpty() && f.actions.replies.isEmpty())
        assertEquals(1, f.notifier.calls.size, "a notificação da conta certa fica como está")
    }

    // "Responder"

    private fun reply(text: String, conversation: String = "c1") = NotificationAction.reply("conta-a", conversation, text)!!

    @Test
    fun respostaVaiParaAFilaDaContaNaConversaCertaEEntraNaNotificacaoComoVoce() = runTest {
        val f = fixture()
        f.send(message("m1", content = mention))
        runCurrent()

        val outcome = f.dispatcher.perform(reply("  tudo bem!  "))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        assertEquals(NotificationActionOutcome.Done, outcome)
        assertEquals(listOf("c1" to "tudo bem!"), f.actions.replies)
        val post = f.notifier.posts.last()
        assertEquals(listOf("Ana", "Você"), post.messages.map { it.author })
        val own = post.messages.last()
        assertEquals("tudo bem!", own.text)
        assertTrue(own.fromMe)
        assertNull(own.avatar)
        assertFalse(post.alert, "a resposta não toca")
        assertEquals("m1", post.target.messageId, "tocar na notificação abre a mensagem de quem escreveu")
        assertEquals("Você", post.selfName)
        assertEquals("m1", post.messages.first().messageId)
        assertTrue(own.messageId?.startsWith("reply:") == true, "a linha da resposta tem o id local dela, que nunca é o de uma mensagem do servidor")
    }

    @Test
    fun respostaLevaAFotoDaPropriaContaQuandoElaChegaSemTocarEPedidaUmaVezSo() = runTest {
        val f = fixture()
        val mine = byteArrayOf(9, 8, 7)
        f.avatars.users[me] = mine
        f.send(message("m1", content = mention))
        runCurrent()
        assertNull(f.notifier.posts.last().selfAvatar, "antes de responder ninguém pede a foto da conta")

        f.dispatcher.perform(reply("oi"))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()
        f.dispatcher.perform(reply("de novo"))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        val post = f.notifier.posts.last()
        assertEquals(NotificationAvatar(mine), post.selfAvatar)
        assertFalse(post.alert, "a foto que chega não toca")
        assertEquals(1, f.avatars.requests.count { it == "user:$me" }, "a foto da conta é pedida uma vez por sessão")
    }

    @Test
    fun contaSemFotoDeixaOVoceComAInicial() = runTest {
        val f = fixture()
        f.send(message("m1", content = mention))
        runCurrent()

        f.dispatcher.perform(reply("oi"))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        assertNull(f.notifier.posts.last().selfAvatar)
    }

    @Test
    fun respostaNaConversaDiretaVaiParaAConversaDireta() = runTest {
        val f = fixture()
        f.send(message("m1", channel = "d1"))
        runCurrent()

        f.dispatcher.perform(reply("oi", conversation = "d1"))

        assertEquals(listOf("d1" to "oi"), f.actions.replies)
    }

    @Test
    fun respostaQueSaiDeixaALinhaComoEstaENaoTrocaMaisNada() = runTest {
        val f = fixture()
        f.send(message("m1", content = mention))
        runCurrent()
        f.dispatcher.perform(reply("oi"))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()
        val posts = f.notifier.posts.size

        f.actions.finish("local-1", delivered = true)
        advanceTimeBy(5.seconds)
        runCurrent()

        assertEquals(posts, f.notifier.posts.size)
        assertEquals("oi", f.notifier.posts.last().messages.last().text)
    }

    @Test
    fun respostaQueNaoSaiTrocaALinhaPorUmAvisoSemTocarESemRepetirOTexto() = runTest {
        val f = fixture()
        f.send(message("m1", content = mention))
        runCurrent()
        f.dispatcher.perform(reply("segredo"))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        f.actions.finish("local-1", delivered = false)
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        val post = f.notifier.posts.last()
        assertEquals("Não saiu", post.messages.last().text)
        assertTrue(post.messages.last().fromMe)
        assertFalse(post.alert)
        assertEquals(1, f.actions.replies.size, "nada é reenviado sozinho")
    }

    @Test
    fun respostaSemPermissaoDeEnviarNaoVaiParaAFilaEFicaUmAviso() = runTest {
        val f = fixture()
        f.send(message("m1", content = mention))
        runCurrent()
        assertTrue(f.notifier.posts.single().canReply)
        f.actions.replyable.remove("c1") // a permissão mudou depois de a notificação sair

        val outcome = f.dispatcher.perform(reply("oi"))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        assertEquals(NotificationActionOutcome.Rejected, outcome)
        assertTrue(f.actions.replies.isEmpty())
        val post = f.notifier.posts.last()
        assertFalse(post.canReply, "e a notificação deixa de oferecer Responder")
        assertEquals("Não saiu", post.messages.last().text)
    }

    @Test
    fun respostaGrandeDemaisParaOServidorNaoVaiParaAFila() = runTest {
        val f = fixture()
        f.send(message("m1", content = mention))
        runCurrent()

        val outcome = f.dispatcher.perform(reply("a".repeat(8193)))
        runCurrent()

        assertEquals(NotificationActionOutcome.Rejected, outcome)
        assertTrue(f.actions.replies.isEmpty())
    }

    @Test
    fun respostaNoLimiteDoServidorVai() = runTest {
        val f = fixture()
        f.send(message("m1", content = mention))
        runCurrent()

        val outcome = f.dispatcher.perform(reply("a".repeat(8192)))

        assertEquals(NotificationActionOutcome.Done, outcome)
        assertEquals(1, f.actions.replies.size)
    }

    @Test
    fun respostaAUmaConversaQueAContaNaoConheceTiraANotificacaoENaoEnvia() = runTest {
        val f = fixture()

        val outcome = f.dispatcher.perform(reply("oi", conversation = "zz"))
        runCurrent()

        assertEquals(NotificationActionOutcome.Ignored, outcome)
        assertTrue(f.actions.replies.isEmpty())
        assertEquals(Call.Cancel("conta-a", "zz"), f.notifier.calls.last())
    }

    @Test
    fun respostaSemNadaDestaSessaoEnviaETiraANotificacaoAntiga() = runTest {
        val f = fixture()

        val outcome = f.dispatcher.perform(reply("oi"))
        runCurrent()

        assertEquals(NotificationActionOutcome.Done, outcome)
        assertEquals(listOf("c1" to "oi"), f.actions.replies)
        assertEquals(Call.Cancel("conta-a", "c1"), f.notifier.calls.last())
    }

    // O push que o app mostrou não é uma conversa que o despachante acompanha: ele só o tira ou o repõe com a falha.

    @Test
    fun respostaQueSaiTiraOsPushesDaConversaQueElaRespondeu() = runTest {
        val f = fixture()
        f.dispatcher.perform(reply("oi"))
        runCurrent()
        assertTrue(f.notifier.pushCancels.isEmpty(), "enquanto sai, o push fica na barra com o campo 'enviando'")

        f.actions.finish("local-1", delivered = true)
        runCurrent()

        assertEquals(listOf("conta-a" to "c1"), f.notifier.pushCancels)
        assertTrue(f.notifier.restores.isEmpty(), "uma resposta que saiu não mostra falha")
    }

    @Test
    fun respostaQueNaoSaiRepoeOsPushesComOTextoDeFalhaSemRepetirOEnvio() = runTest {
        val f = fixture()
        f.dispatcher.perform(reply("segredo"))
        runCurrent()

        f.actions.finish("local-1", delivered = false)
        runCurrent()

        assertEquals(listOf(Triple<String?, String, String?>("conta-a", "c1", "Não saiu")), f.notifier.restores)
        assertTrue(f.notifier.pushCancels.isEmpty(), "o push fica, para a pessoa ver que não saiu")
        assertEquals(1, f.actions.replies.size, "nada é reenviado sozinho")
        assertFalse(f.notifier.restores.any { it.third?.contains("segredo") == true }, "o aviso não repete o que a pessoa escreveu")
    }

    @Test
    fun respostaSemPermissaoDeEnviarRepoeOsPushesComOTextoDeFalha() = runTest {
        val f = fixture()
        f.actions.replyable.remove("c1")

        val outcome = f.dispatcher.perform(reply("oi"))
        runCurrent()

        assertEquals(NotificationActionOutcome.Rejected, outcome)
        assertEquals(listOf(Triple<String?, String, String?>("conta-a", "c1", "Não saiu")), f.notifier.restores)
    }

    @Test
    fun respostaAConversaQueAContaNaoConheceRepoeOsPushesComOTextoDeFalha() = runTest {
        val f = fixture()

        val outcome = f.dispatcher.perform(reply("oi", conversation = "zz"))
        runCurrent()

        assertEquals(NotificationActionOutcome.Ignored, outcome)
        assertEquals(listOf(Triple<String?, String, String?>("conta-a", "zz", "Não saiu")), f.notifier.restores)
    }

    @Test
    fun marcarComoLidaDeUmPushTiraOsPushesDaConversaSemPassarOInstanteAproximado() = runTest {
        val f = fixture()
        val target = NotificationTarget("m9", "2026-01-01T09:00:01Z", approximate = true)

        val outcome = f.dispatcher.perform(NotificationAction.MarkRead(null, "c1", target).forAccount("conta-a"))
        runCurrent()

        assertEquals(NotificationActionOutcome.Done, outcome)
        assertEquals(listOf(read("c1", "m9", null)), f.actions.reads)
        assertEquals(listOf("conta-a" to "c1"), f.notifier.pushCancels)
    }

    @Test
    fun marcarComoLidaQueFalhaDeixaOPushNaBarra() = runTest {
        val f = fixture()
        f.actions.readFailure = IllegalStateException("sem rede de mentira")
        val target = NotificationTarget("m9", "2026-01-01T09:00:01Z", approximate = true)

        val outcome = f.dispatcher.perform(NotificationAction.MarkRead("conta-a", "c1", target))
        runCurrent()

        assertEquals(NotificationActionOutcome.Failed, outcome)
        assertTrue(f.notifier.pushCancels.isEmpty(), "só uma leitura aceita pelo servidor tira o push")
    }

    @Test
    fun acaoSemContaNaoEDeContaNenhumaParaODespachante() = runTest {
        val f = fixture()

        val outcome = f.dispatcher.perform(NotificationAction.MarkRead(null, "c1", null))

        assertEquals(NotificationActionOutcome.Ignored, outcome)
        assertTrue(f.actions.reads.isEmpty())
    }

    @Test
    fun aNotificacaoOferecerRespostaSoOndeAContaPodeEnviar() = runTest {
        val f = fixture()
        f.actions.replyable.remove("d1")

        f.send(message("m1", content = mention))
        f.send(message("m2", channel = "d1"))
        runCurrent()

        assertTrue(f.notifier.posts.first { it.conversationId == "c1" }.canReply)
        assertFalse(f.notifier.posts.first { it.conversationId == "d1" }.canReply)
    }

    @Test
    fun soRestamRespostasDoUsuarioDepoisDaLeituraEANotificacaoSai() = runTest {
        val f = fixture()
        f.send(message("m1", content = mention))
        runCurrent()
        f.dispatcher.perform(reply("oi"))
        runCurrent()

        f.marks.tryEmit(ReadMark("c1", "m1", "2026-01-01T10:00:00Z"))
        runCurrent()

        assertEquals(Call.Cancel("conta-a", "c1"), f.notifier.calls.last())
    }

    @Test
    fun mensagemNovaDepoisDeUmaRespostaToca() = runTest {
        val f = fixture()
        f.send(message("m1", content = mention))
        runCurrent()
        f.dispatcher.perform(reply("oi"))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        f.send(message("m2", content = mention, at = "2026-01-01T10:00:09Z"))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        val post = f.notifier.posts.last()
        assertTrue(post.alert)
        assertEquals("m2", post.target.messageId)
        assertEquals(listOf("Ana", "Você", "Ana"), post.messages.map { it.author })
    }

    // O que fica para um push sem sessão (o cache das notificações)

    @Test
    fun aNotificacaoDeUmCanalDeixaNoCacheOServidorOCanalEOAutorComONomeDeUsuarioEAImagem() = runTest {
        val f = fixture()
        f.avatars.users[ANA] = image

        f.send(message("m1", content = mention))
        runCurrent()

        val (account, update) = f.memory.updates.single()
        assertEquals("conta-a", account)
        assertEquals("Servidor", update.server?.name)
        assertEquals("eu", update.server?.username)
        assertEquals(setOf("c1"), update.conversations.keys)
        assertEquals(ConversationKind.Channel, update.conversations.getValue("c1").kind)
        assertEquals("geral", update.conversations.getValue("c1").name)
        assertNull(update.conversations.getValue("c1").peerId)
        val author = update.authors.single()
        assertEquals("u:$ANA", author.key)
        assertEquals("ana", author.pushName)
        assertEquals("Ana", author.displayName)
        assertTrue(image.contentEquals(author.image))
    }

    @Test
    fun aNotificacaoDeUmaConversaDiretaDeixaAPessoaDoOutroLado() = runTest {
        val f = fixture()

        f.send(message("m1", channel = "d1"))
        runCurrent()

        val update = f.memory.updates.single().second
        assertEquals(ConversationKind.Dm, update.conversations.getValue("d1").kind)
        assertEquals("Ana", update.conversations.getValue("d1").name)
        assertEquals(ANA, update.conversations.getValue("d1").peerId)
        assertEquals("u:$ANA", update.authors.single().key)
    }

    @Test
    fun autorSemNomeDeUsuarioConhecidoNaoVaiParaOCacheMasAConversaVai() = runTest {
        val f = fixture()
        f.directory.usernames.clear()

        f.send(message("m1", content = mention))
        runCurrent()

        val update = f.memory.updates.single().second
        assertEquals(emptyList(), update.authors)
        assertEquals(setOf("c1"), update.conversations.keys)
    }

    @Test
    fun webhookVaiParaOCacheComONomeQueOPushMostra() = runTest {
        val f = fixture()
        f.avatars.webhooks["wh-1"] = image

        f.send(message("m1", author = null, content = mention, webhook = "wh-1", external = ExternalAuthorDto("Robô", "/webhooks/wh-1/avatar")))
        runCurrent()

        val author = f.memory.updates.single().second.authors.single()
        assertEquals("w:wh-1/Robô", author.key)
        assertEquals("Robô", author.pushName)
        assertEquals("Robô", author.displayName)
        assertTrue(image.contentEquals(author.image))
    }

    @Test
    fun webhookComImagemNaCdnDaListaVaiParaOCacheComAMesmaChave() = runTest {
        val f = fixture()
        f.avatars.externals[discordAvatar] = image

        f.send(message("m1", author = null, content = mention, webhook = "wh-1", external = ExternalAuthorDto("Robô", discordAvatar)))
        runCurrent()

        val author = f.memory.updates.single().second.authors.single()
        assertEquals("w:wh-1/Robô", author.key)
        assertEquals("Robô", author.pushName)
        assertTrue(image.contentEquals(author.image))
    }

    @Test
    fun aRespostaDoProprioUsuarioNaoVaiParaOCacheComoAutor() = runTest {
        val f = fixture()
        f.send(message("m1", content = mention))
        runCurrent()
        f.dispatcher.perform(reply("oi"))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        assertTrue(f.memory.updates.size >= 2)
        assertEquals(setOf("u:$ANA"), f.memory.updates.flatMap { it.second.authors }.map { it.key }.toSet())
    }

    @Test
    fun cacheQueFalhaNaoMudaANotificacao() = runTest {
        val f = fixture()
        f.memory.failure = IllegalStateException("disco cheio")

        f.send(message("m1", content = mention))
        runCurrent()

        assertEquals(1, f.notifier.posts.size)
        assertEquals(0, f.memory.updates.size)
    }

    // Mensagem sem texto: o que a linha diz e a miniatura

    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3)

    private fun photo(id: String = "a1", status: String? = null, thumbnail: String? = "t-$id") =
        AttachmentDto(id = id, fileName = "$id.jpg", mimeType = "image/jpeg", thumbnailId = thumbnail, moderationStatus = status)

    private fun video(id: String = "v1", thumbnail: String? = "t-$id") =
        AttachmentDto(id = id, fileName = "$id.mp4", mimeType = "video/mp4", thumbnailId = thumbnail)

    private fun voice(id: String = "au1") = AttachmentDto(id = id, fileName = "audio_1700000000000.webm", mimeType = "audio/webm")

    @Test
    fun fotoSemTextoDizFotoELevaAMiniatura() = runTest {
        val f = fixture()
        f.thumbnails.images["a1"] = jpeg

        f.send(message("m1", channel = "d1", content = null, attachments = listOf(photo())))
        runCurrent()

        val line = f.notifier.posts.single().messages.single()
        assertEquals("📷 Foto", line.text)
        assertEquals("image/jpeg", line.image?.mimeType)
        assertTrue(jpeg.contentEquals(line.image?.bytes))
        assertEquals(listOf("m1/a1"), f.thumbnails.requests, "um pedido, do anexo, sem repetir")
    }

    @Test
    fun fotoComLegendaLevaAMiniaturaAntesDoTextoComoNoDiscord() = runTest {
        val f = fixture()
        f.thumbnails.images["a1"] = jpeg

        f.send(message("m1", channel = "d1", content = "olha isto", attachments = listOf(photo())))
        runCurrent()

        // O texto fica como legenda; a miniatura vai numa linha só dela, com o rótulo do anexo.
        val line = f.notifier.posts.single().messages.single()
        assertEquals("olha isto", line.text)
        assertTrue(line.image != null)
        assertEquals("📷 Foto", line.imageLabel)
        assertEquals(1, f.thumbnails.requests.size)
    }

    @Test
    fun fotoSemLegendaFicaNoLugarDoRotulo() = runTest {
        val f = fixture()
        f.thumbnails.images["a1"] = jpeg

        f.send(message("m1", channel = "d1", content = null, attachments = listOf(photo())))
        runCurrent()

        val line = f.notifier.posts.single().messages.single()
        assertEquals("📷 Foto", line.text)
        assertTrue(line.image != null)
        assertNull(line.imageLabel)
    }

    @Test
    fun videoComCapaDoServidorLevaACapaEVideoSemCapaNaoPedeNada() = runTest {
        val f = fixture()
        f.thumbnails.images["v1"] = jpeg

        f.send(message("m1", channel = "d1", content = null, attachments = listOf(video())))
        runCurrent()
        f.send(message("m2", channel = "d1", content = null, attachments = listOf(video("v2", thumbnail = null)), at = "2026-01-01T10:00:05Z"))
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        val lines = f.notifier.posts.last().messages
        assertEquals(listOf("🎥 Vídeo", "🎥 Vídeo"), lines.map { it.text })
        assertTrue(lines[0].image != null)
        assertNull(lines[1].image)
        assertEquals(listOf("m1/v1"), f.thumbnails.requests)
    }

    @Test
    fun mensagemDeVozEAudioNaoTemMiniaturaENaoPedemNada() = runTest {
        val f = fixture()

        f.send(message("m1", channel = "d1", content = null, attachments = listOf(voice())))
        runCurrent()

        val line = f.notifier.posts.single().messages.single()
        assertEquals("🎤 Mensagem de voz", line.text)
        assertNull(line.image)
        assertTrue(f.thumbnails.requests.isEmpty())
    }

    @Test
    fun anexoSensivelNuncaTemImagemNemPedeAMiniatura() = runTest {
        val f = fixture()
        f.thumbnails.images["a1"] = jpeg

        f.send(message("m1", channel = "d1", content = null, attachments = listOf(photo(status = "sensitive"))))
        runCurrent()

        val line = f.notifier.posts.single().messages.single()
        assertEquals("Anexo", line.text)
        assertNull(line.image)
        assertTrue(f.thumbnails.requests.isEmpty())
    }

    @Test
    fun semPermissaoDeImagemNadaEPedidoEATextoFica() = runTest {
        val f = fixture()
        f.notifier.images = false
        f.thumbnails.images["a1"] = jpeg

        f.send(message("m1", channel = "d1", content = null, attachments = listOf(photo())))
        runCurrent()

        val line = f.notifier.posts.single().messages.single()
        assertEquals("📷 Foto", line.text)
        assertNull(line.image)
        assertTrue(f.thumbnails.requests.isEmpty())
    }

    @Test
    fun fotoSemMiniaturaDoServidorNaoPedeNada() = runTest {
        val f = fixture()

        f.send(message("m1", channel = "d1", content = null, attachments = listOf(photo(thumbnail = null))))
        runCurrent()

        assertEquals("📷 Foto", f.notifier.posts.single().messages.single().text)
        assertTrue(f.thumbnails.requests.isEmpty())
    }

    @Test
    fun miniaturaQueFalhaOuNaoEImagemDeixaSoOTextoESemRepetir() = runTest {
        val f = fixture()
        f.thumbnails.images["t-a1"] = byteArrayOf(9, 9, 9)
        f.thumbnails.failure = IllegalStateException("429")

        f.send(message("m1", channel = "d1", content = null, attachments = listOf(photo("a1"))))
        runCurrent()
        f.thumbnails.failure = null
        f.send(message("m2", channel = "d1", content = null, attachments = listOf(photo("a1")), at = "2026-01-01T10:00:05Z"))
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        assertEquals(listOf("📷 Foto", "📷 Foto"), f.notifier.posts.last().messages.map { it.text })
        assertTrue(f.notifier.posts.last().messages.all { it.image == null }, "falha e bytes que não são imagem ficam sem imagem")
        assertEquals(listOf("m1/a1", "m2/a1"), f.thumbnails.requests)
    }

    @Test
    fun miniaturaQueChegaDepoisDoPrazoTrocaANotificacaoSemTocar() = runTest {
        val f = fixture()
        f.thumbnails.images["a1"] = jpeg
        f.thumbnails.wait = 5.seconds

        f.send(message("m1", channel = "d1", content = null, attachments = listOf(photo())))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.AVATAR_WAIT)
        runCurrent()
        val first = f.notifier.posts.single()
        assertNull(first.messages.single().image)
        assertTrue(first.alert)

        advanceTimeBy(5.seconds)
        runCurrent()

        assertEquals(2, f.notifier.posts.size)
        val second = f.notifier.posts.last()
        assertTrue(second.messages.single().image != null)
        assertFalse(second.alert, "só a miniatura mudou: não toca de novo")
    }

    @Test
    fun miniaturaEFotoDoAutorEsperamJuntasEntramNaMesmaNotificacao() = runTest {
        val f = fixture()
        f.avatars.users[ana] = image
        f.avatars.wait = 1.seconds
        f.thumbnails.images["a1"] = jpeg
        f.thumbnails.wait = 1.seconds

        f.send(message("m1", channel = "d1", content = null, attachments = listOf(photo())))
        runCurrent()
        advanceTimeBy(1.seconds + 1.milliseconds)
        runCurrent()

        val post = f.notifier.posts.single()
        assertEquals(NotificationAvatar(image), post.messages.single().avatar)
        assertTrue(post.messages.single().image != null)
    }

    @Test
    fun miniaturaQueNaoChegaMaisComAMensagemJaTiradaNaoVoltaANotificacao() = runTest {
        val f = fixture()
        f.thumbnails.images["a1"] = jpeg
        f.thumbnails.wait = 5.seconds

        f.send(message("m1", channel = "d1", content = null, attachments = listOf(photo())))
        runCurrent()
        advanceTimeBy(NotificationDispatcher.AVATAR_WAIT)
        runCurrent()
        f.send(WsEvent.MessageDeleted("m1", "d1"))
        runCurrent()
        advanceTimeBy(5.seconds)
        runCurrent()

        assertEquals(1, f.notifier.posts.size)
        assertEquals(Call.Cancel("conta-a", "d1"), f.notifier.calls.last())
    }

    @Test
    fun moderacaoQueMarcaSensivelDepoisDeSairTiraAImagemESilenciosamente() = runTest {
        val f = fixture()
        f.thumbnails.images["a1"] = jpeg
        f.send(message("m1", channel = "d1", content = null, attachments = listOf(photo(status = "pending"))))
        runCurrent()
        assertTrue(f.notifier.posts.single().messages.single().image != null)

        f.send(WsEvent.AttachmentModeration("d1", "m1", "a1", "sensitive"))
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        assertEquals(2, f.notifier.posts.size)
        val line = f.notifier.posts.last().messages.single()
        assertEquals("Anexo", line.text)
        assertNull(line.image)
        assertFalse(f.notifier.posts.last().alert)
    }

    @Test
    fun moderacaoQueChegaEnquantoAMensagemEsperaVale() = runTest {
        val f = fixture()
        f.thumbnails.images["a1"] = jpeg
        f.thumbnails.wait = 1.seconds
        f.send(message("m1", channel = "d1", content = null, attachments = listOf(photo(status = "pending"))))
        runCurrent()

        f.send(WsEvent.AttachmentModeration("d1", "m1", "a1", "sensitive"))
        advanceTimeBy(1.seconds + 1.milliseconds)
        runCurrent()

        val line = f.notifier.posts.single().messages.single()
        assertEquals("Anexo", line.text)
        assertNull(line.image, "a miniatura já lida não vale mais")
    }

    @Test
    fun moderacaoQueNaoMudaONadaNaoTrocaANotificacao() = runTest {
        val f = fixture()
        f.send(message("m1", channel = "d1", content = null, attachments = listOf(photo(status = "clean", thumbnail = null))))
        runCurrent()

        f.send(WsEvent.AttachmentModeration("d1", "m1", "a1", "clean"))
        f.send(WsEvent.AttachmentModeration("d1", "m1", "outro", "sensitive"))
        f.send(WsEvent.AttachmentModeration("d1", "m9", "a1", "sensitive"))
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        assertEquals(1, f.notifier.posts.size)
    }

    @Test
    fun mensagemSoDeEmbedDizEmbedEOTituloQuandoOsEmbedsChegam() = runTest {
        val f = fixture()
        f.send(message("m1", channel = "d1", content = null))
        runCurrent()
        assertEquals("Embed", f.notifier.posts.single().messages.single().text)

        f.send(WsEvent.EmbedsUpdated("d1", "m1", listOf(EmbedDto("e1", title = "Lançamento 1.2"))))
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        assertEquals(2, f.notifier.posts.size)
        assertEquals("Lançamento 1.2", f.notifier.posts.last().messages.single().text)
        assertFalse(f.notifier.posts.last().alert)
    }

    @Test
    fun embedsQueChegamEnquantoAMensagemEsperaJaEntramNaPrimeiraNotificacao() = runTest {
        val f = fixture()
        f.avatars.users[ana] = image
        f.avatars.wait = 1.seconds
        f.send(message("m1", channel = "d1", content = null))
        runCurrent()

        f.send(WsEvent.EmbedsUpdated("d1", "m1", listOf(EmbedDto("e1", title = "Título"))))
        advanceTimeBy(1.seconds + 1.milliseconds)
        runCurrent()

        assertEquals("Título", f.notifier.posts.single().messages.single().text)
    }

    @Test
    fun embedsDeUmaMensagemComTextoNaoTrocamANotificacao() = runTest {
        val f = fixture()
        f.send(message("m1", channel = "d1", content = "veja https://exemplo.test"))
        runCurrent()

        f.send(WsEvent.EmbedsUpdated("d1", "m1", listOf(EmbedDto("e1", title = "Título"))))
        f.send(WsEvent.EmbedsUpdated("d1", "m1", listOf(EmbedDto("e1", title = "Título"))))
        f.send(WsEvent.EmbedsUpdated("d1", "m9", listOf(EmbedDto("e2", title = "Outra"))))
        advanceTimeBy(NotificationDispatcher.MIN_UPDATE_INTERVAL)
        runCurrent()

        assertEquals(1, f.notifier.posts.size)
        assertEquals("veja https://exemplo.test", f.notifier.posts.single().messages.single().text)
    }
}

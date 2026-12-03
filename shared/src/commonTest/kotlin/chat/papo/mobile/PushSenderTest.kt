package chat.papo.mobile

import chat.papo.mobile.chat.AttachmentThumbnails
import chat.papo.mobile.chat.AuthorAvatars
import chat.papo.mobile.chat.AvatarSource
import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.ChannelType
import chat.papo.mobile.chat.ConversationDirectory
import chat.papo.mobile.chat.ConversationKind
import chat.papo.mobile.chat.Dm
import chat.papo.mobile.chat.InboxPushSender
import chat.papo.mobile.chat.InboxState
import chat.papo.mobile.chat.InboxView
import chat.papo.mobile.chat.MessageAuthor
import chat.papo.mobile.chat.MessageParts
import chat.papo.mobile.chat.NotificationAccountInfo
import chat.papo.mobile.chat.NotificationAvatar
import chat.papo.mobile.chat.NotificationIcon
import chat.papo.mobile.chat.NotificationItem
import chat.papo.mobile.chat.PushConversation
import chat.papo.mobile.chat.PushDetail
import chat.papo.mobile.chat.PushNotification
import chat.papo.mobile.chat.PushSenderAccount
import chat.papo.mobile.chat.PushSenderAccounts
import chat.papo.mobile.chat.PushSenderEnvironment
import chat.papo.mobile.chat.PushSenderResolver
import chat.papo.mobile.chat.authorKeyOf
import chat.papo.mobile.chat.avatarSourceOf
import chat.papo.mobile.chat.of
import chat.papo.mobile.chat.pushDetailOf
import chat.papo.mobile.data.api.ApiException
import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.data.api.EmbedDto
import chat.papo.mobile.data.api.ExternalAuthorDto
import chat.papo.mobile.data.api.MessageDto
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

private val TEXTS = testTexts(replyFailed = "Não enviada")

private val SERVER_PHOTO = NotificationAvatar(byteArrayOf(7, 7))

private fun info(photo: NotificationAvatar? = SERVER_PHOTO) = NotificationAccountInfo("CYBER DIVERGENTES", photo, "ana", multipleAccounts = false)

/**
 * O push refeito com o que uma sessão sabe: o título da conversa e o ícone grande por tipo (canal, conversa direta, webhook), a
 * linha de quem escreveu, a regra do autor (a mesma da notificação do tempo real), a linha da caixa (na memória ou num pedido
 * só), a conta (a regra 4), o caminho até uma sessão sem a pessoa (aberta, bloqueio desligado, bloqueio ligado), a privacidade
 * e o teto de tempo.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PushSenderTest {
    private val canal = "7a2e2c1b-2222-4222-8222-222222222222"
    private val mensagem = "5b1d9e7c-3333-4333-8333-333333333333"
    private val ana = "0b6f1c1a-4444-4444-8444-444444444444"
    private val bia = "9c1d2e3f-5555-4555-8555-555555555555"
    private val imagem = byteArrayOf(1, 2, 3)
    private val push = PushNotification(canal, mensagem, "Ana", "Ana: oi", sentAtMillis = 1_800_000_000_000L, notificationId = "n-1")
    private val agora = 1_800_000_100_000L

    private fun row(
        author: String? = ana,
        webhook: String? = null,
        external: ExternalAuthorDto? = null,
        channel: String = canal,
        message: String = mensagem,
    ) = NotificationItem(
        id = "n-$message",
        messageId = message,
        channelId = channel,
        authorId = author,
        webhookId = webhook,
        externalAuthor = external,
        content = "oi",
        read = false,
        createdAt = "2027-01-15T08:00:00Z",
    )

    // Quem tem imagem pedida ao servidor

    @Test
    fun mensagemDeUsuarioPedeAImagemDoAutor() {
        assertEquals(AvatarSource.User(ana), avatarSourceOf(ana, null, null))
    }

    @Test
    fun mensagemDeWebhookComOCaminhoDoProprioWebhookPedeAImagemDele() {
        assertEquals(AvatarSource.Webhook("wh-1"), avatarSourceOf(null, "wh-1", "/webhooks/wh-1/avatar"))
    }

    @Test
    fun mensagemDeWebhookNaoSeConfundeComUsuarioMesmoComAutor() {
        assertEquals(AvatarSource.Webhook("wh-1"), avatarSourceOf(ana, "wh-1", "/webhooks/wh-1/avatar"))
        assertNull(avatarSourceOf(ana, "wh-1", null))
    }

    @Test
    fun webhookComEnderecoDeOutroLugarNaoPedeImagem() {
        assertNull(avatarSourceOf(null, "wh-1", "https://exemplo.test/eu.png"))
        assertNull(avatarSourceOf(null, "wh-1", "/webhooks/wh-2/avatar"))
    }

    @Test
    fun webhookSemAutorExternoNaoPedeImagem() {
        assertNull(avatarSourceOf(null, "wh-1", null))
    }

    @Test
    fun webhookComIdForaDoFormatoNaoPedeImagem() {
        assertNull(avatarSourceOf(null, "../x", "/webhooks/../x/avatar"))
    }

    @Test
    fun autorApagadoSemWebhookNaoTemImagem() {
        assertNull(avatarSourceOf(null, null, null))
    }

    @Test
    fun aChaveDoAutorDistingueUsuarioWebhookENome() {
        assertEquals("u:$ana", authorKeyOf(ana, null, null))
        assertEquals("w:wh-1/Robô", authorKeyOf(null, "wh-1", "Robô"))
        assertEquals("w:wh-1/", authorKeyOf(null, "wh-1", null))
        assertNull(authorKeyOf(null, null, null))
    }

    // Os dados que a conta dá

    private class FakeInbox(vararg rows: NotificationItem) : InboxView {
        val box = MutableStateFlow(InboxState(items = rows.toList(), loaded = true))
        override val state: StateFlow<InboxState> = box
        override val readsStarted: StateFlow<Long> = MutableStateFlow(0L)
        override val readsFinished: StateFlow<Long> = MutableStateFlow(0L)
    }

    /** A imagem de cada autor; guarda o que lhe pediram. */
    private class FakeAvatars : AuthorAvatars {
        val users = HashMap<String, ByteArray>()
        val webhooks = HashMap<String, ByteArray>()
        val externals = HashMap<String, ByteArray>()
        val requests = ArrayList<String>()
        var failure: Exception? = null
        var wait: Duration = Duration.ZERO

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

    /** Os pedidos de linhas mais novas que a caixa faria, contados. */
    private class Fetches(var rows: List<NotificationItem> = emptyList(), var failure: Exception? = null) {
        var count = 0

        suspend fun fetch(): List<NotificationItem> {
            count++
            failure?.let { throw it }
            return rows
        }
    }

    private class Directory : ConversationDirectory {
        val channels = HashMap<String, Channel>()
        val dms = HashMap<String, Dm>()
        val names = HashMap<String, String>()

        override fun channel(id: String): Channel? = channels[id]
        override fun dm(id: String): Dm? = dms[id]
        override fun userName(id: String): String? = names[id]
    }

    private fun channel(id: String, name: String) = Channel(id, name, ChannelType.Text, 0, null, null, null, null, null, null, null, null)

    private fun dm(id: String, user: String) = Dm(id, user, null, null, null, 0)

    private fun sender(
        inbox: InboxView = FakeInbox(),
        fetches: Fetches = Fetches(),
        avatars: AuthorAvatars = FakeAvatars(),
        directory: Directory = Directory(),
    ) = InboxPushSender("conta-a", inbox, fetches::fetch, avatars, directory, { info() }, TEXTS)

    // A linha da caixa

    @Test
    fun linhaQueACaixaJaTemSaiDaMemoriaSemPedirNada() = runTest {
        val fetches = Fetches()

        assertEquals(mensagem, sender(FakeInbox(row()), fetches).rowOf(push)?.messageId)
        assertEquals(0, fetches.count)
    }

    @Test
    fun linhaForaDaCaixaVemDeUmPedidoSoQuandoOPushDizQueElaExiste() = runTest {
        val fetches = Fetches(rows = listOf(row(message = "outra"), row()))

        assertEquals(ana, sender(FakeInbox(row(message = "antiga")), fetches).rowOf(push)?.authorId)
        assertEquals(1, fetches.count)
    }

    @Test
    fun pushSemIdDeLinhaNaoPedeNada() = runTest {
        val fetches = Fetches(rows = listOf(row()))

        assertNull(sender(FakeInbox(), fetches).rowOf(push.copy(notificationId = null)))
        assertEquals(0, fetches.count)
    }

    @Test
    fun linhaQueNemOPedidoTrazNaoExiste() = runTest {
        val fetches = Fetches(rows = listOf(row(message = "outra")))

        assertNull(sender(FakeInbox(), fetches).rowOf(push))
        assertEquals(1, fetches.count)
    }

    @Test
    fun pedidoQueFalhaSobeParaQuemChamaSemSerRepetido() = runTest {
        val fetches = Fetches(failure = ApiException(429, "Muitas requisições", null, null))

        assertFailsWith<ApiException> { sender(FakeInbox(), fetches).rowOf(push) }
        assertEquals(1, fetches.count)
    }

    @Test
    fun aImagemSaiDoMesmoCaminhoDoUsuarioOuDoWebhook() = runTest {
        val avatars = FakeAvatars().apply { users[ana] = imagem; webhooks["wh-1"] = byteArrayOf(9) }
        val account = sender(avatars = avatars)

        assertContentEquals(imagem, account.avatar(AvatarSource.User(ana)))
        assertContentEquals(byteArrayOf(9), account.avatar(AvatarSource.Webhook("wh-1")))
        assertEquals(listOf("user:$ana", "webhook:wh-1"), avatars.requests)
        assertContentEquals(imagem, avatars.of(AvatarSource.User(ana)))
    }

    @Test
    fun aImagemDeUmaCdnDaListaSaiPeloPedidoExterno() = runTest {
        val url = "https://cdn.discordapp.com/avatars/123456789012345678/0123456789abcdef.png"
        val avatars = FakeAvatars().apply { externals[url] = imagem }
        val account = sender(avatars = avatars)

        assertContentEquals(imagem, account.avatar(AvatarSource.External(url)))
        assertEquals(listOf("external:$url"), avatars.requests)
    }

    // A conversa

    @Test
    fun canalQueAContaLeEUmaConversaDeCanalComONomeSemOJogoDaVelha() {
        val directory = Directory().apply { channels[canal] = channel(canal, "bate-papo-uol") }

        val conversation = sender(directory = directory).conversationOf(canal)

        assertEquals(PushConversation("conta-a", ConversationKind.Channel, "bate-papo-uol", null, info()), conversation)
    }

    @Test
    fun conversaDiretaTemONomeDaPessoaEOIdDelaComoOutroLado() {
        val directory = Directory().apply { dms[canal] = dm(canal, bia); names[bia] = "Bia" }

        val conversation = sender(directory = directory).conversationOf(canal)

        assertEquals(PushConversation("conta-a", ConversationKind.Dm, "Bia", bia, info()), conversation)
    }

    @Test
    fun conversaDiretaDeQuemASessaoNaoConheceUsaONomeDeUsuarioDesconhecido() {
        val directory = Directory().apply { dms[canal] = dm(canal, bia) }

        assertEquals("usuário", sender(directory = directory).conversationOf(canal)?.name)
    }

    @Test
    fun conversaDesconhecidaNaoTemConversa() {
        assertNull(sender().conversationOf(canal))
    }

    // O push refeito: título, ícone grande e linha por tipo de conversa

    private val canalDoServidor = PushConversation("conta-a", ConversationKind.Channel, "bate-papo-uol", null, info())
    private val conversaComBia = PushConversation("conta-a", ConversationKind.Dm, "Bia", bia, info())

    private fun detail(
        conversation: PushConversation,
        row: NotificationItem?,
        push: PushNotification = this.push,
        names: Map<String, String> = emptyMap(),
        source: AvatarSource? = null,
        avatar: NotificationAvatar? = null,
    ) = pushDetailOf(push, conversation, row, TEXTS, names::get, source, avatar, agora)

    @Test
    fun noCanalOTituloEServidorECanalEOIconeGrandeEAFotoDoServidor() {
        val detail = detail(canalDoServidor, row(), names = mapOf(ana to "Ana Souza"))

        assertEquals("CYBER DIVERGENTES #bate-papo-uol", detail.heading)
        assertEquals(NotificationIcon.Image(SERVER_PHOTO), detail.largeIcon)
        assertNull(detail.subText)
        assertEquals("Você", detail.selfName)
    }

    @Test
    fun noCanalSemFotoDoServidorOIconeGrandeSaoAsIniciaisDoServidor() {
        val conversation = canalDoServidor.copy(info = info(photo = null))

        assertEquals(NotificationIcon.Initials("CYBER DIVERGENTES", "conta-a"), detail(conversation, row()).largeIcon)
    }

    @Test
    fun noCanalCadaLinhaTemONomeEAFotoDeQuemEscreveESoOTextoSemOAutor() {
        val foto = NotificationAvatar(imagem)

        val line = detail(canalDoServidor, row(), names = mapOf(ana to "Ana Souza"), source = AvatarSource.User(ana), avatar = foto).line

        assertEquals("Ana Souza", line.author)
        assertEquals("oi", line.text)
        assertEquals("u:$ana", line.authorKey)
        assertEquals(foto, line.avatar)
        assertEquals(push.sentAtMillis, line.at?.toEpochMilliseconds())
    }

    @Test
    fun aMencaoNoTextoVirouONomeComoNasMensagensDoApp() {
        val pushComMencao = push.copy(body = "Ana: oi @mention(<@$bia>)")

        val line = detail(canalDoServidor, row(), push = pushComMencao, names = mapOf(bia to "Bia")).line

        assertEquals("oi @Bia", line.text)
    }

    @Test
    fun semHoraDeEnvioAHoraDaLinhaEAAgora() {
        val line = detail(canalDoServidor, row(), push = push.copy(sentAtMillis = null)).line

        assertEquals(agora, line.at?.toEpochMilliseconds())
    }

    @Test
    fun webhookNoCanalTemONomeDoAutorExternoEOIconeGrandeContinuaSendoODoServidor() {
        val webhook = row(author = null, webhook = "wh-1", external = ExternalAuthorDto("Robô", "/webhooks/wh-1/avatar"))
        val foto = NotificationAvatar(byteArrayOf(5))

        val detail = detail(canalDoServidor, webhook, source = AvatarSource.Webhook("wh-1"), avatar = foto)

        assertEquals("Robô", detail.line.author)
        assertEquals("w:wh-1/Robô", detail.line.authorKey)
        assertEquals(foto, detail.line.avatar)
        assertEquals(NotificationIcon.Image(SERVER_PHOTO), detail.largeIcon)
    }

    @Test
    fun webhookSemFotoFicaComONomeSemFoto() {
        val webhook = row(author = null, webhook = "wh-1", external = ExternalAuthorDto("Robô", "https://exemplo.test/eu.png"))

        val line = detail(canalDoServidor, webhook).line

        assertEquals("Robô", line.author)
        assertNull(line.avatar)
    }

    @Test
    fun autorApagadoUsaONomeQueOServidorPosNoTitulo() {
        val line = detail(canalDoServidor, row(author = null)).line

        assertEquals("Ana", line.author)
        assertNull(line.authorKey)
    }

    @Test
    fun semLinhaNoCanalVaiONomeDoTituloDoPushSemFoto() {
        val line = detail(canalDoServidor, row = null).line

        assertEquals("Ana", line.author)
        assertNull(line.authorKey)
        assertNull(line.avatar)
    }

    @Test
    fun semNomeNenhumOAutorEUsuarioDesconhecido() {
        val semTitulo = push.copy(title = "", body = "oi")

        assertEquals("usuário", detail(canalDoServidor, row = null, push = semTitulo).line.author)
    }

    @Test
    fun naConversaDiretaOTituloEOServidorEAPessoaVaiNaLinha() {
        val detail = detail(conversaComBia, row(author = bia), names = mapOf(bia to "Bia"))

        assertEquals("CYBER DIVERGENTES", detail.heading)
        assertNull(detail.subText)
        assertEquals("Bia", detail.line.author)
        assertEquals(conversaComBia.accountId, detail.accountId)
        assertEquals(ConversationKind.Dm, detail.kind)
    }

    @Test
    fun naConversaDiretaOIconeGrandeEAFotoDaPessoa() {
        val foto = NotificationAvatar(imagem)

        val detail = detail(conversaComBia, row(author = bia), source = AvatarSource.User(bia), avatar = foto)

        assertEquals(NotificationIcon.Image(foto), detail.largeIcon)
        assertEquals(foto, detail.line.avatar)
    }

    @Test
    fun naConversaDiretaSemFotoOIconeGrandeSaoAsIniciaisDaPessoa() {
        assertEquals(NotificationIcon.Initials("Bia", bia), detail(conversaComBia, row(author = bia)).largeIcon)
    }

    @Test
    fun naConversaDiretaSemLinhaOAutorEAOutraPessoa() {
        val foto = NotificationAvatar(imagem)

        val detail = detail(conversaComBia, row = null, source = AvatarSource.User(bia), avatar = foto)

        assertEquals("Bia", detail.line.author)
        assertEquals("u:$bia", detail.line.authorKey)
        assertEquals(NotificationIcon.Image(foto), detail.largeIcon)
    }

    @Test
    fun fotoQueNaoEDaOutraPessoaNaoViraOIconeDaConversaDireta() {
        val foto = NotificationAvatar(imagem)

        val detail = detail(conversaComBia, row(author = ana), source = AvatarSource.User(ana), avatar = foto)

        assertEquals(NotificationIcon.Initials("Bia", bia), detail.largeIcon)
    }

    // A busca

    /** Uma conta de mentira: a linha de cada mensagem, a imagem de cada autor e a conversa que ela conhece. */
    private inner class FakeAccount(
        val rows: Map<String, NotificationItem> = mapOf(mensagem to row()),
        val avatars: FakeAvatars = FakeAvatars().apply { users[ana] = imagem },
        val conversation: PushConversation? = canalDoServidor,
    ) : PushSenderAccount {
        val rowRequests = ArrayList<String>()
        var rowFailure: Exception? = null

        /** O que a conta acha da mensagem do push (anexos e embeds), e o que cada pedido ao servidor custou. */
        var parts: MessageParts? = null
        var partsFailure: Exception? = null
        val partsRequests = ArrayList<String>()
        var thumbnail: ByteArray? = null
        val thumbnailRequests = ArrayList<String>()
        override val texts = TEXTS

        override suspend fun rowOf(push: PushNotification): NotificationItem? {
            rowRequests += push.messageId
            rowFailure?.let { throw it }
            return rows[push.messageId]
        }

        override suspend fun partsOf(push: PushNotification): MessageParts? {
            partsRequests += push.messageId
            partsFailure?.let { throw it }
            return parts
        }

        override suspend fun thumbnail(push: PushNotification, attachmentId: String): ByteArray? {
            thumbnailRequests += attachmentId
            return thumbnail
        }

        override suspend fun avatar(source: AvatarSource): ByteArray? = avatars.of(source)

        override fun conversationOf(channelId: String): PushConversation? = conversation

        /** Os nomes de exibição que a conta conhece. */
        var names: Map<String, String> = emptyMap()

        override fun userName(userId: String): String? = names[userId]
    }

    private class FakeAccounts(
        val holders: Map<String, List<String>> = emptyMap(),
        val accounts: Map<String, PushSenderAccount> = emptyMap(),
    ) : PushSenderAccounts {
        val lookups = ArrayList<String>()
        val readied = ArrayList<Pair<String, String>>()

        override suspend fun accountsWith(conversationId: String): List<String> {
            lookups += conversationId
            return holders[conversationId].orEmpty()
        }

        override fun account(accountId: String): PushSenderAccount? = accounts[accountId]

        override suspend fun awaitReady(accountId: String, conversationId: String) {
            readied += accountId to conversationId
        }
    }

    private class FakeEnv(
        override var lockEnabled: Boolean,
        var serving: PushSenderAccounts? = null,
        var opensWithoutUser: PushSenderAccounts? = null,
    ) : PushSenderEnvironment {
        val log = ArrayList<String>()

        override fun serving(): PushSenderAccounts? = serving

        override suspend fun openWithoutUser(): PushSenderAccounts? {
            log += "openWithoutUser"
            return opensWithoutUser
        }
    }

    /** Uma conta que conhece o canal. */
    private fun accountsWith(account: PushSenderAccount, id: String = "conta-a") =
        FakeAccounts(holders = mapOf(canal to listOf(id)), accounts = mapOf(id to account))

    private fun TestScope.resolver(
        env: FakeEnv,
        enabled: () -> Boolean = { true },
        limit: Duration = PushSenderResolver.LIMIT,
        images: () -> Boolean = { false },
    ) = PushSenderResolver(env, backgroundScope, enabled, limit, testTimeSource, images = images) { agora }

    private suspend fun PushSenderResolver.detail(push: PushNotification = this@PushSenderTest.push): PushDetail? = detailOf(push)

    // Como chega a uma sessão

    @Test
    fun comSessaoAbertaRefazNaHoraMesmoComOBloqueioLigado() = runTest {
        val accounts = accountsWith(FakeAccount())
        val env = FakeEnv(lockEnabled = true, serving = accounts)

        val detail = resolver(env).detail()

        assertEquals("CYBER DIVERGENTES #bate-papo-uol", detail?.heading)
        assertEquals(NotificationAvatar(imagem), detail?.line?.avatar)
        assertEquals(emptyList(), env.log)
        assertEquals(listOf("conta-a" to canal), accounts.readied)
    }

    @Test
    fun comOBloqueioDesligadoESemSessaoAbreASessaoSemAPessoa() = runTest {
        val env = FakeEnv(lockEnabled = false, opensWithoutUser = accountsWith(FakeAccount()))

        assertNotNull(resolver(env).detail())
        assertEquals(listOf("openWithoutUser"), env.log)
    }

    @Test
    fun comOBloqueioDesligadoQueNaoAbreOPushFicaComoChegou() = runTest {
        val env = FakeEnv(lockEnabled = false, opensWithoutUser = null)

        assertNull(resolver(env).detail())
        assertEquals(listOf("openWithoutUser"), env.log)
    }

    @Test
    fun comOBloqueioLigadoESemSessaoNaoFazNadaNemAbreSessao() = runTest {
        val accounts = accountsWith(FakeAccount())
        val env = FakeEnv(lockEnabled = true, serving = null, opensWithoutUser = accounts)

        assertNull(resolver(env).detail())
        assertEquals(emptyList(), env.log)
        assertEquals(emptyList(), accounts.lookups)
    }

    @Test
    fun comAPrivacidadeEscondendoOuSemPermissaoNaoAbreSessaoNemBusca() = runTest {
        val accounts = accountsWith(FakeAccount())
        val env = FakeEnv(lockEnabled = false, serving = accounts, opensWithoutUser = accounts)

        assertNull(resolver(env, enabled = { false }).detail())
        assertEquals(emptyList(), env.log)
        assertEquals(emptyList(), accounts.lookups)
    }

    // A conta

    @Test
    fun semContaQueConhecaOCanalOPushFicaComoChegou() = runTest {
        val account = FakeAccount()
        val env = FakeEnv(lockEnabled = false, serving = FakeAccounts(holders = emptyMap(), accounts = mapOf("conta-a" to account)))

        assertNull(resolver(env).detail())
        assertEquals(emptyList(), account.rowRequests)
    }

    @Test
    fun comDuasContasQueConhecemOCanalNadaEPedidoParaNenhuma() = runTest {
        val a = FakeAccount()
        val b = FakeAccount()
        val accounts = FakeAccounts(holders = mapOf(canal to listOf("conta-a", "conta-b")), accounts = mapOf("conta-a" to a, "conta-b" to b))

        assertNull(resolver(FakeEnv(lockEnabled = false, serving = accounts)).detail())
        assertEquals(emptyList(), a.rowRequests)
        assertEquals(emptyList(), b.rowRequests)
        assertEquals(emptyList(), accounts.readied)
    }

    @Test
    fun aMesmaContaRepetidaContaUmaVezSo() = runTest {
        val accounts = FakeAccounts(holders = mapOf(canal to listOf("conta-a", "conta-a")), accounts = mapOf("conta-a" to FakeAccount()))

        assertNotNull(resolver(FakeEnv(lockEnabled = false, serving = accounts)).detail())
    }

    @Test
    fun contaSemSessaoOuQueNaoConheceAConversaDeixaOPushComoChegou() = runTest {
        val semSessao = FakeAccounts(holders = mapOf(canal to listOf("conta-a")), accounts = emptyMap())
        val semConversa = accountsWith(FakeAccount(conversation = null))

        assertNull(resolver(FakeEnv(lockEnabled = false, serving = semSessao)).detail())
        assertNull(resolver(FakeEnv(lockEnabled = false, serving = semConversa)).detail())
    }

    // Quem escreveu

    @Test
    fun mensagemSemLinhaNaCaixaVaiSemFotoMasNoPadraoNovo() = runTest {
        val account = FakeAccount(rows = emptyMap())

        val detail = resolver(FakeEnv(lockEnabled = false, serving = accountsWith(account))).detail()

        assertEquals("CYBER DIVERGENTES #bate-papo-uol", detail?.heading)
        assertNull(detail?.line?.avatar)
        assertEquals(emptyList(), account.avatars.requests)
    }

    @Test
    fun semLinhaNaCaixaOAutorQueOPushDizTemAFotoDele() = runTest {
        val webhook = "1a2b3c4d-6666-4666-8666-666666666663"
        val account = FakeAccount(rows = emptyMap(), avatars = FakeAvatars().apply { users[ana] = imagem; webhooks[webhook] = byteArrayOf(9) })
        val resolver = resolver(FakeEnv(lockEnabled = false, serving = accountsWith(account)))

        val daAna = resolver.detail(push.copy(notificationId = null, authorId = ana))
        assertEquals(NotificationAvatar(imagem), daAna?.line?.avatar)
        assertEquals("u:$ana", daAna?.line?.authorKey)

        val doBot = resolver.detail(
            push.copy(title = "Bot", body = "Bot: saiu", notificationId = null, webhookId = webhook, authorAvatarUrl = "/webhooks/$webhook/avatar"),
        )
        assertEquals(NotificationAvatar(byteArrayOf(9)), doBot?.line?.avatar)
        assertEquals("w:$webhook/Bot", doBot?.line?.authorKey)
        assertEquals(listOf("user:$ana", "webhook:$webhook"), account.avatars.requests)
    }

    @Test
    fun semLinhaNemAutorNoPushOAutorVemDaMensagem() = runTest {
        // Um servidor sem `webhook_id` no push e um canal em "todas" (sem linha na caixa): é a mensagem que diz quem escreveu.
        val webhook = "1a2b3c4d-6666-4666-8666-666666666664"
        val url = "https://cdn.discordapp.com/avatars/1/abc.png"
        val account = FakeAccount(rows = emptyMap(), avatars = FakeAvatars().apply { externals[url] = byteArrayOf(7) }).apply {
            parts = MessageParts("Teste", emptyList(), emptyList(), MessageAuthor(null, webhook, "ProDesert22", url))
        }
        val resolver = resolver(FakeEnv(lockEnabled = false, serving = accountsWith(account)))

        val detail = assertNotNull(resolver.detail(push.copy(title = "ProDesert22", body = "ProDesert22: Teste", notificationId = null)))

        assertEquals(NotificationAvatar(byteArrayOf(7)), detail.line.avatar)
        assertEquals("w:$webhook/ProDesert22", detail.line.authorKey)
        assertEquals("ProDesert22", detail.line.author)
        assertEquals(listOf("external:$url"), account.avatars.requests)
        assertEquals(listOf(mensagem), account.partsRequests)
    }

    @Test
    fun semLinhaNemAutorNoPushOUsuarioDaMensagemTemAFotoENomeDele() = runTest {
        val account = FakeAccount(rows = emptyMap()).apply {
            parts = MessageParts("oi", emptyList(), emptyList(), MessageAuthor(ana, null, null, null))
            names = mapOf(ana to "Ana Clara")
        }
        val resolver = resolver(FakeEnv(lockEnabled = false, serving = accountsWith(account)))

        val detail = assertNotNull(resolver.detail(push.copy(notificationId = null)))

        assertEquals(NotificationAvatar(imagem), detail.line.avatar)
        assertEquals("u:$ana", detail.line.authorKey)
        assertEquals("Ana Clara", detail.line.author)
    }

    @Test
    fun oPushQueDizQuemEscreveuNaoPedeAMensagemSoPorIsso() = runTest {
        val account = FakeAccount(rows = emptyMap())
        val resolver = resolver(FakeEnv(lockEnabled = false, serving = accountsWith(account)))

        resolver.detail(push.copy(notificationId = null, authorId = ana))

        assertEquals(emptyList(), account.partsRequests)
    }

    @Test
    fun linhaDeOutraConversaNaoValeParaOPush() = runTest {
        val account = FakeAccount(rows = mapOf(mensagem to row(channel = "outro-canal")))

        val detail = resolver(FakeEnv(lockEnabled = false, serving = accountsWith(account))).detail()

        assertNull(detail?.line?.avatar)
        assertEquals(emptyList(), account.avatars.requests)
    }

    @Test
    fun webhookComOCaminhoDoProprioWebhookTemAFotoDele() = runTest {
        val account = FakeAccount(
            rows = mapOf(mensagem to row(author = null, webhook = "wh-1", external = ExternalAuthorDto("Robô", "/webhooks/wh-1/avatar"))),
            avatars = FakeAvatars().apply { webhooks["wh-1"] = imagem },
        )

        val detail = resolver(FakeEnv(lockEnabled = false, serving = accountsWith(account))).detail()

        assertEquals("Robô", detail?.line?.author)
        assertEquals(NotificationAvatar(imagem), detail?.line?.avatar)
        assertEquals(listOf("webhook:wh-1"), account.avatars.requests)
    }

    @Test
    fun webhookComEnderecoDeTerceiroNaoPedeFotoNenhuma() = runTest {
        val account = FakeAccount(
            rows = mapOf(mensagem to row(author = null, webhook = "wh-1", external = ExternalAuthorDto("Robô", "https://exemplo.test/eu.png"))),
            avatars = FakeAvatars().apply { webhooks["wh-1"] = imagem },
        )

        val detail = resolver(FakeEnv(lockEnabled = false, serving = accountsWith(account))).detail()

        assertEquals("Robô", detail?.line?.author)
        assertNull(detail?.line?.avatar)
        assertEquals(emptyList(), account.avatars.requests)
    }

    @Test
    fun autorApagadoNaoTemFotoNemPedido() = runTest {
        val account = FakeAccount(rows = mapOf(mensagem to row(author = null)))

        val detail = resolver(FakeEnv(lockEnabled = false, serving = accountsWith(account))).detail()

        assertNull(detail?.line?.avatar)
        assertEquals(emptyList(), account.avatars.requests)
    }

    @Test
    fun autorSemFotoFicaSemFoto() = runTest {
        val account = FakeAccount(avatars = FakeAvatars())

        val detail = resolver(FakeEnv(lockEnabled = false, serving = accountsWith(account))).detail()

        assertNull(detail?.line?.avatar)
        assertEquals(listOf("user:$ana"), account.avatars.requests)
    }

    @Test
    fun naConversaDiretaSemLinhaAFotoDaOutraPessoaVemSemPedirACaixa() = runTest {
        val account = FakeAccount(
            rows = emptyMap(),
            avatars = FakeAvatars().apply { users[bia] = imagem },
            conversation = conversaComBia,
        )

        val detail = resolver(FakeEnv(lockEnabled = false, serving = accountsWith(account))).detail()

        assertEquals(NotificationIcon.Image(NotificationAvatar(imagem)), detail?.largeIcon)
        assertEquals(listOf("user:$bia"), account.avatars.requests)
    }

    // Falhas

    @Test
    fun falhaDaLinhaOuDaFotoRefazOPushSemOQueFaltouESemLancar() = runTest {
        val semLinha = FakeAccount().apply { rowFailure = java.io.IOException("sem rede") }
        val semFoto = FakeAccount().apply { avatars.failure = java.io.IOException("sem rede") }

        val a = resolver(FakeEnv(lockEnabled = false, serving = accountsWith(semLinha))).detail()
        val b = resolver(FakeEnv(lockEnabled = false, serving = accountsWith(semFoto))).detail()

        assertEquals("CYBER DIVERGENTES #bate-papo-uol", a?.heading)
        assertNull(a?.line?.avatar)
        assertEquals("CYBER DIVERGENTES #bate-papo-uol", b?.heading)
        assertNull(b?.line?.avatar)
    }

    @Test
    fun aCaixaQueRecebe429FazUmPedidoSoEOPushSegueSemFoto() = runTest {
        val fetches = Fetches(failure = ApiException(429, "Muitas requisições", null, null))
        val avatars = FakeAvatars().apply { users[ana] = imagem }
        val directory = Directory().apply { channels[canal] = channel(canal, "bate-papo-uol") }
        val account = sender(FakeInbox(), fetches, avatars, directory)
        val env = FakeEnv(lockEnabled = false, serving = accountsWith(account))

        val detail = resolver(env).detail()

        assertEquals("CYBER DIVERGENTES #bate-papo-uol", detail?.heading)
        assertEquals(1, fetches.count)
        assertEquals(emptyList(), avatars.requests)
    }

    @Test
    fun aSessaoQueNaoAbreNaoLancaNada() = runTest {
        val env = object : PushSenderEnvironment {
            override val lockEnabled = false
            override fun serving(): PushSenderAccounts? = null
            override suspend fun openWithoutUser(): PushSenderAccounts? = throw IllegalStateException("registro fechado")
        }

        assertNull(PushSenderResolver(env, backgroundScope, { true }, timeSource = testTimeSource).detailOf(push))
    }

    @Test
    fun cancelamentoNaoViraPushSemFoto() = runTest {
        val account = FakeAccount().apply { rowFailure = CancellationException("cancelado") }
        val env = FakeEnv(lockEnabled = false, serving = accountsWith(account))

        assertFailsWith<CancellationException> { resolver(env).detail() }
    }

    // Teto de tempo

    @Test
    fun fotoQueNaoChegaNoTetoDeixaOPushComoChegouNoTetoExato() = runTest {
        val account = FakeAccount().apply { avatars.wait = 1.hours }
        val env = FakeEnv(lockEnabled = false, serving = accountsWith(account))

        assertNull(resolver(env, limit = 8.seconds).detail())
        assertEquals(8_000L, testScheduler.currentTime)
    }

    @Test
    fun fotoQueChegaAntesDoTetoEntra() = runTest {
        val account = FakeAccount().apply { avatars.wait = 7.seconds }
        val env = FakeEnv(lockEnabled = false, serving = accountsWith(account))

        assertEquals(NotificationAvatar(imagem), resolver(env, limit = 8.seconds).detail()?.line?.avatar)
        assertEquals(7_000L, testScheduler.currentTime)
    }

    @Test
    fun depoisDeEstourarOTetoOsPushesSeguintesNaoBuscamAteApausaPassar() = runTest {
        val account = FakeAccount().apply { avatars.wait = 1.hours }
        val accounts = accountsWith(account)
        val resolver = resolver(FakeEnv(lockEnabled = false, serving = accounts), limit = 8.seconds)
        assertNull(resolver.detail())
        val asked = accounts.lookups.size

        // Dentro da pausa: nada é consultado.
        assertNull(resolver.detail())
        assertEquals(asked, accounts.lookups.size)

        // Passada a pausa, a busca volta (e agora a foto chega).
        delay(PushSenderResolver.STALL_PAUSE)
        account.avatars.wait = Duration.ZERO
        assertEquals(NotificationAvatar(imagem), resolver.detail()?.line?.avatar)
        assertEquals(asked + 1, accounts.lookups.size)
    }

    @Test
    fun falhaQueNaoEEstouroDoTetoNaoPausaAsBuscas() = runTest {
        val account = FakeAccount().apply { rowFailure = java.io.IOException("sem rede") }
        val resolver = resolver(FakeEnv(lockEnabled = false, serving = accountsWith(account)))
        assertNull(resolver.detail()?.line?.avatar)

        account.rowFailure = null
        assertEquals(NotificationAvatar(imagem), resolver.detail()?.line?.avatar)
    }

    // Um push sem texto (só anexo ou embed): o que a mensagem tem

    private val semTexto = PushNotification(canal, mensagem, "Ana", "Ana: ", sentAtMillis = 1_800_000_000_000L, notificationId = "n-1")
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 5, 6)

    private fun foto(status: String? = null, thumbnail: String? = "t1") =
        AttachmentDto(id = "a1", fileName = "f.jpg", mimeType = "image/jpeg", thumbnailId = thumbnail, moderationStatus = status)

    @Test
    fun pushSemTextoComSessaoDizOQueFoiEnviadoELevaAMiniatura() = runTest {
        val account = FakeAccount().apply {
            parts = MessageParts(null, listOf(foto()), emptyList())
            thumbnail = jpeg
        }
        val env = FakeEnv(lockEnabled = false, serving = accountsWith(account))

        val detail = assertNotNull(resolver(env, images = { true }).detail(semTexto))

        assertEquals("📷 Foto", detail.line.text)
        assertEquals("image/jpeg", detail.line.image?.mimeType)
        assertContentEquals(jpeg, detail.line.image?.bytes)
        assertEquals(listOf(mensagem), account.partsRequests)
        assertEquals(listOf("a1"), account.thumbnailRequests)
    }

    @Test
    fun semPermissaoParaImagemAMiniaturaNaoEPedida() = runTest {
        val account = FakeAccount().apply {
            parts = MessageParts(null, listOf(foto()), emptyList())
            thumbnail = jpeg
        }
        val env = FakeEnv(lockEnabled = false, serving = accountsWith(account))

        val detail = assertNotNull(resolver(env, images = { false }).detail(semTexto))

        assertEquals("📷 Foto", detail.line.text)
        assertNull(detail.line.image)
        assertEquals(emptyList(), account.thumbnailRequests)
    }

    @Test
    fun pushComTextoEFotoLevaAMiniaturaAntesDaLegenda() = runTest {
        val account = FakeAccount().apply {
            parts = MessageParts("oi", listOf(foto()), emptyList())
            thumbnail = jpeg
        }
        val env = FakeEnv(lockEnabled = false, serving = accountsWith(account))

        val detail = assertNotNull(resolver(env, images = { true }).detail())

        assertEquals("oi", detail.line.text)
        assertTrue(detail.line.image != null)
        assertEquals("📷 Foto", detail.line.imageLabel)
        assertEquals(listOf(mensagem), account.partsRequests)
        assertEquals(listOf("a1"), account.thumbnailRequests)
    }

    @Test
    fun pushComTextoSemImagensPermitidasNaoPedeAMensagemNemAMiniatura() = runTest {
        val account = FakeAccount().apply { parts = MessageParts("oi", listOf(foto()), emptyList()) }
        val env = FakeEnv(lockEnabled = false, serving = accountsWith(account))

        val detail = assertNotNull(resolver(env, images = { false }).detail())

        assertEquals("oi", detail.line.text)
        assertNull(detail.line.image)
        assertNull(detail.line.imageLabel)
        assertEquals(emptyList(), account.partsRequests)
        assertEquals(emptyList(), account.thumbnailRequests)
    }

    @Test
    fun pushComTextoSemAnexoQueApareceNaoLevaImagem() = runTest {
        val account = FakeAccount().apply { parts = MessageParts("oi", emptyList(), emptyList()) }
        val env = FakeEnv(lockEnabled = false, serving = accountsWith(account))

        val detail = assertNotNull(resolver(env, images = { true }).detail())

        assertEquals("oi", detail.line.text)
        assertNull(detail.line.image)
        assertNull(detail.line.imageLabel)
        assertEquals(emptyList(), account.thumbnailRequests)
    }

    @Test
    fun pushSemTextoQueAContaNaoAchaOuQueFalhaDizQueVeioAlgo() = runTest {
        val account = FakeAccount()
        val env = FakeEnv(lockEnabled = false, serving = accountsWith(account))
        val resolver = resolver(env, images = { true })

        assertEquals("Enviou um anexo ou embed", resolver.detail(semTexto)?.line?.text)

        account.partsFailure = java.io.IOException("sem rede")
        assertEquals("Enviou um anexo ou embed", resolver.detail(semTexto)?.line?.text)
        assertEquals(listOf(mensagem, mensagem), account.partsRequests, "um pedido por push, sem repetir")
    }

    @Test
    fun mensagemQueJaNaoTemAnexoNemEmbedDizQueVeioAlgo() = runTest {
        val account = FakeAccount().apply { parts = MessageParts("", emptyList(), emptyList()) }
        val env = FakeEnv(lockEnabled = false, serving = accountsWith(account))

        assertEquals("Enviou um anexo ou embed", resolver(env, images = { true }).detail(semTexto)?.line?.text)
    }

    @Test
    fun anexoSensivelNoPushSemTextoFicaGenericoESemMiniatura() = runTest {
        val account = FakeAccount().apply {
            parts = MessageParts(null, listOf(foto(status = "sensitive")), emptyList())
            thumbnail = jpeg
        }
        val env = FakeEnv(lockEnabled = false, serving = accountsWith(account))

        val detail = assertNotNull(resolver(env, images = { true }).detail(semTexto))

        assertEquals("Anexo", detail.line.text)
        assertNull(detail.line.image)
        assertEquals(emptyList(), account.thumbnailRequests)
    }

    @Test
    fun anexoSemMiniaturaDoServidorOuQueNaoEImagemFicaSoComOTexto() = runTest {
        val semMiniatura = FakeAccount().apply { parts = MessageParts(null, listOf(foto(thumbnail = null)), emptyList()) }
        val naoEImagem = FakeAccount().apply {
            parts = MessageParts(null, listOf(foto()), emptyList())
            thumbnail = byteArrayOf(1, 2, 3)
        }

        val first = resolver(FakeEnv(lockEnabled = false, serving = accountsWith(semMiniatura)), images = { true }).detail(semTexto)
        val second = resolver(FakeEnv(lockEnabled = false, serving = accountsWith(naoEImagem)), images = { true }).detail(semTexto)

        assertEquals("📷 Foto", first?.line?.text)
        assertEquals("📷 Foto", second?.line?.text)
        assertNull(first?.line?.image)
        assertNull(second?.line?.image)
        assertEquals(emptyList(), semMiniatura.thumbnailRequests)
    }

    private fun mensagemDoServidor(id: String, attachments: List<AttachmentDto> = emptyList()) =
        MessageDto(id = id, channelId = canal, createdAt = "2026-01-01T10:00:00Z", attachments = attachments)

    @Test
    fun aContaAchaAMensagemDoPushEntreAsMaisNovasNumPedidoSo() = runTest {
        var requests = 0
        val sender = InboxPushSender(
            "conta-a", FakeInbox(), Fetches()::fetch, FakeAvatars(), Directory(), { info() }, TEXTS,
            newest = { channel ->
                requests++
                assertEquals(canal, channel)
                listOf(mensagemDoServidor("outra"), mensagemDoServidor(mensagem, listOf(foto())))
            },
        )

        val parts = sender.partsOf(semTexto)

        assertEquals(listOf("a1"), parts?.attachments?.map { it.id })
        assertEquals(1, requests)
    }

    @Test
    fun mensagemQueNaoEstaEntreAsMaisNovasOuContaSemOPedidoNaoTemPartes() = runTest {
        val foraDaPagina = InboxPushSender(
            "conta-a", FakeInbox(), Fetches()::fetch, FakeAvatars(), Directory(), { info() }, TEXTS,
            newest = { listOf(mensagemDoServidor("outra")) },
        )

        assertNull(foraDaPagina.partsOf(semTexto))
        assertNull(sender().partsOf(semTexto))
    }

    @Test
    fun miniaturaDoPushVaiPeloMesmoCaminhoDasMiniaturasDaConta() = runTest {
        val asked = ArrayList<String>()
        val comMiniaturas = InboxPushSender(
            "conta-a", FakeInbox(), Fetches()::fetch, FakeAvatars(), Directory(), { info() }, TEXTS,
            thumbnails = AttachmentThumbnails { message, attachment ->
                asked += "$message/$attachment"
                jpeg
            },
        )

        assertContentEquals(jpeg, comMiniaturas.thumbnail(semTexto, "a1"))
        assertEquals(listOf("$mensagem/a1"), asked)
        assertNull(sender().thumbnail(semTexto, "a1"))
    }

    @Test
    fun pushSoDeEmbedUsaOTituloDele() = runTest {
        val account = FakeAccount().apply { parts = MessageParts(null, emptyList(), listOf(EmbedDto("e1", title = "Lançamento"))) }
        val env = FakeEnv(lockEnabled = false, serving = accountsWith(account))

        assertEquals("Lançamento", resolver(env, images = { true }).detail(semTexto)?.line?.text)
    }
}

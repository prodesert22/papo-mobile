package chat.papo.mobile

import chat.papo.mobile.chat.AvatarSource
import chat.papo.mobile.chat.ConversationKind
import chat.papo.mobile.chat.NotificationAccountInfo
import chat.papo.mobile.chat.NotificationAvatar
import chat.papo.mobile.chat.IndexedAccountInput
import chat.papo.mobile.chat.NotificationAccountIndex
import chat.papo.mobile.chat.NotificationIcon
import chat.papo.mobile.chat.NotificationItem
import chat.papo.mobile.chat.PushConversation
import chat.papo.mobile.chat.PushAuthorAvatars
import chat.papo.mobile.chat.PushAvatarRequest
import chat.papo.mobile.chat.PushDetail
import chat.papo.mobile.chat.PushWithoutSession
import chat.papo.mobile.chat.pushDetailFromPush
import chat.papo.mobile.chat.readPush
import chat.papo.mobile.chat.PushNotification
import chat.papo.mobile.chat.PushSenderAccount
import chat.papo.mobile.chat.PushSenderAccounts
import chat.papo.mobile.chat.PushSenderEnvironment
import chat.papo.mobile.chat.PushSenderResolver
import chat.papo.mobile.chat.NotificationLine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * O push refeito com o app bloqueado, sem sessão, só com o que ele traz: só quando nenhuma sessão está ao alcance (a sessão sempre
 * ganha), só com o conteúdo à mostra, com o teto de tempo; e o que [pushDetailFromPush] e [PushWithoutSession] montam (o índice
 * das contas dá a conta e o ícone do servidor; a foto só pelo endereço aceito).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PushSenderCacheTest {
    private val canal = "7a2e2c1b-2222-4222-8222-222222222222"
    private val mensagem = "5b1d9e7c-3333-4333-8333-333333333333"
    private val ana = "0b6f1c1a-4444-4444-8444-444444444444"
    private val foto = byteArrayOf(1, 2, 3)
    private val servidor = byteArrayOf(7, 7)
    private val agora = 1_800_000_100_000L
    private val push = PushNotification(canal, mensagem, "ana", "ana: oi", sentAtMillis = 1_800_000_000_000L, notificationId = "n-1")
    private val info = NotificationAccountInfo("CYBER DIVERGENTES", NotificationAvatar(servidor), "eu", multipleAccounts = false)
    private val canalDoServidor = PushConversation("conta-a", ConversationKind.Channel, "geral", null, info)

    private val doCache = PushDetail(
        accountId = "conta-a",
        kind = ConversationKind.Channel,
        heading = "do cache",
        subText = null,
        largeIcon = NotificationIcon.Initials("c", "c"),
        line = NotificationLine("Ana", "oi", Instant.fromEpochMilliseconds(agora)),
        selfName = "Você",
    )

    private class Env(override var lockEnabled: Boolean, var serving: PushSenderAccounts? = null, var opens: PushSenderAccounts? = null) : PushSenderEnvironment {
        val log = ArrayList<String>()

        override fun serving(): PushSenderAccounts? = serving

        override suspend fun openWithoutUser(): PushSenderAccounts? {
            log += "openWithoutUser"
            return opens
        }
    }

    private inner class Account(val conversation: PushConversation? = canalDoServidor, val row: NotificationItem? = row()) : PushSenderAccount {
        override val texts = CACHE_TEXTS

        override suspend fun rowOf(push: PushNotification): NotificationItem? = row

        override suspend fun avatar(source: AvatarSource): ByteArray? = foto

        override fun conversationOf(channelId: String): PushConversation? = conversation

        override fun userName(userId: String): String? = "Ana Souza"
    }

    private fun row() = NotificationItem(
        id = "n-1",
        messageId = mensagem,
        channelId = canal,
        authorId = ana,
        webhookId = null,
        externalAuthor = null,
        content = "oi",
        read = false,
        createdAt = "2027-01-15T08:00:00Z",
    )

    private inner class Accounts(val account: PushSenderAccount) : PushSenderAccounts {
        override suspend fun accountsWith(conversationId: String): List<String> = listOf("conta-a")

        override fun account(accountId: String): PushSenderAccount = account

        override suspend fun awaitReady(accountId: String, conversationId: String) = Unit
    }

    /** O que o cache devolveu a quem perguntou: guarda os pushes que viu. */
    private class WithoutSession(var answer: PushDetail?, var failure: Exception? = null, var wait: Duration = Duration.ZERO) {
        val asked = ArrayList<PushNotification>()

        suspend fun detailOf(push: PushNotification): PushDetail? {
            asked += push
            delay(wait)
            failure?.let { throw it }
            return answer
        }
    }

    private fun TestScope.resolver(
        env: Env,
        withoutSession: WithoutSession? = null,
        enabled: () -> Boolean = { true },
        limit: Duration = PushSenderResolver.LIMIT,
    ) = PushSenderResolver(env, backgroundScope, enabled, limit, testTimeSource, withoutSession?.let { it::detailOf }) { agora }

    // Quando o cache vale

    @Test
    fun comOAppBloqueadoESemSessaoOPushSaiRefeitoPeloCacheSemAbrirSessao() = runTest {
        val cache = WithoutSession(doCache)
        val env = Env(lockEnabled = true)

        assertEquals(doCache, resolver(env, cache).detailOf(push))

        assertEquals(listOf(push), cache.asked)
        assertEquals(emptyList(), env.log)
    }

    @Test
    fun comOBloqueioDesligadoQueNaoAbreASessaoOCacheAindaRefazOPush() = runTest {
        val cache = WithoutSession(doCache)
        val env = Env(lockEnabled = false, opens = null)

        assertEquals(doCache, resolver(env, cache).detailOf(push))

        assertEquals(listOf("openWithoutUser"), env.log)
    }

    @Test
    fun comSessaoAbertaOCacheNaoELidoEOQueASessaoSabeGanha() = runTest {
        val cache = WithoutSession(doCache)
        val env = Env(lockEnabled = true, serving = Accounts(Account()))

        val detail = assertNotNull(resolver(env, cache).detailOf(push))

        assertEquals("CYBER DIVERGENTES #geral", detail.heading)
        assertEquals(emptyList(), cache.asked)
    }

    @Test
    fun comSessaoQueNaoConheceAConversaOCacheTambemNaoELido() = runTest {
        val cache = WithoutSession(doCache)
        val env = Env(lockEnabled = true, serving = Accounts(Account(conversation = null)))

        assertNull(resolver(env, cache).detailOf(push))

        assertEquals(emptyList(), cache.asked)
    }

    @Test
    fun sessaoAbertaSemPessoaPeloBloqueioDesligadoTambemNaoLeOCache() = runTest {
        val cache = WithoutSession(doCache)
        val env = Env(lockEnabled = false, opens = Accounts(Account()))

        assertEquals("CYBER DIVERGENTES #geral", resolver(env, cache).detailOf(push)?.heading)

        assertEquals(emptyList(), cache.asked)
    }

    @Test
    fun comOConteudoEscondidoOuSemPermissaoOCacheNaoELido() = runTest {
        val cache = WithoutSession(doCache)

        assertNull(resolver(Env(lockEnabled = true), cache, enabled = { false }).detailOf(push))

        assertEquals(emptyList(), cache.asked)
    }

    @Test
    fun semOCacheOPushFicaComoChegou() = runTest {
        assertNull(resolver(Env(lockEnabled = true)).detailOf(push))
    }

    @Test
    fun cacheQueNaoConheceAConversaDeixaOPushComoChegou() = runTest {
        assertNull(resolver(Env(lockEnabled = true), WithoutSession(null)).detailOf(push))
    }

    // Falha e teto

    @Test
    fun cacheQueFalhaDeixaOPushComoChegouECancelamentoSobe() = runTest {
        val cache = WithoutSession(doCache, failure = IllegalStateException("trancado"))
        val resolver = resolver(Env(lockEnabled = true), cache)

        assertNull(resolver.detailOf(push))

        cache.failure = CancellationException("cancelado")
        assertFailsWith<CancellationException> { resolver.detailOf(push) }
    }

    @Test
    fun cacheQueDemoraAlemDoTetoDeixaOPushComoChegouSemPararOsSeguintes() = runTest {
        val cache = WithoutSession(doCache, wait = 10.seconds)
        val resolver = resolver(Env(lockEnabled = true), cache, limit = 2.seconds)

        assertNull(resolver.detailOf(push))

        cache.wait = Duration.ZERO
        assertEquals(doCache, resolver.detailOf(push))
    }

    // O push só com o que ele traz

    private val papo = "https://papo.exemplo.org"
    private val eu = "9e8d7c6b-7777-4777-8777-777777777777"
    private val webhook = "1a2b3c4d-6666-4666-8666-666666666663"

    private fun pushCompleto(
        channelType: String = "text",
        extra: Map<String, String> = emptyMap(),
        semChaves: Set<String> = emptySet(),
    ): PushNotification {
        val data = mapOf(
            "channel_id" to canal,
            "message_id" to mensagem,
            "author_id" to ana,
            "author_avatar_url" to "$papo/users/$ana/avatar?v=abc123",
            "server_url" to papo,
            "recipient_id" to eu,
            "server_name" to "Servidor Teste",
            "channel_type" to channelType,
            "channel_name" to "geral",
            "author_name" to "Ana Souza",
        ) + extra - semChaves
        return assertNotNull(readPush("ana", "ana: oi", data, 1_800_000_000_000L))
    }

    private fun conhecida(multiple: Boolean = false) = chat.papo.mobile.chat.IndexedMatch(
        "conta-a",
        chat.papo.mobile.chat.IndexedAccount(papo, eu, "eu", chat.papo.mobile.chat.CachedImage(servidor, 1L)),
        multiple,
    )

    @Test
    fun numCanalOTituloEOsNomesVemDoPushEOIconeDoIndice() {
        val detail = assertNotNull(pushDetailFromPush(pushCompleto(), conhecida(), NotificationAvatar(foto), CACHE_TEXTS, agora))

        assertEquals("conta-a", detail.accountId)
        assertEquals(ConversationKind.Channel, detail.kind)
        assertEquals("Servidor Teste #geral", detail.heading)
        assertNull(detail.subText)
        assertEquals(NotificationIcon.Image(NotificationAvatar(servidor)), detail.largeIcon)
        assertEquals("Ana Souza", detail.line.author)
        assertEquals("oi", detail.line.text)
        assertEquals(NotificationAvatar(foto), detail.line.avatar)
        assertEquals("u:$ana", detail.line.authorKey)
    }

    @Test
    fun comVariasContasOUsuarioVaiNoTextoPequeno() {
        val detail = assertNotNull(pushDetailFromPush(pushCompleto(), conhecida(multiple = true), null, CACHE_TEXTS, agora))

        assertEquals("@eu", detail.subText)
    }

    @Test
    fun contaDesconhecidaFicaSemContaEComAsIniciaisDoServidor() {
        val detail = assertNotNull(pushDetailFromPush(pushCompleto(), null, null, CACHE_TEXTS, agora))

        assertNull(detail.accountId)
        assertNull(detail.subText)
        assertTrue(detail.largeIcon is NotificationIcon.Initials)
        assertEquals("Servidor Teste", (detail.largeIcon as NotificationIcon.Initials).text)
        assertNull(detail.line.avatar)
    }

    @Test
    fun numaConversaDiretaOTituloEOServidorEOIconeEAFotoDaPessoa() {
        val push = pushCompleto(channelType = "dm")
        assertNull(push.channelName)

        val detail = assertNotNull(pushDetailFromPush(push, conhecida(), NotificationAvatar(foto), CACHE_TEXTS, agora))

        assertEquals(ConversationKind.Dm, detail.kind)
        assertEquals("Servidor Teste", detail.heading)
        assertEquals(NotificationIcon.Image(NotificationAvatar(foto)), detail.largeIcon)
        assertEquals("Ana Souza", detail.line.author)
    }

    @Test
    fun conversaDiretaSemFotoFicaComAsIniciaisDaPessoa() {
        val detail = assertNotNull(pushDetailFromPush(pushCompleto(channelType = "dm"), conhecida(), null, CACHE_TEXTS, agora))

        assertEquals(NotificationIcon.Initials("Ana Souza", ana), detail.largeIcon)
    }

    @Test
    fun pushSemOsNomesFicaComoChegou() {
        assertNull(pushDetailFromPush(pushCompleto(semChaves = setOf("server_name")), conhecida(), null, CACHE_TEXTS, agora))
        assertNull(pushDetailFromPush(pushCompleto(semChaves = setOf("channel_type")), conhecida(), null, CACHE_TEXTS, agora))
        assertNull(pushDetailFromPush(pushCompleto(semChaves = setOf("channel_name")), conhecida(), null, CACHE_TEXTS, agora))
        assertNull(pushDetailFromPush(push, null, null, CACHE_TEXTS, agora), "um push de servidor antigo")
    }

    @Test
    fun semONomeDeExibicaoValeOTituloDoPush() {
        val detail = assertNotNull(pushDetailFromPush(pushCompleto(semChaves = setOf("author_name")), null, null, CACHE_TEXTS, agora))

        assertEquals("ana", detail.line.author)
    }

    // PushWithoutSession: o índice e a foto

    private class Fetches {
        val asked = ArrayList<String>()
        var answer: ByteArray? = byteArrayOf(1, 2, 3)

        suspend fun fetch(request: PushAvatarRequest): ByteArray? {
            asked += request.url
            return answer
        }
    }

    private suspend fun semSessao(fetches: Fetches, contas: List<IndexedAccountInput> = listOf(IndexedAccountInput("conta-a", papo, eu, "eu", servidor))): PushWithoutSession {
        val index = NotificationAccountIndex(FakeCacheStore(), FakeShrinker(), Dispatchers.Unconfined, { true })
        index.sync(contas)
        return PushWithoutSession(index, PushAuthorAvatars(fetches::fetch, { it }), { CACHE_TEXTS }) { agora }
    }

    @Test
    fun semSessaoAchaAContaPeloServidorEUsuarioEPedeAFoto() = runTest {
        val fetches = Fetches()

        val detail = assertNotNull(semSessao(fetches).detailOf(pushCompleto()))

        assertEquals("conta-a", detail.accountId)
        assertEquals(NotificationIcon.Image(NotificationAvatar(servidor)), detail.largeIcon)
        assertEquals(listOf("$papo/users/$ana/avatar?v=abc123"), fetches.asked)
        assertEquals(NotificationAvatar(byteArrayOf(1, 2, 3)), detail.line.avatar)
    }

    @Test
    fun outraPessoaNoMesmoServidorNaoEAConta() = runTest {
        val detail = assertNotNull(semSessao(Fetches()).detailOf(pushCompleto(extra = mapOf("recipient_id" to "0c0c0c0c-8888-4888-8888-888888888888"))))

        assertNull(detail.accountId)
    }

    @Test
    fun enderecoDeFotoQueNaoEOAceitoNaoEPedido() = runTest {
        val fetches = Fetches()

        val detail = assertNotNull(semSessao(fetches).detailOf(pushCompleto(extra = mapOf("author_avatar_url" to "https://rastreador.exemplo/a.png"))))

        assertEquals(emptyList(), fetches.asked)
        assertNull(detail.line.avatar)
    }

    @Test
    fun fotoDoWebhookPeloEnderecoDoProprioWebhook() = runTest {
        val fetches = Fetches()
        val push = pushCompleto(extra = mapOf("webhook_id" to webhook, "author_avatar_url" to "$papo/webhooks/$webhook/avatar"))

        val detail = assertNotNull(semSessao(fetches).detailOf(push))

        assertEquals(listOf("$papo/webhooks/$webhook/avatar"), fetches.asked)
        assertEquals("w:$webhook/ana", detail.line.authorKey)
    }

    @Test
    fun servidorHttpSoComContaNoIndice() = runTest {
        val local = "http://10.0.2.2:8080"
        val push = pushCompleto(extra = mapOf("server_url" to local, "author_avatar_url" to "$local/users/$ana/avatar"))

        val semConta = Fetches()
        semSessao(semConta).detailOf(push)
        assertEquals(emptyList(), semConta.asked)

        val comConta = Fetches()
        val detail = assertNotNull(semSessao(comConta, listOf(IndexedAccountInput("conta-l", local, eu, "eu", null))).detailOf(push))
        assertEquals(listOf("$local/users/$ana/avatar"), comConta.asked)
        assertEquals("conta-l", detail.accountId)
    }

    @Test
    fun semFotoALinhaSaiComAInicial() = runTest {
        val fetches = Fetches().apply { answer = null }

        val detail = assertNotNull(semSessao(fetches).detailOf(pushCompleto()))

        assertNull(detail.line.avatar)
    }

    @Test
    fun semSessaoPushDeServidorAntigoFicaComoChegou() = runTest {
        val fetches = Fetches()

        assertNull(semSessao(fetches).detailOf(push))
        assertEquals(emptyList(), fetches.asked)
    }

    @Test
    fun oCaminhoInteiroPeloResolvedor() = runTest {
        val locked = PushSenderResolver(
            Env(lockEnabled = true), backgroundScope, { true }, PushSenderResolver.LIMIT, testTimeSource, semSessao(Fetches())::detailOf,
        ) { agora }

        val detail = assertNotNull(locked.detailOf(pushCompleto()))

        assertEquals("Servidor Teste #geral", detail.heading)
        assertEquals("Ana Souza", detail.line.author)
        assertContentEquals(byteArrayOf(1, 2, 3), detail.line.avatar?.image)
    }
}

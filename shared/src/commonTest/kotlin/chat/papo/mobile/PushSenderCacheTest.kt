package chat.papo.mobile

import chat.papo.mobile.chat.AvatarSource
import chat.papo.mobile.chat.ConversationKind
import chat.papo.mobile.chat.NotificationAccountInfo
import chat.papo.mobile.chat.NotificationAvatar
import chat.papo.mobile.chat.NotificationCache
import chat.papo.mobile.chat.NotificationIcon
import chat.papo.mobile.chat.NotificationItem
import chat.papo.mobile.chat.PushConversation
import chat.papo.mobile.chat.PushDetail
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
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * O push refeito com o app bloqueado, sem sessão, pelo cache das notificações: só quando nenhuma sessão está ao alcance (a sessão
 * sempre ganha), só com o conteúdo à mostra, com o teto de tempo, e o caminho inteiro (uma sessão enche o cache e o push seguinte,
 * sem sessão, sai com nome e foto); e o que uma sessão deixa no cache ao refazer um push.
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
        memory: RecordingMemory? = null,
        enabled: () -> Boolean = { true },
        limit: Duration = PushSenderResolver.LIMIT,
    ) = PushSenderResolver(env, backgroundScope, enabled, limit, testTimeSource, memory, withoutSession?.let { it::detailOf }) { agora }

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

    // O que uma sessão deixa no cache

    @Test
    fun aoRefazerUmPushUmaSessaoDeixaNoCacheOServidorAConversaEOAutorComONomeDoTitulo() = runTest {
        val memory = RecordingMemory()
        val env = Env(lockEnabled = true, serving = Accounts(Account()))

        resolver(env, memory = memory).detailOf(push)
        advanceUntilIdle()

        val (account, update) = memory.updates.single()
        assertEquals("conta-a", account)
        assertEquals("CYBER DIVERGENTES", update.server?.name)
        assertEquals("eu", update.server?.username)
        assertContentEquals(servidor, update.server?.icon)
        assertEquals(setOf(canal), update.conversations.keys)
        assertEquals(ConversationKind.Channel, update.conversations.getValue(canal).kind)
        assertEquals("geral", update.conversations.getValue(canal).name)
        val author = update.authors.single()
        assertEquals("u:$ana", author.key)
        assertEquals("ana", author.pushName)
        assertEquals("Ana Souza", author.displayName)
        assertContentEquals(foto, author.image)
    }

    @Test
    fun semAutorQueSeIdentifiqueOCacheSoRecebeAConversa() = runTest {
        val memory = RecordingMemory()
        val env = Env(lockEnabled = true, serving = Accounts(Account(row = null)))

        resolver(env, memory = memory).detailOf(push)
        advanceUntilIdle()

        assertEquals(emptyList(), memory.updates.single().second.authors)
    }

    @Test
    fun cacheQueFalhaAoReceberNaoMudaOPushRefeito() = runTest {
        val memory = RecordingMemory().apply { failure = IllegalStateException("disco cheio") }
        val env = Env(lockEnabled = true, serving = Accounts(Account()))

        assertEquals("CYBER DIVERGENTES #geral", resolver(env, memory = memory).detailOf(push)?.heading)
        advanceUntilIdle()

        assertEquals(0, memory.updates.size)
    }

    @Test
    fun semSessaoNadaEEntregueAoCache() = runTest {
        val memory = RecordingMemory()

        resolver(Env(lockEnabled = true), WithoutSession(doCache), memory).detailOf(push)
        advanceUntilIdle()

        assertEquals(0, memory.updates.size)
    }

    // O caminho inteiro

    @Test
    fun umaSessaoEnchEOPushSeguinteSemSessaoSaiComNomeEFotoDoCache() = runTest {
        val store = FakeCacheStore()
        val cache = NotificationCache(store, FakeShrinker(), Dispatchers.Unconfined, { true }, { agora })
        val withSession = Env(lockEnabled = true, serving = Accounts(Account()))
        val sessionDetail = assertNotNull(
            PushSenderResolver(withSession, backgroundScope, { true }, PushSenderResolver.LIMIT, testTimeSource, cache) { agora }.detailOf(push),
        )
        advanceUntilIdle()

        val locked = PushSenderResolver(
            Env(lockEnabled = true), backgroundScope, { true }, PushSenderResolver.LIMIT, testTimeSource, cache,
            { cache.detailOf(it, CACHE_TEXTS) },
        ) { agora }
        val detail = assertNotNull(locked.detailOf(push))

        assertEquals(sessionDetail.heading, detail.heading)
        assertEquals(sessionDetail.largeIcon, detail.largeIcon)
        assertEquals("Ana Souza", detail.line.author)
        assertEquals(NotificationAvatar(foto), detail.line.avatar)
        assertEquals("u:$ana", detail.line.authorKey)
    }
}

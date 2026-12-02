package chat.papo.mobile

import chat.papo.mobile.account.ServerUrl
import chat.papo.mobile.chat.AvatarSource
import chat.papo.mobile.chat.CachedAuthorInput
import chat.papo.mobile.chat.CachedConversationInput
import chat.papo.mobile.chat.CachedServerInput
import chat.papo.mobile.chat.ConversationKind
import chat.papo.mobile.chat.NotificationCache
import chat.papo.mobile.chat.NotificationCacheUpdate
import chat.papo.mobile.chat.NotificationIcon
import chat.papo.mobile.chat.PushAvatarSource
import chat.papo.mobile.chat.PushNotification
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * O push sem sessão que busca a imagem de quem escreveu: o endereço do servidor guardado, o autor achado pelo id que o push traz
 * (não pelo nome), a busca só quando falta a imagem, guardada para o próximo push, e os casos em que nada é pedido.
 */
class NotificationCacheAvatarFetchTest {
    private val canal = "7a2e2c1b-2222-4222-8222-222222222222"
    private val conversa = "9c4a4e3d-4444-4444-8444-444444444444"
    private val mensagem = "5b1d9e7c-3333-4333-8333-333333333333"
    private val ana = "0b6f1c1a-4444-4444-8444-444444444441"
    private val bia = "9c1d2e3f-5555-4555-8555-555555555552"
    private val webhook = "1a2b3c4d-6666-4666-8666-666666666663"
    private val endereco = "https://papo.exemplo.org"
    private val fotoBaixada = byteArrayOf(9, 9, 9)

    private val store = FakeCacheStore()
    private val shrinker = FakeShrinker()
    private var allowed = true
    private val now = 1_800_000_000_000L

    private val asked = ArrayList<Pair<ServerUrl, AvatarSource>>()
    private var answer: () -> ByteArray? = { fotoBaixada }
    private val avatars = PushAvatarSource { server, source ->
        asked += server to source
        answer()
    }

    private fun cache() = NotificationCache(store, shrinker, Dispatchers.Unconfined, { allowed }, { now })

    private suspend fun NotificationCache.fill(url: String? = endereco, authors: List<CachedAuthorInput> = emptyList()) = update(
        "conta-a",
        NotificationCacheUpdate(
            server = CachedServerInput("CYBER DIVERGENTES", "eu", null, url),
            conversations = mapOf(
                canal to CachedConversationInput(ConversationKind.Channel, "geral", null),
                conversa to CachedConversationInput(ConversationKind.Dm, "Bia", bia),
            ),
            authors = authors,
        ),
    )

    private fun pushDoWebhook(title: String = "Bot do RSS", avatarUrl: String? = "/webhooks/$webhook/avatar") =
        PushNotification(canal, mensagem, title, "$title: saiu notícia", 1_800_000_050_000L, webhookId = webhook, authorAvatarUrl = avatarUrl)

    private fun pushDaAna() = PushNotification(canal, mensagem, "ana", "ana: oi", 1_800_000_050_000L, authorId = ana)

    @Test
    fun guardaOEnderecoDoServidorSoQuandoEleEValido() = runTest {
        val cache = cache()
        cache.fill()
        assertEquals(endereco, cache.lookup(canal, "x")?.server?.url)

        // Um endereço que o app não guardaria assim não troca o que estava.
        cache.update("conta-a", NotificationCacheUpdate(server = CachedServerInput("CYBER DIVERGENTES", "eu", null, "javascript:alert(1)")))
        assertEquals(endereco, cache.lookup(canal, "x")?.server?.url)
        cache.update("conta-a", NotificationCacheUpdate(server = CachedServerInput("CYBER DIVERGENTES", "eu", null, null)))
        assertEquals(endereco, cache.lookup(canal, "x")?.server?.url)
    }

    @Test
    fun webhookNovoTemAImagemBuscadaNoServidorGuardadoEOProximoPushNaoPedeDeNovo() = runTest {
        val cache = cache()
        cache.fill()

        val detail = assertNotNull(cache.detailOf(pushDoWebhook(), CACHE_TEXTS, avatars))

        assertEquals(listOf<Pair<ServerUrl, AvatarSource>>(ServerUrl(endereco) to AvatarSource.Webhook(webhook)), asked)
        assertContentEquals(fotoBaixada, detail.line.avatar?.image)
        assertEquals("Bot do RSS", detail.line.author)
        assertEquals("w:$webhook/Bot do RSS", detail.line.authorKey)

        val again = assertNotNull(cache.detailOf(pushDoWebhook(), CACHE_TEXTS, avatars))
        assertEquals(1, asked.size)
        assertContentEquals(fotoBaixada, again.line.avatar?.image)
    }

    @Test
    fun oAutorDoPushSaiPeloIdNaoPorOutroDeMesmoNome() = runTest {
        val cache = cache()
        // Um usuário com o mesmo nome que o webhook põe no título.
        cache.fill(authors = listOf(CachedAuthorInput("u:$ana", "Bot do RSS", "Ana", byteArrayOf(1))))

        val found = assertNotNull(cache.lookup(canal, "Bot do RSS", "w:$webhook/Bot do RSS"))

        assertEquals("w:$webhook/Bot do RSS", found.authorKey)
        assertNull(found.author)
    }

    @Test
    fun usuarioSemImagemNoCacheTemAImagemBuscadaComONomeQueOCacheConhece() = runTest {
        val cache = cache()
        cache.fill(authors = listOf(CachedAuthorInput("u:$ana", "ana", "Ana Souza", null)))

        val detail = assertNotNull(cache.detailOf(pushDaAna(), CACHE_TEXTS, avatars))

        assertEquals(listOf<Pair<ServerUrl, AvatarSource>>(ServerUrl(endereco) to AvatarSource.User(ana)), asked)
        assertEquals("Ana Souza", detail.line.author)
        assertContentEquals(fotoBaixada, detail.line.avatar?.image)
        assertContentEquals(fotoBaixada, cache.lookup(canal, "ana", "u:$ana")?.author?.image?.bytes)
    }

    @Test
    fun conversaDiretaDeServidorQueNaoDizOAutorBuscaAImagemDaOutraPessoa() = runTest {
        val cache = cache()
        cache.fill()

        val detail = assertNotNull(cache.detailOf(PushNotification(conversa, mensagem, "bia", "bia: oi", null), CACHE_TEXTS, avatars))

        assertEquals(listOf<Pair<ServerUrl, AvatarSource>>(ServerUrl(endereco) to AvatarSource.User(bia)), asked)
        assertEquals("Bia", detail.line.author)
        assertContentEquals(fotoBaixada, detail.line.avatar?.image)
        assertContentEquals(fotoBaixada, assertIs<NotificationIcon.Image>(detail.largeIcon).avatar.image)
    }

    @Test
    fun comAImagemNoCacheNadaEPedido() = runTest {
        val cache = cache()
        cache.fill(authors = listOf(CachedAuthorInput("w:$webhook/Bot do RSS", "Bot do RSS", "Bot do RSS", byteArrayOf(4, 4))))

        val detail = assertNotNull(cache.detailOf(pushDoWebhook(), CACHE_TEXTS, avatars))

        assertTrue(asked.isEmpty())
        assertContentEquals(byteArrayOf(4, 4), detail.line.avatar?.image)
    }

    @Test
    fun semEnderecoDoServidorSemSaberQuemEscreveuOuComAvatarDeForaDaListaNadaEPedido() = runTest {
        val semEndereco = cache()
        semEndereco.fill(url = null)
        assertNull(assertNotNull(semEndereco.detailOf(pushDoWebhook(), CACHE_TEXTS, avatars)).line.avatar)

        val cache = NotificationCache(FakeCacheStore(), shrinker, Dispatchers.Unconfined, { allowed }, { now })
        cache.fill()
        // Num canal, um servidor que não diz quem escreveu: só o nome do título, sem busca.
        assertNull(assertNotNull(cache.detailOf(PushNotification(canal, mensagem, "ana", "ana: oi", null), CACHE_TEXTS, avatars)).line.avatar)
        // Um avatar_url que não é o do próprio webhook nem de uma CDN da lista: não se pede a ninguém.
        assertNull(assertNotNull(cache.detailOf(pushDoWebhook(avatarUrl = "https://rastreador.exemplo/a.png"), CACHE_TEXTS, avatars)).line.avatar)

        assertTrue(asked.isEmpty())
    }

    @Test
    fun aBuscaQueFalhaOuNaoTrazImagemDeixaOPushComoOCacheSabe() = runTest {
        val cache = cache()
        cache.fill()

        answer = { throw IllegalStateException("rede") }
        assertNull(assertNotNull(cache.detailOf(pushDoWebhook(), CACHE_TEXTS, avatars)).line.avatar)
        answer = { null }
        assertNull(assertNotNull(cache.detailOf(pushDoWebhook(), CACHE_TEXTS, avatars)).line.avatar)

        assertEquals(2, asked.size)
        assertNull(cache.lookup(canal, "Bot do RSS", "w:$webhook/Bot do RSS")?.author)
    }

    @Test
    fun comOConteudoEscondidoNadaEPedido() = runTest {
        val cache = cache()
        cache.fill()
        allowed = false

        assertNull(cache.detailOf(pushDoWebhook(), CACHE_TEXTS, avatars))
        assertTrue(asked.isEmpty())
    }
}

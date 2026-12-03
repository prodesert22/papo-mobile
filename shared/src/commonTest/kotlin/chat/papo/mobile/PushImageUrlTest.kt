package chat.papo.mobile

import chat.papo.mobile.chat.PushAvatarRequest
import chat.papo.mobile.chat.PushNotification
import chat.papo.mobile.chat.pushAvatarRequest
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/**
 * A foto de quem escreveu que um push sem sessão pode pedir: só o endereço exato da rota pública do próprio servidor, com os ids do
 * mesmo push (`http` só para um servidor de conta do aparelho), ou uma CDN da lista fixa num webhook. Qualquer outro, nada.
 */
class PushImageUrlTest {
    private val canal = "7a2e2c1b-2222-4222-8222-222222222222"
    private val mensagem = "5b1d9e7c-3333-4333-8333-333333333333"
    private val ana = "0b6f1c1a-4444-4444-8444-444444444441"
    private val bia = "9c1d2e3f-5555-4555-8555-555555555552"
    private val webhook = "1a2b3c4d-6666-4666-8666-666666666663"
    private val eu = "9e8d7c6b-7777-4777-8777-777777777777"
    private val papo = "https://papo.exemplo.org"

    private fun push(
        url: String?,
        server: String? = papo,
        authorId: String? = ana,
        webhookId: String? = null,
    ) = PushNotification(
        canal, mensagem, "ana", "ana: oi", null,
        authorId = authorId.takeIf { webhookId == null }, webhookId = webhookId, authorAvatarUrl = url,
        serverUrl = server, recipientId = server?.let { eu },
    )

    private val nenhum: suspend (String) -> Boolean = { false }

    private suspend fun pedido(push: PushNotification, known: suspend (String) -> Boolean = nenhum) = pushAvatarRequest(push, known)

    @Test
    fun aRotaExataDoUsuarioVale() = runTest {
        val request = assertIs<PushAvatarRequest.Own>(pedido(push("$papo/users/$ana/avatar")))
        assertEquals("$papo/users/$ana/avatar", request.url)
        assertEquals(papo, request.server.value)
    }

    @Test
    fun aVersaoHexadecimalVaiJunto() = runTest {
        assertEquals("$papo/users/$ana/avatar?v=abc012", pedido(push("$papo/users/$ana/avatar?v=abc012"))?.url)
    }

    @Test
    fun versaoForaDoFormatoNaoVale() = runTest {
        for (v in listOf("", "XYZ", "abc&x=1", "abc#f", "abc/../x", "a".repeat(65))) {
            assertNull(pedido(push("$papo/users/$ana/avatar?v=$v")), v)
        }
        assertNull(pedido(push("$papo/users/$ana/avatar?x=abc")))
    }

    @Test
    fun aRotaExataDoWebhookValeMasSemVersao() = runTest {
        assertEquals("$papo/webhooks/$webhook/avatar", pedido(push("$papo/webhooks/$webhook/avatar", webhookId = webhook))?.url)
        assertNull(pedido(push("$papo/webhooks/$webhook/avatar?v=abc", webhookId = webhook)))
    }

    @Test
    fun outroIdOuOutraRotaNaoVale() = runTest {
        assertNull(pedido(push("$papo/users/$bia/avatar")), "a foto de outra pessoa")
        assertNull(pedido(push("$papo/webhooks/$ana/avatar")), "um usuário com a rota de webhook")
        assertNull(pedido(push("$papo/users/$ana/avatar", webhookId = webhook)), "um webhook com a rota de usuário")
        assertNull(pedido(push("$papo/users/$ana/banner")))
        assertNull(pedido(push("$papo/users/$ana/avatar/")))
        assertNull(pedido(push("$papo/x/../users/$ana/avatar")))
    }

    @Test
    fun outroServidorNaoVale() = runTest {
        assertNull(pedido(push("https://outro.exemplo.org/users/$ana/avatar")))
        assertNull(pedido(push("https://papo.exemplo.org.outro.exemplo/users/$ana/avatar")))
        assertNull(pedido(push("https://papo.exemplo.org:8443/users/$ana/avatar")))
        assertNull(pedido(push("https://eu:senha@papo.exemplo.org/users/$ana/avatar")))
        assertNull(pedido(push("http://papo.exemplo.org/users/$ana/avatar")), "o mesmo host em http")
    }

    @Test
    fun servidorComPrefixoDeCaminho() = runTest {
        val prefixo = "https://exemplo.org/papo"
        assertEquals("$prefixo/users/$ana/avatar", pedido(push("$prefixo/users/$ana/avatar", server = prefixo))?.url)
        assertNull(pedido(push("https://exemplo.org/users/$ana/avatar", server = prefixo)))
    }

    @Test
    fun httpSoParaServidorDeContaDoAparelho() = runTest {
        val local = "http://10.0.2.2:8080"
        val push = push("$local/users/$ana/avatar", server = local)
        assertNull(pedido(push))
        assertEquals("$local/users/$ana/avatar", pedido(push) { it == local }?.url)
        assertNull(pedido(push) { it == "http://10.0.2.3:8080" })
    }

    @Test
    fun httpsValeSemContaNoAparelho() = runTest {
        var perguntou = false
        assertEquals("$papo/users/$ana/avatar", pedido(push("$papo/users/$ana/avatar")) { perguntou = true; false }?.url)
        assertEquals(false, perguntou)
    }

    @Test
    fun semEnderecoDoServidorSoACdnDoWebhook() = runTest {
        assertNull(pedido(push("$papo/users/$ana/avatar", server = null)))
        val cdn = "https://cdn.discordapp.com/avatars/1/abc.png"
        assertIs<PushAvatarRequest.External>(pedido(push(cdn, server = null, webhookId = webhook)))
        assertEquals(cdn, pedido(push(cdn, webhookId = webhook))?.url)
    }

    @Test
    fun cdnSoNumWebhook() = runTest {
        assertNull(pedido(push("https://cdn.discordapp.com/avatars/1/abc.png")))
    }

    @Test
    fun semImagemNadaEPedido() = runTest {
        assertNull(pedido(push(null)))
        assertNull(pedido(push("$papo/users/$ana/avatar", authorId = null)))
    }
}

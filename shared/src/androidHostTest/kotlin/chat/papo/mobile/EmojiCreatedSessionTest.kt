package chat.papo.mobile

import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.account.ServerUrl
import chat.papo.mobile.data.api.MemoryCookieStore
import chat.papo.mobile.data.api.PapoClient
import chat.papo.mobile.data.ws.WsClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.time.Duration

/**
 * O `emoji_created` de ponta a ponta numa [AccountSession] de verdade: o evento que chega pelo tempo real da conta entra no
 * catálogo dela, com a imagem lida do servidor, e não toca o catálogo de outra conta. O tempo real é o [FakeRealtime]; o motor
 * HTTP responde em outra thread, então os testes esperam o efeito.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EmojiCreatedSessionTest {
    /** Um servidor falso de uma conta, com os emojis que ele lista agora: o evento só diz que um novo existe. */
    private class Server {
        @Volatile var emojis = listOf("e0" to "zeta")

        val engine = MockEngine { request ->
            fun json(text: String) = respond(text, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            when (request.url.encodedPath) {
                "/server" -> json("""{"id":"s","name":"papo","owner_id":"boss"}""")
                "/roles" -> json("""{"roles":[]}""")
                "/channels" -> json("""{"channels":[]}""")
                "/dms" -> json("""{"dms":[]}""")
                "/users" -> json("""{"users":[],"has_more":false}""")
                "/emojis" -> json(
                    emojis.joinToString(prefix = """{"emojis":[""", postfix = """],"has_more":false}""", separator = ",") { (id, name) ->
                        """{"id":"$id","name":"$name","format":"PNG","image_blob":"AQID","created_by":"u1","created_at":"2026-01-01T00:00:00Z"}"""
                    },
                )
                else -> respond("", HttpStatusCode.NoContent)
            }
        }
    }

    private class Account(val session: AccountSession, val realtime: FakeRealtime, val server: Server)

    private fun TestScope.account(id: String): Account {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val server = Server()
        val realtime = FakeRealtime()
        val client = PapoClient(server.engine, ServerUrl("https://papo.test"), MemoryCookieStore("jwt-$id"))
        val ws = WsClient(
            scope = backgroundScope,
            connector = realtime.connector,
            hasSession = { realtime.session },
            heartbeatInterval = Duration.INFINITE,
            silenceTimeout = Duration.INFINITE,
            clock = testScheduler.timeSource,
        )
        return Account(AccountSession(id, "me", client, backgroundScope, TestResources.inMemory(dispatcher), dispatcher, ws = ws), realtime, server)
    }

    /** Liga a conta, espera o tempo real abrir e o catálogo ler a lista do servidor. */
    private suspend fun TestScope.connect(account: Account) {
        account.session.start()
        account.session.emojis.start()
        TestResources.settle(this) { account.realtime.links.isNotEmpty() && account.session.emojis.state.value.complete }
    }

    private fun created(id: String, name: String) =
        """{"type":"emoji_created","emoji":{"id":"$id","name":"$name","format":"PNG","created_by":"u1","created_at":"2026-01-02T00:00:00Z"}}"""

    private fun Account.names() = session.emojis.state.value.list.map { it.name }

    @Test
    fun emojiCriadoChegaPeloTempoRealEEntraNoCatalogoDaContaComAImagem() = runTest {
        val account = account("conta-a")
        connect(account)
        assertEquals(listOf("zeta"), account.names())

        account.server.emojis = listOf("e0" to "zeta", "e1" to "alfa")
        account.realtime.link.receive(created("e1", "alfa"))
        TestResources.settle(this) { "e1" in account.session.emojis.state.value.byId }

        assertEquals(listOf("alfa", "zeta"), account.names())
        assertContentEquals(byteArrayOf(1, 2, 3), account.session.emojis.imageBytes("e1"))
    }

    @Test
    fun emojiCriadoNaoTocaOCatalogoDeOutraConta() = runTest {
        val a = account("conta-a")
        val b = account("conta-b")
        connect(a)
        connect(b)

        a.server.emojis = listOf("e0" to "zeta", "e1" to "alfa")
        a.realtime.link.receive(created("e1", "alfa"))
        TestResources.settle(this) { "e1" in a.session.emojis.state.value.byId }

        assertEquals(listOf("zeta"), b.names())
    }

    @Test
    fun eventoMalFormadoOuDeOutroTipoNaoMudaOCatalogo() = runTest {
        val account = account("conta-a")
        connect(account)

        account.realtime.link.receive("""{"type":"emoji_created","emoji":null}""")
        account.realtime.link.receive("""{"type":"emoji_created","emoji":{"id":"e9","name":""}}""")
        account.realtime.link.receive("""{"type":"avatar_update","user_id":"u1"}""")
        // Um evento válido depois dos descartados prova que o tratamento continuou de pé.
        account.server.emojis = listOf("e0" to "zeta", "e1" to "alfa")
        account.realtime.link.receive(created("e1", "alfa"))
        TestResources.settle(this) { "e1" in account.session.emojis.state.value.byId }

        assertEquals(listOf("alfa", "zeta"), account.names())
    }
}

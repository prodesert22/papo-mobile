package chat.papo.mobile

import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.account.ServerUrl
import chat.papo.mobile.chat.ActionVariant
import chat.papo.mobile.chat.ConversationNotification
import chat.papo.mobile.chat.NotificationAction
import chat.papo.mobile.chat.NotificationActionOutcome
import chat.papo.mobile.chat.NotificationTarget
import chat.papo.mobile.chat.PushDetail
import chat.papo.mobile.chat.NotificationTexts
import chat.papo.mobile.chat.PushNotification
import chat.papo.mobile.chat.SystemNotifications
import chat.papo.mobile.chat.SystemNotifier
import chat.papo.mobile.chat.routeNotificationAction
import chat.papo.mobile.data.api.MemoryCookieStore
import chat.papo.mobile.data.api.PapoClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * As ações das notificações de ponta a ponta numa [AccountSession] de verdade (ChatStore, fila de envio e o cliente HTTP da
 * conta), com o motor HTTP simulado: a resposta sai pelo `POST /messages` da conta certa, no canal certo e com o cookie
 * dela, e "Marcar como lida" faz um `PUT /channels/{id}/read` só. O motor responde em outra thread, então os testes
 * esperam o efeito.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NotificationActionsSessionTest {
    /** Um servidor falso de uma conta: guarda o que recebeu, com o cookie que veio e o corpo. */
    private class Server {
        val requests = CopyOnWriteArrayList<String>()
        val sentBodies = CopyOnWriteArrayList<String>()
        val readBodies = CopyOnWriteArrayList<String>()
        val cookies = CopyOnWriteArrayList<String>()

        @Volatile var readStatus = HttpStatusCode.NoContent

        val engine = MockEngine { request ->
            val path = request.url.encodedPath
            requests += "${request.method.value} $path"
            request.headers[HttpHeaders.Cookie]?.let { cookies += it }
            fun json(text: String, status: HttpStatusCode = HttpStatusCode.OK) =
                respond(text, status, headersOf(HttpHeaders.ContentType, "application/json"))
            when {
                path == "/server" -> json("""{"id":"s","name":"papo","owner_id":"boss"}""")
                path == "/roles" -> json("""{"roles":[{"id":"m","name":"m","permissions":{}}]}""")
                path == "/channels" -> json(CHANNELS)
                path == "/dms" -> json("""{"dms":[]}""")
                path == "/users" -> json("""{"users":[{"id":"me","username":"me","created_at":"2026-01-01T00:00:00Z","roles":[{"id":"m","name":"m"}]}],"has_more":false}""")
                path == "/messages" && request.method == HttpMethod.Post -> {
                    sentBodies += request.body.toByteArray().decodeToString()
                    json(SENT, HttpStatusCode.Created)
                }
                path.endsWith("/read") && request.method == HttpMethod.Put -> {
                    readBodies += request.body.toByteArray().decodeToString()
                    if (readStatus.value < 400) respond("", readStatus) else json("""{"title":"erro","status":${readStatus.value}}""", readStatus)
                }
                else -> respond("", HttpStatusCode.NoContent)
            }
        }
    }

    private class FakeNotifier : SystemNotifier {
        override fun isPermissionGranted() = true
        override suspend fun post(notification: ConversationNotification) = Unit
        override fun cancelConversation(accountId: String, conversationId: String) = Unit
        override fun cancelPushes(accountId: String, conversationId: String) = Unit
        override suspend fun postPush(push: PushNotification, variant: ActionVariant) = Unit
        override suspend fun refinePush(push: PushNotification, detail: PushDetail) = Unit
        override fun moveActionsToUnlock() = Unit
        override fun restoreConversation(accountId: String?, conversationId: String, failure: String?) = Unit
        override fun cancelAccount(accountId: String) = Unit
        override fun removeAccount(accountId: String) = Unit
    }

    private val texts = NotificationTexts("Anexo", "usuário", "Nova mensagem", "Você", "Não saiu")

    /** A sessão da conta [id], que fala com [server] e já sabe os canais e as permissões (depois do `sync`). */
    private suspend fun TestScope.session(id: String, server: Server, notifier: FakeNotifier): AccountSession {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val client = PapoClient(server.engine, ServerUrl("https://papo.test"), MemoryCookieStore("jwt-$id"))
        val session = AccountSession(id, "me", client, backgroundScope, TestResources.inMemory(dispatcher), dispatcher, notifications = SystemNotifications(notifier, texts))
        session.chat.sync()
        runCurrent()
        return session
    }

    private fun reply(account: String, channel: String, text: String) = NotificationAction.reply(account, channel, text)!!

    @Test
    fun respostaSaiPeloPostDaContaCertaNoCanalCertoComOCookieDela() = runTest {
        val a = Server()
        val b = Server()
        val sessionA = session("conta-a", a, FakeNotifier())
        val sessionB = session("conta-b", b, FakeNotifier())
        val accounts = mapOf("conta-a" to sessionA, "conta-b" to sessionB)

        val outcome = routeNotificationAction(reply("conta-a", "c1", "tudo bem?")) { accounts[it]?.notificationActions }
        runCurrent()
        TestResources.waitUntil { a.sentBodies.isNotEmpty() }

        assertEquals(NotificationActionOutcome.Done, outcome)
        assertEquals(1, a.sentBodies.size)
        assertTrue(a.sentBodies.single().contains("tudo bem?"))
        assertTrue(a.sentBodies.single().contains("\"channel_id\"") && a.sentBodies.single().contains("c1"))
        assertTrue(a.cookies.isNotEmpty() && a.cookies.all { it.contains("jwt-conta-a") })
        assertTrue(b.requests.none { it == "POST /messages" }, "a outra conta não recebe nada")
        assertTrue(b.cookies.all { it.contains("jwt-conta-b") })
    }

    @Test
    fun respostaEmCanalOndeAContaNaoPodeEnviarNaoSai() = runTest {
        val server = Server()
        val sessionA = session("conta-a", server, FakeNotifier())

        val outcome = routeNotificationAction(reply("conta-a", "c2", "oi")) { sessionA.notificationActions }
        runCurrent()

        assertEquals(NotificationActionOutcome.Rejected, outcome)
        assertTrue(server.requests.none { it == "POST /messages" })
    }

    @Test
    fun marcarComoLidaFazUmPutSoNaContaCerta() = runTest {
        val server = Server()
        val sessionA = session("conta-a", server, FakeNotifier())
        val target = NotificationTarget("m9", "2026-01-01T10:00:00Z", approximate = false)

        val outcome = routeNotificationAction(NotificationAction.MarkRead("conta-a", "c1", target)) { sessionA.notificationActions }
        runCurrent()

        assertEquals(NotificationActionOutcome.Done, outcome)
        assertEquals(1, server.requests.count { it == "PUT /channels/c1/read" })
        assertTrue(server.readBodies.single().contains("m9"))
    }

    @Test
    fun marcarComoLidaQueOServidorRecusaFalhaSemRepetirOPedido() = runTest {
        val server = Server()
        val sessionA = session("conta-a", server, FakeNotifier())
        server.readStatus = HttpStatusCode.TooManyRequests
        val target = NotificationTarget("m9", "2026-01-01T10:00:00Z", approximate = false)

        val outcome = routeNotificationAction(NotificationAction.MarkRead("conta-a", "c1", target)) { sessionA.notificationActions }
        runCurrent()

        assertEquals(NotificationActionOutcome.Failed, outcome)
        assertEquals(1, server.requests.count { it == "PUT /channels/c1/read" }, "regra 15: nada de repetir depois de um 429")
    }

    @Test
    fun comOAppBloqueadoNenhumaContaRecebeAAcao() = runTest {
        val server = Server()
        session("conta-a", server, FakeNotifier())
        val before = server.requests.size

        val outcome = routeNotificationAction(reply("conta-a", "c1", "oi"), accounts = null)
        runCurrent()

        assertEquals(NotificationActionOutcome.OpenApp, outcome)
        assertEquals(before, server.requests.size)
    }

    private companion object {
        const val SENT = """{"id":"s1","channel_id":"c1","author_id":"me","content":"oi","created_at":"2026-01-01T00:10:00Z"}"""

        /** `c1` é aberto; em `c2` o cargo `m`, que o usuário tem, lê mas não envia. */
        const val CHANNELS = """{"channels":[
            {"id":"c1","name":"c1","type":"text","position":1,"last_message":null,"permissions":[]},
            {"id":"c2","name":"c2","type":"text","position":2,"last_message":null,"permissions":[{"role_id":"m","role_name":"m","permissions":{"read_channel":true,"send_messages":false}}]}
        ]}"""
    }
}

package chat.papo.mobile

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import chat.papo.mobile.account.AccountManager
import chat.papo.mobile.account.AccountResources
import chat.papo.mobile.account.AccountStore
import chat.papo.mobile.account.AddAccountResult
import chat.papo.mobile.account.InvalidServerUrl
import chat.papo.mobile.chat.ActionVariant
import chat.papo.mobile.chat.ConversationNotification
import chat.papo.mobile.chat.IndexedAccountInput
import chat.papo.mobile.chat.NotificationAccounts
import chat.papo.mobile.chat.PushDetail
import chat.papo.mobile.chat.PushNotification
import chat.papo.mobile.chat.SystemNotifications
import chat.papo.mobile.chat.SystemNotifier
import chat.papo.mobile.core.AppDispatchers
import chat.papo.mobile.data.api.ApiException
import chat.papo.mobile.data.db.registry.RegistryDb
import chat.papo.mobile.data.db.account.AccountDb
import chat.papo.mobile.push.PushTokens
import chat.papo.mobile.security.AppPrefs
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/** Backend falso: usuários por servidor, senha de servidor opcional, sessão por cookie. */
internal class FakeBackend(private val serverPassword: String? = null) {
    val users = mutableMapOf("ana" to "Senha@123", "bia" to "Senha@456")
    val loggedOut = mutableListOf<String>()

    /** Cada `POST /auth/password_reset` recebido, como `token`. O token diz o que o servidor responde (ver a rota). */
    val resets = java.util.concurrent.CopyOnWriteArrayList<String>()
    var serverName: String? = null
    var serverIcon: String? = null
    var serverDown = false

    /** O que o servidor viu de push e de saída, na ordem: `PUT ana tok`, `DELETE ana tok`, `logout ana`. */
    val pushLog = java.util.concurrent.CopyOnWriteArrayList<String>()

    val engine = MockEngine { request ->
        val host = request.url.host
        val cookie = request.headers[HttpHeaders.Cookie]?.removePrefix("Auth=")
        val body = request.body.toByteArray().decodeToString()
        fun field(name: String) = Regex("\"$name\":\"([^\"]*)\"").find(body)?.groupValues?.get(1)
        fun json(text: String, status: HttpStatusCode = HttpStatusCode.OK, setCookie: String? = null) = respond(
            text,
            status,
            if (setCookie != null) {
                headersOf(HttpHeaders.ContentType to listOf("application/json"), HttpHeaders.SetCookie to listOf("Auth=$setCookie; Path=/; HttpOnly"))
            } else {
                headersOf(HttpHeaders.ContentType, "application/json")
            },
        )
        fun denied(detail: String) = json("""{"type":"t","title":"Não autorizado","status":401,"detail":"$detail"}""", HttpStatusCode.Unauthorized)

        when (request.url.encodedPath) {
            "/server" ->
                if (serverDown) json("""{"type":"t","title":"Erro","status":503,"detail":"fora do ar"}""", HttpStatusCode.ServiceUnavailable)
                else {
                    val icon = serverIcon?.let { ""","icon_blob":"$it"""" }.orEmpty()
                    json("""{"id":"s","name":"${serverName ?: "Servidor $host"}","public":${serverPassword == null},"member_count":2,"role_count":3$icon}""")
                }
            "/roles" -> json("""{"roles":[]}""")
            "/auth/login_server" ->
                if (field("server_password") == serverPassword) respond("", HttpStatusCode.NoContent, headersOf(HttpHeaders.SetCookie, "Auth=temp; Max-Age=1800"))
                else denied("Senha do servidor incorreta")
            "/auth/login" -> {
                val user = field("username")
                when {
                    serverPassword != null && cookie != "temp" -> denied("Servidor não público")
                    users[user] != field("password") -> denied("Credenciais inválidas")
                    else -> json("""{"user":{"id":"id-$user","username":"$user"}}""", setCookie = "jwt-$host-$user")
                }
            }
            "/auth/register" -> {
                val user = field("username").orEmpty()
                when {
                    serverPassword != null && cookie != "temp" -> denied("Servidor não público")
                    user in users -> json("""{"type":"t","title":"Conflito","status":409,"detail":"Username já existe"}""", HttpStatusCode.Conflict)
                    else -> {
                        users[user] = field("password").orEmpty()
                        // Como no backend real: 201 sem cookie; é preciso entrar em seguida.
                        json("""{"id":"id-$user","username":"$user"}""", HttpStatusCode.Created)
                    }
                }
            }
            "/auth/whoami" -> {
                val user = cookie?.substringAfterLast('-')
                if (cookie?.startsWith("jwt-$host-") == true) json("""{"id":"id-$user","username":"$user","nickname":"Apelido $user"}""")
                else denied("Token ausente")
            }
            "/auth/password_reset" -> {
                val token = field("token").orEmpty()
                resets += token
                fun problem(status: HttpStatusCode, detail: String) =
                    json("""{"type":"t","title":"Erro","status":${status.value},"detail":"$detail"}""", status)
                when (token) {
                    "tok-ana" -> {
                        users["ana"] = field("password").orEmpty()
                        json("""{"ok":true}""")
                    }
                    "tok-gone" -> problem(HttpStatusCode.Gone, "link inválido")
                    "tok-slow" -> problem(HttpStatusCode.TooManyRequests, "devagar")
                    "tok-boom" -> problem(HttpStatusCode.InternalServerError, "falhou")
                    "tok-weak" -> problem(HttpStatusCode.BadRequest, "senha fraca")
                    // Um servidor que repete o que recebeu na mensagem de erro.
                    "tok-echo" -> problem(HttpStatusCode.BadRequest, "o token tok-echo e a senha ${field("password")} não servem")
                    else -> problem(HttpStatusCode.Gone, "link inválido")
                }
            }
            "/users/me/push-device" -> {
                val user = cookie?.substringAfterLast('-')
                if (cookie?.startsWith("jwt-$host-") != true) {
                    denied("Token ausente")
                } else if (request.method.value == "PUT" && field("app_id").isNullOrBlank()) {
                    // O servidor novo recusa o registro sem o app (`invalid-param`).
                    json("""{"type":"invalid-param","title":"app_id","status":400}""", HttpStatusCode.BadRequest)
                } else {
                    pushLog += "${request.method.value} $user ${field("token")}"
                    respond("", HttpStatusCode.NoContent)
                }
            }
            "/auth/logout" -> {
                pushLog += "logout ${cookie?.substringAfterLast('-')}"
                loggedOut += cookie.orEmpty()
                respond("", HttpStatusCode.NoContent, headersOf(HttpHeaders.SetCookie, "Auth=; Max-Age=0"))
            }
            else -> denied("rota desconhecida")
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AccountManagerTest {
    private class Prefs : AppPrefs {
        val map = mutableMapOf<String, String>()
        override fun getString(key: String) = map[key]
        override fun putString(key: String, value: String?) {
            if (value == null) map.remove(key) else map[key] = value
        }
    }

    private class Fixture(scope: TestScope, val backend: FakeBackend = FakeBackend()) {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { RegistryDb.Schema.create(it) }
        val prefs = Prefs()
        val deleted = mutableListOf<String>()

        /** O banco e o cache que cada conta recebeu ao abrir a sessão, por id da conta. */
        val opened = mutableMapOf<String, AccountResources>()
        private val dispatcher = StandardTestDispatcher(scope.testScheduler)
        private val dispatchers = AppDispatchers(dispatcher, dispatcher, dispatcher)
        val store = AccountStore(RegistryDb(driver), dispatcher)

        fun manager(
            scope: TestScope,
            notifications: SystemNotifications? = null,
            pushTokens: PushTokens? = null,
            pushSuspended: StateFlow<Boolean> = MutableStateFlow(false),
            index: NotificationAccounts? = null,
        ) = AccountManager(
            store = store,
            engine = backend.engine,
            prefs = prefs,
            dispatchers = dispatchers,
            scope = scope.backgroundScope,
            openResources = { id -> TestResources.inMemory(dispatcher).also { opened[id] = it } },
            deleteLocalData = { deleted += it },
            notifications = notifications,
            pushTokens = pushTokens,
            pushSuspended = pushSuspended,
            index = index,
        ).also { it.setForeground(false) } // sem tempo real: o motor falso não fala WebSocket
    }

    @Test
    fun mesmoServidorComDuasContasGeraDuasEntradasIsoladas() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }

        val probe = manager.probe("Papo.Test/")
        assertEquals("https://papo.test", probe.url.value)
        val ana = manager.begin(probe).login("ana", "Senha@123")
        val bia = manager.begin(manager.probe("https://papo.test")).login("bia", "Senha@456")
        runCurrent()

        assertIs<AddAccountResult.Added>(ana)
        assertIs<AddAccountResult.Added>(bia)
        assertNotEquals(ana.account.id, bia.account.id)
        assertEquals(listOf("ana @ papo.test", "bia @ papo.test"), manager.accounts.value.map { it.handle })
        assertEquals(bia.account.id, manager.activeId.value)

        // Cada sessão usa o próprio cookie.
        assertEquals("id-ana", manager.session(ana.account.id)!!.auth.whoami().id)
        assertEquals("id-bia", manager.session(bia.account.id)!!.auth.whoami().id)
        assertEquals("Auth=jwt-papo.test-ana", manager.session(ana.account.id)!!.client.cookieHeader())
    }

    @Test
    fun entrarDeNovoComAMesmaContaRenovaASessaoSemDuplicar() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }

        val first = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        val again = manager.begin(manager.probe("https://PAPO.test:443/")).login("ana", "Senha@123")
        runCurrent()

        assertIs<AddAccountResult.Updated>(again)
        assertEquals(first.account.id, again.account.id)
        assertEquals(1, manager.accounts.value.size)
    }

    @Test
    fun mesmoUsuarioEmServidoresDiferentesSaoContasDiferentes() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }

        val a = manager.begin(manager.probe("um.test")).login("ana", "Senha@123")
        val b = manager.begin(manager.probe("dois.test")).login("ana", "Senha@123")
        runCurrent()

        assertNotEquals(a.account.id, b.account.id)
        assertEquals(listOf("Servidor um.test", "Servidor dois.test"), manager.accounts.value.map { it.serverName })
    }

    @Test
    fun servidorNaoPublicoExigeASenhaDoServidorAntesDoLogin() = runTest {
        val f = Fixture(this, FakeBackend(serverPassword = "portaria"))
        val manager = f.manager(this).also { it.load() }

        val pending = manager.begin(manager.probe("papo.test"))
        assertTrue(pending.needsServerPassword)
        assertFailsWith<ApiException> { pending.login("ana", "Senha@123") }
        assertFailsWith<ApiException> { pending.submitServerPassword("errada") }
        assertTrue(pending.needsServerPassword)

        pending.submitServerPassword("portaria")
        assertTrue(!pending.needsServerPassword)
        val result = pending.login("ana", "Senha@123")
        runCurrent()
        // O cookie temporário do servidor foi substituído pelo da sessão.
        assertEquals("Auth=jwt-papo.test-ana", manager.session(result.account.id)!!.client.cookieHeader())
    }

    @Test
    fun contasECookiesSobrevivemAoReinicio() = runTest {
        val f = Fixture(this)
        val first = f.manager(this).also { it.load() }
        val ana = first.begin(first.probe("papo.test")).login("ana", "Senha@123")
        first.setLabel(ana.account.id, "  Trabalho ")
        first.setColor(ana.account.id, 0xFF112233.toInt())
        first.flushAppearance()
        first.close()

        val second = f.manager(this).also { it.load() }
        runCurrent()
        val restored = second.accounts.value.single()
        assertEquals("Trabalho", restored.label)
        assertEquals("Trabalho", restored.title)
        assertEquals(0xFF112233.toInt(), restored.color)
        assertEquals(ana.account.id, second.activeId.value)
        assertEquals("id-ana", second.session(restored.id)!!.auth.whoami().id)
    }

    @Test
    fun removerContaFazLogoutEApagaOsDadosLocais() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        val bia = manager.begin(manager.probe("papo.test")).login("bia", "Senha@456")

        manager.remove(bia.account.id)
        runCurrent()

        assertEquals(listOf("jwt-papo.test-bia"), f.backend.loggedOut)
        assertEquals(listOf(bia.account.id), f.deleted)
        assertEquals(listOf(ana.account.id), manager.accounts.value.map { it.id })
        assertNull(manager.session(bia.account.id))
        assertEquals(ana.account.id, manager.activeId.value)
    }

    @Test
    fun sairDaContaFazLogoutApagaOsDadosEDeixaOServidorNaLista() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        val bia = manager.begin(manager.probe("papo.test")).login("bia", "Senha@456")
        manager.setLabel(bia.account.id, "Trabalho")
        runCurrent()

        manager.signOut(bia.account.id)
        runCurrent()

        assertEquals(listOf("jwt-papo.test-bia"), f.backend.loggedOut)
        assertEquals(listOf(bia.account.id), f.deleted)
        assertNull(manager.session(bia.account.id))
        assertEquals(listOf(ana.account.id, bia.account.id), manager.accounts.value.map { it.id })
        val left = manager.accounts.value.single { it.id == bia.account.id }
        assertTrue(left.signedOut)
        assertTrue(left.sessionExpired)
        assertEquals("Trabalho", left.label)
        // A conta continua escolhida: a tela mostra que a pessoa saiu e oferece entrar de novo.
        assertEquals(bia.account.id, manager.activeId.value)
        assertNull(f.store.all().single { it.first.id == bia.account.id }.second)
        // A outra conta segue como estava.
        assertTrue(!manager.accounts.value.single { it.id == ana.account.id }.sessionExpired)
    }

    /** O índice das notificações: guarda cada lista recebida e cada conta esquecida. */
    private class FakeIndex : NotificationAccounts {
        val syncs = ArrayList<List<IndexedAccountInput>>()
        val forgotten = ArrayList<String>()

        override suspend fun sync(accounts: List<IndexedAccountInput>) {
            syncs += accounts
        }

        override suspend fun forgetAccount(accountId: String) {
            forgotten += accountId
        }
    }

    @Test
    fun oIndiceDasNotificacoesRecebeAsContasDepoisDoLoadSemAsQueSairamEEsqueceARemovida() = runTest {
        val f = Fixture(this)
        val index = FakeIndex()
        val manager = f.manager(this, index = index)
        runCurrent()
        assertEquals(emptyList(), index.syncs, "nada antes do load")

        manager.load()
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        val bia = manager.begin(manager.probe("papo.test")).login("bia", "Senha@456")
        runCurrent()

        val both = index.syncs.last()
        assertEquals(listOf(ana.account.id, bia.account.id), both.map { it.accountId })
        assertEquals(listOf("https://papo.test"), both.map { it.server }.distinct())
        assertEquals(listOf("id-ana", "id-bia"), both.map { it.userId })
        assertEquals(listOf("ana", "bia"), both.map { it.username })

        manager.signOut(bia.account.id)
        runCurrent()
        assertEquals(listOf(ana.account.id), index.syncs.last().map { it.accountId })
        assertEquals(listOf(bia.account.id), index.forgotten)

        manager.remove(ana.account.id)
        runCurrent()
        assertEquals(emptyList(), index.syncs.last())
        assertEquals(listOf(bia.account.id, ana.account.id), index.forgotten)
    }

    @Test
    fun sairDeNovoDaContaDeQueJaSaiuNaoFazNada() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")

        manager.signOut(ana.account.id)
        manager.signOut(ana.account.id)
        runCurrent()

        assertEquals(listOf("jwt-papo.test-ana"), f.backend.loggedOut)
        assertEquals(listOf(ana.account.id), f.deleted)
    }

    @Test
    fun contaDeQueSaiuNaoAbreSessaoNemBancoNoReinicio() = runTest {
        val f = Fixture(this)
        val first = f.manager(this).also { it.load() }
        val ana = first.begin(first.probe("papo.test")).login("ana", "Senha@123")
        val bia = first.begin(first.probe("papo.test")).login("bia", "Senha@456")
        first.signOut(bia.account.id)
        first.close()
        f.opened.clear()

        val second = f.manager(this).also { it.load() }
        runCurrent()

        assertEquals(setOf(ana.account.id), f.opened.keys)
        assertNull(second.session(bia.account.id))
        assertTrue(second.accounts.value.single { it.id == bia.account.id }.signedOut)
    }

    @Test
    fun saidaInterrompidaAntesDeApagarOsDadosOsApagaNoReinicio() = runTest {
        val f = Fixture(this)
        val first = f.manager(this).also { it.load() }
        val ana = first.begin(first.probe("papo.test")).login("ana", "Senha@123")
        val bia = first.begin(first.probe("papo.test")).login("bia", "Senha@456")
        first.close()
        // O processo morreu entre marcar a linha e apagar os dados: só a marca ficou.
        f.store.setSignedOut(bia.account.id)
        f.deleted.clear()

        f.manager(this).also { it.load() }
        runCurrent()

        // Só a conta de que se saiu: a outra continua com os dados dela.
        assertEquals(listOf(bia.account.id), f.deleted)
        assertTrue(ana.account.id !in f.deleted)
    }

    @Test
    fun entrarDeNovoDepoisDeSairVoltaNaMesmaLinhaComSessaoNova() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        manager.signOut(ana.account.id)

        val again = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        runCurrent()

        assertIs<AddAccountResult.Updated>(again)
        assertEquals(ana.account.id, again.account.id)
        val account = manager.accounts.value.single()
        assertTrue(!account.signedOut && !account.sessionExpired)
        assertEquals("id-ana", manager.session(ana.account.id)!!.auth.whoami().id)
    }

    @Test
    fun apagarAContaDeQueSaiuTiraOServidorDaLista() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        val bia = manager.begin(manager.probe("papo.test")).login("bia", "Senha@456")
        manager.signOut(bia.account.id)

        manager.remove(bia.account.id)
        runCurrent()

        // O logout foi só o da saída: sem sessão não há o que encerrar de novo.
        assertEquals(listOf("jwt-papo.test-bia"), f.backend.loggedOut)
        assertEquals(listOf(ana.account.id), manager.accounts.value.map { it.id })
        assertEquals(ana.account.id, manager.activeId.value)
    }

    @Test
    fun reordenarGravaAOrdemQueSobreviveAoReinicioEAContaNovaVaiParaOFim() = runTest {
        val f = Fixture(this)
        val first = f.manager(this).also { it.load() }
        val a = first.begin(first.probe("um.test")).login("ana", "Senha@123").account.id
        val b = first.begin(first.probe("dois.test")).login("ana", "Senha@123").account.id
        val c = first.begin(first.probe("tres.test")).login("ana", "Senha@123").account.id

        first.reorder(listOf(c, a, b))
        runCurrent()
        assertEquals(listOf(c, a, b), first.accounts.value.map { it.id })

        val d = first.begin(first.probe("quatro.test")).login("ana", "Senha@123").account.id
        runCurrent()
        assertEquals(listOf(c, a, b, d), first.accounts.value.map { it.id })
        first.close()

        val second = f.manager(this).also { it.load() }
        runCurrent()
        assertEquals(listOf(c, a, b, d), second.accounts.value.map { it.id })
    }

    @Test
    fun duasOrdensSeguidasGravamAUltima() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val a = manager.begin(manager.probe("um.test")).login("ana", "Senha@123").account.id
        val b = manager.begin(manager.probe("dois.test")).login("ana", "Senha@123").account.id

        manager.reorder(listOf(b, a))
        manager.reorder(listOf(a, b))
        manager.flushAppearance()
        runCurrent()

        assertEquals(listOf(a, b), manager.accounts.value.map { it.id })
    }

    @Test
    fun removerContaTiraAsNotificacoesDoSistemaSoDela() = runTest {
        val removed = mutableListOf<String>()
        val notifier = object : SystemNotifier {
            override fun isPermissionGranted() = true
            override suspend fun post(notification: ConversationNotification) = Unit
            override fun cancelConversation(accountId: String, conversationId: String) = Unit
            override fun cancelPushes(accountId: String, conversationId: String) = Unit
            override suspend fun postPush(push: PushNotification, variant: ActionVariant) = Unit
            override suspend fun refinePush(push: PushNotification, detail: PushDetail) = Unit
            override fun moveActionsToUnlock() = Unit
            override fun restoreConversation(accountId: String?, conversationId: String, failure: String?) = Unit
            override fun cancelAccount(accountId: String) = Unit
            override fun removeAccount(accountId: String) {
                removed += accountId
            }
        }
        val f = Fixture(this)
        val manager = f.manager(this, SystemNotifications(notifier, testTexts())).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        val bia = manager.begin(manager.probe("papo.test")).login("bia", "Senha@456")

        manager.remove(bia.account.id)
        runCurrent()

        assertEquals(listOf(bia.account.id), removed)
        assertEquals(listOf(ana.account.id), manager.accounts.value.map { it.id })
    }

    // Push com o app fechado

    @Test
    fun removerContaTiraOAparelhoDoServidorAntesDoLogoutEComOCookieDela() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this, pushTokens = FakeTokens()).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        manager.session(ana.account.id)!!.push!!.start()
        runCurrent()
        TestResources.waitUntil { f.backend.pushLog.size == 1 }

        manager.remove(ana.account.id)

        assertEquals(listOf("PUT ana tok-1", "DELETE ana tok-1", "logout ana"), f.backend.pushLog)
    }

    @Test
    fun duasContasDoMesmoServidorRegistramCadaUmaComASuaSessao() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this, pushTokens = FakeTokens()).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        val bia = manager.begin(manager.probe("papo.test")).login("bia", "Senha@456")

        manager.session(ana.account.id)!!.push!!.start()
        manager.session(bia.account.id)!!.push!!.start()
        runCurrent()
        TestResources.waitUntil { f.backend.pushLog.size == 2 }

        // O servidor guarda o token como único e o PUT passa o dono: quem registra por último recebe (limitação do backend).
        assertEquals(setOf("PUT ana tok-1", "PUT bia tok-1"), f.backend.pushLog.toSet())
    }

    @Test
    fun sairDeUmaContaFazAOutraDoMesmoServidorRegistrarDeNovo() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this, pushTokens = FakeTokens()).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        val bia = manager.begin(manager.probe("papo.test")).login("bia", "Senha@456")
        manager.session(ana.account.id)!!.push!!.start()
        manager.session(bia.account.id)!!.push!!.start()
        runCurrent()
        TestResources.waitUntil { f.backend.pushLog.size == 2 }
        runCurrent()

        manager.remove(bia.account.id)
        runCurrent()
        TestResources.waitUntil { f.backend.pushLog.size == 5 }

        assertEquals(listOf("DELETE bia tok-1", "logout bia", "PUT ana tok-1"), f.backend.pushLog.drop(2))
    }

    @Test
    fun sairDeUmaContaNaoMexeNoRegistroDeContaDeOutroServidor() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this, pushTokens = FakeTokens()).also { it.load() }
        val ana = manager.begin(manager.probe("um.test")).login("ana", "Senha@123")
        val bia = manager.begin(manager.probe("dois.test")).login("bia", "Senha@456")
        manager.session(ana.account.id)!!.push!!.start()
        runCurrent()
        TestResources.waitUntil { f.backend.pushLog.size == 1 }
        runCurrent()

        manager.remove(bia.account.id)
        runCurrent()

        // `bia` nunca registrou nada: o `DELETE` dela tenta o token de agora, e `ana` (outro servidor) não é tocada.
        assertEquals(listOf("PUT ana tok-1", "DELETE bia tok-1", "logout bia"), f.backend.pushLog)
    }

    // Notificações em segundo plano: o push das contas fica suspenso e volta

    /** O que o servidor viu de cada conta depois de [from], sem a ordem entre contas. */
    private fun Fixture.pushSince(from: Int) = backend.pushLog.drop(from).toSet()

    @Test
    fun ligarAOpcaoTiraOAparelhoDeCadaContaUmaVezEDesligarRegistraDeNovo() = runTest {
        val f = Fixture(this)
        val suspended = MutableStateFlow(false)
        val manager = f.manager(this, pushTokens = FakeTokens(), pushSuspended = suspended).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        val bia = manager.begin(manager.probe("papo.test")).login("bia", "Senha@456")
        manager.session(ana.account.id)!!.push!!.start()
        manager.session(bia.account.id)!!.push!!.start()
        TestResources.settle(this) { f.backend.pushLog.size == 2 }

        suspended.value = true
        TestResources.settle(this) { f.backend.pushLog.size == 4 }
        runCurrent()
        assertEquals(setOf("DELETE ana tok-1", "DELETE bia tok-1"), f.pushSince(2))

        suspended.value = false
        TestResources.settle(this) { f.backend.pushLog.size == 6 }
        assertEquals(setOf("PUT ana tok-1", "PUT bia tok-1"), f.pushSince(4))

        // Cada mudança chegou uma vez a cada conta: nada além disso.
        assertFailsWith<TimeoutCancellationException> { TestResources.waitUntil(250.milliseconds) { f.backend.pushLog.size > 6 } }
    }

    @Test
    fun comAOpcaoLigadaUmaContaNovaNaoRegistraOAparelho() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this, pushTokens = FakeTokens(), pushSuspended = MutableStateFlow(true)).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")

        manager.session(ana.account.id)!!.push!!.start()
        runCurrent()

        assertFailsWith<TimeoutCancellationException> { TestResources.waitUntil(250.milliseconds) { f.backend.pushLog.isNotEmpty() } }
    }

    @Test
    fun sairDeUmaContaComAOpcaoLigadaNaoFazOutraDoMesmoServidorRegistrarDeNovo() = runTest {
        val f = Fixture(this)
        val suspended = MutableStateFlow(false)
        val manager = f.manager(this, pushTokens = FakeTokens(), pushSuspended = suspended).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        val bia = manager.begin(manager.probe("papo.test")).login("bia", "Senha@456")
        manager.session(ana.account.id)!!.push!!.start()
        manager.session(bia.account.id)!!.push!!.start()
        TestResources.settle(this) { f.backend.pushLog.size == 2 }
        suspended.value = true
        TestResources.settle(this) { f.backend.pushLog.size == 4 }
        runCurrent()

        manager.remove(bia.account.id)
        runCurrent()

        // `bia` sai (o `DELETE` do app já tinha passado, e o de saída tenta de novo) e `ana` não registra: segue suspensa.
        assertEquals(listOf("logout bia"), f.backend.pushLog.drop(4).filter { it.startsWith("logout") })
        assertEquals(emptySet<String>(), f.backend.pushLog.drop(4).filter { it.startsWith("PUT") }.toSet())
    }

    // Conta que abre o toque numa notificação de push

    private fun Fixture.addChannel(accountId: String, channelId: String) {
        AccountDb(opened.getValue(accountId).driver).chatQueries.upsertChannel(channelId, "geral", "text", 0, null, null, null, null, null, null, null, null)
    }

    private fun Fixture.addDm(accountId: String, dmId: String) {
        AccountDb(opened.getValue(accountId).driver).chatQueries.upsertDm(dmId, "u2", "2026-01-01T00:00:00Z", null, null, null, null, null, 0)
    }

    @Test
    fun pushDeUmCanalQueSoUmaContaTemAbreNessaConta() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        val bia = manager.begin(manager.probe("papo.test")).login("bia", "Senha@456")
        runCurrent()
        f.addChannel(ana.account.id, "canal-1")

        assertEquals(ana.account.id, manager.pushTargetAccount("canal-1"))
        // A ativa é a `bia` (a última a entrar), e mesmo assim a conversa é da `ana`.
        assertEquals(bia.account.id, manager.activeId.value)
    }

    @Test
    fun pushDeUmaConversaDiretaTambemAcha() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        runCurrent()
        f.addDm(ana.account.id, "dm-1")

        assertEquals(ana.account.id, manager.pushTargetAccount("dm-1"))
    }

    @Test
    fun pushDeUmaConversaQueNenhumaContaTemNaoAbreNada() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        runCurrent()
        f.addChannel(ana.account.id, "canal-1")

        assertNull(manager.pushTargetAccount("canal-outro"))
    }

    @Test
    fun semContasNenhumaConversaEAchada() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }

        assertNull(manager.pushTargetAccount("canal-1"))
    }

    @Test
    fun pushDeUmCanalDeVariasContasPrefereAAtivaEDepoisAPrimeira() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        val bia = manager.begin(manager.probe("papo.test")).login("bia", "Senha@456")
        val caio = manager.begin(manager.probe("outro.test")).login("ana", "Senha@123")
        runCurrent()
        for (account in listOf(ana, bia, caio)) f.addChannel(account.account.id, "canal-1")

        manager.select(bia.account.id)
        assertEquals(bia.account.id, manager.pushTargetAccount("canal-1"))

        manager.select(null)
        assertEquals(ana.account.id, manager.pushTargetAccount("canal-1"))
    }

    // Contas que têm a conversa de um push: quem age sobre ele só o faz se for uma só (regra 4)

    @Test
    fun soUmaContaTemAConversaDoPush() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        val bia = manager.begin(manager.probe("papo.test")).login("bia", "Senha@456")
        runCurrent()
        f.addChannel(bia.account.id, "canal-1")

        assertEquals(listOf(bia.account.id), manager.conversationHolders("canal-1"))
        assertEquals(emptyList(), manager.conversationHolders("canal-outro"))
        assertEquals(listOf(ana.account.id, bia.account.id), manager.accounts.value.map { it.id }, "as duas contas seguem no aparelho")
    }

    @Test
    fun oMesmoIdEmVariasContasListaTodasNaOrdemDasContas() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        val bia = manager.begin(manager.probe("papo.test")).login("bia", "Senha@456")
        val caio = manager.begin(manager.probe("outro.test")).login("ana", "Senha@123")
        runCurrent()
        for (account in listOf(ana, bia, caio)) f.addChannel(account.account.id, "canal-1")
        f.addDm(caio.account.id, "dm-1")

        assertEquals(listOf(ana.account.id, bia.account.id, caio.account.id), manager.conversationHolders("canal-1"))
        assertEquals(listOf(caio.account.id), manager.conversationHolders("dm-1"))
    }

    @Test
    fun contaSemSessaoNaoEntraEntreQuemTemAConversa() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        runCurrent()
        f.addChannel(ana.account.id, "canal-1")
        manager.close()

        assertEquals(emptyList(), manager.conversationHolders("canal-1"))
    }

    @Test
    fun enderecoInvalidoNemChegaARede() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this)
        assertFailsWith<InvalidServerUrl> { manager.probe("ftp://x") }
        assertEquals(0, f.backend.engine.requestHistory.size)
    }

    @Test
    fun rotuloDigitadoEmPartesFicaInteiroMesmoComATelaJaFechada() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        val ui = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))

        // Uma tecla por chamada, como a tela; o escopo dela é cancelado antes de a última gravação rodar.
        ui.launch { manager.setLabel(ana.account.id, "T") }
        runCurrent()
        ui.launch { manager.setLabel(ana.account.id, "Trabalho") }
        runCurrent()
        ui.cancel()
        runCurrent()

        assertEquals("Trabalho", manager.accounts.value.single().label)
    }

    @Test
    fun variasTeclasSeguidasGravamSoAUltimaNaOrdemCerta() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")

        "Trabalho".indices.forEach { manager.setLabel(ana.account.id, "Trabalho".take(it + 1)) }
        runCurrent()

        assertEquals("Trabalho", manager.accounts.value.single().label)
    }

    @Test
    fun trocarACorLogoAposDigitarNaoVoltaORotulo() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")

        manager.setLabel(ana.account.id, "Trabalho")
        manager.setColor(ana.account.id, 0xFF112233.toInt())
        runCurrent()

        val account = manager.accounts.value.single()
        assertEquals("Trabalho", account.label)
        assertEquals(0xFF112233.toInt(), account.color)
    }

    @Test
    fun tirarACorNaoMudaORotuloENemOContrario() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        manager.setLabel(ana.account.id, "Casa")
        manager.setColor(ana.account.id, 0xFF112233.toInt())
        runCurrent()

        manager.setColor(ana.account.id, null)
        runCurrent()
        assertEquals("Casa", manager.accounts.value.single().label)
        assertNull(manager.accounts.value.single().color)

        manager.setLabel(ana.account.id, "   ") // vazio de verdade: volta ao padrão
        runCurrent()
        assertNull(manager.accounts.value.single().label)
    }

    @Test
    fun rotuloECorDeUmaContaNaoMudamOutra() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        val bia = manager.begin(manager.probe("papo.test")).login("bia", "Senha@456")

        manager.setLabel(ana.account.id, "Ana")
        manager.setLabel(bia.account.id, "Bia")
        manager.setColor(bia.account.id, 0xFF445566.toInt())
        runCurrent()

        val byId = manager.accounts.value.associateBy { it.id }
        assertEquals("Ana", byId.getValue(ana.account.id).label)
        assertNull(byId.getValue(ana.account.id).color)
        assertEquals("Bia", byId.getValue(bia.account.id).label)
        assertEquals(0xFF445566.toInt(), byId.getValue(bia.account.id).color)
    }

    @Test
    fun flushGravaOQueAindaEsperaOEscritor() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")

        manager.setLabel(ana.account.id, "Trabalho")
        manager.setColor(ana.account.id, 0xFF112233.toInt())
        manager.flushAppearance() // sem o escritor ter rodado

        val saved = f.store.get(ana.account.id)!!
        assertEquals("Trabalho", saved.label)
        assertEquals(0xFF112233.toInt(), saved.color)
    }

    @Test
    fun contaRemovidaNaoGuardaRotuloPendente() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")

        manager.setLabel(ana.account.id, "Trabalho")
        manager.setColor(ana.account.id, 1)
        manager.remove(ana.account.id)
        manager.flushAppearance()
        runCurrent()

        assertNull(f.store.get(ana.account.id))
    }

    @Test
    fun atualizarOServidorGravaNomeEIconeSemChamarWhoami() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        runCurrent()
        f.backend.serverName = "Renomeado"
        f.backend.serverIcon = Base64.encode(byteArrayOf(1, 2, 3))
        val before = f.backend.engine.requestHistory.size

        val info = manager.refreshServer(ana.account.id)
        runCurrent()

        assertEquals("Renomeado", info!!.name)
        assertEquals(3, info.roleCount)
        val saved = manager.accounts.value.single()
        assertEquals("Renomeado", saved.serverName)
        assertEquals(listOf<Byte>(1, 2, 3), saved.serverIcon!!.toList())
        val paths = f.backend.engine.requestHistory.drop(before).map { it.url.encodedPath }
        assertEquals(listOf("/server"), paths)
    }

    @Test
    fun atualizarOServidorSemRedeLevantaOErroEMantemOQueEstavaGravado() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        runCurrent()
        f.backend.serverDown = true

        assertFailsWith<ApiException> { manager.refreshServer(ana.account.id) }
        runCurrent()

        assertEquals("Servidor papo.test", manager.accounts.value.single().serverName)
    }

    @Test
    fun atualizarOServidorDeContaDesconhecidaNaoFazPedido() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }

        assertNull(manager.refreshServer("nao-existe"))
        assertEquals(0, f.backend.engine.requestHistory.size)
    }

    @Test
    fun atualizarOServidorSemNomeUsaOEndereco() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        f.backend.serverName = ""

        manager.refreshServer(ana.account.id)
        runCurrent()

        assertEquals("papo.test", manager.accounts.value.single().serverName)
    }

    @Test
    fun encerrarASessaoMarcaExpiradaSemLogoutNemAlertaDeViolacao() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        runCurrent()
        val session = manager.session(ana.account.id)!!

        manager.endSession(ana.account.id)
        runCurrent()

        assertTrue(manager.accounts.value.single().sessionExpired)
        assertNull(session.client.cookieHeader())
        assertEquals(emptyList(), f.backend.loggedOut)
        assertEquals(emptySet(), manager.securityAlerts.value)
        assertEquals(ana.account.userId, manager.accounts.value.single().userId) // os dados da conta ficam
        assertEquals(listOf(ana.account.id), manager.accounts.value.map { it.id })
        assertTrue(f.deleted.isEmpty())
    }

    @Test
    fun encerrarASessaoDeUmaContaNaoMexeNaOutra() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }
        val ana = manager.begin(manager.probe("papo.test")).login("ana", "Senha@123")
        val bia = manager.begin(manager.probe("papo.test")).login("bia", "Senha@456")

        manager.endSession(ana.account.id)
        runCurrent()

        val byId = manager.accounts.value.associateBy { it.id }
        assertTrue(byId.getValue(ana.account.id).sessionExpired)
        assertEquals(false, byId.getValue(bia.account.id).sessionExpired)
        assertEquals("Auth=jwt-papo.test-bia", manager.session(bia.account.id)!!.client.cookieHeader())
    }

    @Test
    fun encerrarASessaoDeContaDesconhecidaNaoFazNada() = runTest {
        val f = Fixture(this)
        val manager = f.manager(this).also { it.load() }

        manager.endSession("nao-existe")

        assertEquals(0, f.backend.engine.requestHistory.size)
    }
}

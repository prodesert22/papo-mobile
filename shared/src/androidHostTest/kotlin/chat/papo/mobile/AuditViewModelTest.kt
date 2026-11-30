package chat.papo.mobile

import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.AuditError
import chat.papo.mobile.admin.AuditPhase
import chat.papo.mobile.ui.admin.AuditViewModel
import io.ktor.http.HttpStatusCode
import io.ktor.http.parseQueryString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A aba Auditoria sobre o motor HTTP falso: a primeira página, a seguinte pelo cursor, o fim da lista, os filtros que viram o
 * pedido e as falhas sem repetição sozinha. O motor responde em outra thread: os testes esperam por um estado.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AuditViewModelTest {
    private val saoPaulo = TimeZone.of("America/Sao_Paulo")

    private class Fixture(val server: AdminTestServer, val session: AccountSession, val vm: AuditViewModel)

    /** Cinco linhas, a mais nova primeiro: "a1" ban, "a2" role.create, "a3" ban, "a4" webhook.create, "a5" user.register. */
    private fun server(pageSize: Int = 2) = AdminTestServer().also {
        it.auditPageSize = pageSize
        it.auditEntries += FakeAuditEntry("a1", "user.ban", "user", actorId = "boss", targetUserId = "u2")
        it.auditEntries += FakeAuditEntry("a2", "role.create", "role", actorId = "mod", username = "mod", metadata = """{"name":"Moderação"}""")
        it.auditEntries += FakeAuditEntry("a3", "user.ban", "user", actorId = "boss", targetUserId = "u3")
        it.auditEntries += FakeAuditEntry("a4", "webhook.create", "webhook", actorId = "boss", metadata = """{"name":"Deploy"}""")
        it.auditEntries += FakeAuditEntry("a5", "user.register", "user", actorId = "u2", username = "bia")
    }

    /** A aba aberta e a primeira leitura terminada (certa ou falha). */
    private suspend fun TestScope.open(server: AdminTestServer): Fixture {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val session = TestResources.session(server.engine, this, "boss")
        session.chat.sync()
        val vm = AuditViewModel(session, saoPaulo)
        vm.state.first { it.list.phase != AuditPhase.Loading }
        return Fixture(server, session, vm)
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun AuditViewModel.ids() = state.value.list.entries.map { it.id }

    private suspend fun AuditViewModel.moreLoaded() {
        loadMore()
        state.first { it.list.phase == AuditPhase.Idle || it.list.phase == AuditPhase.MoreFailed }
    }

    /** Deixa rodar o que a tela já pôs em andamento e passa um pedido sentinela pelo motor, para um teste de "nada saiu" valer. */
    private suspend fun TestScope.settle(fixture: Fixture) {
        runCurrent()
        fixture.session.api.roles()
    }

    private fun AdminTestServer.query(index: Int) = parseQueryString(auditQueries[index])

    // Páginas

    @Test
    fun abrirLeAPrimeiraPaginaDoMaisNovoAoMaisAntigoSemFiltro() = runTest {
        val server = server()

        val vm = open(server).vm

        assertEquals(listOf("a1", "a2"), vm.ids())
        assertTrue(vm.state.value.list.hasMore)
        assertEquals(AuditPhase.Idle, vm.state.value.list.phase)
        assertEquals(listOf(""), server.auditQueries.toList()) // nenhum filtro, nenhum cursor
    }

    @Test
    fun aPaginaSeguinteUsaSoOLastIdDaUltimaLinha() = runTest {
        val server = server()
        val vm = open(server).vm

        vm.moreLoaded()

        assertEquals(listOf("a1", "a2", "a3", "a4"), vm.ids())
        assertEquals("a2", server.query(1)["last_id"])
        // O cursor vai sozinho: os filtros de data não vão junto, senão a página ficaria presa ao instante da última linha.
        assertNull(server.query(1)["since"])
        assertEquals(2, server.auditQueries.size)
    }

    @Test
    fun aUltimaPaginaFechaAListaENadaMaisSaiDoAparelho() = runTest {
        val server = server()
        val fixture = open(server)
        val vm = fixture.vm
        vm.moreLoaded()

        vm.moreLoaded()
        assertEquals(listOf("a1", "a2", "a3", "a4", "a5"), vm.ids())
        assertFalse(vm.state.value.list.hasMore)
        vm.loadMore()
        vm.loadMore()
        settle(fixture)

        assertEquals(3, server.count("GET /admin/audit-logs"))
    }

    @Test
    fun listaQueCabeNaPrimeiraPaginaNaoPedeMais() = runTest {
        val server = server(pageSize = 100)
        val fixture = open(server)

        assertFalse(fixture.vm.state.value.list.hasMore)
        fixture.vm.loadMore()
        settle(fixture)

        assertEquals(5, fixture.vm.ids().size)
        assertEquals(1, server.count("GET /admin/audit-logs"))
    }

    @Test
    fun semNenhumaLinhaAListaFicaVaziaEParada() = runTest {
        val vm = open(AdminTestServer()).vm

        assertTrue(vm.state.value.list.entries.isEmpty())
        assertEquals(AuditPhase.Idle, vm.state.value.list.phase)
        assertFalse(vm.state.value.list.hasMore)
    }

    @Test
    fun cursorQueOServidorNaoConheceDaListaVaziaSemLaco() = runTest {
        val server = server()
        val fixture = open(server)
        val vm = fixture.vm
        // A linha do cursor sumiu do servidor (a retenção a apagou) antes da página seguinte.
        server.auditEntries.removeIf { it.id == "a2" }

        vm.moreLoaded()
        vm.loadMore()
        settle(fixture)

        assertEquals(listOf("a1", "a2"), vm.ids())
        assertFalse(vm.state.value.list.hasMore)
        assertEquals(AuditPhase.Idle, vm.state.value.list.phase)
        assertEquals(2, server.count("GET /admin/audit-logs")) // um pedido de cursor, e acabou
    }

    @Test
    fun umaLeituraPorVez() = runTest {
        val server = server()
        val fixture = open(server)
        val vm = fixture.vm
        val release = server.hold("GET /admin/audit-logs")

        vm.loadMore()
        TestResources.waitUntil { server.count("GET /admin/audit-logs") == 2 }
        assertEquals(AuditPhase.LoadingMore, vm.state.value.list.phase)
        vm.loadMore()
        vm.loadMore()
        release.complete(Unit)
        vm.state.first { it.list.phase == AuditPhase.Idle }

        assertEquals(listOf("a1", "a2", "a3", "a4"), vm.ids())
        assertEquals(2, server.count("GET /admin/audit-logs"))
    }

    @Test
    fun atualizarLeAPrimeiraPaginaDeNovoEJogaForaAsOutras() = runTest {
        val server = server()
        val vm = open(server).vm
        vm.moreLoaded()
        server.auditEntries.add(0, FakeAuditEntry("a0", "user.unban", "user", targetUserId = "u2"))

        vm.refresh()
        vm.state.first { it.list.phase == AuditPhase.Idle && it.list.entries.firstOrNull()?.id == "a0" }

        assertEquals(listOf("a0", "a1"), vm.ids())
        assertEquals(3, server.auditQueries.size)
        assertEquals("", server.auditQueries[2])
    }

    // Filtros

    @Test
    fun aplicarFiltrosMandaCadaUmEPedeDeNovoAPrimeiraPagina() = runTest {
        val server = server()
        val vm = open(server).vm

        vm.openFilters()
        vm.editFilters { it.copy(action = " user.ban ", actorId = "boss", entityType = "user") }
        vm.editFilters { it.copy(since = LocalDate(2026, 3, 1), until = LocalDate(2026, 3, 2)) }
        vm.applyFilters()
        vm.state.first { it.list.phase == AuditPhase.Idle && it.list.entries.map { e -> e.id } == listOf("a1", "a3") }

        val query = server.query(1)
        assertEquals("user.ban", query["action"])
        assertEquals("boss", query["actor_id"])
        assertEquals("user", query["entity_type"])
        assertEquals("2026-03-01T03:00:00Z", query["since"])
        assertEquals("2026-03-03T02:59:59.999999Z", query["until"])
        assertNull(query["last_id"])
        assertNull(vm.state.value.draft)
        assertEquals(5, vm.state.value.filter.activeCount)
    }

    @Test
    fun aPaginaSeguinteDeUmaListaFiltradaLevaOsFiltrosEOCursor() = runTest {
        val server = server(pageSize = 1)
        val vm = open(server).vm
        vm.openFilters()
        vm.editFilters { it.copy(action = "user.ban") }
        vm.applyFilters()
        vm.state.first { it.list.phase == AuditPhase.Idle && it.list.entries.size == 1 && it.filter.activeCount == 1 }

        vm.moreLoaded()

        assertEquals(listOf("a1", "a3"), vm.ids())
        assertEquals("user.ban", server.query(server.auditQueries.size - 1)["action"])
        assertEquals("a1", server.query(server.auditQueries.size - 1)["last_id"])
    }

    @Test
    fun fecharAJanelaDeFiltrosSemAplicarNaoMudaNada() = runTest {
        val server = server()
        val fixture = open(server)
        val vm = fixture.vm

        vm.openFilters()
        vm.editFilters { it.copy(action = "user.ban") }
        vm.closeFilters()
        settle(fixture)

        assertNull(vm.state.value.draft)
        assertEquals(0, vm.state.value.filter.activeCount)
        assertEquals(1, server.count("GET /admin/audit-logs"))
    }

    @Test
    fun periodoComODiaInicialDepoisDoFinalNaoAplica() = runTest {
        val server = server()
        val fixture = open(server)
        val vm = fixture.vm
        vm.openFilters()
        vm.editFilters { it.copy(since = LocalDate(2026, 3, 2), until = LocalDate(2026, 3, 1)) }

        vm.applyFilters()
        settle(fixture)

        assertTrue(vm.state.value.draft!!.rangeInverted)
        assertEquals(1, server.count("GET /admin/audit-logs"))
    }

    @Test
    fun editarSemJanelaAbertaNaoFazNada() = runTest {
        val vm = open(server()).vm

        vm.editFilters { it.copy(action = "user.ban") }
        vm.applyFilters()

        assertNull(vm.state.value.draft)
        assertEquals(0, vm.state.value.filter.activeCount)
    }

    @Test
    fun limparOsFiltrosLeADeNovoSemEles() = runTest {
        val server = server()
        val vm = open(server).vm
        vm.openFilters()
        vm.editFilters { it.copy(entityType = "webhook") }
        vm.applyFilters()
        vm.state.first { it.list.entries.map { e -> e.id } == listOf("a4") }

        vm.clearFilters()
        vm.state.first { it.list.phase == AuditPhase.Idle && it.list.entries.size == 2 }

        assertEquals(0, vm.state.value.filter.activeCount)
        assertEquals("", server.auditQueries.last())
    }

    @Test
    fun aplicarUmFiltroComUmaLeituraNoArDescartaARespostaDela() = runTest {
        val server = server()
        val release = server.hold("GET /admin/audit-logs")
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val session = TestResources.session(server.engine, this, "boss")
        val vm = AuditViewModel(session, saoPaulo)
        TestResources.waitUntil { server.count("GET /admin/audit-logs") == 1 }
        vm.openFilters()
        vm.editFilters { it.copy(entityType = "webhook") }

        vm.applyFilters()
        TestResources.waitUntil { server.count("GET /admin/audit-logs") == 2 }
        release.complete(Unit)
        vm.state.first { it.list.phase == AuditPhase.Idle }

        // Só a resposta do pedido com filtro chegou à lista; a da leitura cancelada não.
        assertEquals(listOf("a4"), vm.ids())
    }

    // Falhas

    @Test
    fun primeiraPaginaQueFalhaFicaFalhadaEOTentarDeNovoSoSaiQuandoPedido() = runTest {
        val server = server().also { it.fail("GET /admin/audit-logs", HttpStatusCode.InternalServerError) }
        val fixture = open(server)
        val vm = fixture.vm

        assertEquals(AuditPhase.Failed, vm.state.value.list.phase)
        assertEquals(AuditError.Other, vm.state.value.list.error)
        settle(fixture)
        assertEquals(1, server.count("GET /admin/audit-logs")) // nada é repetido sozinho

        server.clearFailure("GET /admin/audit-logs")
        vm.retry()
        vm.state.first { it.list.phase == AuditPhase.Idle }

        assertEquals(listOf("a1", "a2"), vm.ids())
        assertNull(vm.state.value.list.error)
        assertEquals(2, server.count("GET /admin/audit-logs"))
    }

    @Test
    fun paginaSeguinteQueFalhaMantemAListaEOTentarDeNovoPedeAMesma() = runTest {
        val server = server()
        val fixture = open(server)
        val vm = fixture.vm
        server.fail("GET /admin/audit-logs", HttpStatusCode.InternalServerError)

        vm.moreLoaded()

        assertEquals(AuditPhase.MoreFailed, vm.state.value.list.phase)
        assertEquals(listOf("a1", "a2"), vm.ids())
        assertTrue(vm.state.value.list.hasMore)
        settle(fixture)
        assertEquals(2, server.count("GET /admin/audit-logs"))

        server.clearFailure("GET /admin/audit-logs")
        vm.retry()
        vm.state.first { it.list.phase == AuditPhase.Idle }

        assertEquals(listOf("a1", "a2", "a3", "a4"), vm.ids())
        assertEquals("a2", server.query(2)["last_id"])
    }

    @Test
    fun limiteDeRequisicoesEUmPedidoSoESemRepeticao() = runTest {
        val server = server().also { it.fail("GET /admin/audit-logs", HttpStatusCode.TooManyRequests) }
        val fixture = open(server)

        settle(fixture)

        assertEquals(AuditPhase.Failed, fixture.vm.state.value.list.phase)
        assertEquals(AuditError.RateLimited, fixture.vm.state.value.list.error)
        assertEquals(1, server.count("GET /admin/audit-logs"))
    }

    @Test
    fun limiteDeRequisicoesNaPaginaSeguinteTambemEUmPedidoSo() = runTest {
        val server = server()
        val fixture = open(server)
        server.fail("GET /admin/audit-logs", HttpStatusCode.TooManyRequests)

        fixture.vm.moreLoaded()
        settle(fixture)

        assertEquals(AuditError.RateLimited, fixture.vm.state.value.list.error)
        assertEquals(AuditPhase.MoreFailed, fixture.vm.state.value.list.phase)
        assertEquals(2, server.count("GET /admin/audit-logs"))
    }

    @Test
    fun perderAPermissaoDizOMotivo() = runTest {
        val server = server().also { it.fail("GET /admin/audit-logs", HttpStatusCode.Forbidden) }

        val vm = open(server).vm

        assertEquals(AuditError.Forbidden, vm.state.value.list.error)
        assertEquals(AuditPhase.Failed, vm.state.value.list.phase)
    }

    @Test
    fun tentarDeNovoSemFalhaNaoPedeNada() = runTest {
        val server = server()
        val fixture = open(server)

        fixture.vm.retry()
        settle(fixture)

        assertEquals(1, server.count("GET /admin/audit-logs"))
    }
}

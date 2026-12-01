package chat.papo.mobile

import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.AdminConflict
import chat.papo.mobile.admin.AdminFailure
import chat.papo.mobile.ui.admin.BanConfirm
import chat.papo.mobile.ui.admin.MembersViewModel
import chat.papo.mobile.ui.admin.RolesLoad
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A aba Membros sobre o motor HTTP falso: o que cada ação manda, o que ela muda nas permissões e nos usuários, o que só o
 * dono vê, e a garantia de que nada é repetido sozinho nem deixa o link de redefinição de senha no estado. O motor responde
 * em outra thread: os testes esperam por um estado.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MembersViewModelTest {
    private class Fixture(val server: AdminTestServer, val session: AccountSession, val vm: MembersViewModel) {
        val u2Roles: Set<String> get() = session.permissions.snapshot.value.userRoles["u2"].orEmpty()
    }

    /** A sessão de [userId] já sincronizada (dono, cargos e usuários), com a aba aberta. */
    private suspend fun TestScope.open(server: AdminTestServer, userId: String = "boss"): Fixture {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val session = TestResources.session(server.engine, this, userId)
        session.chat.sync()
        // `chat.users` é lido do banco por um fluxo que só anda quando o relógio de teste anda.
        TestResources.waitUntil { session.chat.users.value.size == 4 }
        return Fixture(server, session, MembersViewModel(session))
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    /** Deixa rodar o que a tela já pôs em andamento e passa um pedido sentinela pelo motor, para um teste de "nada saiu" valer. */
    private suspend fun TestScope.settle(fixture: Fixture) {
        runCurrent()
        fixture.session.api.dms()
    }

    /**
     * Espera a leitura dos cargos que abrir a folha começou. Sem isso ela termina depois do teste, de outra thread, e retoma o
     * Main enquanto o [tearDown] o troca: o próximo teste, ou este, falha com "Dispatchers.Main is used concurrently".
     */
    private suspend fun rolesRead(fixture: Fixture) = TestResources.waitUntil { fixture.vm.state.value.roles is RolesLoad.Ready }

    private fun AdminTestServer.modWith(permissions: String) {
        r1Permissions = permissions
    }

    // Abrir a folha

    @Test
    fun abrirAFolhaDeQuemPodeDarCargosLeOsCargosComNomeECor() = runTest {
        val fixture = open(AdminTestServer())

        fixture.vm.open("u2")
        TestResources.waitUntil { fixture.vm.state.value.roles is RolesLoad.Ready }

        val roles = (fixture.vm.state.value.roles as RolesLoad.Ready).roles
        assertEquals(listOf("Moderação", "Convidados"), roles.map { it.name })
        assertEquals("#ff0000", roles.first().color)
        assertEquals("u2", fixture.vm.state.value.selected)
    }

    @Test
    fun abrirOutraFolhaNaoRelEOsCargosJaLidos() = runTest {
        val fixture = open(AdminTestServer())
        fixture.vm.open("u2")
        TestResources.waitUntil { fixture.vm.state.value.roles is RolesLoad.Ready }
        val reads = fixture.server.count("GET /roles")

        fixture.vm.open("u3")
        settle(fixture)

        assertEquals(reads, fixture.server.count("GET /roles"))
    }

    @Test
    fun quemSoBaneNaoLeOsCargos() = runTest {
        val server = AdminTestServer().also { it.modWith("""{"manage_server":true}""") }
        val fixture = open(server, userId = "mod")
        val reads = server.count("GET /roles")

        fixture.vm.open("u2")
        settle(fixture)

        assertEquals(RolesLoad.Idle, fixture.vm.state.value.roles)
        assertEquals(reads, server.count("GET /roles"))
    }

    @Test
    fun falhaAoLerOsCargosOferecePedirDeNovoSemRepetirSozinha() = runTest {
        val fixture = open(AdminTestServer())
        fixture.server.rolesFail = true
        val reads = fixture.server.count("GET /roles")

        fixture.vm.open("u2")
        TestResources.waitUntil { fixture.vm.state.value.roles == RolesLoad.Failed }
        settle(fixture)

        assertEquals(reads + 1, fixture.server.count("GET /roles"))
        fixture.server.rolesFail = false
        fixture.vm.reloadRoles()
        TestResources.waitUntil { fixture.vm.state.value.roles is RolesLoad.Ready }
    }

    @Test
    fun fecharAFolhaLimpaASelecaoEAConfirmacao() = runTest {
        val fixture = open(AdminTestServer())
        fixture.vm.open("u2")
        fixture.vm.askBan()
        assertEquals(BanConfirm.Ban, fixture.vm.state.value.confirm)

        fixture.vm.close()

        assertNull(fixture.vm.state.value.selected)
        assertNull(fixture.vm.state.value.confirm)
        rolesRead(fixture)
    }

    // Cargos

    @Test
    fun darUmCargoMandaOPostPoeNasPermissoesERelEAsPermissoes() = runTest {
        val fixture = open(AdminTestServer())
        fixture.vm.open("u2")

        fixture.vm.toggleRole("r1")
        TestResources.waitUntil { "r1" in fixture.u2Roles }

        assertEquals(listOf("""{"role_id":"r1"}"""), fixture.server.bodiesOf("POST /users/u2/roles"))
        // Depois de mudar cargos, o dono e os cargos são relidos (uma vez na sincronização, outra aqui).
        TestResources.waitUntil { fixture.server.count("GET /server") >= 2 }
        assertNull(fixture.vm.failure.value)
    }

    @Test
    fun tirarUmCargoQueAPessoaTemMandaODelete() = runTest {
        val server = AdminTestServer().also { it.u2Roles += "r1" }
        val fixture = open(server)
        assertEquals(setOf("r1"), fixture.u2Roles)
        fixture.vm.open("u2")

        fixture.vm.toggleRole("r1")
        TestResources.waitUntil { "r1" !in fixture.u2Roles }

        assertEquals(1, server.count("DELETE /users/u2/roles/r1"))
        assertEquals(0, server.count("POST /users/u2/roles"))
        assertNull(fixture.vm.failure.value)
    }

    @Test
    fun tirarUmCargoQueJaNaoTinhaValeComoFeitoERelEOsDados() = runTest {
        val server = AdminTestServer().also { it.u2Roles += "r1"; it.fail("DELETE /users/u2/roles/r1", HttpStatusCode.NotFound) }
        val fixture = open(server)
        assertEquals(setOf("r1"), fixture.u2Roles)
        // Outro administrador já tirou o cargo: o app ainda acha que a pessoa o tem.
        server.u2Roles.clear()
        fixture.vm.open("u2")
        TestResources.waitUntil { fixture.vm.state.value.roles is RolesLoad.Ready }
        val roleReads = server.count("GET /roles")
        val userReads = server.count("GET /users")

        fixture.vm.toggleRole("r1")
        TestResources.waitUntil { "r1" !in fixture.u2Roles && server.count("GET /users") > userReads && server.count("GET /roles") > roleReads }

        assertEquals(1, server.count("DELETE /users/u2/roles/r1"))
        assertNull(fixture.vm.failure.value)
    }

    @Test
    fun darUmCargoQueNaoExisteMostraOErroERelEAsListas() = runTest {
        val server = AdminTestServer().also { it.fail("POST /users/u2/roles", HttpStatusCode.NotFound) }
        val fixture = open(server)
        val userReads = server.count("GET /users")
        fixture.vm.open("u2")

        fixture.vm.toggleRole("r1")
        TestResources.waitUntil { fixture.vm.failure.value != null && server.count("GET /users") > userReads }

        assertEquals(AdminFailure.NotFound, fixture.vm.failure.value)
        assertEquals(emptySet(), fixture.u2Roles)
    }

    @Test
    fun cargoComLimiteDeRequisicoesNaoRepeteENaoMudaNada() = runTest {
        val server = AdminTestServer().also { it.fail("POST /users/u2/roles", HttpStatusCode.TooManyRequests) }
        val fixture = open(server)
        val userReads = server.count("GET /users")
        fixture.vm.open("u2")

        fixture.vm.toggleRole("r1")
        TestResources.waitUntil { fixture.vm.failure.value != null }
        settle(fixture)

        assertEquals(AdminFailure.RateLimited, fixture.vm.failure.value)
        assertEquals(1, server.count("POST /users/u2/roles"))
        assertEquals(userReads, server.count("GET /users"))
        assertEquals(emptySet(), fixture.u2Roles)
    }

    @Test
    fun cargoRecusadoComForbiddenMostraOMotivo() = runTest {
        val server = AdminTestServer().also { it.fail("POST /users/u2/roles", HttpStatusCode.Forbidden) }
        val fixture = open(server)
        fixture.vm.open("u2")

        fixture.vm.toggleRole("r1")
        TestResources.waitUntil { fixture.vm.failure.value != null }

        assertEquals(AdminFailure.Forbidden, fixture.vm.failure.value)
        assertEquals(1, server.count("POST /users/u2/roles"))
    }

    @Test
    fun umaMudancaPorVez() = runTest {
        val server = AdminTestServer()
        val release = server.hold("POST /users/u2/roles")
        val fixture = open(server)
        fixture.vm.open("u2")

        fixture.vm.toggleRole("r1")
        TestResources.waitUntil { fixture.vm.busy.value }
        fixture.vm.toggleRole("r2")
        fixture.vm.askBan()
        fixture.vm.confirmBan()
        release.complete(Unit)
        TestResources.waitUntil { "r1" in fixture.u2Roles }
        settle(fixture)

        assertEquals(1, server.count("POST /users/u2/roles"))
        assertEquals(0, server.count("PUT /users/u2/ban"))
    }

    @Test
    fun semGerenciarCargosOToqueNaoManda() = runTest {
        val server = AdminTestServer().also { it.modWith("""{"manage_server":true}""") }
        val fixture = open(server, userId = "mod")
        fixture.vm.open("u2")

        fixture.vm.toggleRole("r1")
        settle(fixture)

        assertEquals(0, server.count("POST /users/u2/roles"))
    }

    @Test
    fun semFolhaAbertaOToqueNaoFazNada() = runTest {
        val fixture = open(AdminTestServer())

        fixture.vm.toggleRole("r1")
        settle(fixture)

        assertEquals(0, fixture.server.count("POST /users/u2/roles"))
    }

    // Banir e desbanir

    @Test
    fun banirPedeConfirmacaoENadaSaiAntes() = runTest {
        val fixture = open(AdminTestServer())
        fixture.vm.open("u2")

        fixture.vm.askBan()
        assertEquals(BanConfirm.Ban, fixture.vm.state.value.confirm)
        fixture.vm.cancelConfirm()
        settle(fixture)

        assertNull(fixture.vm.state.value.confirm)
        assertEquals(0, fixture.server.count("PUT /users/u2/ban"))
    }

    @Test
    fun banirConfirmadoMandaBanStateTrueUmaVezERelEOsUsuarios() = runTest {
        val server = AdminTestServer()
        val fixture = open(server)
        assertFalse(fixture.session.chat.users.value.getValue("u2").banned)
        fixture.vm.open("u2")

        fixture.vm.askBan()
        fixture.vm.confirmBan()
        TestResources.waitUntil { fixture.session.chat.users.value.getValue("u2").banned }

        assertEquals(listOf("""{"ban_state":true}"""), server.bodiesOf("PUT /users/u2/ban"))
        assertNull(fixture.vm.state.value.confirm)
        assertNull(fixture.vm.failure.value)
    }

    @Test
    fun desbanirMandaBanStateFalseComAConfirmacaoDeDesbanir() = runTest {
        val server = AdminTestServer().also { it.banned += "u2" }
        val fixture = open(server)
        assertTrue(fixture.session.chat.users.value.getValue("u2").banned)
        fixture.vm.open("u2")

        fixture.vm.askBan()
        assertEquals(BanConfirm.Unban, fixture.vm.state.value.confirm)
        fixture.vm.confirmBan()
        TestResources.waitUntil { !fixture.session.chat.users.value.getValue("u2").banned }

        assertEquals(listOf("""{"ban_state":false}"""), server.bodiesOf("PUT /users/u2/ban"))
    }

    @Test
    fun ninguemBaneODonoNemASiMesmo() = runTest {
        val server = AdminTestServer().also { it.modWith("""{"manage_server":true}""") }
        val fixture = open(server, userId = "mod")

        fixture.vm.open("boss")
        fixture.vm.askBan()
        fixture.vm.open("mod")
        fixture.vm.askBan()
        settle(fixture)

        assertNull(fixture.vm.state.value.confirm)
        assertEquals(0, server.count("PUT /users/boss/ban"))
        assertEquals(0, server.count("PUT /users/mod/ban"))
    }

    @Test
    fun oDonoNaoBaneASiMesmo() = runTest {
        val fixture = open(AdminTestServer())

        fixture.vm.open("boss")
        fixture.vm.askBan()

        assertNull(fixture.vm.state.value.confirm)
        rolesRead(fixture)
    }

    @Test
    fun quemSoGerenciaCargosNaoBane() = runTest {
        val server = AdminTestServer().also { it.modWith("""{"manage_roles":true}""") }
        val fixture = open(server, userId = "mod")

        fixture.vm.open("u2")
        fixture.vm.askBan()

        assertNull(fixture.vm.state.value.confirm)
        rolesRead(fixture)
    }

    @Test
    fun banirUsuarioQueOAppNaoConheceNaoPedeConfirmacao() = runTest {
        val fixture = open(AdminTestServer())

        fixture.vm.open("desconhecido")
        fixture.vm.askBan()

        assertNull(fixture.vm.state.value.confirm)
        rolesRead(fixture)
    }

    @Test
    fun confirmarSemPedirNaoManda() = runTest {
        val fixture = open(AdminTestServer())
        fixture.vm.open("u2")

        fixture.vm.confirmBan()
        settle(fixture)

        assertEquals(0, fixture.server.count("PUT /users/u2/ban"))
    }

    @Test
    fun banirOMesmoQueOServidorProtegeDizOMotivo() = runTest {
        val server = AdminTestServer().also { it.fail("PUT /users/u2/ban", HttpStatusCode.Conflict, "conflict") }
        val fixture = open(server)
        fixture.vm.open("u2")

        fixture.vm.askBan()
        fixture.vm.confirmBan()
        TestResources.waitUntil { fixture.vm.failure.value != null }

        assertEquals(AdminFailure.Conflict(AdminConflict.OwnerProtected), fixture.vm.failure.value)
        assertEquals(1, server.count("PUT /users/u2/ban"))
    }

    @Test
    fun banirComLimiteDeRequisicoesNaoRepete() = runTest {
        val server = AdminTestServer().also { it.fail("PUT /users/u2/ban", HttpStatusCode.TooManyRequests) }
        val fixture = open(server)
        val userReads = server.count("GET /users")
        fixture.vm.open("u2")

        fixture.vm.askBan()
        fixture.vm.confirmBan()
        TestResources.waitUntil { fixture.vm.failure.value != null }
        settle(fixture)

        assertEquals(AdminFailure.RateLimited, fixture.vm.failure.value)
        assertEquals(1, server.count("PUT /users/u2/ban"))
        assertEquals(userReads, server.count("GET /users"))
    }

    @Test
    fun banirComRespostaIncertaRelEOsUsuariosParaConferir() = runTest {
        val server = AdminTestServer().also { it.fail("PUT /users/u2/ban", HttpStatusCode.InternalServerError) }
        val fixture = open(server)
        val userReads = server.count("GET /users")
        fixture.vm.open("u2")

        fixture.vm.askBan()
        fixture.vm.confirmBan()
        TestResources.waitUntil { fixture.vm.failure.value != null && server.count("GET /users") > userReads }

        assertEquals(AdminFailure.Uncertain, fixture.vm.failure.value)
        assertEquals(1, server.count("PUT /users/u2/ban"))
    }

    // Link de redefinição de senha

    @Test
    fun oDonoGeraOLinkEOEstadoNaoOMostraNoToString() = runTest {
        val server = AdminTestServer()
        val fixture = open(server)
        fixture.vm.open("u2")

        fixture.vm.createResetLink()
        TestResources.waitUntil { fixture.vm.state.value.resetLink != null }

        assertEquals(1, server.count("POST /users/u2/reset"))
        assertEquals("https://papo.test/reset?token=SEGREDO123", fixture.vm.state.value.resetLink?.resetUrl)
        assertFalse(fixture.vm.state.value.toString().contains("SEGREDO123"))
        assertNull(fixture.vm.failure.value)
    }

    @Test
    fun fecharODialogoApagaOLinkDoEstado() = runTest {
        val fixture = open(AdminTestServer())
        fixture.vm.open("u2")
        fixture.vm.createResetLink()
        TestResources.waitUntil { fixture.vm.state.value.resetLink != null }

        fixture.vm.dismissResetLink()

        assertNull(fixture.vm.state.value.resetLink)
        assertFalse(fixture.vm.state.value.toString().contains("SEGREDO123"))
    }

    @Test
    fun fecharAFolhaApagaOLinkDoEstado() = runTest {
        val fixture = open(AdminTestServer())
        fixture.vm.open("u2")
        fixture.vm.createResetLink()
        TestResources.waitUntil { fixture.vm.state.value.resetLink != null }

        fixture.vm.close()

        assertNull(fixture.vm.state.value.resetLink)
    }

    @Test
    fun abrirOutraFolhaApagaOLinkDaAnterior() = runTest {
        val fixture = open(AdminTestServer())
        fixture.vm.open("u2")
        fixture.vm.createResetLink()
        TestResources.waitUntil { fixture.vm.state.value.resetLink != null }

        fixture.vm.open("u3")

        assertNull(fixture.vm.state.value.resetLink)
    }

    @Test
    fun linkNuncaParaAPropriaContaNemParaQuemNaoEODono() = runTest {
        val server = AdminTestServer().also { it.modWith("""{"manage_server":true,"manage_roles":true}""") }
        val owner = open(server)
        owner.vm.open("boss")
        owner.vm.createResetLink()
        val manager = open(server, userId = "mod")
        manager.vm.open("u2")
        manager.vm.createResetLink()
        settle(manager)

        assertEquals(0, server.count("POST /users/boss/reset"))
        assertEquals(0, server.count("POST /users/u2/reset"))
        assertNull(owner.vm.state.value.resetLink)
        assertNull(manager.vm.state.value.resetLink)
    }

    @Test
    fun linkComRespostaIncertaNaoDeixaLinkNemTextoDeErro() = runTest {
        val server = AdminTestServer().also { it.fail("POST /users/u2/reset", HttpStatusCode.InternalServerError) }
        val fixture = open(server)
        fixture.vm.open("u2")

        fixture.vm.createResetLink()
        TestResources.waitUntil { fixture.vm.failure.value != null }

        assertEquals(AdminFailure.Uncertain, fixture.vm.failure.value)
        assertNull(fixture.vm.state.value.resetLink)
        assertEquals(1, server.count("POST /users/u2/reset"))
    }

    @Test
    fun linkComLimiteDeRequisicoesNaoRepete() = runTest {
        val server = AdminTestServer().also { it.fail("POST /users/u2/reset", HttpStatusCode.TooManyRequests) }
        val fixture = open(server)
        fixture.vm.open("u2")

        fixture.vm.createResetLink()
        TestResources.waitUntil { fixture.vm.failure.value != null }
        settle(fixture)

        assertEquals(AdminFailure.RateLimited, fixture.vm.failure.value)
        assertEquals(1, server.count("POST /users/u2/reset"))
        assertNull(fixture.vm.state.value.resetLink)
    }

    @Test
    fun linkRecusadoComForbiddenMostraOMotivo() = runTest {
        val server = AdminTestServer().also { it.fail("POST /users/u2/reset", HttpStatusCode.Forbidden) }
        val fixture = open(server)
        fixture.vm.open("u2")

        fixture.vm.createResetLink()
        TestResources.waitUntil { fixture.vm.failure.value != null }

        assertIs<AdminFailure.Forbidden>(fixture.vm.failure.value)
        assertNull(fixture.vm.state.value.resetLink)
    }

    // Busca

    @Test
    fun buscaFicaNoEstado() = runTest {
        val fixture = open(AdminTestServer())

        fixture.vm.setQuery("bia")

        assertEquals("bia", fixture.vm.state.value.query)
    }
}

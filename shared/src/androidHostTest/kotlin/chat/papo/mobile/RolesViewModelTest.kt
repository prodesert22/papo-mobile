package chat.papo.mobile

import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.AdminConflict
import chat.papo.mobile.admin.AdminFailure
import chat.papo.mobile.admin.AdminRolesLoad
import chat.papo.mobile.chat.RoleFlag
import chat.papo.mobile.ui.admin.RolesViewModel
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A aba Cargos sobre o motor HTTP falso: o que criar, editar e excluir mandam (o `PUT` leva tudo e devolve as chaves que o app
 * não conhece), o que se relê depois (o servidor não avisa ninguém) e que nenhuma recusa, nem o limite de requisições, é
 * repetida sozinha. O motor responde em outra thread: os testes esperam por um estado.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RolesViewModelTest {
    private class Fixture(val server: AdminTestServer, val session: AccountSession, val vm: RolesViewModel) {
        val roles get() = assertIs<AdminRolesLoad.Ready>(vm.state.value.roles).roles
    }

    /** A sessão do dono já sincronizada, com a aba aberta e os cargos lidos. */
    private suspend fun TestScope.open(server: AdminTestServer): Fixture {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val session = TestResources.session(server.engine, this, "boss")
        session.chat.sync()
        TestResources.waitUntil { session.chat.users.value.size == 4 }
        val vm = RolesViewModel(session)
        TestResources.waitUntil { vm.state.value.roles is AdminRolesLoad.Ready }
        return Fixture(server, session, vm)
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    /** Deixa rodar o que a tela já pôs em andamento e passa um pedido sentinela pelo motor, para um teste de "nada saiu" valer. */
    private suspend fun TestScope.settle(fixture: Fixture) {
        runCurrent()
        fixture.session.api.dms()
    }

    private fun json(text: String): JsonElement = Json.parseToJsonElement(text)

    /** As oito permissões como o servidor as recebe: todas escritas, ligadas só as de [on]. */
    private fun permissionsJson(vararg on: String): String =
        listOf("manage_server", "manage_channels", "manage_roles", "manage_webhooks", "ban_members", "pin_message", "everyone_message", "send_attachment")
            .joinToString(",", "{", "}") { """"$it":${it in on}""" }

    // Abrir

    @Test
    fun abrirALeOsCargosComNomeECor() = runTest {
        val fixture = open(AdminTestServer())

        assertEquals(listOf("Moderação", "Convidados"), fixture.roles.map { it.name })
        assertEquals("#ff0000", fixture.roles.first().color)
        assertNull(fixture.roles.last().color)
    }

    @Test
    fun falhaAoLerOsCargosOferecePedirDeNovoSemRepetirSozinha() = runTest {
        val server = AdminTestServer()
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val session = TestResources.session(server.engine, this, "boss")
        session.chat.sync()
        server.rolesFail = true
        val reads = server.count("GET /roles")

        val vm = RolesViewModel(session)
        TestResources.waitUntil { vm.state.value.roles == AdminRolesLoad.Failed }
        runCurrent()
        session.api.dms()

        assertEquals(reads + 1, server.count("GET /roles"))
        server.rolesFail = false
        vm.reload()
        TestResources.waitUntil { vm.state.value.roles is AdminRolesLoad.Ready }
    }

    // Criar

    @Test
    fun criarCargoMandaNomeCorEAsOitoPermissoesERelEAsPermissoesDaConta() = runTest {
        val fixture = open(AdminTestServer())
        val serverReads = fixture.server.count("GET /server")
        val roleReads = fixture.server.count("GET /roles")
        fixture.vm.openCreate()
        fixture.vm.setName("  Equipe  ")
        fixture.vm.setColor("ff8800")
        fixture.vm.toggleFlag(RoleFlag.PinMessage)
        fixture.vm.toggleFlag(RoleFlag.ManageChannels)

        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.state.value.editor == null }

        assertEquals(
            json("""{"name":"Equipe","color":"#FF8800","permissions":${permissionsJson("pin_message", "manage_channels")}}"""),
            json(fixture.server.bodiesOf("POST /roles").single()),
        )
        assertTrue(fixture.server.count("GET /roles") > roleReads)
        assertEquals(listOf("Moderação", "Convidados", "Equipe"), fixture.roles.map { it.name })
        TestResources.waitUntil { fixture.server.count("GET /server") > serverReads }
        assertNull(fixture.vm.failure.value)
    }

    @Test
    fun criarSemCorNaoMandaOCampo() = runTest {
        val fixture = open(AdminTestServer())
        fixture.vm.openCreate()
        fixture.vm.setName("Sem cor")

        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.state.value.editor == null }

        assertEquals(json("""{"name":"Sem cor","permissions":${permissionsJson()}}"""), json(fixture.server.bodiesOf("POST /roles").single()))
    }

    @Test
    fun criarComMembrosMandaOsUsuariosERelEOsUsuarios() = runTest {
        val fixture = open(AdminTestServer())
        val userReads = fixture.server.count("GET /users")
        fixture.vm.openCreate()
        fixture.vm.setName("Equipe")
        fixture.vm.toggleMember("u2")
        fixture.vm.toggleMember("u3")
        fixture.vm.toggleMember("u3")

        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.state.value.editor == null }

        assertEquals(json("""{"name":"Equipe","permissions":${permissionsJson()},"users":["u2"]}"""), json(fixture.server.bodiesOf("POST /roles").single()))
        TestResources.waitUntil { fixture.server.count("GET /users") > userReads }
    }

    @Test
    fun usuarioQueOAppNaoConheceNaoVaiNoPedido() = runTest {
        val fixture = open(AdminTestServer())
        fixture.vm.openCreate()
        fixture.vm.setName("Equipe")
        fixture.vm.toggleMember("fantasma")

        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.state.value.editor == null }

        assertEquals(json("""{"name":"Equipe","permissions":${permissionsJson()}}"""), json(fixture.server.bodiesOf("POST /roles").single()))
    }

    @Test
    fun membroQueSumiuNoServidorCancelaACriacaoERelEOsUsuariosMantendoAJanela() = runTest {
        val server = AdminTestServer().also { it.fail("POST /roles", HttpStatusCode.NotFound) }
        val fixture = open(server)
        val userReads = server.count("GET /users")
        fixture.vm.openCreate()
        fixture.vm.setName("Equipe")
        fixture.vm.toggleMember("u2")

        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.failure.value != null && server.count("GET /users") > userReads }

        assertEquals(AdminFailure.NotFound, fixture.vm.failure.value)
        assertTrue(fixture.vm.state.value.editor != null)
        assertEquals(1, server.count("POST /roles"))
    }

    @Test
    fun formularioInvalidoNaoEnviaNada() = runTest {
        val fixture = open(AdminTestServer())
        fixture.vm.openCreate()

        fixture.vm.save()
        fixture.vm.setName("Mod")
        fixture.vm.setColor("vermelho")
        fixture.vm.save()
        settle(fixture)

        assertEquals(0, fixture.server.count("POST /roles"))
        assertTrue(fixture.vm.state.value.editor != null)
    }

    @Test
    fun nomeEmUsoNaCriacaoDeixaAJanelaAbertaComOMotivo() = runTest {
        val fixture = open(AdminTestServer())
        fixture.vm.openCreate()
        fixture.vm.setName("Moderação")

        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.failure.value != null }
        settle(fixture)

        assertEquals(AdminFailure.Conflict(AdminConflict.RoleNameTaken), fixture.vm.failure.value)
        assertTrue(fixture.vm.state.value.editor != null)
        assertEquals(1, fixture.server.count("POST /roles"))
    }

    @Test
    fun criarComLimiteDeRequisicoesNaoRepeteENaoRele() = runTest {
        val server = AdminTestServer().also { it.fail("POST /roles", HttpStatusCode.TooManyRequests) }
        val fixture = open(server)
        val roleReads = server.count("GET /roles")
        fixture.vm.openCreate()
        fixture.vm.setName("Equipe")

        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.failure.value != null }
        settle(fixture)

        assertEquals(AdminFailure.RateLimited, fixture.vm.failure.value)
        assertEquals(1, server.count("POST /roles"))
        assertEquals(roleReads, server.count("GET /roles"))
    }

    @Test
    fun respostaIncertaAoCriarRelEOsCargosSemRepetirOPedido() = runTest {
        val server = AdminTestServer().also { it.fail("POST /roles", HttpStatusCode.InternalServerError) }
        val fixture = open(server)
        val roleReads = server.count("GET /roles")
        fixture.vm.openCreate()
        fixture.vm.setName("Equipe")

        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.failure.value != null && server.count("GET /roles") > roleReads }

        assertEquals(AdminFailure.Uncertain, fixture.vm.failure.value)
        assertEquals(1, server.count("POST /roles"))
        assertTrue(fixture.vm.state.value.editor != null)
    }

    @Test
    fun semPermissaoNaCriacaoMostraOMotivo() = runTest {
        val server = AdminTestServer().also { it.fail("POST /roles", HttpStatusCode.Forbidden) }
        val fixture = open(server)
        fixture.vm.openCreate()
        fixture.vm.setName("Equipe")

        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.failure.value != null }

        assertEquals(AdminFailure.Forbidden, fixture.vm.failure.value)
        assertTrue(fixture.vm.state.value.editor != null)
    }

    @Test
    fun umaMudancaPorVez() = runTest {
        val server = AdminTestServer()
        val release = server.hold("POST /roles")
        val fixture = open(server)
        fixture.vm.openCreate()
        fixture.vm.setName("Equipe")

        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.busy.value && server.count("POST /roles") == 1 }
        fixture.vm.save()
        fixture.vm.closeEditor()
        fixture.vm.askDelete(fixture.roles.last())
        fixture.vm.confirmDelete()
        release.complete(Unit)
        TestResources.waitUntil { fixture.vm.state.value.editor == null }
        settle(fixture)

        assertEquals(1, server.count("POST /roles"))
        assertEquals(0, server.count("DELETE /roles/r2"))
    }

    @Test
    fun fecharAJanelaApagaOFormulario() = runTest {
        val fixture = open(AdminTestServer())
        fixture.vm.openCreate()
        fixture.vm.setName("Equipe")

        fixture.vm.closeEditor()

        assertNull(fixture.vm.state.value.editor)
    }

    // Editar

    @Test
    fun editarMandaNomeCorETodasAsPermissoesEDevolveAsChavesDesconhecidas() = runTest {
        val server = AdminTestServer().also { it.r1Permissions = """{"manage_roles":true,"ban_members":true,"futura":{"x":1}}""" }
        val fixture = open(server)
        val serverReads = server.count("GET /server")
        fixture.vm.openEdit(fixture.roles.first { it.id == "r1" })
        assertEquals("Moderação", fixture.vm.state.value.editor?.name)
        fixture.vm.setName("Mods")
        fixture.vm.toggleFlag(RoleFlag.ManageChannels)

        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.state.value.editor == null }

        assertEquals(
            json(
                """{"name":"Mods","color":"#FF0000","permissions":{"manage_server":false,"manage_channels":true,"manage_roles":true,""" +
                    """"manage_webhooks":false,"ban_members":true,"pin_message":false,"everyone_message":false,"send_attachment":false,"futura":{"x":1}}}""",
            ),
            json(server.bodiesOf("PUT /roles/r1").single()),
        )
        TestResources.waitUntil { server.count("GET /server") > serverReads }
        assertNull(fixture.vm.failure.value)
    }

    @Test
    fun editarUmCargoSemCorMandaSemCorENaoInventaUma() = runTest {
        val fixture = open(AdminTestServer())
        fixture.vm.openEdit(fixture.roles.first { it.id == "r2" })

        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.state.value.editor == null }

        assertEquals(json("""{"name":"Convidados","permissions":${permissionsJson()}}"""), json(fixture.server.bodiesOf("PUT /roles/r2").single()))
    }

    @Test
    fun nomeEmUsoNaEdicaoDeixaAJanelaAbertaComOMotivo() = runTest {
        val server = AdminTestServer().also { it.fail("PUT /roles/r2", HttpStatusCode.Conflict, "role-name-taken") }
        val fixture = open(server)
        fixture.vm.openEdit(fixture.roles.first { it.id == "r2" })
        fixture.vm.setName("Moderação")

        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.failure.value != null }
        settle(fixture)

        assertEquals(AdminFailure.Conflict(AdminConflict.RoleNameTaken), fixture.vm.failure.value)
        assertTrue(fixture.vm.state.value.editor != null)
        assertEquals(1, server.count("PUT /roles/r2"))
    }

    @Test
    fun cargoQueJaNaoExisteFechaAJanelaRelEOsCargosEMostraOAviso() = runTest {
        val server = AdminTestServer().also { it.fail("PUT /roles/r2", HttpStatusCode.NotFound) }
        val fixture = open(server)
        val roleReads = server.count("GET /roles")
        fixture.vm.openEdit(fixture.roles.first { it.id == "r2" })

        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.state.value.editor == null && server.count("GET /roles") > roleReads }

        assertEquals(AdminFailure.NotFound, fixture.vm.failure.value)
    }

    @Test
    fun editarComLimiteDeRequisicoesNaoRepete() = runTest {
        val server = AdminTestServer().also { it.fail("PUT /roles/r2", HttpStatusCode.TooManyRequests) }
        val fixture = open(server)
        fixture.vm.openEdit(fixture.roles.first { it.id == "r2" })

        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.failure.value != null }
        settle(fixture)

        assertEquals(AdminFailure.RateLimited, fixture.vm.failure.value)
        assertEquals(1, server.count("PUT /roles/r2"))
        assertTrue(fixture.vm.state.value.editor != null)
    }

    @Test
    fun cargoJaCriadoNaoRecebeMembrosNaEdicao() = runTest {
        val fixture = open(AdminTestServer())
        fixture.vm.openEdit(fixture.roles.first { it.id == "r2" })

        fixture.vm.toggleMember("u2")
        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.state.value.editor == null }

        assertFalse(fixture.server.bodiesOf("PUT /roles/r2").single().contains("users"))
    }

    // Excluir

    @Test
    fun excluirPedeConfirmacaoMandaODeleteERelEOQueOServidorNaoAvisa() = runTest {
        val fixture = open(AdminTestServer())
        val roleReads = fixture.server.count("GET /roles")
        val userReads = fixture.server.count("GET /users")
        val channelReads = fixture.server.count("GET /channels")
        val serverReads = fixture.server.count("GET /server")

        fixture.vm.askDelete(fixture.roles.first { it.id == "r2" })
        assertEquals("r2", fixture.vm.state.value.deleting?.id)
        assertEquals(0, fixture.server.count("DELETE /roles/r2"))
        fixture.vm.confirmDelete()
        TestResources.waitUntil {
            fixture.server.count("GET /roles") > roleReads && fixture.server.count("GET /users") > userReads &&
                fixture.server.count("GET /channels") > channelReads && fixture.server.count("GET /server") > serverReads
        }

        assertEquals(listOf("r2"), fixture.server.deletedRoles.toList())
        assertNull(fixture.vm.state.value.deleting)
        assertNull(fixture.vm.failure.value)
    }

    @Test
    fun cancelarAExclusaoNaoMandaNada() = runTest {
        val fixture = open(AdminTestServer())

        fixture.vm.askDelete(fixture.roles.first())
        fixture.vm.cancelDelete()
        fixture.vm.confirmDelete()
        settle(fixture)

        assertEquals(emptyList(), fixture.server.deletedRoles.toList())
    }

    @Test
    fun excluirQuemJaNaoExisteValeComoFeitoERelEATudo() = runTest {
        val server = AdminTestServer().also { it.fail("DELETE /roles/r2", HttpStatusCode.NotFound) }
        val fixture = open(server)
        val userReads = server.count("GET /users")

        fixture.vm.askDelete(fixture.roles.first { it.id == "r2" })
        fixture.vm.confirmDelete()
        TestResources.waitUntil { server.count("GET /users") > userReads }

        assertNull(fixture.vm.failure.value)
    }

    @Test
    fun excluirComLimiteDeRequisicoesNaoRepeteENaoRele() = runTest {
        val server = AdminTestServer().also { it.fail("DELETE /roles/r2", HttpStatusCode.TooManyRequests) }
        val fixture = open(server)
        val userReads = server.count("GET /users")
        val roleReads = server.count("GET /roles")

        fixture.vm.askDelete(fixture.roles.first { it.id == "r2" })
        fixture.vm.confirmDelete()
        TestResources.waitUntil { fixture.vm.failure.value != null }
        settle(fixture)

        assertEquals(AdminFailure.RateLimited, fixture.vm.failure.value)
        assertEquals(1, server.count("DELETE /roles/r2"))
        assertEquals(userReads, server.count("GET /users"))
        assertEquals(roleReads, server.count("GET /roles"))
    }

    @Test
    fun excluirValeMesmoSeAReleituraDosCanaisFalhar() = runTest {
        val server = AdminTestServer()
        val fixture = open(server)
        server.fail("GET /channels", HttpStatusCode.InternalServerError)
        val userReads = server.count("GET /users")

        fixture.vm.askDelete(fixture.roles.first { it.id == "r2" })
        fixture.vm.confirmDelete()
        TestResources.waitUntil { server.count("GET /users") > userReads && server.count("GET /channels") > 1 }
        settle(fixture)

        assertEquals(listOf("r2"), server.deletedRoles.toList())
        assertNull(fixture.vm.failure.value)
    }

    @Test
    fun respostaIncertaAoExcluirReleSemRepetirOPedido() = runTest {
        val server = AdminTestServer().also { it.fail("DELETE /roles/r2", HttpStatusCode.InternalServerError) }
        val fixture = open(server)
        val userReads = server.count("GET /users")

        fixture.vm.askDelete(fixture.roles.first { it.id == "r2" })
        fixture.vm.confirmDelete()
        TestResources.waitUntil { fixture.vm.failure.value != null && server.count("GET /users") > userReads }

        assertEquals(AdminFailure.Uncertain, fixture.vm.failure.value)
        assertEquals(1, server.count("DELETE /roles/r2"))
    }
}

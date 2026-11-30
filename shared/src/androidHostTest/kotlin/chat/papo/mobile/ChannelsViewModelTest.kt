package chat.papo.mobile

import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.AdminConflict
import chat.papo.mobile.admin.AdminFailure
import chat.papo.mobile.admin.AdminRolesLoad
import chat.papo.mobile.admin.MoveDirection
import chat.papo.mobile.admin.displayedOrder
import chat.papo.mobile.admin.groupsOfOrder
import chat.papo.mobile.admin.physicalOrder
import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.ChannelFlag
import chat.papo.mobile.chat.ChannelType
import chat.papo.mobile.chat.groupChannels
import chat.papo.mobile.data.api.ChannelParent
import chat.papo.mobile.ui.admin.ChannelAccessLoad
import chat.papo.mobile.ui.admin.ChannelsViewModel
import chat.papo.mobile.ui.admin.MoveProgress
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
import kotlinx.serialization.json.jsonObject
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A aba Canais sobre o motor HTTP falso, que segue as regras de posição do servidor: o que cada ação manda, o que ela relê
 * (o servidor só avisa o canal mexido), o que cada recusa faz, e que nada é repetido sozinho nem em paralelo. O motor responde
 * em outra thread: os testes esperam por um estado.
 *
 * Canais de partida: a "geral" (1, sem categoria), a categoria "Texto" (2) com "dev" (3) e a voz "sala" (4), e a categoria
 * "Outros" (5) com "livre" (6).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChannelsViewModelTest {
    private class Fixture(val server: AdminTestServer, val session: AccountSession, val vm: ChannelsViewModel) {
        fun channel(id: String) = session.chat.channels.value.first { it.id == id }
        fun fake(id: String) = server.channels.first { it.id == id }

        /** Os grupos que o app mostra (categoria e canais), como a lista de conversas e a aba os leem. */
        fun groups() = groupChannels(session.chat.channels.value).map { g -> g.category?.id to g.channels.map { it.id } }

        /**
         * [groups] depois de a lista do app chegar à do servidor (os mesmos canais, posições e categorias). O app relê os
         * canais e os grava no banco da conta, e `chat.channels` só os mostra quando a consulta do banco emite, um instante
         * depois: ler [groups] logo que a ação termina pode pegar a lista de antes.
         */
        suspend fun shownGroups(): List<Pair<String?, List<String>>> {
            TestResources.waitUntil {
                val shown = session.chat.channels.value.map { Triple(it.id, it.position, it.parentId) }.toSet()
                shown == server.channels.map { Triple(it.id, it.position, it.parentId) }.toSet()
            }
            return groups()
        }

        /**
         * Os grupos que um cliente que só lê as posições (a TUI) veria no servidor falso: ordena só pela posição e trata a
         * categoria como separador, sem olhar o `parent_id`.
         */
        fun tui(): List<Pair<String?, List<String>>> {
            val channels = server.channels.map {
                Channel(it.id, it.name, ChannelType.from(it.type), it.position, null, null, null, null, null, null, null, null)
            }
            return groupsOfOrder(channels, physicalOrder(channels)).map { g -> g.category?.id to g.channels.map { it.id } }
        }
    }

    /** Depois de uma ação concluída, o que o app mostra é o que a TUI leria nas posições do servidor. */
    private suspend fun assertAligned(fixture: Fixture) {
        TestResources.waitUntil { fixture.groups() == fixture.tui() }
        assertEquals(fixture.tui(), fixture.shownGroups())
    }

    private fun AdminTestServer.nonReads() = requests.filter { !it.startsWith("GET") }

    private fun AdminTestServer.seed() {
        channels += FakeChannel("a", "geral", position = 1)
        channels += FakeChannel("cat1", "Texto", "category", position = 2)
        channels += FakeChannel("b", "dev", position = 3, parentId = "cat1")
        channels += FakeChannel("v", "sala", "voice", position = 4, parentId = "cat1")
        channels += FakeChannel("cat2", "Outros", "category", position = 5)
        channels += FakeChannel("z", "livre", position = 6, parentId = "cat2")
    }

    private fun seeded() = AdminTestServer().also { it.seed() }

    /** A sessão do dono já sincronizada, com a aba aberta. */
    /** [beforeTab] roda com a conta já sincronizada e antes de a aba abrir: o que ele faz ao servidor vale já para a leitura de abertura. */
    private suspend fun TestScope.open(server: AdminTestServer, beforeTab: (AdminTestServer) -> Unit = {}): Fixture {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val session = TestResources.session(server.engine, this, "boss")
        session.chat.sync()
        // `chat.channels` é lido do banco por um fluxo que só anda quando o relógio de teste anda.
        TestResources.waitUntil { session.chat.channels.value.size == server.channels.size }
        beforeTab(server)
        val vm = ChannelsViewModel(session)
        // A leitura de abertura da aba.
        TestResources.waitUntil { server.count("GET /channels") >= 2 }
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

    private fun AdminTestServer.lastBody(request: String): JsonElement = json(bodiesOf(request).last())

    // Abrir

    @Test
    fun abrirAAbaRelEOsCanaisDoServidor() = runTest {
        val server = seeded()
        val fixture = open(server)

        // Outro administrador criou um canal: a leitura de abertura o traz.
        server.channels += FakeChannel("novo", "recém-criado", position = 7)
        fixture.vm.reload()
        TestResources.waitUntil { fixture.session.chat.channels.value.any { it.id == "novo" } }

        assertFalse(fixture.vm.state.value.loadFailed)
    }

    @Test
    fun leituraQueFalhaMarcaAListaComoVelhaENaoRepete() = runTest {
        // A falha entra antes de a aba abrir: a leitura de abertura (o mesmo `reload()`) é a única, e nenhuma leitura que deu
        // certo termina depois dela e desmarca a lista.
        var reads = 0
        val fixture = open(seeded()) { server ->
            reads = server.count("GET /channels")
            server.fail("GET /channels", HttpStatusCode.InternalServerError)
        }

        TestResources.waitUntil { fixture.vm.state.value.loadFailed }
        settle(fixture)

        assertEquals(reads + 1, fixture.server.count("GET /channels"))
    }

    // Criar

    @Test
    fun criarCanalNaCategoriaDoMeioMandaOPostSemPaiEDepoisLevaOCanalParaOFimDoBloco() = runTest {
        val fixture = open(seeded())
        fixture.vm.openForm()
        TestResources.waitUntil { fixture.vm.state.value.roles is AdminRolesLoad.Ready }
        fixture.vm.setName("  novo  ")
        fixture.vm.setTopic("Uma descrição")
        fixture.vm.setParent("cat1")
        fixture.vm.toggleAccessRole("r1")
        val reads = fixture.server.count("GET /channels")

        fixture.vm.create()
        TestResources.waitUntil { fixture.vm.state.value.form == null }

        // O servidor põe o canal no fim (posição 7, sem categoria gravada); a aba o leva para depois de "sala", dentro de "Texto".
        assertEquals(
            json("""{"name":"novo","type":"text","topic":"Uma descrição","access_roles":["r1"]}"""),
            fixture.server.lastBody("POST /channels"),
        )
        assertEquals(listOf("PUT /channels/n7/change_position"), fixture.server.puts())
        assertEquals(json("""{"old_position":7,"new_position":5}"""), fixture.server.lastBody("PUT /channels/n7/change_position"))
        assertTrue(fixture.server.count("GET /channels") > reads)
        assertEquals("n7", fixture.shownGroups().first { it.first == "cat1" }.second.last())
        assertNull(fixture.fake("n7").parentId)
        assertNull(fixture.vm.failure.value)
        assertNull(fixture.vm.state.value.createdElsewhere)
        assertAligned(fixture)
    }

    @Test
    fun criarNaUltimaCategoriaSoMandaOPost() = runTest {
        val fixture = open(seeded())
        fixture.vm.openForm()
        fixture.vm.setName("novo")
        fixture.vm.setParent("cat2")

        fixture.vm.create()
        TestResources.waitUntil { fixture.vm.state.value.form == null }

        assertEquals(1, fixture.server.count("POST /channels"))
        assertEquals(emptyList(), fixture.server.puts())
        assertEquals("n7", fixture.shownGroups().first { it.first == "cat2" }.second.last())
        assertAligned(fixture)
    }

    @Test
    fun criarSemCategoriaLevaOCanalParaAntesDaPrimeiraCategoria() = runTest {
        val fixture = open(seeded())
        fixture.vm.openForm()
        fixture.vm.setName("solto")

        fixture.vm.create()
        TestResources.waitUntil { fixture.vm.state.value.form == null }

        assertEquals(json("""{"old_position":7,"new_position":2}"""), fixture.server.lastBody("PUT /channels/n7/change_position"))
        assertEquals(listOf("a", "n7"), fixture.shownGroups().first { it.first == null }.second)
        assertAligned(fixture)
    }

    @Test
    fun seOPostDaCertoEOMovimentoFalhaOCanalExisteEAAbaAvisaOndeEle() = runTest {
        val server = seeded().also { it.fail("PUT /channels/n7/change_position", HttpStatusCode.InternalServerError) }
        val fixture = open(server)
        fixture.vm.openForm()
        fixture.vm.setName("novo")
        fixture.vm.setParent("cat1")
        val reads = server.count("GET /channels")

        fixture.vm.create()
        TestResources.waitUntil { fixture.vm.state.value.createdElsewhere != null && server.count("GET /channels") > reads }

        assertEquals("novo", fixture.vm.state.value.createdElsewhere)
        assertEquals(AdminFailure.Uncertain, fixture.vm.failure.value)
        assertNull(fixture.vm.state.value.form)
        assertEquals(1, server.count("POST /channels"))
        assertEquals(1, server.count("PUT /channels/n7/change_position"))
        // O canal existe e a lista o mostra, no fim, onde o servidor o deixou.
        TestResources.waitUntil { fixture.session.chat.channels.value.any { it.id == "n7" } }
        fixture.vm.dismissCreatedElsewhere()
        assertNull(fixture.vm.state.value.createdElsewhere)
    }

    @Test
    fun seOMovimentoDepoisDoPostTomaLimiteDeRequisicoesNaoRepeteNemRele() = runTest {
        val server = seeded().also { it.fail("PUT /channels/n7/change_position", HttpStatusCode.TooManyRequests) }
        val fixture = open(server)
        fixture.vm.openForm()
        fixture.vm.setName("novo")
        fixture.vm.setParent("cat1")
        val reads = server.count("GET /channels")

        fixture.vm.create()
        TestResources.waitUntil { fixture.vm.state.value.createdElsewhere != null }
        settle(fixture)

        assertEquals(AdminFailure.RateLimited, fixture.vm.failure.value)
        assertEquals(1, server.count("PUT /channels/n7/change_position"))
        assertEquals(reads, server.count("GET /channels"))
    }

    @Test
    fun criarCategoriaNaoMandaDescricaoNemCategoriaNemCargos() = runTest {
        val fixture = open(seeded())
        fixture.vm.openForm()
        fixture.vm.setName("Nova")
        fixture.vm.setTopic("some")
        fixture.vm.setParent("cat1")
        fixture.vm.setType(ChannelType.Category)

        fixture.vm.create()
        TestResources.waitUntil { fixture.vm.state.value.form == null }

        assertEquals(json("""{"name":"Nova","type":"category"}"""), fixture.server.lastBody("POST /channels"))
    }

    @Test
    fun criarCanalDeVozMandaOTipoVoice() = runTest {
        val fixture = open(seeded())
        fixture.vm.openForm()
        fixture.vm.setType(ChannelType.Voice)
        fixture.vm.setName("sala 2")

        fixture.vm.create()
        TestResources.waitUntil { fixture.vm.state.value.form == null }

        assertEquals(json("""{"name":"sala 2","type":"voice"}"""), fixture.server.lastBody("POST /channels"))
        assertAligned(fixture)
    }

    @Test
    fun formularioSemNomeValidoNaoEnviaNada() = runTest {
        val fixture = open(seeded())
        fixture.vm.openForm()

        fixture.vm.create()
        fixture.vm.setName("a".repeat(33))
        fixture.vm.create()
        settle(fixture)

        assertEquals(0, fixture.server.count("POST /channels"))
        assertTrue(fixture.vm.state.value.form != null)
    }

    @Test
    fun nomeEmUsoDeixaOFormularioAbertoComOMotivo() = runTest {
        val server = seeded().also { it.fail("POST /channels", HttpStatusCode.Conflict, "channel-name-taken") }
        val fixture = open(server)
        fixture.vm.openForm()
        fixture.vm.setName("geral")

        fixture.vm.create()
        TestResources.waitUntil { fixture.vm.failure.value != null }
        settle(fixture)

        assertEquals(AdminFailure.Conflict(AdminConflict.ChannelNameTaken), fixture.vm.failure.value)
        assertTrue(fixture.vm.state.value.form != null)
        assertEquals(1, server.count("POST /channels"))
    }

    @Test
    fun limiteDeCanaisAtingidoTemOMotivoProprio() = runTest {
        val server = seeded().also { it.fail("POST /channels", HttpStatusCode.Conflict, "channel-limit-reached") }
        val fixture = open(server)
        fixture.vm.openForm()
        fixture.vm.setName("mais um")

        fixture.vm.create()
        TestResources.waitUntil { fixture.vm.failure.value != null }

        assertEquals(AdminFailure.Conflict(AdminConflict.ChannelLimitReached), fixture.vm.failure.value)
    }

    @Test
    fun categoriaQueSumiuDaListaSaiDoFormulario() = runTest {
        val server = seeded()
        val fixture = open(server)
        fixture.vm.openForm()
        TestResources.waitUntil { fixture.vm.state.value.roles is AdminRolesLoad.Ready }
        fixture.vm.setName("novo")
        fixture.vm.setParent("cat2")
        // Outro administrador excluiu a categoria depois de o formulário abrir; a releitura tira a categoria da lista.
        server.channels.removeAll { it.id == "z" || it.id == "cat2" }

        fixture.vm.reload()
        TestResources.waitUntil { fixture.vm.state.value.form?.parentId == null }

        assertTrue(fixture.vm.state.value.form != null)
        assertTrue(fixture.session.chat.channels.value.none { it.id == "cat2" })
    }

    @Test
    fun cargoQueSumiuSaiDosCargosDeAcessoDoFormulario() = runTest {
        val server = seeded().also { it.fail("POST /channels", HttpStatusCode.NotFound) }
        val fixture = open(server)
        fixture.vm.openForm()
        TestResources.waitUntil { fixture.vm.state.value.roles is AdminRolesLoad.Ready }
        fixture.vm.setName("novo")
        fixture.vm.toggleAccessRole("r1")
        fixture.vm.toggleAccessRole("cargo-que-nao-existe")

        fixture.vm.create()
        TestResources.waitUntil { fixture.vm.failure.value != null && fixture.vm.state.value.form?.accessRoles == setOf("r1") }

        assertEquals(setOf("r1"), fixture.vm.state.value.form?.accessRoles)
    }

    @Test
    fun criarComLimiteDeRequisicoesNaoRepeteENaoRele() = runTest {
        val server = seeded().also { it.fail("POST /channels", HttpStatusCode.TooManyRequests) }
        val fixture = open(server)
        fixture.vm.openForm()
        fixture.vm.setName("novo")
        val reads = server.count("GET /channels")

        fixture.vm.create()
        TestResources.waitUntil { fixture.vm.failure.value != null }
        settle(fixture)

        assertEquals(AdminFailure.RateLimited, fixture.vm.failure.value)
        assertEquals(1, server.count("POST /channels"))
        assertEquals(reads, server.count("GET /channels"))
    }

    @Test
    fun respostaIncertaAoCriarRelEOsCanaisSemRepetirOPedido() = runTest {
        val server = seeded().also { it.fail("POST /channels", HttpStatusCode.InternalServerError) }
        val fixture = open(server)
        fixture.vm.openForm()
        fixture.vm.setName("novo")
        val reads = server.count("GET /channels")

        fixture.vm.create()
        TestResources.waitUntil { fixture.vm.failure.value != null && server.count("GET /channels") > reads }

        assertEquals(AdminFailure.Uncertain, fixture.vm.failure.value)
        assertEquals(1, server.count("POST /channels"))
    }

    @Test
    fun falhaAoLerOsCargosDoFormularioOferecePedirDeNovoSemRepetirSozinha() = runTest {
        val server = seeded()
        val fixture = open(server)
        server.rolesFail = true
        val reads = server.count("GET /roles")

        fixture.vm.openForm()
        TestResources.waitUntil { fixture.vm.state.value.roles == AdminRolesLoad.Failed }
        settle(fixture)

        assertEquals(reads + 1, server.count("GET /roles"))
        server.rolesFail = false
        fixture.vm.loadRoles()
        TestResources.waitUntil { fixture.vm.state.value.roles is AdminRolesLoad.Ready }
    }

    @Test
    fun fecharOFormularioApagaOQueFoiDigitado() = runTest {
        val fixture = open(seeded())
        fixture.vm.openForm()
        fixture.vm.setName("novo")

        fixture.vm.closeForm()

        assertNull(fixture.vm.state.value.form)
    }

    // Subir e descer

    @Test
    fun descerSoMudaORascunhoEOSalvarMandaUmPedido() = runTest {
        val fixture = open(seeded())
        val reads = fixture.server.count("GET /channels")

        fixture.vm.move("b", MoveDirection.Down)
        settle(fixture)

        // Nenhum pedido antes do Salvar: a lista mostra o rascunho e o servidor segue como estava.
        assertEquals(emptyList(), fixture.server.nonReads())
        assertEquals(listOf("a", "cat1", "v", "b", "cat2", "z"), fixture.vm.state.value.draft)
        assertTrue(fixture.vm.state.value.locked)
        assertEquals(3, fixture.channel("b").position)

        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.state.value.draft == null && !fixture.vm.busy.value && fixture.channel("v").position == 3 }

        // Descer "dev" é subir "sala": um pedido, que limpa o pai gravado, e a ordem das posições passa a dizer a categoria.
        assertEquals(listOf("PUT /channels/v/change_position"), fixture.server.puts())
        assertEquals(json("""{"old_position":4,"new_position":3,"parent_id":""}"""), fixture.server.lastBody("PUT /channels/v/change_position"))
        assertTrue(fixture.server.count("GET /channels") > reads)
        assertNull(fixture.vm.failure.value)
        assertAligned(fixture)
    }

    @Test
    fun subirTambemSoMudaORascunho() = runTest {
        val fixture = open(seeded())

        fixture.vm.move("v", MoveDirection.Up)
        settle(fixture)

        assertEquals(emptyList(), fixture.server.nonReads())
        assertEquals(listOf("a", "cat1", "v", "b", "cat2", "z"), fixture.vm.state.value.draft)
    }

    @Test
    fun oPrimeiroDaCategoriaNaoSobeENaoHaRascunho() = runTest {
        val fixture = open(seeded())

        fixture.vm.move("b", MoveDirection.Up)
        settle(fixture)

        assertNull(fixture.vm.state.value.draft)
        assertEquals(emptyList(), fixture.server.nonReads())
    }

    @Test
    fun variasEdicoesSeguidasSomamNoRascunhoENenhumaVaiAoServidor() = runTest {
        val fixture = open(seeded())

        fixture.vm.move("b", MoveDirection.Down)
        fixture.vm.move("cat1", MoveDirection.Down)
        fixture.vm.askMoveToCategory(fixture.channel("a"))
        fixture.vm.moveToCategory(ChannelParent.Category("cat2"))
        settle(fixture)

        assertEquals(listOf("cat2", "z", "a", "cat1", "v", "b"), fixture.vm.state.value.draft)
        assertEquals(emptyList(), fixture.server.nonReads())
    }

    @Test
    fun voltarAoEstadoDoServidorFazARascunhoDesaparecer() = runTest {
        val fixture = open(seeded())

        fixture.vm.move("b", MoveDirection.Down)
        fixture.vm.move("b", MoveDirection.Up)

        assertNull(fixture.vm.state.value.draft)
    }

    @Test
    fun descartarVoltaAOrdemDoServidorSemPedido() = runTest {
        val fixture = open(seeded())
        fixture.vm.move("b", MoveDirection.Down)

        fixture.vm.discard()
        settle(fixture)

        assertNull(fixture.vm.state.value.draft)
        assertFalse(fixture.vm.state.value.locked)
        assertEquals(emptyList(), fixture.server.nonReads())
    }

    @Test
    fun categoriaSobeNoRascunhoESalvarMandaOCabecalhoEOFilhoGravado() = runTest {
        val fixture = open(seeded())

        fixture.vm.move("cat1", MoveDirection.Down)
        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.state.value.draft == null && !fixture.vm.busy.value && fixture.channel("cat2").position == 2 }

        // "Outros" sobe para a posição 2; "livre" estava gravado nela e é levado logo atrás, com o `parent_id` limpo.
        assertEquals(listOf("PUT /channels/cat2/change_position", "PUT /channels/z/change_position"), fixture.server.puts())
        assertEquals(json("""{"old_position":5,"new_position":2}"""), fixture.server.lastBody("PUT /channels/cat2/change_position"))
        assertEquals(json("""{"old_position":6,"new_position":3,"parent_id":""}"""), fixture.server.lastBody("PUT /channels/z/change_position"))
        assertEquals(listOf(null to listOf("a"), "cat2" to listOf("z"), "cat1" to listOf("b", "v")), fixture.shownGroups())
        assertAligned(fixture)
    }

    @Test
    fun comBuracosONovoLugarCabeNoTotalDeCanais() = runTest {
        // Cinco canais, o terceiro foi excluído: posições 1, 2, 4 e 5, total 4.
        val server = AdminTestServer().also {
            it.channels += FakeChannel("p1", "um", position = 1)
            it.channels += FakeChannel("p2", "dois", position = 2)
            it.channels += FakeChannel("p4", "quatro", position = 4)
            it.channels += FakeChannel("p5", "cinco", position = 5)
        }
        val fixture = open(server)

        fixture.vm.move("p4", MoveDirection.Down)
        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.state.value.draft == null && !fixture.vm.busy.value && fixture.channel("p5").position == 3 }

        // Descer "p4" é subir "p5" para logo depois de "p2" (a 3, que cabe no total, 4); mandar "p4" para a 5 não caberia.
        assertEquals(json("""{"old_position":5,"new_position":3}"""), server.lastBody("PUT /channels/p5/change_position"))
        assertNull(fixture.vm.failure.value)
        assertAligned(fixture)
    }

    @Test
    fun posicaoAlemDoTotalVaiComoMovimentoInvalidoERelEMantemORascunho() = runTest {
        // Posições 1, 2 e 9 com três canais: levar "catA" para depois de "z" pede a 9, acima do total, e o servidor responde 400.
        val server = AdminTestServer().also {
            it.channels += FakeChannel("catA", "Texto", "category", position = 1)
            it.channels += FakeChannel("catB", "Outros", "category", position = 2)
            it.channels += FakeChannel("z", "livre", position = 9)
        }
        val fixture = open(server)
        val reads = server.count("GET /channels")
        fixture.vm.move("catB", MoveDirection.Up)

        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.failure.value != null && server.count("GET /channels") > reads && !fixture.vm.busy.value }

        assertEquals(AdminFailure.InvalidMove, fixture.vm.failure.value)
        assertEquals(listOf("PUT /channels/catA/change_position"), server.puts())
        assertTrue(fixture.vm.state.value.draft != null)
    }

    @Test
    fun conflitoDePosicaoRelEAvisaEMantemORascunho() = runTest {
        val server = seeded().also { it.fail("PUT /channels/v/change_position", HttpStatusCode.Conflict, "channel-position-conflict") }
        val fixture = open(server)
        val reads = server.count("GET /channels")
        fixture.vm.move("b", MoveDirection.Down)

        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.failure.value != null && server.count("GET /channels") > reads && !fixture.vm.busy.value }

        assertEquals(AdminFailure.Conflict(AdminConflict.ChannelPositionConflict), fixture.vm.failure.value)
        assertEquals(1, server.count("PUT /channels/v/change_position"))
        assertEquals(listOf("a", "cat1", "v", "b", "cat2", "z"), fixture.vm.state.value.draft)
    }

    @Test
    fun salvarComLimiteDeRequisicoesNaoRepeteNemReleEMantemORascunho() = runTest {
        val server = seeded().also { it.fail("PUT /channels/v/change_position", HttpStatusCode.TooManyRequests) }
        val fixture = open(server)
        val reads = server.count("GET /channels")
        fixture.vm.move("b", MoveDirection.Down)

        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.failure.value != null && !fixture.vm.busy.value }
        settle(fixture)

        assertEquals(AdminFailure.RateLimited, fixture.vm.failure.value)
        assertEquals(1, server.count("PUT /channels/v/change_position"))
        assertEquals(reads, server.count("GET /channels"))
        assertTrue(fixture.vm.state.value.draft != null)
    }

    @Test
    fun umaMudancaPorVez() = runTest {
        val server = seeded()
        val release = server.hold("PUT /channels/v/change_position")
        val fixture = open(server)
        fixture.vm.move("b", MoveDirection.Down)

        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.busy.value && server.count("PUT /channels/v/change_position") == 1 }
        // Com o Salvar no ar, salvar de novo, editar, descartar e as ações imediatas são ignorados.
        fixture.vm.save()
        fixture.vm.move("v", MoveDirection.Up)
        fixture.vm.discard()
        fixture.vm.askDelete(fixture.channel("z"))
        fixture.vm.confirmDelete()
        release.complete(Unit)
        TestResources.waitUntil { fixture.vm.state.value.draft == null && !fixture.vm.busy.value && fixture.channel("v").position == 3 }
        settle(fixture)

        assertEquals(1, server.puts().size)
        assertEquals(0, server.count("DELETE /channels/z"))
    }

    @Test
    fun comRascunhoPendenteCriarExcluirEPermissoesFicamBloqueados() = runTest {
        val server = seeded().also { it.restrict() }
        val fixture = open(server)
        fixture.vm.move("b", MoveDirection.Down)

        fixture.vm.openForm()
        fixture.vm.askDelete(fixture.channel("z"))
        fixture.vm.confirmDelete()
        fixture.vm.openAccess(fixture.channel("v"))
        settle(fixture)

        assertNull(fixture.vm.state.value.form)
        assertNull(fixture.vm.state.value.deleting)
        assertNull(fixture.vm.state.value.access)
        assertEquals(emptyList(), server.nonReads())
        assertEquals(0, server.count("GET /channels/v/permissions"))

        // Descartado o rascunho, as ações voltam.
        fixture.vm.discard()
        fixture.vm.openForm()
        assertTrue(fixture.vm.state.value.form != null)
    }

    // Mudar de categoria

    @Test
    fun levarUmCanalParaOutraCategoriaSoMudaORascunhoESalvarLevaOCanalParaOFimDela() = runTest {
        val fixture = open(seeded())

        fixture.vm.askMoveToCategory(fixture.channel("a"))
        assertEquals("a", fixture.vm.state.value.moving?.id)
        fixture.vm.moveToCategory(ChannelParent.Category("cat2"))
        settle(fixture)

        assertNull(fixture.vm.state.value.moving)
        assertEquals(listOf("cat1", "b", "v", "cat2", "z", "a"), fixture.vm.state.value.draft)
        assertEquals(emptyList(), fixture.server.nonReads())

        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.state.value.draft == null && !fixture.vm.busy.value && fixture.channel("a").position == 6 }

        // O canal vai para depois de "livre" pela posição, sem `parent_id` novo: um cliente que só lê as posições o vê em "Outros".
        assertEquals(listOf("PUT /channels/a/change_position"), fixture.server.puts())
        assertEquals(json("""{"old_position":1,"new_position":6}"""), fixture.server.lastBody("PUT /channels/a/change_position"))
        assertNull(fixture.fake("a").parentId)
        assertEquals(listOf("cat1" to listOf("b", "v"), "cat2" to listOf("z", "a")), fixture.shownGroups())
        assertAligned(fixture)
    }

    @Test
    fun tirarDaCategoriaSalvaOCanalAntesDaPrimeiraCategoriaComOPaiLimpo() = runTest {
        val fixture = open(seeded())

        fixture.vm.askMoveToCategory(fixture.channel("b"))
        fixture.vm.moveToCategory(ChannelParent.Root)
        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.state.value.draft == null && !fixture.vm.busy.value && fixture.channel("b").parentId == null }

        // "dev" fica logo depois de "geral" e antes de "Texto": sem categoria também para quem lê só as posições.
        assertEquals(json("""{"old_position":3,"new_position":2,"parent_id":""}"""), fixture.server.lastBody("PUT /channels/b/change_position"))
        assertEquals(listOf("a", "b"), fixture.shownGroups().first { it.first == null }.second)
        assertAligned(fixture)
    }

    @Test
    fun categoriaNaoMudaDeCategoria() = runTest {
        val fixture = open(seeded())

        fixture.vm.askMoveToCategory(fixture.channel("cat1"))
        fixture.vm.moveToCategory(ChannelParent.Category("cat2"))
        settle(fixture)

        assertNull(fixture.vm.state.value.moving)
        assertTrue(fixture.server.requests.none { it.startsWith("PUT /channels") })
    }

    @Test
    fun cancelarAJanelaDeMudarDeCategoriaNaoManda() = runTest {
        val fixture = open(seeded())

        fixture.vm.askMoveToCategory(fixture.channel("a"))
        fixture.vm.cancelMoveToCategory()
        fixture.vm.moveToCategory(ChannelParent.Category("cat2"))
        settle(fixture)

        assertTrue(fixture.server.requests.none { it.startsWith("PUT /channels") })
    }

    @Test
    fun levarParaOMesmoDestinoNaoManda() = runTest {
        val fixture = open(seeded())

        fixture.vm.askMoveToCategory(fixture.channel("b"))
        fixture.vm.moveToCategory(ChannelParent.Category("cat1"))
        settle(fixture)

        assertTrue(fixture.server.requests.none { it.startsWith("PUT /channels") })
    }

    // Servidor antigo: canais sem `parent_id`, que pertencem à categoria que vem antes deles

    /** Tudo sem pai: "geral" solto, "Texto" com "dev" e "sala", "Outros" com "livre" e "livre2", tudo só pela ordem. */
    private fun AdminTestServer.seedLegacy() {
        channels += FakeChannel("a", "geral", position = 1)
        channels += FakeChannel("catA", "Texto", "category", position = 2)
        channels += FakeChannel("b", "dev", position = 3)
        channels += FakeChannel("v", "sala", "voice", position = 4)
        channels += FakeChannel("catB", "Outros", "category", position = 5)
        channels += FakeChannel("z", "livre", position = 6)
        channels += FakeChannel("z2", "livre2", position = 7)
    }

    private fun legacy() = AdminTestServer().also { it.seedLegacy() }

    private fun AdminTestServer.puts() = requests.filter { it.startsWith("PUT /channels") }

    @Test
    fun trocarCategoriasDeServidorAntigoMoveOBlocoMenorEMantemATuiIgualAoApp() = runTest {
        val server = legacy()
        val fixture = open(server)
        assertEquals(listOf(null to listOf("a"), "catA" to listOf("b", "v"), "catB" to listOf("z", "z2")), fixture.shownGroups())

        fixture.vm.move("catB", MoveDirection.Up)
        settle(fixture)
        assertEquals(emptyList(), server.nonReads())
        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.state.value.draft == null && !fixture.vm.busy.value && fixture.channel("catB").position == 2 }

        // Os dois blocos têm 3 itens: o plano move o de baixo (a categoria e os dois canais dela, 1 + 2 pedidos), sempre para cima.
        assertEquals(
            listOf("PUT /channels/catB/change_position", "PUT /channels/z/change_position", "PUT /channels/z2/change_position"),
            server.puts(),
        )
        assertEquals(json("""{"old_position":5,"new_position":2}"""), server.lastBody("PUT /channels/catB/change_position"))
        assertEquals(json("""{"old_position":6,"new_position":3}"""), server.lastBody("PUT /channels/z/change_position"))
        assertEquals(json("""{"old_position":7,"new_position":4}"""), server.lastBody("PUT /channels/z2/change_position"))
        assertEquals(listOf(null to listOf("a"), "catB" to listOf("z", "z2"), "catA" to listOf("b", "v")), fixture.shownGroups())
        assertNull(fixture.vm.failure.value)
        assertNull(fixture.vm.state.value.moveProgress)
        assertAligned(fixture)
    }

    @Test
    fun descerACategoriaDeCimaFazAMesmaTroca() = runTest {
        val server = legacy()
        val fixture = open(server)

        fixture.vm.move("catA", MoveDirection.Down)
        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.state.value.draft == null && !fixture.vm.busy.value && fixture.channel("catB").position == 2 }

        assertEquals(3, server.puts().size)
        assertEquals(listOf(null to listOf("a"), "catB" to listOf("z", "z2"), "catA" to listOf("b", "v")), fixture.shownGroups())
        assertAligned(fixture)
    }

    @Test
    fun trocarCategoriasQuandoOBlocoDeBaixoEMenorMoveSoOCabecalhoDele() = runTest {
        // "Outros" não tem canais: subi-la é um pedido só, que a leva para antes de "Texto".
        val server = AdminTestServer().also {
            it.channels += FakeChannel("catA", "Texto", "category", position = 1)
            it.channels += FakeChannel("b", "dev", position = 2)
            it.channels += FakeChannel("v", "sala", position = 3)
            it.channels += FakeChannel("catB", "Outros", "category", position = 4)
        }
        val fixture = open(server)

        fixture.vm.move("catB", MoveDirection.Up)
        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.state.value.draft == null && !fixture.vm.busy.value && fixture.channel("catB").position == 1 }

        assertEquals(listOf("PUT /channels/catB/change_position"), server.puts())
        assertEquals(json("""{"old_position":4,"new_position":1}"""), server.lastBody("PUT /channels/catB/change_position"))
        assertAligned(fixture)
    }

    @Test
    fun falhaNoMeioDoSalvarParaRelEMantemORascunhoETentarDeNovoRecalculaOPlano() = runTest {
        val server = legacy().also { it.fail("PUT /channels/z/change_position", HttpStatusCode.InternalServerError) }
        val fixture = open(server)
        val reads = server.count("GET /channels")
        fixture.vm.move("catB", MoveDirection.Up)

        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.failure.value != null && server.count("GET /channels") > reads && !fixture.vm.busy.value }
        settle(fixture)

        assertEquals(AdminFailure.Uncertain, fixture.vm.failure.value)
        // Moveu "Outros" e falhou em "livre": a lista foi relida, o rascunho continua e "livre2" nunca foi tentado.
        assertEquals(listOf("PUT /channels/catB/change_position", "PUT /channels/z/change_position"), server.puts())
        assertEquals(listOf("a", "catB", "z", "z2", "catA", "b", "v"), fixture.vm.state.value.draft)
        assertNull(fixture.vm.state.value.moveProgress)

        // Tentar de novo parte do que o servidor tem agora: só faltam "livre" e "livre2".
        server.clearFailure("PUT /channels/z/change_position")
        TestResources.waitUntil { fixture.channel("catB").position == 2 }
        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.state.value.draft == null && !fixture.vm.busy.value && fixture.channel("z2").position == 4 }

        assertEquals(
            listOf("PUT /channels/catB/change_position", "PUT /channels/z/change_position", "PUT /channels/z/change_position", "PUT /channels/z2/change_position"),
            server.puts(),
        )
        assertEquals(listOf(null to listOf("a"), "catB" to listOf("z", "z2"), "catA" to listOf("b", "v")), fixture.shownGroups())
        assertAligned(fixture)
    }

    @Test
    fun limiteDeRequisicoesNoMeioDoSalvarParaSemRepetirNemReler() = runTest {
        val server = legacy().also { it.fail("PUT /channels/z/change_position", HttpStatusCode.TooManyRequests) }
        val fixture = open(server)
        val reads = server.count("GET /channels")
        fixture.vm.move("catB", MoveDirection.Up)

        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.failure.value != null && !fixture.vm.busy.value }
        settle(fixture)

        assertEquals(AdminFailure.RateLimited, fixture.vm.failure.value)
        assertEquals(1, server.count("PUT /channels/catB/change_position"))
        assertEquals(1, server.count("PUT /channels/z/change_position"))
        assertEquals(0, server.count("PUT /channels/z2/change_position"))
        assertEquals(reads, server.count("GET /channels"))
        assertTrue(fixture.vm.state.value.draft != null)
    }

    @Test
    fun salvarComVariosPedidosMostraOAndamentoEEUmaMudancaPorVez() = runTest {
        val server = legacy()
        val release = server.hold("PUT /channels/z/change_position")
        val fixture = open(server)
        fixture.vm.move("catB", MoveDirection.Up)

        fixture.vm.save()
        TestResources.waitUntil { server.count("PUT /channels/z/change_position") == 1 }
        assertEquals(MoveProgress(2, 3), fixture.vm.state.value.moveProgress)
        assertTrue(fixture.vm.busy.value)
        fixture.vm.move("catA", MoveDirection.Down)
        fixture.vm.save()
        release.complete(Unit)
        TestResources.waitUntil { fixture.vm.state.value.draft == null && !fixture.vm.busy.value && fixture.channel("z2").position == 4 }
        settle(fixture)

        assertEquals(3, server.puts().size)
    }

    @Test
    fun levarParaSemCategoriaDeServidorAntigoSalvaOCanalDepoisDoUltimoSolto() = runTest {
        val server = legacy()
        val fixture = open(server)

        // "dev" aparece em "Texto" só pela ordem; "geral" (1) é o único solto. O plano mínimo sobe "dev" por cima de "Texto".
        fixture.vm.askMoveToCategory(fixture.channel("b"))
        fixture.vm.moveToCategory(ChannelParent.Root)
        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.state.value.draft == null && !fixture.vm.busy.value && fixture.channel("b").position == 2 }

        assertEquals(listOf(null to listOf("a", "b"), "catA" to listOf("v"), "catB" to listOf("z", "z2")), fixture.shownGroups())
        assertAligned(fixture)
    }

    @Test
    fun levarParaSemCategoriaSemCanaisSoltosPoeOCanalAntesDaPrimeiraCategoria() = runTest {
        val server = AdminTestServer().also {
            it.channels += FakeChannel("catA", "Texto", "category", position = 1)
            it.channels += FakeChannel("x", "dev", position = 2, parentId = "catA")
            it.channels += FakeChannel("catB", "Outros", "category", position = 3)
            it.channels += FakeChannel("y", "livre", position = 4, parentId = "catB")
        }
        val fixture = open(server)

        fixture.vm.askMoveToCategory(fixture.channel("y"))
        fixture.vm.moveToCategory(ChannelParent.Root)
        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.state.value.draft == null && !fixture.vm.busy.value && fixture.channel("y").position == 1 }

        assertEquals(json("""{"old_position":4,"new_position":1,"parent_id":""}"""), server.lastBody("PUT /channels/y/change_position"))
        assertEquals(listOf(null to listOf("y"), "catA" to listOf("x"), "catB" to emptyList<String>()), fixture.shownGroups())
        assertAligned(fixture)
    }

    @Test
    fun levarParaACategoriaEmQueJaApareceNaoManda() = runTest {
        val fixture = open(legacy())

        // "b" não tem pai mas aparece em "Texto" pela ordem.
        fixture.vm.askMoveToCategory(fixture.channel("b"))
        fixture.vm.moveToCategory(ChannelParent.Category("catA"))
        settle(fixture)

        assertEquals(emptyList(), fixture.server.puts())
    }

    @Test
    fun excluirUmaCategoriaDeServidorAntigoFazOsCanaisDelaSeguiremACategoriaAnterior() = runTest {
        val fixture = open(legacy())

        fixture.vm.askDelete(fixture.channel("catA"))
        fixture.vm.confirmDelete()
        TestResources.waitUntil { fixture.session.chat.channels.value.none { it.id == "catA" } }

        // "dev" e "sala" não têm pai e já não há categoria antes deles: passam a aparecer sem categoria.
        assertEquals(listOf(null to listOf("a", "b", "v"), "catB" to listOf("z", "z2")), fixture.shownGroups())
    }

    // O servidor muda por baixo do rascunho

    @Test
    fun canalExcluidoPorOutraPessoaSaiDoRascunho() = runTest {
        val server = seeded()
        val fixture = open(server)
        fixture.vm.move("b", MoveDirection.Down)

        server.channels.removeAll { it.id == "z" }
        fixture.vm.reload()
        TestResources.waitUntil { fixture.vm.state.value.draft?.contains("z") == false }

        assertEquals(listOf("a", "cat1", "v", "b", "cat2"), fixture.vm.state.value.draft)
    }

    @Test
    fun canalNovoCriadoPorOutraPessoaEntraNoRascunhoOndeOServidorOMostra() = runTest {
        val server = seeded()
        val fixture = open(server)
        fixture.vm.move("b", MoveDirection.Down)

        server.channels += FakeChannel("n", "novo", position = 7)
        fixture.vm.reload()
        TestResources.waitUntil { fixture.vm.state.value.draft?.contains("n") == true }

        assertEquals(listOf("a", "cat1", "v", "b", "cat2", "z", "n"), fixture.vm.state.value.draft)
    }

    @Test
    fun seOServidorPassaASerOQueORascunhoPropunhaABarraSome() = runTest {
        val server = seeded()
        val fixture = open(server)
        fixture.vm.move("b", MoveDirection.Down)
        assertTrue(fixture.vm.state.value.locked)

        // Outra pessoa fez a mesma troca.
        server.fake("b").position = 4
        server.fake("v").position = 3
        fixture.vm.reload()
        TestResources.waitUntil { fixture.vm.state.value.draft == null }

        assertFalse(fixture.vm.state.value.locked)
        assertEquals(emptyList(), server.nonReads())
    }

    private fun AdminTestServer.fake(id: String) = channels.first { it.id == id }

    // Canais que só o `parent_id` põe numa categoria (o defeito que o app antigo deixou)

    /** "canal2" e "papo-tui" gravados em "cat-teste", mas fisicamente antes de "Audio". */
    private fun brokenServer() = AdminTestServer().also {
        it.channels += FakeChannel("c1a", "canal1a", position = 1)
        it.channels += FakeChannel("c2", "canal2", position = 2, parentId = "ct")
        it.channels += FakeChannel("tui", "papo-tui", position = 3, parentId = "ct")
        it.channels += FakeChannel("au", "Audio", "category", position = 4)
        it.channels += FakeChannel("v1", "voz1", "voice", position = 5)
        it.channels += FakeChannel("ct", "cat-teste", "category", position = 6)
    }

    @Test
    fun alinharSoPreparaORascunhoESalvarEnviaOPlanoQueLimpaOPai() = runTest {
        val server = brokenServer()
        val fixture = open(server)
        assertEquals(listOf(null to listOf("c1a"), "au" to listOf("v1"), "ct" to listOf("c2", "tui")), fixture.shownGroups())
        assertTrue(fixture.groups() != fixture.tui())

        fixture.vm.align()
        settle(fixture)

        assertEquals(emptyList(), server.nonReads())
        assertEquals(listOf("c1a", "au", "v1", "ct", "c2", "tui"), fixture.vm.state.value.draft)

        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.state.value.draft == null && !fixture.vm.busy.value && fixture.channel("tui").parentId == null }

        assertEquals(listOf("PUT /channels/c2/change_position", "PUT /channels/tui/change_position"), server.puts())
        assertEquals(json("""{"old_position":2,"new_position":6,"parent_id":""}"""), server.lastBody("PUT /channels/c2/change_position"))
        assertEquals(json("""{"old_position":2,"new_position":6,"parent_id":""}"""), server.lastBody("PUT /channels/tui/change_position"))
        assertEquals(listOf(null to listOf("c1a"), "au" to listOf("v1"), "ct" to listOf("c2", "tui")), fixture.shownGroups())
        assertAligned(fixture)
    }

    @Test
    fun alinharSemCanalForaDoLugarNaoFazNada() = runTest {
        val fixture = open(seeded())

        fixture.vm.align()

        assertNull(fixture.vm.state.value.draft)
    }

    @Test
    fun salvarQualquerAlteracaoDeOrdemTambemAlinhaOQueEstavaForaDoLugar() = runTest {
        val server = brokenServer()
        val fixture = open(server)

        // A pessoa só desce a categoria "Audio"; o plano leva a ordem toda ao que a lista mostra.
        fixture.vm.move("au", MoveDirection.Down)
        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.state.value.draft == null && !fixture.vm.busy.value && fixture.channel("ct").position == 2 }

        assertEquals(listOf("PUT /channels/ct/change_position"), server.puts())
        assertEquals(listOf(null to listOf("c1a"), "ct" to listOf("c2", "tui"), "au" to listOf("v1")), fixture.shownGroups())
        assertAligned(fixture)
    }

    // Excluir

    @Test
    fun excluirCanalPedeConfirmacaoMandaODeleteERelEALista() = runTest {
        val fixture = open(seeded())

        fixture.vm.askDelete(fixture.channel("b"))
        assertEquals("b", fixture.vm.state.value.deleting?.id)
        assertEquals(0, fixture.server.count("DELETE /channels/b"))
        fixture.vm.confirmDelete()
        TestResources.waitUntil { fixture.session.chat.channels.value.none { it.id == "b" } }

        assertEquals(1, fixture.server.count("DELETE /channels/b"))
        assertNull(fixture.vm.state.value.deleting)
        assertNull(fixture.vm.failure.value)
    }

    @Test
    fun cancelarAExclusaoNaoMandaNada() = runTest {
        val fixture = open(seeded())

        fixture.vm.askDelete(fixture.channel("b"))
        fixture.vm.cancelDelete()
        fixture.vm.confirmDelete()
        settle(fixture)

        assertEquals(0, fixture.server.count("DELETE /channels/b"))
    }

    @Test
    fun excluirUmaCategoriaRelEOsCanaisDelaFicamSemCategoria() = runTest {
        val fixture = open(seeded())
        assertEquals("cat1", fixture.channel("b").parentId)

        fixture.vm.askDelete(fixture.channel("cat1"))
        fixture.vm.confirmDelete()

        // Não há evento para os filhos: só a releitura mostra que eles ficaram sem categoria.
        TestResources.waitUntil { fixture.session.chat.channels.value.none { it.id == "cat1" } && fixture.channel("b").parentId == null }
        assertNull(fixture.channel("v").parentId)
    }

    @Test
    fun excluirQuemJaNaoExisteValeComoFeitoERelEALista() = runTest {
        val server = seeded().also { it.fail("DELETE /channels/b", HttpStatusCode.NotFound) }
        val fixture = open(server)
        val reads = server.count("GET /channels")

        fixture.vm.askDelete(fixture.channel("b"))
        fixture.vm.confirmDelete()
        TestResources.waitUntil { server.count("GET /channels") > reads }
        settle(fixture)

        assertNull(fixture.vm.failure.value)
    }

    @Test
    fun excluirSemPermissaoMostraOMotivoEPedeSoAReleituraDasPermissoes() = runTest {
        val server = seeded().also { it.fail("DELETE /channels/b", HttpStatusCode.Forbidden) }
        val fixture = open(server)
        val serverReads = server.count("GET /server")

        fixture.vm.askDelete(fixture.channel("b"))
        fixture.vm.confirmDelete()
        TestResources.waitUntil { fixture.vm.failure.value != null && server.count("GET /server") > serverReads }
        settle(fixture)

        assertEquals(AdminFailure.Forbidden, fixture.vm.failure.value)
        // Uma releitura só (a das permissões da conta, que também lê os canais): o 403 não manda reler a lista da aba.
        assertEquals(serverReads + 1, server.count("GET /server"))
        assertEquals(1, server.count("DELETE /channels/b"))
    }

    @Test
    fun excluirComLimiteDeRequisicoesNaoRepete() = runTest {
        val server = seeded().also { it.fail("DELETE /channels/b", HttpStatusCode.TooManyRequests) }
        val fixture = open(server)

        fixture.vm.askDelete(fixture.channel("b"))
        fixture.vm.confirmDelete()
        TestResources.waitUntil { fixture.vm.failure.value != null }
        settle(fixture)

        assertEquals(AdminFailure.RateLimited, fixture.vm.failure.value)
        assertEquals(1, server.count("DELETE /channels/b"))
    }

    // Permissões por cargo

    private fun AdminTestServer.restrict() {
        channels.first { it.id == "b" }.permissions["r1"] =
            Json.parseToJsonElement("""{"read_channel":true,"send_messages":true,"delete_messages":false,"connect_voice":false,"futura":{"x":1}}""").jsonObject
    }

    private suspend fun openAccessOf(fixture: Fixture, id: String = "b") {
        fixture.vm.openAccess(fixture.channel(id))
        TestResources.waitUntil { fixture.vm.state.value.access?.load is ChannelAccessLoad.Ready }
    }

    private fun Fixture.ready() = assertIs<ChannelAccessLoad.Ready>(vm.state.value.access?.load)

    @Test
    fun abrirAsPermissoesLeAsEntradasEOsCargos() = runTest {
        val server = seeded().also { it.restrict() }
        val fixture = open(server)

        openAccessOf(fixture)

        val ready = fixture.ready()
        assertEquals(listOf("r1"), ready.drafts.map { it.roleId })
        assertEquals(setOf(ChannelFlag.Read, ChannelFlag.Send), ready.drafts.single().flags)
        assertEquals(listOf("r1", "r2"), ready.roles.map { it.id })
        assertEquals("b", fixture.vm.state.value.access?.channelId)
    }

    @Test
    fun categoriaNaoTemFolhaDePermissoes() = runTest {
        val fixture = open(seeded())

        fixture.vm.openAccess(fixture.channel("cat1"))
        settle(fixture)

        assertNull(fixture.vm.state.value.access)
        assertEquals(0, fixture.server.count("GET /channels/cat1/permissions"))
    }

    @Test
    fun falhaAoLerAsPermissoesOferecePedirDeNovoSemRepetirSozinha() = runTest {
        val server = seeded().also { it.fail("GET /channels/b/permissions", HttpStatusCode.InternalServerError) }
        val fixture = open(server)

        fixture.vm.openAccess(fixture.channel("b"))
        TestResources.waitUntil { fixture.vm.state.value.access?.load == ChannelAccessLoad.Failed }
        settle(fixture)

        assertEquals(1, server.count("GET /channels/b/permissions"))
    }

    @Test
    fun mudarAsFlagsNaMemoriaNaoMandaNadaESalvarMandaUmPutSoComAEntradaInteira() = runTest {
        val server = seeded().also { it.restrict() }
        val fixture = open(server)
        openAccessOf(fixture)
        val reads = server.count("GET /channels")

        fixture.vm.toggleFlag("r1", ChannelFlag.Send)
        fixture.vm.toggleFlag("r1", ChannelFlag.Delete)
        fixture.vm.toggleFlag("r1", ChannelFlag.Voice)
        settle(fixture)
        assertEquals(0, server.count("PUT /channels/b/permissions/r1"))
        assertTrue(fixture.ready().drafts.single().dirty)

        fixture.vm.saveEntry("r1")
        TestResources.waitUntil { !fixture.ready().drafts.single().dirty }

        assertEquals(1, server.count("PUT /channels/b/permissions/r1"))
        assertEquals(
            json("""{"permissions":{"read_channel":true,"send_messages":false,"delete_messages":true,"connect_voice":true,"futura":{"x":1}}}"""),
            server.lastBody("PUT /channels/b/permissions/r1"),
        )
        assertEquals(setOf(ChannelFlag.Read, ChannelFlag.Delete, ChannelFlag.Voice), fixture.ready().drafts.single().saved)
        assertTrue(server.count("GET /channels") > reads)
        assertNull(fixture.vm.failure.value)
    }

    @Test
    fun salvarSemMudancaNaoManda() = runTest {
        val server = seeded().also { it.restrict() }
        val fixture = open(server)
        openAccessOf(fixture)

        fixture.vm.saveEntry("r1")
        settle(fixture)

        assertEquals(0, server.count("PUT /channels/b/permissions/r1"))
    }

    @Test
    fun depoisDeSalvarOCanalContinuaNaCategoria() = runTest {
        val server = seeded().also { it.restrict() }
        val fixture = open(server)
        openAccessOf(fixture)

        fixture.vm.toggleFlag("r1", ChannelFlag.Delete)
        fixture.vm.saveEntry("r1")
        TestResources.waitUntil { !fixture.ready().drafts.single().dirty }

        assertEquals("cat1", fixture.channel("b").parentId)
    }

    @Test
    fun acrescentarUmCargoSoMandaAoSalvarComLerEEnviar() = runTest {
        val server = seeded()
        val fixture = open(server)
        openAccessOf(fixture)

        fixture.vm.addEntry("r2")
        settle(fixture)
        val draft = fixture.ready().drafts.single()
        assertTrue(draft.isNew)
        assertEquals(setOf(ChannelFlag.Read, ChannelFlag.Send), draft.flags)
        assertEquals(0, server.count("PUT /channels/b/permissions/r2"))

        fixture.vm.saveEntry("r2")
        TestResources.waitUntil { !fixture.ready().drafts.single().isNew }

        assertEquals(
            json("""{"permissions":{"read_channel":true,"send_messages":true,"delete_messages":false,"connect_voice":false}}"""),
            server.lastBody("PUT /channels/b/permissions/r2"),
        )
        assertEquals(1, server.count("PUT /channels/b/permissions/r2"))
    }

    @Test
    fun acrescentarUmCargoQueJaTemEntradaOuQueNaoExisteNaoFazNada() = runTest {
        val server = seeded().also { it.restrict() }
        val fixture = open(server)
        openAccessOf(fixture)

        fixture.vm.addEntry("r1")
        fixture.vm.addEntry("nao-existe")

        assertEquals(1, fixture.ready().drafts.size)
    }

    @Test
    fun entradaNovaNaoSalvaSaiDaMemoriaSemPedirNadaAoServidor() = runTest {
        val fixture = open(seeded())
        openAccessOf(fixture)
        fixture.vm.addEntry("r2")

        fixture.vm.askRemoveEntry("r2")
        settle(fixture)

        assertNull(fixture.vm.state.value.access?.removing)
        assertEquals(emptyList(), fixture.ready().drafts)
        assertEquals(0, fixture.server.count("DELETE /channels/b/role/r2"))
    }

    @Test
    fun removerUmaEntradaSalvaPedeConfirmacaoMandaODeleteERelEOsCanais() = runTest {
        val server = seeded().also { it.restrict() }
        val fixture = open(server)
        openAccessOf(fixture)
        val reads = server.count("GET /channels")

        fixture.vm.askRemoveEntry("r1")
        assertEquals("r1", fixture.vm.state.value.access?.removing)
        assertEquals(0, server.count("DELETE /channels/b/role/r1"))
        fixture.vm.confirmRemoveEntry()
        TestResources.waitUntil { fixture.ready().drafts.isEmpty() }

        assertEquals(1, server.count("DELETE /channels/b/role/r1"))
        assertTrue(server.count("GET /channels") > reads)
        assertTrue(fixture.fake("b").permissions.isEmpty())
    }

    @Test
    fun removerUmaEntradaQueJaNaoExisteRelEAsEntradasDoCanal() = runTest {
        val server = seeded().also {
            it.restrict()
            it.fail("DELETE /channels/b/role/r1", HttpStatusCode.NotFound)
        }
        val fixture = open(server)
        openAccessOf(fixture)
        val reads = server.count("GET /channels/b/permissions")

        fixture.vm.askRemoveEntry("r1")
        fixture.vm.confirmRemoveEntry()
        TestResources.waitUntil { fixture.vm.failure.value != null && server.count("GET /channels/b/permissions") > reads }

        assertEquals(AdminFailure.NotFound, fixture.vm.failure.value)
        assertEquals(1, server.count("DELETE /channels/b/role/r1"))
    }

    @Test
    fun tentarDeNovoDepoisDeUmaFalhaAoLerAsPermissoesLeOCanalDeNovo() = runTest {
        val server = seeded().also {
            it.restrict()
            it.fail("GET /channels/b/permissions", HttpStatusCode.InternalServerError)
        }
        val fixture = open(server)
        fixture.vm.openAccess(fixture.channel("b"))
        TestResources.waitUntil { fixture.vm.state.value.access?.load == ChannelAccessLoad.Failed }
        server.clearFailure("GET /channels/b/permissions")

        fixture.vm.loadAccess()
        TestResources.waitUntil { fixture.vm.state.value.access?.load is ChannelAccessLoad.Ready }

        assertEquals(2, server.count("GET /channels/b/permissions"))
    }

    @Test
    fun cancelarARemocaoNaoMandaNada() = runTest {
        val server = seeded().also { it.restrict() }
        val fixture = open(server)
        openAccessOf(fixture)

        fixture.vm.askRemoveEntry("r1")
        fixture.vm.cancelRemoveEntry()
        fixture.vm.confirmRemoveEntry()
        settle(fixture)

        assertEquals(0, server.count("DELETE /channels/b/role/r1"))
        assertEquals(1, fixture.ready().drafts.size)
    }

    @Test
    fun salvarComLimiteDeRequisicoesNaoRepeteEMantemOQueFoiEditado() = runTest {
        val server = seeded().also {
            it.restrict()
            it.fail("PUT /channels/b/permissions/r1", HttpStatusCode.TooManyRequests)
        }
        val fixture = open(server)
        openAccessOf(fixture)
        fixture.vm.toggleFlag("r1", ChannelFlag.Delete)

        fixture.vm.saveEntry("r1")
        TestResources.waitUntil { fixture.vm.failure.value != null }
        settle(fixture)

        assertEquals(AdminFailure.RateLimited, fixture.vm.failure.value)
        assertEquals(1, server.count("PUT /channels/b/permissions/r1"))
        assertTrue(fixture.ready().drafts.single().dirty)
    }

    @Test
    fun cargoQueSumiuAoSalvarRelEAsEntradasDoCanal() = runTest {
        val server = seeded().also {
            it.restrict()
            it.fail("PUT /channels/b/permissions/r1", HttpStatusCode.NotFound)
        }
        val fixture = open(server)
        openAccessOf(fixture)
        val reads = server.count("GET /channels/b/permissions")
        fixture.vm.toggleFlag("r1", ChannelFlag.Delete)

        fixture.vm.saveEntry("r1")
        TestResources.waitUntil { fixture.vm.failure.value != null && server.count("GET /channels/b/permissions") > reads }

        assertEquals(AdminFailure.NotFound, fixture.vm.failure.value)
    }

    @Test
    fun umaMudancaPorVezNasPermissoes() = runTest {
        val server = seeded().also { it.restrict() }
        val release = server.hold("PUT /channels/b/permissions/r1")
        val fixture = open(server)
        openAccessOf(fixture)
        fixture.vm.toggleFlag("r1", ChannelFlag.Delete)

        fixture.vm.saveEntry("r1")
        TestResources.waitUntil { fixture.vm.busy.value && server.count("PUT /channels/b/permissions/r1") == 1 }
        // Com um envio no ar, mexer nas opções e remover são ignorados.
        fixture.vm.toggleFlag("r1", ChannelFlag.Voice)
        fixture.vm.askRemoveEntry("r1")
        release.complete(Unit)
        TestResources.waitUntil { !fixture.ready().drafts.single().dirty }
        settle(fixture)

        assertNull(fixture.vm.state.value.access?.removing)
        assertEquals(setOf(ChannelFlag.Read, ChannelFlag.Send, ChannelFlag.Delete), fixture.ready().drafts.single().saved)
    }

    @Test
    fun fecharAFolhaApagaOEstado() = runTest {
        val server = seeded().also { it.restrict() }
        val fixture = open(server)
        openAccessOf(fixture)

        fixture.vm.closeAccess()

        assertNull(fixture.vm.state.value.access)
    }
}

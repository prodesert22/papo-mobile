package chat.papo.mobile

import androidx.lifecycle.viewModelScope
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.AdminFailure
import chat.papo.mobile.admin.IconEdit
import chat.papo.mobile.data.api.ApiException
import chat.papo.mobile.data.api.ServerDto
import chat.papo.mobile.media.CropRequest
import chat.papo.mobile.media.ImageReducer
import chat.papo.mobile.media.ImageReduction
import chat.papo.mobile.media.ImageRefusal
import chat.papo.mobile.media.ProfileImageKind
import chat.papo.mobile.media.ReducedImage
import chat.papo.mobile.media.SourceImageInfo
import chat.papo.mobile.ui.admin.OverviewViewModel
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A aba Visão geral sobre o motor HTTP falso: o corpo de cada pedido (só o que mudou), a confirmação de quem encerra as
 * sessões, o 401 que vem depois, o texto de cada recusa e a garantia de que nada é repetido sozinho. O motor responde em outra
 * thread: os testes esperam por um estado. As senhas são inventadas.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OverviewViewModelTest {
    private class FakeReducer(var next: ImageReduction) : ImageReducer {
        val calls = CopyOnWriteArrayList<ProfileImageKind>()

        override suspend fun inspect(source: ByteArray): SourceImageInfo? = null

        override suspend fun reduce(source: ByteArray, kind: ProfileImageKind, crop: CropRequest?): ImageReduction {
            calls += kind
            return next
        }
    }

    private val reduced = byteArrayOf(1, 2, 3, 4, 5)
    private val strong = "Segredo#1"

    private fun png() = ImageReduction.Ready(ReducedImage(reduced, "image/png", 512, 512, animated = false))

    private class Fixture(
        val server: AdminTestServer,
        val session: AccountSession,
        val vm: OverviewViewModel,
        val reducer: FakeReducer,
        /** Os servidores que o registro recebeu. */
        val published: CopyOnWriteArrayList<ServerDto>,
        val ended: AtomicInteger,
    )

    /** A sessão de [userId] com a aba aberta; com [waitLoaded] espera o `GET /server` do início. */
    private suspend fun TestScope.open(
        server: AdminTestServer,
        reducer: FakeReducer = FakeReducer(png()),
        waitLoaded: Boolean = true,
        publish: suspend (ServerDto) -> Unit = {},
        endSession: suspend () -> Unit = {},
    ): Fixture {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val session = TestResources.session(server.engine, this, "boss")
        val published = CopyOnWriteArrayList<ServerDto>()
        val ended = AtomicInteger()
        val vm = OverviewViewModel(
            session,
            reducer,
            onServerChanged = { published += it; publish(it) },
            endSession = { ended.incrementAndGet(); endSession() },
            io = Dispatchers.Unconfined,
        )
        if (waitLoaded) TestResources.waitUntil { vm.state.value.server != null }
        return Fixture(server, session, vm, reducer, published, ended)
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private suspend fun OverviewViewModel.picked() {
        pick(bytesFile("i.png", "image/png", byteArrayOf(1)))
        state.first { !it.preparing }
    }

    /** Espera a mudança terminar: valendo (o formulário guarda o que o servidor devolveu) ou recusada. */
    private suspend fun Fixture.finished() = TestResources.waitUntil { vm.state.value.saved || vm.failure.value != null }

    /** Deixa rodar o que a tela já pôs em andamento e passa um pedido sentinela pelo motor, para um teste de "nada saiu" valer. */
    private suspend fun TestScope.settle(fixture: Fixture) {
        runCurrent()
        fixture.session.api.roles()
    }

    // Abrir

    @Test
    fun abrirLeOServidorUmaVezPoeOFormularioComoEleEstaELevaAoRegistro() = runTest {
        val server = AdminTestServer().also { it.serverName = "Casa" }

        val fixture = open(server)

        TestResources.waitUntil { fixture.published.isNotEmpty() }
        val state = fixture.vm.state.value
        assertEquals(1, server.count("GET /server"))
        assertEquals("Casa", state.server?.name)
        assertEquals("boss", state.server?.ownerUsername)
        assertEquals("Casa", state.draft.name)
        assertEquals(true, state.draft.public)
        assertFalse(state.loading)
        assertFalse(state.canSave)
        assertEquals(listOf("Casa"), fixture.published.map { it.name })
    }

    @Test
    fun leituraQueFalhaOferecePedirDeNovoENadaRepeteSozinho() = runTest {
        val server = AdminTestServer().also { it.fail("GET /server", HttpStatusCode.InternalServerError) }
        val fixture = open(server, waitLoaded = false)

        TestResources.waitUntil { fixture.vm.state.value.loadFailed }

        assertNull(fixture.vm.state.value.server)
        assertFalse(fixture.vm.state.value.loading)
        assertEquals(1, server.count("GET /server"))

        server.clearFailure("GET /server")
        fixture.vm.load()
        TestResources.waitUntil { fixture.vm.state.value.server != null }

        assertFalse(fixture.vm.state.value.loadFailed)
        assertEquals(2, server.count("GET /server"))
    }

    @Test
    fun enquantoReleNaoDeixaEditar() = runTest {
        val server = AdminTestServer()
        val fixture = open(server)
        val gate = server.hold("GET /server")

        fixture.vm.load()
        TestResources.waitUntil { server.count("GET /server") == 2 }
        fixture.vm.setName("Antes da hora")
        fixture.vm.setPublic(false)
        fixture.vm.pick(bytesFile("i.png", "image/png", byteArrayOf(1)))
        gate.complete(Unit)
        TestResources.waitUntil { !fixture.vm.state.value.loading }

        assertEquals("papo", fixture.vm.state.value.draft.name)
        assertTrue(fixture.vm.state.value.draft.public)
        assertEquals(IconEdit.Keep, fixture.vm.state.value.draft.icon)
        assertTrue(fixture.reducer.calls.isEmpty())
    }

    // Só o que mudou

    @Test
    fun salvarSoONomeMandaSoONomeSemConfirmacaoEPoeNoRegistro() = runTest {
        val server = AdminTestServer()
        val fixture = open(server)
        val vm = fixture.vm

        vm.setName("  Novo nome ")
        assertTrue(vm.state.value.canSave)
        vm.save()
        fixture.finished()

        assertEquals(listOf("""{"name":"Novo nome"}"""), server.bodiesOf("PATCH /server"))
        assertFalse(vm.state.value.confirming)
        assertEquals(0, fixture.ended.get())
        assertEquals("Novo nome", fixture.published.last().name)
        assertEquals("Novo nome", vm.state.value.server?.name)
        assertEquals("Novo nome", vm.state.value.draft.name)
        assertTrue(vm.state.value.saved)
        assertFalse(vm.state.value.sessionEnded)
        assertFalse(vm.state.value.canSave)
        assertNull(vm.failure.value)
        assertFalse(vm.busy.value)
    }

    @Test
    fun semMudancaOuComNomeInvalidoNadaSai() = runTest {
        val server = AdminTestServer()
        val fixture = open(server)
        val vm = fixture.vm

        vm.save() // nada mudou
        vm.setName("")
        vm.save() // nome vazio
        vm.setName("a".repeat(33))
        vm.save() // nome grande demais
        settle(fixture)

        assertEquals(0, server.count("PATCH /server"))
        assertFalse(vm.state.value.confirming)
    }

    @Test
    fun trocarOIconeMandaAImagemReduzidaComOFormatoEUsaOTipoAvatar() = runTest {
        val server = AdminTestServer()
        val fixture = open(server)
        val vm = fixture.vm

        vm.picked()
        assertIs<IconEdit.Replace>(vm.state.value.draft.icon)
        assertTrue(vm.state.value.canSave)
        vm.save()
        fixture.finished()

        assertEquals(listOf(ProfileImageKind.Avatar), fixture.reducer.calls.toList())
        assertEquals(listOf("""{"icon_blob":"AQIDBAU=","icon_format":"PNG"}"""), server.bodiesOf("PATCH /server"))
        assertEquals("AQIDBAU=", server.serverIcon)
        assertEquals(IconEdit.Keep, vm.state.value.draft.icon)
        assertEquals(0, fixture.ended.get())
    }

    @Test
    fun removerOIconeMandaIconBlobVazio() = runTest {
        val server = AdminTestServer().also { it.serverIcon = "AQID"; it.serverIconFormat = "PNG" }
        val fixture = open(server)
        val vm = fixture.vm

        vm.removeIcon()
        assertTrue(vm.state.value.canSave)
        vm.save()
        fixture.finished()

        assertEquals(listOf("""{"icon_blob":""}"""), server.bodiesOf("PATCH /server"))
        assertNull(server.serverIcon)
        assertNull(vm.state.value.server?.iconBlob)
    }

    @Test
    fun removerOIconeDeQuemNaoTemNaoViraMudanca() = runTest {
        val fixture = open(AdminTestServer())

        fixture.vm.removeIcon()

        assertFalse(fixture.vm.state.value.canSave)
    }

    @Test
    fun desfazerVoltaAoIconeDoServidor() = runTest {
        val fixture = open(AdminTestServer().also { it.serverIcon = "AQID"; it.serverIconFormat = "PNG" })
        val vm = fixture.vm
        vm.picked()

        vm.keepIcon()

        assertEquals(IconEdit.Keep, vm.state.value.draft.icon)
        assertFalse(vm.state.value.canSave)
    }

    @Test
    fun imagemRecusadaFicaComOMotivoEMantemAAnterior() = runTest {
        val fixture = open(AdminTestServer())
        val vm = fixture.vm
        vm.picked()
        val first = vm.state.value.draft.icon

        fixture.reducer.next = ImageReduction.Refused(ImageRefusal.StillTooHeavy)
        vm.picked()

        assertEquals(ImageRefusal.StillTooHeavy, vm.state.value.refusal)
        assertEquals(first, vm.state.value.draft.icon)

        fixture.reducer.next = png()
        vm.picked()
        assertNull(vm.state.value.refusal)
    }

    @Test
    fun formatoQueOServidorNaoAceitaERecusado() = runTest {
        val fixture = open(AdminTestServer(), reducer = FakeReducer(ImageReduction.Ready(ReducedImage(reduced, "image/heic", 512, 512, animated = false))))

        fixture.vm.picked()

        assertEquals(ImageRefusal.NotAnImage, fixture.vm.state.value.refusal)
        assertEquals(IconEdit.Keep, fixture.vm.state.value.draft.icon)
    }

    @Test
    fun arquivoQueNaoSeLeFicaRecusado() = runTest {
        val fixture = open(AdminTestServer())

        fixture.vm.pick(sizedFile("enorme.png", chat.papo.mobile.media.PREVIEW_MAX_BYTES + 1L, "image/png"))
        fixture.vm.state.first { !it.preparing }

        assertEquals(ImageRefusal.SourceTooLarge, fixture.vm.state.value.refusal)
        assertTrue(fixture.reducer.calls.isEmpty())
    }

    // Senha e visibilidade: encerram todas as sessões

    @Test
    fun fecharOServidorPedeConfirmacaoENadaSaiAteConfirmar() = runTest {
        val server = AdminTestServer()
        val fixture = open(server)
        val vm = fixture.vm

        vm.setPublic(false)
        assertFalse(vm.state.value.canSave) // fechar sem senha
        vm.setPassword(strong)
        vm.save()
        settle(fixture)

        assertTrue(vm.state.value.confirming)
        assertEquals(0, server.count("PATCH /server"))

        vm.confirmSave()
        fixture.finished()

        assertEquals(listOf("""{"password":"$strong","public":false}"""), server.bodiesOf("PATCH /server"))
        assertFalse(vm.state.value.confirming)
        assertEquals(false, server.serverPublic)
        assertEquals(false, vm.state.value.server?.public)
    }

    @Test
    fun depoisDeEncerrarAsSessoesAContaFicaSemSessaoSemNovoPedidoNemRenovacao() = runTest {
        val server = AdminTestServer()
        val fixture = open(server)
        val vm = fixture.vm

        vm.setPublic(false)
        vm.setPassword(strong)
        vm.save()
        vm.confirmSave()
        TestResources.waitUntil { vm.state.value.sessionEnded }

        assertEquals(1, fixture.ended.get())
        assertTrue(server.sessionsRevoked)
        // O app não repete o pedido nem renova a sessão que o servidor acabou de revogar.
        assertEquals(1, server.count("PATCH /server"))
        assertEquals(0, server.count("POST /auth/refresh"))
        assertEquals(listOf("GET /server", "PATCH /server"), server.requests.toList())
    }

    @Test
    fun oProximoPedidoDepoisDaTrocaDaSenhaDa401RenovaUmaVezESoltaOCookieSemLaco() = runTest {
        val server = AdminTestServer()
        val fixture = open(server)
        val vm = fixture.vm
        vm.setPublic(false)
        vm.setPassword(strong)
        vm.save()
        vm.confirmSave()
        TestResources.waitUntil { vm.state.value.sessionEnded }

        val error = assertFailsWith<ApiException> { fixture.session.admin.roles() }

        assertEquals(401, error.status)
        // Um pedido, uma renovação recusada com 401 e o fim: o cookie é solto (a conta vira "sessão expirada").
        assertEquals(1, server.count("GET /roles"))
        assertEquals(1, server.count("POST /auth/refresh"))
        assertEquals(1, server.count("PATCH /server"))
        assertNull(fixture.session.client.cookies.get())
    }

    @Test
    fun fechamentoComUmServidorQueJaTinhaSenhaTrocaASenha() = runTest {
        val server = AdminTestServer().also { it.serverPublic = false; it.serverPassword = "Antiga#1" }
        val fixture = open(server)
        val vm = fixture.vm

        vm.setPassword("Nova#1234")
        vm.save()
        assertTrue(vm.state.value.confirming)
        vm.confirmSave()
        fixture.finished()

        assertEquals(listOf("""{"password":"Nova#1234"}"""), server.bodiesOf("PATCH /server"))
        assertEquals("Nova#1234", server.serverPassword)
        TestResources.waitUntil { vm.state.value.sessionEnded }
        assertEquals(1, fixture.ended.get())
    }

    @Test
    fun abrirOServidorEncerraAsSessoesEMandaSoAVisibilidade() = runTest {
        val server = AdminTestServer().also { it.serverPublic = false; it.serverPassword = "Antiga#1" }
        val fixture = open(server)
        val vm = fixture.vm

        vm.setPublic(true)
        vm.save()
        assertTrue(vm.state.value.confirming)
        vm.confirmSave()
        fixture.finished()

        assertEquals(listOf("""{"public":true}"""), server.bodiesOf("PATCH /server"))
        assertNull(server.serverPassword)
        TestResources.waitUntil { vm.state.value.sessionEnded }
        assertEquals(1, fixture.ended.get())
    }

    @Test
    fun cancelarAConfirmacaoNaoMandaNadaEMantemOFormulario() = runTest {
        val server = AdminTestServer()
        val fixture = open(server)
        val vm = fixture.vm
        vm.setPublic(false)
        vm.setPassword(strong)
        vm.save()

        vm.cancelSave()
        settle(fixture)

        assertFalse(vm.state.value.confirming)
        assertFalse(vm.state.value.draft.public)
        assertEquals(0, server.count("PATCH /server"))
    }

    @Test
    fun confirmarSemTerPedidoNaoFazNada() = runTest {
        val server = AdminTestServer()
        val fixture = open(server)
        fixture.vm.setPublic(false)
        fixture.vm.setPassword(strong)

        fixture.vm.confirmSave()
        settle(fixture)

        assertEquals(0, server.count("PATCH /server"))
    }

    @Test
    fun senhaFracaOuQueFaltaNaoDeixaSalvar() = runTest {
        val fixture = open(AdminTestServer())
        val vm = fixture.vm
        vm.setPublic(false)

        vm.setPassword("fraca")
        vm.save()
        vm.setPassword("")
        vm.save()
        settle(fixture)

        assertFalse(vm.state.value.confirming)
        assertEquals(0, fixture.server.count("PATCH /server"))
    }

    @Test
    fun voltarAPublicoLimpaASenhaDigitada() = runTest {
        val fixture = open(AdminTestServer())
        val vm = fixture.vm
        vm.setPublic(false)
        vm.setPassword(strong)

        vm.setPublic(true)

        assertEquals("", vm.state.value.draft.password)
        assertFalse(vm.state.value.canSave)
    }

    // A senha é segredo

    @Test
    fun aSenhaSaiDoEstadoAntesDoPedidoSairENaoVoltaComSucesso() = runTest {
        val server = AdminTestServer()
        val gate = server.hold("PATCH /server")
        val fixture = open(server)
        val vm = fixture.vm
        vm.setPublic(false)
        vm.setPassword(strong)
        vm.save()
        vm.confirmSave()
        TestResources.waitUntil { server.count("PATCH /server") == 1 }

        // Com o pedido no ar, a senha já não está em estado nenhum.
        assertEquals("", vm.state.value.draft.password)
        assertFalse(strong in vm.state.value.toString())
        assertTrue(vm.busy.value)

        gate.complete(Unit)
        TestResources.waitUntil { vm.state.value.sessionEnded }

        assertEquals("", vm.state.value.draft.password)
        assertFalse(strong in vm.state.value.toString())
    }

    @Test
    fun aSenhaTambemSaiQuandoOPedidoFalha() = runTest {
        val server = AdminTestServer().also { it.fail("PATCH /server", HttpStatusCode.BadRequest) }
        val fixture = open(server)
        val vm = fixture.vm
        vm.setPublic(false)
        vm.setPassword(strong)
        vm.save()
        vm.confirmSave()
        fixture.finished()

        assertEquals("", vm.state.value.draft.password)
        assertFalse(strong in vm.state.value.toString())
        assertFalse(vm.state.value.draft.public) // o resto do formulário fica
    }

    // Falhas

    @Test
    fun limiteDeRequisicoesNaoRepeteEMantemOFormulario() = runTest {
        val server = AdminTestServer().also { it.fail("PATCH /server", HttpStatusCode.TooManyRequests) }
        val fixture = open(server)

        fixture.vm.setName("Novo")
        fixture.vm.save()
        fixture.finished()

        assertEquals(AdminFailure.RateLimited, fixture.vm.failure.value)
        assertEquals(1, server.count("PATCH /server"))
        assertEquals(1, server.count("GET /server"))
        assertEquals("Novo", fixture.vm.state.value.draft.name)
        assertTrue(fixture.vm.state.value.canSave)
        assertEquals(0, fixture.ended.get())
    }

    @Test
    fun respostaIncertaRelEOServidorEPedeConferirAntesDeRepetir() = runTest {
        val server = AdminTestServer().also { it.fail("PATCH /server", HttpStatusCode.InternalServerError) }
        val fixture = open(server)

        fixture.vm.setName("Novo")
        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.failure.value != null && server.count("GET /server") == 2 }
        TestResources.waitUntil { !fixture.vm.state.value.loading }

        assertEquals(AdminFailure.Uncertain, fixture.vm.failure.value)
        assertEquals(1, server.count("PATCH /server"))
        // O formulário volta ao que o servidor tem, para a pessoa ver se a mudança valeu.
        assertEquals("papo", fixture.vm.state.value.draft.name)
        assertEquals(0, fixture.ended.get())
    }

    @Test
    fun servidorQueNaoExisteMaisRelEOServidor() = runTest {
        val server = AdminTestServer().also { it.fail("PATCH /server", HttpStatusCode.NotFound) }
        val fixture = open(server)

        fixture.vm.setName("Novo")
        fixture.vm.save()
        TestResources.waitUntil { fixture.vm.failure.value != null && server.count("GET /server") == 2 }

        assertEquals(AdminFailure.NotFound, fixture.vm.failure.value)
        assertEquals(1, server.count("PATCH /server"))
    }

    @Test
    fun semPermissaoMostraOMotivoSemRepetirNemReler() = runTest {
        val server = AdminTestServer().also { it.fail("PATCH /server", HttpStatusCode.Forbidden) }
        val fixture = open(server)

        fixture.vm.setName("Novo")
        fixture.vm.save()
        fixture.finished()

        assertEquals(AdminFailure.Forbidden, fixture.vm.failure.value)
        assertEquals(1, server.count("PATCH /server"))
        // A aba não relê o servidor (o que relê é a permissão, que também lê `GET /server`): o formulário segue como estava.
        assertEquals("Novo", fixture.vm.state.value.draft.name)
    }

    @Test
    fun recusaDoServidorMantemOFormularioESemRepetir() = runTest {
        val server = AdminTestServer().also { it.fail("PATCH /server", HttpStatusCode.BadRequest) }
        val fixture = open(server)

        fixture.vm.setName("Novo")
        fixture.vm.save()
        fixture.finished()

        assertIs<AdminFailure.BadRequest>(fixture.vm.failure.value)
        assertEquals(1, server.count("PATCH /server"))
        assertEquals("Novo", fixture.vm.state.value.draft.name)
        assertEquals(0, fixture.published.count { it.name == "Novo" })
    }

    @Test
    fun imagemGrandeDemaisParaOServidorEUmaRecusaPropria() = runTest {
        val server = AdminTestServer().also { it.fail("PATCH /server", HttpStatusCode.PayloadTooLarge) }
        val fixture = open(server)

        fixture.vm.picked()
        fixture.vm.save()
        fixture.finished()

        assertEquals(AdminFailure.TooLarge, fixture.vm.failure.value)
        assertEquals(1, server.count("PATCH /server"))
    }

    @Test
    fun sessaoRevogadaNaPropriaMudancaDa401UmaRenovacaoERepeteNada() = runTest {
        val server = AdminTestServer().also { it.sessionsRevoked = true }
        val fixture = open(server)

        fixture.vm.setName("Novo")
        fixture.vm.save()
        fixture.finished()

        assertEquals(AdminFailure.SessionEnded, fixture.vm.failure.value)
        // O PATCH sai uma vez; a renovação é recusada com 401 e o PapoClient solta o cookie, sem laço e sem repetir o PATCH.
        assertEquals(1, server.count("PATCH /server"))
        assertEquals(1, server.count("POST /auth/refresh"))
        assertNull(fixture.session.client.cookies.get())
        assertEquals(0, fixture.ended.get())
    }

    // Uma mudança por vez

    @Test
    fun comUmaMudancaNoArNaoSaiOutraNemSeEdita() = runTest {
        val server = AdminTestServer()
        val gate = server.hold("PATCH /server")
        val fixture = open(server)
        val vm = fixture.vm
        vm.setName("Primeiro")
        vm.save()
        TestResources.waitUntil { server.count("PATCH /server") == 1 }

        vm.setName("Segundo")
        vm.save()
        vm.confirmSave()
        gate.complete(Unit)
        fixture.finished()
        settle(fixture)

        assertEquals(listOf("""{"name":"Primeiro"}"""), server.bodiesOf("PATCH /server"))
        assertEquals("Primeiro", vm.state.value.draft.name)
    }

    @Test
    fun sairDaTelaComOPedidoNoArDeixaAContaSeguirOFluxoNormalDeSessaoExpirada() = runTest {
        val server = AdminTestServer()
        val gate = server.hold("PATCH /server")
        val fixture = open(server)
        val vm = fixture.vm
        vm.setPublic(false)
        vm.setPassword(strong)
        vm.save()
        vm.confirmSave()
        TestResources.waitUntil { server.count("PATCH /server") == 1 }

        vm.viewModelScope.cancel()
        // O servidor aplicou a mudança, mas a resposta se perdeu com o cancelamento.
        server.sessionsRevoked = true
        gate.complete(Unit)
        TestResources.settle(this) { !vm.busy.value }

        // A resposta se perdeu, então o app não encerra a conta por conta própria; o próximo pedido leva o 401 e ela expira.
        assertEquals(0, fixture.ended.get())
        assertEquals(1, server.count("PATCH /server"))
        val error = assertFailsWith<ApiException> { fixture.session.admin.roles() }
        assertEquals(401, error.status)
        assertEquals(1, server.count("POST /auth/refresh"))
        assertNull(fixture.session.client.cookies.get())
    }

    // Falhas nas bordas

    @Test
    fun falhaAoGravarNoRegistroNaoDerrubaNada() = runTest {
        val server = AdminTestServer()
        val fixture = open(server, publish = { error("banco fechado") })

        fixture.vm.setName("Novo")
        fixture.vm.save()
        fixture.finished()

        assertTrue(fixture.vm.state.value.saved)
        assertNull(fixture.vm.failure.value)
        assertEquals("Novo", fixture.vm.state.value.server?.name)
    }

    @Test
    fun falhaAoEncerrarAContaAindaSaiDaAdministracao() = runTest {
        val server = AdminTestServer()
        val fixture = open(server, endSession = { error("banco fechado") })

        fixture.vm.setPublic(false)
        fixture.vm.setPassword(strong)
        fixture.vm.save()
        fixture.vm.confirmSave()
        TestResources.waitUntil { fixture.vm.state.value.sessionEnded }

        assertEquals(1, fixture.ended.get())
        assertNotNull(fixture.vm.state.value.server)
    }
}

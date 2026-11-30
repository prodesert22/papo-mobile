package chat.papo.mobile

import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.AdminConflict
import chat.papo.mobile.admin.AdminFailure
import chat.papo.mobile.chat.ServerEmoji
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.media.CropRequest
import chat.papo.mobile.media.ImageReducer
import chat.papo.mobile.media.ImageReduction
import chat.papo.mobile.media.ImageRefusal
import chat.papo.mobile.media.PREVIEW_MAX_BYTES
import chat.papo.mobile.media.ProfileImageKind
import chat.papo.mobile.media.ReducedImage
import chat.papo.mobile.media.SourceImageInfo
import chat.papo.mobile.ui.admin.EmojisViewModel
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A aba Emojis sobre o motor HTTP falso: o corpo de cada pedido, o catálogo logo depois de criar ou excluir, o texto de cada
 * recusa e a garantia de que nada é repetido sozinho. O motor responde em outra thread: os testes esperam por um estado.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EmojisViewModelTest {
    private class FakeReducer(var next: ImageReduction) : ImageReducer {
        val calls = CopyOnWriteArrayList<ProfileImageKind>()

        override suspend fun inspect(source: ByteArray): SourceImageInfo? = null

        override suspend fun reduce(source: ByteArray, kind: ProfileImageKind, crop: CropRequest?): ImageReduction {
            calls += kind
            return next
        }
    }

    private val reduced = byteArrayOf(1, 2, 3, 4, 5)

    private fun png() = ImageReduction.Ready(ReducedImage(reduced, "image/png", 512, 512, animated = false))

    private class Fixture(val server: AdminTestServer, val session: AccountSession, val vm: EmojisViewModel, val reducer: FakeReducer)

    /** A sessão de [userId] já sincronizada (dono, cargos e usuários) e a lista de emojis lida, com a aba aberta. */
    private suspend fun TestScope.open(server: AdminTestServer, userId: String = "boss", reducer: FakeReducer = FakeReducer(png())): Fixture {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val session = TestResources.session(server.engine, this, userId)
        session.chat.sync()
        val vm = EmojisViewModel(session, reducer, io = Dispatchers.Unconfined)
        TestResources.waitUntil { session.emojis.state.value.complete }
        return Fixture(server, session, vm, reducer)
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private suspend fun EmojisViewModel.picked(file: OutgoingFile = bytesFile("e.png", "image/png", byteArrayOf(1))) {
        pick(file)
        state.first { it.form?.preparing == false }
    }

    private fun Fixture.emoji(id: String): ServerEmoji = session.emojis.state.value.byId.getValue(id)

    /** Deixa rodar o que a tela já pôs em andamento e passa um pedido sentinela pelo motor, para um teste de "nada saiu" valer. */
    private suspend fun TestScope.settle(fixture: Fixture) {
        runCurrent()
        fixture.session.api.roles()
    }

    // Abrir

    @Test
    fun abrirALeListaDeEmojisUmaVezSo() = runTest {
        val server = AdminTestServer().also { it.emojis += Triple("e1", "alfa", "boss") }

        val fixture = open(server)

        assertEquals(1, server.count("GET /emojis"))
        assertEquals(listOf("alfa"), fixture.session.emojis.state.value.list.map { it.name })
    }

    // Criar

    @Test
    fun criarMandaONomeSemEspacosOFormatoEAImagemReduzidaEPoeNoCatalogoSemReler() = runTest {
        val server = AdminTestServer()
        val fixture = open(server)
        val vm = fixture.vm

        vm.openForm()
        vm.picked()
        vm.setName("  party_parrot ")
        assertTrue(vm.state.value.form!!.canCreate)
        vm.create()
        TestResources.waitUntil { vm.state.value.form == null }

        assertEquals(listOf("""{"name":"party_parrot","format":"PNG","image_blob":"AQIDBAU="}"""), server.bodiesOf("POST /emojis"))
        assertEquals(listOf(ProfileImageKind.Emoji), fixture.reducer.calls.toList())
        val catalog = fixture.session.emojis.state.value
        assertEquals("e9", catalog.idByName["party_parrot"])
        assertEquals("boss", catalog.byId["e9"]?.createdBy)
        // Sem evento de WebSocket e sem releitura: o que o POST devolveu basta.
        assertEquals(1, server.count("GET /emojis"))
        assertNull(vm.failure.value)
        assertFalse(vm.busy.value)
    }

    @Test
    fun nomeInvalidoOuSemImagemNaoEnviaNada() = runTest {
        val server = AdminTestServer()
        val fixture = open(server)
        val vm = fixture.vm

        vm.openForm()
        vm.setName("party_parrot")
        vm.create() // sem imagem
        vm.picked()
        vm.setName("com espaço")
        vm.create()
        vm.setName("")
        vm.create()
        vm.setName("a".repeat(33))
        vm.create()
        settle(fixture)

        assertEquals(0, server.count("POST /emojis"))
        assertNotNull(vm.state.value.form)
    }

    @Test
    fun imagemRecusadaFicaComOMotivoEMantemAAnterior() = runTest {
        val fixture = open(AdminTestServer())
        val vm = fixture.vm
        vm.openForm()
        vm.picked()
        val first = vm.state.value.form!!.image

        fixture.reducer.next = ImageReduction.Refused(ImageRefusal.AnimationTooLarge)
        vm.picked()

        val form = vm.state.value.form!!
        assertEquals(ImageRefusal.AnimationTooLarge, form.refusal)
        assertEquals(first, form.image)
        assertFalse(form.preparing)
    }

    @Test
    fun imagemEscolhidaDepoisDeUmaRecusaLimpaOMotivo() = runTest {
        val fixture = open(AdminTestServer(), reducer = FakeReducer(ImageReduction.Refused(ImageRefusal.StillTooHeavy)))
        val vm = fixture.vm
        vm.openForm()
        vm.picked()
        assertEquals(ImageRefusal.StillTooHeavy, vm.state.value.form!!.refusal)

        fixture.reducer.next = png()
        vm.picked()

        assertNull(vm.state.value.form!!.refusal)
        assertNotNull(vm.state.value.form!!.image)
    }

    @Test
    fun formatoQueOServidorNaoAceitaERecusado() = runTest {
        val fixture = open(AdminTestServer(), reducer = FakeReducer(ImageReduction.Ready(ReducedImage(reduced, "image/heic", 512, 512, animated = false))))
        val vm = fixture.vm
        vm.openForm()

        vm.picked()

        assertEquals(ImageRefusal.NotAnImage, vm.state.value.form!!.refusal)
        assertNull(vm.state.value.form!!.image)
    }

    @Test
    fun arquivoGrandeDemaisNemChegaAoRedutor() = runTest {
        val fixture = open(AdminTestServer())
        val vm = fixture.vm
        vm.openForm()

        vm.picked(sizedFile("enorme.png", PREVIEW_MAX_BYTES + 1L, "image/png"))

        assertEquals(ImageRefusal.SourceTooLarge, vm.state.value.form!!.refusal)
        assertTrue(fixture.reducer.calls.isEmpty())
    }

    @Test
    fun arquivoQueNaoAbreFicaIlegivel() = runTest {
        val fixture = open(AdminTestServer())
        val vm = fixture.vm
        vm.openForm()

        vm.picked(OutgoingFile("x.png", "image/png", 10, open = { throw IOException("sumiu") }))

        assertEquals(ImageRefusal.Unreadable, vm.state.value.form!!.refusal)
        assertTrue(fixture.reducer.calls.isEmpty())
    }

    @Test
    fun arquivoEscolhidoSemFormularioAbertoNaoFazNada() = runTest {
        val fixture = open(AdminTestServer())

        fixture.vm.pick(bytesFile("e.png", "image/png", byteArrayOf(1)))
        settle(fixture)

        assertNull(fixture.vm.state.value.form)
        assertTrue(fixture.reducer.calls.isEmpty())
    }

    @Test
    fun nomeEmUsoDizOMotivoEDeixaAJanelaAberta() = runTest {
        val server = AdminTestServer().also { it.fail("POST /emojis", HttpStatusCode.Conflict, "emoji-name-taken") }
        val vm = open(server).vm
        vm.openForm()
        vm.picked()
        vm.setName("party_parrot")

        vm.create()
        TestResources.waitUntil { vm.failure.value != null }

        assertEquals(AdminFailure.Conflict(AdminConflict.EmojiNameTaken), vm.failure.value)
        assertNotNull(vm.state.value.form)
        assertEquals(1, server.count("POST /emojis"))
        assertEquals(1, server.count("GET /emojis")) // um conflito não pede releitura
    }

    @Test
    fun limiteDeEmojisDizOMotivo() = runTest {
        val server = AdminTestServer().also { it.fail("POST /emojis", HttpStatusCode.Conflict, "emoji-limit-reached") }
        val vm = open(server).vm
        vm.openForm()
        vm.picked()
        vm.setName("party_parrot")

        vm.create()
        TestResources.waitUntil { vm.failure.value != null }

        assertEquals(AdminFailure.Conflict(AdminConflict.EmojiLimitReached), vm.failure.value)
    }

    @Test
    fun limiteDeRequisicoesEUmPedidoSoESemRepeticao() = runTest {
        val server = AdminTestServer().also { it.fail("POST /emojis", HttpStatusCode.TooManyRequests) }
        val vm = open(server).vm
        vm.openForm()
        vm.picked()
        vm.setName("party_parrot")

        vm.create()
        TestResources.waitUntil { vm.failure.value != null }

        assertEquals(AdminFailure.RateLimited, vm.failure.value)
        assertEquals(1, server.count("POST /emojis"))
        assertEquals(1, server.count("GET /emojis"))
        assertNotNull(vm.state.value.form)
    }

    @Test
    fun respostaIncertaRelEAListaParaAPessoaConferir() = runTest {
        val server = AdminTestServer().also { it.fail("POST /emojis", HttpStatusCode.InternalServerError) }
        val vm = open(server).vm
        vm.openForm()
        vm.picked()
        vm.setName("party_parrot")

        vm.create()
        TestResources.waitUntil { vm.failure.value != null && server.count("GET /emojis") == 2 }

        assertEquals(AdminFailure.Uncertain, vm.failure.value)
        assertEquals(1, server.count("POST /emojis"))
    }

    @Test
    fun umEnvioPorVezEAJanelaNaoFechaComEleNoAr() = runTest {
        val server = AdminTestServer()
        val release = server.hold("POST /emojis")
        val vm = open(server).vm
        vm.openForm()
        vm.picked()
        vm.setName("party_parrot")

        vm.create()
        TestResources.waitUntil { vm.busy.value }
        vm.create()
        vm.closeForm()
        assertNotNull(vm.state.value.form)
        release.complete(Unit)
        TestResources.waitUntil { vm.state.value.form == null }

        assertEquals(1, server.count("POST /emojis"))
    }

    @Test
    fun fecharAJanelaLimpaOMotivoDaFalha() = runTest {
        val server = AdminTestServer().also { it.fail("POST /emojis", HttpStatusCode.Conflict, "emoji-name-taken") }
        val vm = open(server).vm
        vm.openForm()
        vm.picked()
        vm.setName("party_parrot")
        vm.create()
        TestResources.waitUntil { vm.failure.value != null }

        vm.closeForm()

        assertNull(vm.state.value.form)
        assertNull(vm.failure.value)
    }

    // Excluir

    @Test
    fun excluirSoSaiDepoisDaConfirmacao() = runTest {
        val server = AdminTestServer().also { it.emojis += Triple("e1", "alfa", "boss") }
        val fixture = open(server)
        val vm = fixture.vm

        vm.askDelete(fixture.emoji("e1"))
        assertEquals("e1", vm.state.value.deleting?.id)
        assertEquals(0, server.count("DELETE /emojis/e1"))
        vm.cancelDelete()
        assertNull(vm.state.value.deleting)
        settle(fixture)

        assertEquals(0, server.count("DELETE /emojis/e1"))
        assertEquals(listOf("alfa"), fixture.session.emojis.state.value.list.map { it.name })
    }

    @Test
    fun excluirConfirmadoTiraOEmojiDoCatalogoSemReler() = runTest {
        val server = AdminTestServer().also { it.emojis += Triple("e1", "alfa", "boss"); it.emojis += Triple("e2", "beta", "boss") }
        val fixture = open(server)
        val vm = fixture.vm

        vm.askDelete(fixture.emoji("e1"))
        vm.confirmDelete()
        TestResources.waitUntil { "e1" !in fixture.session.emojis.state.value.byId }

        assertEquals(1, server.count("DELETE /emojis/e1"))
        assertEquals(listOf("beta"), fixture.session.emojis.state.value.list.map { it.name })
        assertNull(vm.state.value.deleting)
        assertEquals(1, server.count("GET /emojis"))
    }

    @Test
    fun excluirUmEmojiQueJaNaoExisteTiraDoCatalogo() = runTest {
        val server = AdminTestServer().also { it.emojis += Triple("e1", "alfa", "boss"); it.fail("DELETE /emojis/e1", HttpStatusCode.NotFound) }
        val fixture = open(server)

        fixture.vm.askDelete(fixture.emoji("e1"))
        fixture.vm.confirmDelete()
        TestResources.waitUntil { "e1" !in fixture.session.emojis.state.value.byId }

        assertEquals(1, server.count("DELETE /emojis/e1"))
        assertEquals(1, server.count("GET /emojis")) // o 404 já diz que sumiu: sem reler as 500 imagens
    }

    @Test
    fun excluirRecusadoMantemOEmojiENaoRepete() = runTest {
        val server = AdminTestServer().also { it.emojis += Triple("e1", "alfa", "boss"); it.fail("DELETE /emojis/e1", HttpStatusCode.Forbidden) }
        val fixture = open(server)

        fixture.vm.askDelete(fixture.emoji("e1"))
        fixture.vm.confirmDelete()
        TestResources.waitUntil { fixture.vm.failure.value != null }

        assertEquals(AdminFailure.Forbidden, fixture.vm.failure.value)
        assertEquals(1, server.count("DELETE /emojis/e1"))
        assertEquals(listOf("alfa"), fixture.session.emojis.state.value.list.map { it.name })
    }

    @Test
    fun excluirComLimiteDeRequisicoesNaoRepeteEMantemOEmoji() = runTest {
        val server = AdminTestServer().also { it.emojis += Triple("e1", "alfa", "boss"); it.fail("DELETE /emojis/e1", HttpStatusCode.TooManyRequests) }
        val fixture = open(server)

        fixture.vm.askDelete(fixture.emoji("e1"))
        fixture.vm.confirmDelete()
        TestResources.waitUntil { fixture.vm.failure.value != null }

        assertEquals(AdminFailure.RateLimited, fixture.vm.failure.value)
        assertEquals(1, server.count("DELETE /emojis/e1"))
        assertEquals(listOf("alfa"), fixture.session.emojis.state.value.list.map { it.name })
    }

    @Test
    fun excluirComRespostaIncertaRelEAListaEMantemOEmojiAteLa() = runTest {
        val server = AdminTestServer().also { it.emojis += Triple("e1", "alfa", "boss"); it.fail("DELETE /emojis/e1", HttpStatusCode.InternalServerError) }
        val fixture = open(server)

        fixture.vm.askDelete(fixture.emoji("e1"))
        fixture.vm.confirmDelete()
        TestResources.waitUntil { fixture.vm.failure.value != null && server.count("GET /emojis") == 2 }

        assertEquals(AdminFailure.Uncertain, fixture.vm.failure.value)
        assertEquals(1, server.count("DELETE /emojis/e1"))
    }

    // Permissão

    @Test
    fun semGerenciarServidorSoOAutorExclui() = runTest {
        val server = AdminTestServer().also {
            it.emojis += Triple("e1", "alheio", "boss")
            it.emojis += Triple("e2", "meu", "mod")
        }
        val fixture = open(server, userId = "mod")
        val vm = fixture.vm

        assertFalse(vm.canDelete(fixture.emoji("e1")))
        assertTrue(vm.canDelete(fixture.emoji("e2")))
        vm.askDelete(fixture.emoji("e1"))
        assertNull(vm.state.value.deleting)
        vm.askDelete(fixture.emoji("e2"))
        assertEquals("e2", vm.state.value.deleting?.id)
    }

    @Test
    fun comGerenciarServidorExcluiOEmojiDeOutraPessoaEOSemAutorConhecido() = runTest {
        val server = AdminTestServer().also {
            it.r1Permissions = """{"manage_server":true}"""
            it.emojis += Triple("e1", "alheio", "u3")
        }
        val fixture = open(server, userId = "mod")

        assertTrue(fixture.vm.canDelete(fixture.emoji("e1")))
        // Lista guardada antes de o campo existir: sem autor, só quem gerencia o servidor exclui.
        assertTrue(fixture.vm.canDelete(ServerEmoji("e0", "velho")))
    }

    @Test
    fun semAutorConhecidoNaoDeixaExcluirQuemNaoGerencia() = runTest {
        val fixture = open(AdminTestServer(), userId = "mod")

        assertFalse(fixture.vm.canDelete(ServerEmoji("e0", "velho", createdBy = null)))
    }

    @Test
    fun confirmarSemPermissaoNaoManda() = runTest {
        val server = AdminTestServer().also { it.emojis += Triple("e1", "alheio", "boss") }
        val fixture = open(server, userId = "mod")

        fixture.vm.askDelete(fixture.emoji("e1"))
        fixture.vm.confirmDelete()
        settle(fixture)

        assertEquals(0, server.count("DELETE /emojis/e1"))
    }

    @Test
    fun confirmarSemPedirNaoFazNada() = runTest {
        val server = AdminTestServer().also { it.emojis += Triple("e1", "alfa", "boss") }
        val fixture = open(server)

        fixture.vm.confirmDelete()
        settle(fixture)

        assertEquals(0, server.count("DELETE /emojis/e1"))
    }

    @Test
    fun recarregarPedeAListaDeNovoDoServidor() = runTest {
        val server = AdminTestServer()
        val fixture = open(server)

        // A carga que acabou de terminar pode estar fechando e então ignora o pedido: repete até a nova começar.
        TestResources.waitUntil {
            fixture.vm.reload()
            server.count("GET /emojis") >= 2
        }

        assertTrue(server.count("GET /emojis") >= 2)
    }
}

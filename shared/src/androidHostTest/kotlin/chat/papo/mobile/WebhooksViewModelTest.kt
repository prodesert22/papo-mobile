package chat.papo.mobile

import androidx.lifecycle.ViewModelStore
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.AdminConflict
import chat.papo.mobile.admin.AdminFailure
import chat.papo.mobile.admin.AvatarDraft
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.data.api.WebhookDto
import chat.papo.mobile.media.CropRequest
import chat.papo.mobile.media.ImageReducer
import chat.papo.mobile.media.ImageReduction
import chat.papo.mobile.media.ImageRefusal
import chat.papo.mobile.media.ProfileImageKind
import chat.papo.mobile.media.ReducedImage
import chat.papo.mobile.media.SourceImageInfo
import chat.papo.mobile.ui.admin.WebhooksLoad
import chat.papo.mobile.ui.admin.WebhooksViewModel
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
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A aba Webhooks sobre o motor HTTP falso: o corpo de cada pedido, a lista depois de cada mudança, o texto de cada recusa, a
 * garantia de que nada é repetido sozinho e, em especial, que o token de um webhook novo só existe no estado enquanto o diálogo dele
 * está aberto. O motor responde em outra thread: os testes esperam por um estado.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WebhooksViewModelTest {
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

    private class Fixture(val server: AdminTestServer, val session: AccountSession, val vm: WebhooksViewModel, val reducer: FakeReducer)

    /** Um servidor com dois canais de texto, um de voz e uma categoria, e [webhooks] já criados (o mais novo primeiro). */
    private fun server(vararg webhooks: FakeWebhook) = AdminTestServer().also {
        it.channels += FakeChannel("cat", "Geral", type = "category", position = 1)
        it.channels += FakeChannel("c1", "avisos", position = 2)
        it.channels += FakeChannel("c2", "bots", position = 3)
        it.channels += FakeChannel("v1", "sala", type = "voice", position = 4)
        it.webhooks += webhooks
    }

    /** A sessão do dono já sincronizada e a lista de webhooks lida (certa ou falha), com a aba aberta. */
    private suspend fun TestScope.open(server: AdminTestServer, reducer: FakeReducer = FakeReducer(png())): Fixture {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val session = TestResources.session(server.engine, this, "boss")
        session.chat.sync()
        val vm = WebhooksViewModel(session, reducer, io = Dispatchers.Unconfined)
        vm.state.first { it.load != WebhooksLoad.Loading }
        return Fixture(server, session, vm, reducer)
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun WebhooksViewModel.listed(): List<WebhookDto> = assertIs<WebhooksLoad.Ready>(state.value.load).webhooks

    private suspend fun WebhooksViewModel.picked(file: OutgoingFile = bytesFile("a.png", "image/png", byteArrayOf(1))) {
        pickAvatar(file)
        state.first { it.editing?.preparing == false }
    }

    /** Deixa rodar o que a tela já pôs em andamento e passa um pedido sentinela pelo motor, para um teste de "nada saiu" valer. */
    private suspend fun TestScope.settle(fixture: Fixture) {
        runCurrent()
        fixture.session.api.roles()
    }

    private fun alertas() = FakeWebhook("w1", "c1", "Alertas")

    // Ler

    @Test
    fun abrirALeAListaUmaVezNaOrdemDoServidor() = runTest {
        val server = server(FakeWebhook("w2", "c2", "Novo"), alertas())

        val fixture = open(server)

        assertEquals(listOf("Novo", "Alertas"), fixture.vm.listed().map { it.name })
        assertEquals(1, server.count("GET /webhooks"))
    }

    @Test
    fun listaSemWebhooksFicaVazia() = runTest {
        val fixture = open(server())

        assertTrue(fixture.vm.listed().isEmpty())
    }

    @Test
    fun leituraQueFalhaFicaFalhadaESoRelePedindoEUmaVezPorPedido() = runTest {
        val server = server(alertas()).also { it.fail("GET /webhooks", HttpStatusCode.InternalServerError) }

        val fixture = open(server)

        assertEquals(WebhooksLoad.Failed, fixture.vm.state.value.load)
        assertEquals(1, server.count("GET /webhooks")) // nada é repetido sozinho
        server.clearFailure("GET /webhooks")
        fixture.vm.reload()
        fixture.vm.state.first { it.load is WebhooksLoad.Ready }
        assertEquals(listOf("Alertas"), fixture.vm.listed().map { it.name })
        assertEquals(2, server.count("GET /webhooks"))
    }

    @Test
    fun leituraComLimiteDeRequisicoesEUmPedidoSo() = runTest {
        val server = server().also { it.fail("GET /webhooks", HttpStatusCode.TooManyRequests) }

        val fixture = open(server)
        settle(fixture)

        assertEquals(WebhooksLoad.Failed, fixture.vm.state.value.load)
        assertEquals(1, server.count("GET /webhooks"))
    }

    @Test
    fun oEnderecoDeEnvioEODoServidorDaConta() = runTest {
        val fixture = open(server(alertas()))

        assertEquals("https://papo.test/webhooks/w1/messages", fixture.vm.urlOf("w1"))
    }

    // Criar

    @Test
    fun criarMandaONomeSemEspacosEOCanalPoeNoComecoDaListaEAbreODialogoDoToken() = runTest {
        val server = server(alertas())
        val vm = open(server).vm

        vm.openForm()
        vm.setName("  Deploy ")
        vm.setChannel("c2")
        assertTrue(vm.state.value.form!!.canCreate)
        vm.create()
        vm.state.first { it.created != null }

        assertEquals(listOf("""{"channel_id":"c2","name":"Deploy"}"""), server.bodiesOf("POST /webhooks"))
        val state = vm.state.value
        assertEquals(server.webhookToken, state.created!!.token)
        assertEquals("w100", state.created!!.id)
        assertNull(state.form)
        assertEquals(listOf("Deploy", "Alertas"), vm.listed().map { it.name })
        assertEquals(1, server.count("GET /webhooks")) // o que o POST devolveu basta
        assertNull(vm.failure.value)
        assertFalse(vm.busy.value)
    }

    @Test
    fun oTokenNaoApareceNoTextoDoEstadoNemNaListaEAoFecharODialogoSai() = runTest {
        val server = server()
        val vm = open(server).vm
        vm.openForm()
        vm.setName("Deploy")
        vm.setChannel("c1")
        vm.create()
        vm.state.first { it.created != null }

        // O estado impresso (um log, uma mensagem de erro) nunca mostra o token.
        assertFalse(vm.state.value.toString().contains(server.webhookToken))
        assertFalse(vm.state.value.created.toString().contains(server.webhookToken))

        vm.dismissCreated()

        assertNull(vm.state.value.created)
        assertFalse(vm.state.value.toString().contains(server.webhookToken))
        // O webhook continua na lista, sem o token.
        assertEquals(listOf("Deploy"), vm.listed().map { it.name })
    }

    @Test
    fun oTokenSaiDoEstadoQuandoATelaSai() = runTest {
        val vm = open(server()).vm
        vm.openForm()
        vm.setName("Deploy")
        vm.setChannel("c1")
        vm.create()
        vm.state.first { it.created != null }
        val owner = ViewModelStore()
        // O dono das telas limpa o ViewModel ao sair; é ele que chama o onCleared.
        owner.put("admin-webhooks", vm)

        owner.clear()

        assertNull(vm.state.value.created)
    }

    @Test
    fun nomeInvalidoOuSemCanalNaoEnviaNada() = runTest {
        val server = server()
        val fixture = open(server)
        val vm = fixture.vm

        vm.openForm()
        vm.setName("Deploy")
        vm.create() // sem canal
        vm.setChannel("c1")
        vm.setName("   ")
        vm.create()
        vm.setName("")
        vm.create()
        vm.setName("a".repeat(81))
        vm.create()
        settle(fixture)

        assertEquals(0, server.count("POST /webhooks"))
        assertNotNull(vm.state.value.form)
    }

    @Test
    fun nomeNoLimiteDe80CaracteresEnvia() = runTest {
        val server = server()
        val fixture = open(server)
        val vm = fixture.vm

        vm.openForm()
        vm.setName("a".repeat(80))
        vm.setChannel("c1")
        vm.create()
        vm.state.first { it.created != null }

        assertEquals(1, server.count("POST /webhooks"))
    }

    @Test
    fun canalDeVozServe() = runTest {
        val server = server()
        val vm = open(server).vm

        vm.openForm()
        vm.setName("Sala")
        vm.setChannel("v1")
        vm.create()
        vm.state.first { it.created != null }

        assertEquals("v1", vm.listed().single().channelId)
    }

    @Test
    fun canalQueSumiuDa404DeixaAJanelaAbertaERelEALista() = runTest {
        val server = server()
        val vm = open(server).vm
        vm.openForm()
        vm.setName("Outro")
        vm.setChannel("c2")
        server.channels.removeIf { it.id == "c2" } // outra pessoa excluiu o canal com a janela aberta

        vm.create()
        TestResources.waitUntil { vm.failure.value != null && server.count("GET /webhooks") == 2 }

        assertEquals(AdminFailure.NotFound, vm.failure.value)
        assertNotNull(vm.state.value.form)
        assertNull(vm.state.value.created)
    }

    @Test
    fun categoriaDa403EAJanelaFicaAberta() = runTest {
        val server = server()
        val vm = open(server).vm
        vm.openForm()
        vm.setName("Deploy")
        vm.setChannel("cat")

        vm.create()
        TestResources.waitUntil { vm.failure.value != null }

        assertEquals(AdminFailure.Forbidden, vm.failure.value)
        assertNotNull(vm.state.value.form)
        assertNull(vm.state.value.created)
    }

    @Test
    fun conflitoQueOAppNaoConheceCaiNaFraseGenerica() = runTest {
        val server = server().also { it.fail("POST /webhooks", HttpStatusCode.Conflict) }
        val vm = open(server).vm
        vm.openForm()
        vm.setName("Deploy")
        vm.setChannel("c1")

        vm.create()
        TestResources.waitUntil { vm.failure.value != null }

        assertEquals(AdminFailure.Conflict(AdminConflict.Other), vm.failure.value)
        assertNotNull(vm.state.value.form)
    }

    @Test
    fun limiteDeRequisicoesNaCriacaoEUmPedidoSoESemRepeticao() = runTest {
        val server = server().also { it.fail("POST /webhooks", HttpStatusCode.TooManyRequests) }
        val vm = open(server).vm
        vm.openForm()
        vm.setName("Deploy")
        vm.setChannel("c1")

        vm.create()
        TestResources.waitUntil { vm.failure.value != null }

        assertEquals(AdminFailure.RateLimited, vm.failure.value)
        assertEquals(1, server.count("POST /webhooks"))
        assertEquals(1, server.count("GET /webhooks"))
        assertNotNull(vm.state.value.form)
    }

    @Test
    fun respostaIncertaNaCriacaoRelEAListaEMostraOMotivoSemToken() = runTest {
        val server = server().also { it.fail("POST /webhooks", HttpStatusCode.InternalServerError) }
        val vm = open(server).vm
        vm.openForm()
        vm.setName("Deploy")
        vm.setChannel("c1")

        vm.create()
        TestResources.waitUntil { vm.failure.value != null && server.count("GET /webhooks") == 2 }

        assertEquals(AdminFailure.Uncertain, vm.failure.value)
        assertEquals(1, server.count("POST /webhooks"))
        assertNull(vm.state.value.created)
    }

    @Test
    fun umEnvioPorVezEAJanelaNaoFechaComEleNoAr() = runTest {
        val server = server()
        val release = server.hold("POST /webhooks")
        val vm = open(server).vm
        vm.openForm()
        vm.setName("Deploy")
        vm.setChannel("c1")

        vm.create()
        TestResources.waitUntil { vm.busy.value }
        vm.create()
        vm.closeForm()
        assertNotNull(vm.state.value.form)
        release.complete(Unit)
        vm.state.first { it.created != null }

        assertEquals(1, server.count("POST /webhooks"))
    }

    @Test
    fun fecharAJanelaLimpaOMotivoDaFalha() = runTest {
        val server = server().also { it.fail("POST /webhooks", HttpStatusCode.Forbidden) }
        val vm = open(server).vm
        vm.openForm()
        vm.setName("Deploy")
        vm.setChannel("c1")
        vm.create()
        TestResources.waitUntil { vm.failure.value != null }

        vm.closeForm()

        assertNull(vm.state.value.form)
        assertNull(vm.failure.value)
    }

    // Editar

    @Test
    fun editarMandaSoOQueMudouEATrocaOWebhookDaLista() = runTest {
        val server = server(alertas())
        val fixture = open(server)
        val vm = fixture.vm

        vm.openEdit(vm.listed().single())
        vm.setDisplayName("  Alertinha ")
        vm.save()
        vm.state.first { it.editing == null }

        assertEquals(listOf("""{"display_name":"Alertinha"}"""), server.bodiesOf("PATCH /webhooks/w1"))
        assertEquals("Alertinha", vm.listed().single().displayName)
        assertEquals("Alertas", vm.listed().single().name)
        assertTrue(vm.state.value.avatarVersions.isEmpty()) // o avatar não mudou: a lista não o pede de novo
        assertEquals(1, server.count("GET /webhooks"))
    }

    @Test
    fun semMudancaNaoEnvia() = runTest {
        val server = server(FakeWebhook("w1", "c1", "Alertas", displayName = "Alertinha"))
        val fixture = open(server)
        val vm = fixture.vm
        vm.openEdit(vm.listed().single())

        assertFalse(vm.state.value.editing!!.canSave)
        vm.setDisplayName(" Alertinha ")
        vm.save()
        settle(fixture)

        assertEquals(0, server.count("PATCH /webhooks/w1"))
        assertNotNull(vm.state.value.editing)
    }

    @Test
    fun nomeDeExibicaoEmBrancoVoltaAoNomeDoWebhook() = runTest {
        val server = server(FakeWebhook("w1", "c1", "Alertas", displayName = "Alertinha"))
        val vm = open(server).vm
        vm.openEdit(vm.listed().single())

        vm.setDisplayName("   ")
        vm.save()
        vm.state.first { it.editing == null }

        assertEquals(listOf("""{"display_name":""}"""), server.bodiesOf("PATCH /webhooks/w1"))
        assertNull(vm.listed().single().displayName)
    }

    @Test
    fun nomeDeExibicaoLongoDemaisNaoEnvia() = runTest {
        val server = server(alertas())
        val fixture = open(server)
        val vm = fixture.vm
        vm.openEdit(vm.listed().single())

        vm.setDisplayName("a".repeat(101))
        vm.save()
        settle(fixture)

        assertEquals(0, server.count("PATCH /webhooks/w1"))
        assertTrue(vm.state.value.editing!!.displayNameTooLong)
        vm.setDisplayName("a".repeat(100))
        assertTrue(vm.state.value.editing!!.canSave)
    }

    @Test
    fun trocarOAvatarMandaAImagemReduzidaEOFormatoEFazAListaPedirADeNovo() = runTest {
        val server = server(alertas())
        val fixture = open(server)
        val vm = fixture.vm
        vm.openEdit(vm.listed().single())

        vm.picked()
        assertIs<AvatarDraft.Picked>(vm.state.value.editing!!.avatar)
        assertTrue(vm.state.value.editing!!.canSave)
        vm.save()
        vm.state.first { it.editing == null }

        assertEquals(listOf("""{"avatar":"AQIDBAU=","avatar_format":"PNG"}"""), server.bodiesOf("PATCH /webhooks/w1"))
        assertEquals(listOf(ProfileImageKind.Avatar), fixture.reducer.calls.toList())
        assertTrue(server.webhooks.single().hasAvatar)
        assertEquals(1, vm.state.value.avatarVersions["w1"])
    }

    @Test
    fun removerOAvatarMandaStringVazia() = runTest {
        val server = server(FakeWebhook("w1", "c1", "Alertas", hasAvatar = true))
        val vm = open(server).vm
        vm.openEdit(vm.listed().single())

        vm.removeAvatar()
        vm.save()
        vm.state.first { it.editing == null }

        assertEquals(listOf("""{"avatar":""}"""), server.bodiesOf("PATCH /webhooks/w1"))
        assertFalse(server.webhooks.single().hasAvatar)
        assertEquals(1, vm.state.value.avatarVersions["w1"])
    }

    @Test
    fun nomeEAvatarMudadosJuntosVaoNumPedidoSo() = runTest {
        val server = server(alertas())
        val vm = open(server).vm
        vm.openEdit(vm.listed().single())

        vm.setDisplayName("Alertinha")
        vm.picked()
        vm.save()
        vm.state.first { it.editing == null }

        assertEquals(listOf("""{"display_name":"Alertinha","avatar":"AQIDBAU=","avatar_format":"PNG"}"""), server.bodiesOf("PATCH /webhooks/w1"))
        assertEquals(1, server.count("PATCH /webhooks/w1"))
    }

    @Test
    fun desfazerOAvatarVoltaAManterESemMudancaNaoSalva() = runTest {
        val server = server(alertas())
        val vm = open(server).vm
        vm.openEdit(vm.listed().single())
        vm.removeAvatar()
        assertTrue(vm.state.value.editing!!.canSave)

        vm.keepAvatar()

        assertEquals(AvatarDraft.Keep, vm.state.value.editing!!.avatar)
        assertFalse(vm.state.value.editing!!.canSave)
    }

    @Test
    fun imagemRecusadaFicaComOMotivoEMantemOAvatarAnterior() = runTest {
        val fixture = open(server(alertas()))
        val vm = fixture.vm
        vm.openEdit(vm.listed().single())
        vm.picked()
        val first = vm.state.value.editing!!.avatar

        fixture.reducer.next = ImageReduction.Refused(ImageRefusal.StillTooHeavy)
        vm.picked()

        val form = vm.state.value.editing!!
        assertEquals(ImageRefusal.StillTooHeavy, form.refusal)
        assertTrue(first === form.avatar)
        assertFalse(form.preparing)
    }

    @Test
    fun formatoQueOServidorNaoAceitaERecusado() = runTest {
        val fixture = open(server(alertas()), reducer = FakeReducer(ImageReduction.Ready(ReducedImage(reduced, "image/heic", 512, 512, animated = false))))
        val vm = fixture.vm
        vm.openEdit(vm.listed().single())

        vm.picked()

        assertEquals(ImageRefusal.NotAnImage, vm.state.value.editing!!.refusal)
        assertEquals(AvatarDraft.Keep, vm.state.value.editing!!.avatar)
    }

    @Test
    fun arquivoEscolhidoSemEdicaoAbertaNaoFazNada() = runTest {
        val fixture = open(server(alertas()))

        fixture.vm.pickAvatar(bytesFile("a.png", "image/png", byteArrayOf(1)))
        settle(fixture)

        assertNull(fixture.vm.state.value.editing)
        assertTrue(fixture.reducer.calls.isEmpty())
    }

    @Test
    fun webhookJaRevogadoFechaAEdicaoRelEAListaEDizQueNaoExisteMais() = runTest {
        val server = server(alertas())
        val fixture = open(server)
        val vm = fixture.vm
        vm.openEdit(vm.listed().single())
        server.webhooks.clear() // outra pessoa o revogou
        vm.setDisplayName("Alertinha")

        vm.save()
        TestResources.waitUntil { server.count("GET /webhooks") == 2 }
        vm.state.first { (it.load as? WebhooksLoad.Ready)?.webhooks?.isEmpty() == true && it.editing == null }

        assertEquals(AdminFailure.NotFound, vm.failure.value)
        assertTrue(vm.listed().isEmpty())
    }

    @Test
    fun limiteDeRequisicoesNaEdicaoEUmPedidoSoEAJanelaFicaAberta() = runTest {
        val server = server(alertas()).also { it.fail("PATCH /webhooks/w1", HttpStatusCode.TooManyRequests) }
        val vm = open(server).vm
        vm.openEdit(vm.listed().single())
        vm.setDisplayName("Alertinha")

        vm.save()
        TestResources.waitUntil { vm.failure.value != null }

        assertEquals(AdminFailure.RateLimited, vm.failure.value)
        assertEquals(1, server.count("PATCH /webhooks/w1"))
        assertEquals(1, server.count("GET /webhooks"))
        assertNotNull(vm.state.value.editing)
    }

    @Test
    fun respostaIncertaNaEdicaoRelEAListaEMantemAJanela() = runTest {
        val server = server(alertas()).also { it.fail("PATCH /webhooks/w1", HttpStatusCode.InternalServerError) }
        val vm = open(server).vm
        vm.openEdit(vm.listed().single())
        vm.setDisplayName("Alertinha")

        vm.save()
        TestResources.waitUntil { vm.failure.value != null && server.count("GET /webhooks") == 2 }

        assertEquals(AdminFailure.Uncertain, vm.failure.value)
        assertEquals(1, server.count("PATCH /webhooks/w1"))
        assertNotNull(vm.state.value.editing)
    }

    @Test
    fun fecharAEdicaoComUmEnvioNoArNaoFecha() = runTest {
        val server = server(alertas())
        val release = server.hold("PATCH /webhooks/w1")
        val vm = open(server).vm
        vm.openEdit(vm.listed().single())
        vm.setDisplayName("Alertinha")

        vm.save()
        TestResources.waitUntil { vm.busy.value }
        vm.save()
        vm.closeEdit()
        assertNotNull(vm.state.value.editing)
        release.complete(Unit)
        vm.state.first { it.editing == null }

        assertEquals(1, server.count("PATCH /webhooks/w1"))
    }

    // Revogar

    @Test
    fun revogarSoSaiDepoisDaConfirmacao() = runTest {
        val server = server(alertas(), FakeWebhook("w2", "c2", "Outro"))
        val fixture = open(server)
        val vm = fixture.vm

        vm.askRevoke(vm.listed().first { it.id == "w1" })
        vm.cancelRevoke()
        settle(fixture)
        assertEquals(0, server.count("DELETE /webhooks/w1"))

        vm.askRevoke(vm.listed().first { it.id == "w1" })
        assertEquals("w1", vm.state.value.revoking!!.id)
        vm.confirmRevoke()
        vm.state.first { it.load is WebhooksLoad.Ready && "w1" !in (it.load as WebhooksLoad.Ready).webhooks.map { w -> w.id } }

        assertEquals(1, server.count("DELETE /webhooks/w1"))
        assertEquals(listOf("w2"), vm.listed().map { it.id })
        assertNull(vm.state.value.revoking)
        assertEquals(1, server.count("GET /webhooks"))
    }

    @Test
    fun confirmarSemPedirNaoFazNada() = runTest {
        val server = server(alertas())
        val fixture = open(server)

        fixture.vm.confirmRevoke()
        settle(fixture)

        assertEquals(0, server.count("DELETE /webhooks/w1"))
    }

    @Test
    fun segundaRevogacaoDa404ESaiDaListaSemMostrarErro() = runTest {
        val server = server(alertas())
        val vm = open(server).vm
        vm.askRevoke(vm.listed().single())
        server.webhooks.clear() // outra pessoa o revogou antes

        vm.confirmRevoke()
        TestResources.waitUntil { server.count("DELETE /webhooks/w1") == 1 && !vm.busy.value }
        vm.state.first { (it.load as? WebhooksLoad.Ready)?.webhooks?.isEmpty() == true }

        assertNull(vm.failure.value)
        assertEquals(1, server.count("GET /webhooks")) // a lista já estava certa, não precisa reler
    }

    @Test
    fun respostaIncertaNaRevogacaoRelEAListaParaAPessoaConferir() = runTest {
        val server = server(alertas()).also { it.fail("DELETE /webhooks/w1", HttpStatusCode.InternalServerError) }
        val vm = open(server).vm
        vm.askRevoke(vm.listed().single())

        vm.confirmRevoke()
        TestResources.waitUntil { vm.failure.value != null && server.count("GET /webhooks") == 2 }

        assertEquals(AdminFailure.Uncertain, vm.failure.value)
        assertEquals(1, server.count("DELETE /webhooks/w1"))
    }

    @Test
    fun limiteDeRequisicoesNaRevogacaoEUmPedidoSoEOWebhookContinua() = runTest {
        val server = server(alertas()).also { it.fail("DELETE /webhooks/w1", HttpStatusCode.TooManyRequests) }
        val vm = open(server).vm
        vm.askRevoke(vm.listed().single())

        vm.confirmRevoke()
        TestResources.waitUntil { vm.failure.value != null }

        assertEquals(AdminFailure.RateLimited, vm.failure.value)
        assertEquals(1, server.count("DELETE /webhooks/w1"))
        assertEquals(1, server.count("GET /webhooks"))
        assertEquals(listOf("w1"), vm.listed().map { it.id })
    }
}

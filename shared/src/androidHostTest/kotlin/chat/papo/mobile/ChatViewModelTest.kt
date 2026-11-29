package chat.papo.mobile

import androidx.compose.ui.text.input.TextFieldValue
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.AttachmentProblem
import chat.papo.mobile.chat.PendingStatus
import chat.papo.mobile.chat.SendFailure
import chat.papo.mobile.media.CameraProblem
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.ui.chat.ChatViewModel
import chat.papo.mobile.ui.chat.MessageTarget
import chat.papo.mobile.ui.components.UiError
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {
    private val bia = "0b0e7c1e-1111-2222-3333-444455556666"
    private val posted = mutableListOf<String>()
    private val edited = mutableListOf<String>()
    private var attempts = 0
    private var editAttempts = 0
    private var failEdit = false
    private var failSend = false
    private var total = 3
    /** Sem rede para o servidor: a busca das mensagens falha como falharia o OkHttp. */
    @Volatile private var offline = false
    @Volatile private var messageRequests = 0

    /** A mensagem `n` foi criada `n` segundos depois da meia-noite. */
    private fun seconds(iso: String): Double {
        val instant = Instant.parse(iso)
        return (instant.epochSeconds - Instant.parse("2026-01-01T00:00:00Z").epochSeconds) + instant.nanosecondsOfSecond / 1e9
    }

    private val engine = MockEngine { request ->
        val path = request.url.encodedPath
        val body = request.body.toByteArray().decodeToString()
        fun json(text: String, status: HttpStatusCode = HttpStatusCode.OK) =
            respond(text, status, headersOf(HttpHeaders.ContentType, if (status.value >= 400) "application/problem+json" else "application/json"))
        fun message(n: Int, content: String = "msg $n", author: String = "u2") =
            """{"id":"m$n","channel_id":"c1","author_id":"$author","content":"$content","created_at":"2026-01-01T00:%02d:%02dZ"}""".format(n / 60, n % 60)
        when {
            path == "/channels/c1/messages" && offline -> {
                messageRequests++
                throw IOException("sem rede")
            }
            path == "/channels/c1/messages" -> {
                messageRequests++
                val limit = request.url.parameters["limit"]!!.toInt()
                val asc = request.url.parameters["order"] == "asc"
                val lastId = request.url.parameters["last_id"]
                val since = request.url.parameters["since"]?.let { seconds(it) }
                val matching = (1..total).filter { n ->
                    when {
                        since == null -> true
                        asc -> n > since || (n.toDouble() == since && "m$n" > lastId!!)
                        else -> n < since || (n.toDouble() == since && "m$n" < lastId!!)
                    }
                }
                val ordered = if (asc) matching else matching.reversed()
                json("""{"messages":[${ordered.take(limit).joinToString(",") { message(it) }}],"has_more":${ordered.size > limit}}""")
            }
            path == "/channels/c1/pinned" -> json("""{"channel_id":"c1","pinned":[${message(1)}]}""")
            path == "/messages" && failSend -> {
                attempts++
                json("""{"type":"t","title":"Proibido","status":403,"detail":"Sem permissão para enviar neste canal"}""", HttpStatusCode.Forbidden)
            }
            path == "/messages" -> {
                attempts++
                posted += body
                json(message(50, content = "enviada", author = "u1"), HttpStatusCode.Created)
            }
            path.startsWith("/messages/") && request.method == HttpMethod.Put && failEdit -> {
                editAttempts++
                json("""{"type":"t","title":"Proibido","status":403,"detail":"Só o autor edita"}""", HttpStatusCode.Forbidden)
            }
            path.startsWith("/messages/") && request.method == HttpMethod.Put -> {
                editAttempts++
                edited += "$path $body"
                json(message(2, content = "corrigida", author = "u1"))
            }
            else -> respond("", HttpStatusCode.NoContent)
        }
    }

    private lateinit var session: AccountSession

    private fun TestScope.viewModel(target: MessageTarget? = null): ChatViewModel {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        session = TestResources.session(engine, this)
        return ChatViewModel(session, "c1", target)
    }

    /** O motor HTTP falso responde em outra thread: espera o estado chegar onde o teste precisa. */
    private suspend fun ChatViewModel.loaded() {
        state.first { it.loadedOnce }
    }

    /** O usuário escreve [text] no compositor. */
    private fun ChatViewModel.type(text: String) = onDraftChange(TextFieldValue(text))

    private fun String.field(name: String): String? =
        Regex("""name="?$name"?[^\r\n]*\r\n(?:[^\r\n]+\r\n)*\r\n([^\r]*)""").find(this)?.groupValues?.get(1)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun abrirCarregaOHistoricoEAsFixadas() = runTest {
        val vm = viewModel()
        vm.loaded()
        assertEquals(listOf("m3", "m2", "m1"), vm.messages.first { it.size == 3 }.map { it.id })
        assertTrue(vm.state.value.reachedStart) // três mensagens cabem numa página: não há mais o que buscar

        vm.showPinned()
        assertEquals(listOf("m1"), vm.state.first { it.pinnedList != null }.pinnedList!!.map { it.id })
        vm.hidePinned()
        assertNull(vm.state.value.pinnedList)
    }

    @Test
    fun semConexaoAoAbrirAFalhaFicaComAConversaENaoNoAvisoGeral() = runTest {
        offline = true
        val vm = viewModel()
        vm.loaded()

        // A tela mostra o motivo no lugar da conversa vazia, e não "Nenhuma mensagem por aqui ainda".
        assertEquals(UiError.Network, vm.state.value.loadProblem)
        assertNull(vm.state.value.error)
        assertTrue(vm.messages.value.isEmpty())
        assertFalse(vm.state.value.reloading)
    }

    @Test
    fun tentarReconectarBuscaDeNovoEAFalhaSome() = runTest {
        offline = true
        val vm = viewModel()
        vm.loaded()

        offline = false
        vm.retryLoad()
        assertEquals(listOf("m3", "m2", "m1"), vm.messages.first { it.size == 3 }.map { it.id })
        val settled = vm.state.first { !it.reloading && it.loadProblem == null }
        assertTrue(settled.reachedStart)
    }

    @Test
    fun tentarDeNovoAindaSemRedeMantemOMotivoEUmToqueDeCadaVez() = runTest {
        offline = true
        val vm = viewModel()
        vm.loaded()
        assertEquals(1, messageRequests)

        // O segundo toque chega com a busca do primeiro em curso: não sai outra.
        vm.retryLoad()
        vm.retryLoad()
        val settled = vm.state.first { !it.reloading }
        assertEquals(2, messageRequests)
        assertEquals(UiError.Network, settled.loadProblem)

        vm.dismissLoadProblem()
        assertNull(vm.state.value.loadProblem)
    }

    @Test
    fun abrirNumaMensagemAntigaMostraAVizinhancaDelaEADestaca() = runTest {
        total = 300
        val vm = viewModel(MessageTarget("m20", "2026-01-01T00:00:20Z"))
        assertTrue(vm.state.value.locating)
        vm.loadOlder() // a rolagem não pagina enquanto a mensagem é procurada
        assertFalse(vm.state.value.loadingOlder)

        val state = vm.state.first { it.focusId != null }
        assertEquals("m20", state.focusId)
        assertFalse(state.locating)
        assertFalse(state.targetMissing)
        // A lista passa a ser a vizinhança dela: as cem seguintes e o que veio antes, até o começo do canal.
        val shown = vm.messages.first { list -> list.any { it.id == "m20" } }.map { it.id }
        assertEquals((120 downTo 1).map { "m$it" }, shown)
        assertEquals(100, shown.indexOf("m20"))
        session.chat.detached.first { "c1" in it }

        // Perto do fim do trecho, a tela pede o que vem depois; o destaque ainda na tela segura o pedido.
        vm.loadNewer()
        assertFalse(vm.state.value.loadingNewer)
        vm.clearFocus()
        vm.loadNewer()
        assertTrue(vm.state.value.loadingNewer)
        assertEquals("m160", vm.messages.first { it.first().id == "m160" }.first().id)
        vm.state.first { !it.loadingNewer }
        assertEquals(160, vm.messages.first { it.size == 160 }.size) // nada do que estava à vista saiu da lista

        // Voltar às recentes troca o trecho pelo fim da conversa.
        vm.goToLatest()
        val back = vm.state.first { it.latestTick == 1 && !it.returning }
        assertNull(back.error)
        assertEquals("m300", vm.messages.first { it.firstOrNull()?.id == "m300" }.first().id)
        assertFalse(session.chat.isDetached("c1"))
    }

    @Test
    fun mensagemPedidaQueFoiApagadaAvisaSemDestacar() = runTest {
        total = 120
        // O instante dela fica entre m100 e m101, mas ela não existe mais.
        val vm = viewModel(MessageTarget("apagada", "2026-01-01T00:01:40.5Z"))

        val state = vm.state.first { !it.locating }
        assertTrue(state.targetMissing)
        assertNull(state.focusId)
        assertNull(state.error)
        assertEquals("m120", vm.messages.first { it.isNotEmpty() }.first().id) // a conversa fica no fim, como sempre
        vm.dismissTargetMissing()
        assertFalse(vm.state.value.targetMissing)
    }

    @Test
    fun enviarCodificaAMencaoEscolhidaELevaAResposta() = runTest {
        val vm = viewModel()
        vm.loaded()
        val target = vm.messages.first { it.isNotEmpty() }.first()
        vm.startReply(target)
        vm.pickMention("bia", bia)
        vm.type("oi @bia, viu? @biazinha não")

        vm.submit()
        // O compositor fica livre na hora e a mensagem já aparece como em saída, com a resposta que levava.
        assertEquals("", vm.draft.text)
        assertNull(vm.state.value.replyTo)
        val shown = vm.pending.first { it.isNotEmpty() }.single()
        assertEquals("oi @mention(<@$bia>), viu? @biazinha não", shown.content)
        assertEquals(target.id, shown.replyToId)
        session.chat.outbox.first { it.isEmpty() }

        val body = posted.single()
        assertEquals("oi @mention(<@$bia>), viu? @biazinha não", body.field("content"))
        assertEquals(target.id, body.field("reply_to"))
        assertEquals("c1", body.field("channel_id"))
        assertEquals("m50", vm.messages.first { list -> list.any { it.id == "m50" } }.first().id)

        // A menção valia só para aquele rascunho.
        vm.type("@bia de novo")
        vm.submit()
        session.chat.outbox.first { it.isEmpty() }
        assertEquals("@bia de novo", posted[1].field("content"))
    }

    @Test
    fun falhaNoEnvioDeixaATextoERespostaNaFilaSemReenviarSozinha() = runTest {
        val vm = viewModel()
        vm.loaded()
        val target = vm.messages.first { it.isNotEmpty() }.first()
        vm.startReply(target)
        failSend = true
        vm.type("não vai")

        vm.submit()
        // O compositor não guarda mais o rascunho: quem o guarda é a mensagem que ficou na fila.
        assertEquals("", vm.draft.text)
        assertNull(vm.state.value.replyTo)
        val failed = vm.pending.first { it.singleOrNull()?.status is PendingStatus.Failed }.single()

        assertEquals(PendingStatus.Failed(SendFailure.Rejected, "Sem permissão para enviar neste canal"), failed.status)
        assertEquals("não vai", failed.content)
        assertEquals(target.id, failed.replyToId) // a resposta em andamento não se perde
        assertNull(vm.state.value.error)
        assertEquals(1, attempts) // um 403 não é tentado de novo

        // Reenviar é uma ação do usuário e leva o mesmo texto e a mesma resposta.
        failSend = false
        vm.retry(failed.localId)
        session.chat.outbox.first { it.isEmpty() }
        assertEquals(2, attempts)
        assertEquals("não vai", posted.single().field("content"))
        assertEquals(target.id, posted.single().field("reply_to"))
    }

    @Test
    fun editarSalvaPorPutENaoCriaMensagem() = runTest {
        val vm = viewModel()
        vm.loaded()
        val mine = vm.messages.first { it.size == 3 }.first { it.id == "m2" }
        vm.startReply(mine)
        vm.startEdit(mine)
        assertNull(vm.state.value.replyTo) // editar e responder não convivem
        assertEquals("msg 2", vm.draft.text) // o compositor passa a ter o texto da mensagem
        vm.type("corrigida")

        vm.submit()
        vm.state.first { !it.savingEdit && edited.isNotEmpty() }

        assertEquals(listOf("/messages/m2 {\"content\":\"corrigida\"}"), edited)
        assertTrue(posted.isEmpty())
        assertNull(vm.state.value.editing)
        assertEquals("", vm.draft.text) // o rascunho de antes da edição estava vazio
        assertEquals("corrigida", vm.messages.first { list -> list.any { it.content == "corrigida" } }.first { it.id == "m2" }.content)
    }

    @Test
    fun falhaAoSalvarAEdicaoMantemAEdicaoEMostraOErroSemTravarOCompositor() = runTest {
        val vm = viewModel()
        vm.loaded()
        val mine = vm.messages.first { it.size == 3 }.first { it.id == "m2" }
        vm.startEdit(mine)
        failEdit = true
        vm.type("corrigida")

        vm.submit()
        assertTrue(vm.state.value.savingEdit) // editar segue síncrono: o compositor espera a resposta
        vm.submit() // um segundo toque enquanto salva não faz outro pedido
        val state = vm.state.first { !it.savingEdit && it.error != null }

        assertEquals(UiError.Server("Só o autor edita"), state.error)
        assertEquals("m2", state.editing?.id) // a edição continua aberta para tentar de novo
        assertEquals("corrigida", vm.draft.text) // e o texto continua no compositor
        assertEquals(1, editAttempts)
        assertTrue(vm.pending.value.isEmpty()) // edição nunca passa pela fila de envio
    }

    @Test
    fun descartarTiraAMensagemFalhadaEAFilaDeOutraConversaNaoApareceAqui() = runTest {
        val vm = viewModel()
        vm.loaded()
        failSend = true
        vm.type("não vai")
        vm.submit()
        session.chat.enqueue("outra", "de outra conversa", null, emptyList())
        session.chat.outbox.first { list -> list.size == 2 && list.all { it.status is PendingStatus.Failed } }

        val mine = vm.pending.first { it.size == 1 }.single()
        assertEquals("não vai", mine.content)

        vm.withdraw(mine.localId)
        assertTrue(vm.pending.first { it.isEmpty() }.isEmpty())
        assertEquals(listOf("outra"), session.chat.outbox.value.map { it.channelId })
    }

    @Test
    fun soComAnexoEnfileiraSemTextoELimpaOsArquivosDoCompositor() = runTest {
        val vm = viewModel()
        vm.loaded()
        vm.addFiles(listOf(bytesFile("a.bin", "application/octet-stream", byteArrayOf(1, 2, 3))))
        vm.type("   ")

        vm.submit()

        assertEquals("", vm.draft.text)
        assertTrue(vm.state.value.files.isEmpty())
        val shown = vm.pending.first { it.isNotEmpty() }.single()
        assertEquals("", shown.content)
        assertEquals(1, shown.files.size)
        session.chat.outbox.first { it.isEmpty() }
        assertNull(posted.single().field("content")) // mensagem só de anexo não manda o campo de texto
    }

    @Test
    fun respostaComSoUmAnexoSaiComAReplyToESemTexto() = runTest {
        val vm = viewModel()
        vm.loaded()
        val target = vm.messages.first { it.isNotEmpty() }.first()
        vm.startReply(target)
        vm.addFiles(listOf(bytesFile("foto.png", "image/png", byteArrayOf(1, 2, 3))))

        vm.submit()

        val shown = vm.pending.first { it.isNotEmpty() }.single()
        assertEquals("", shown.content)
        assertEquals(target.id, shown.replyToId)
        assertNull(vm.state.value.replyTo)
        session.chat.outbox.first { it.isEmpty() }
        assertEquals(target.id, posted.single().field("reply_to"))
        assertNull(posted.single().field("content"))
    }

    @Test
    fun aCameraQueNaoEntregaAFotoViraAvisoSemMexerNoQueJaEstavaAnexado() = runTest {
        val vm = viewModel()
        vm.loaded()
        vm.type("minha mensagem")
        val attached = listOf(sizedFile("a.bin", 100))
        vm.addFiles(attached)

        vm.cameraFailed(CameraProblem.Blocked)

        assertEquals(AttachmentProblem.Camera(CameraProblem.Blocked), vm.state.value.attachProblem)
        assertEquals(attached, vm.state.value.files)
        assertEquals("minha mensagem", vm.draft.text)
        // Uma foto que chega depois limpa o aviso, como qualquer arquivo escolhido.
        vm.addFiles(listOf(sizedFile("foto.jpg", 100, "image/jpeg")))
        assertNull(vm.state.value.attachProblem)
        assertEquals(2, vm.state.value.files.size)
    }

    @Test
    fun oDecimoPrimeiroArquivoERecusadoSemPerderORascunhoNemOsAnexos() = runTest {
        val vm = viewModel()
        vm.loaded()
        vm.type("minha mensagem")
        val ten = List(10) { sizedFile("f$it.bin", 100) }
        vm.addFiles(ten)
        assertNull(vm.state.value.attachProblem)

        vm.addFiles(listOf(sizedFile("onze.bin", 100)))

        assertEquals(AttachmentProblem.TooMany, vm.state.value.attachProblem)
        assertEquals(ten, vm.state.value.files) // os dez de antes, na mesma ordem
        assertEquals("minha mensagem", vm.draft.text)

        // O aviso fecha por conta do usuário, e o envio dos dez segue como se nada tivesse acontecido.
        vm.dismissAttachProblem()
        assertNull(vm.state.value.attachProblem)
        vm.submit()
        assertEquals(10, vm.pending.first { it.isNotEmpty() }.single().files.size)
    }

    @Test
    fun loteQueNaoCabeEntraAteOLimiteEOQueSobraFicaDeFora() = runTest {
        val vm = viewModel()
        val eight = List(8) { sizedFile("f$it.bin", 100) }
        vm.addFiles(eight)

        val batch = List(4) { sizedFile("novo$it.bin", 100) }
        vm.addFiles(batch)

        assertEquals(eight + batch.take(2), vm.state.value.files)
        assertEquals(AttachmentProblem.TooMany, vm.state.value.attachProblem)
    }

    @Test
    fun arquivoGrandeDemaisFicaDeForaEOsOutrosDoLoteEntram() = runTest {
        val vm = viewModel()
        val small = sizedFile("pequeno.bin", 10)
        val huge = sizedFile("enorme.mp4", 101L * 1024 * 1024, "video/mp4")
        val last = sizedFile("ultimo.bin", 20)

        vm.addFiles(listOf(small, huge, last))

        assertEquals(listOf(small, last), vm.state.value.files)
        assertEquals(AttachmentProblem.FileTooLarge("enorme.mp4"), vm.state.value.attachProblem)
    }

    @Test
    fun aSomaPassandoDeCentoECincoMegabytesRecusaOQueEstourouEAceitaOQueCabe() = runTest {
        val mib = 1024L * 1024
        val vm = viewModel()
        val first = sizedFile("a.mp4", 100 * mib)
        val over = sizedFile("b.mp4", 6 * mib)
        val fits = sizedFile("c.png", 5 * mib)

        vm.addFiles(listOf(first, over, fits))

        assertEquals(listOf(first, fits), vm.state.value.files) // 105 MiB exatos
        assertEquals(AttachmentProblem.TotalTooLarge, vm.state.value.attachProblem)
    }

    @Test
    fun escolherDeNovoSemProblemaLimpaOAviso() = runTest {
        val vm = viewModel()
        vm.addFiles(listOf(sizedFile("enorme.bin", 200L * 1024 * 1024)))
        assertEquals(AttachmentProblem.FileTooLarge("enorme.bin"), vm.state.value.attachProblem)

        vm.addFiles(listOf(sizedFile("ok.bin", 10)))

        assertNull(vm.state.value.attachProblem)
        assertEquals(1, vm.state.value.files.size)
    }

    @Test
    fun arquivoIndisponivelSeguraOEnvioAteSerRemovidoESemPerderOTexto() = runTest {
        val vm = viewModel()
        vm.loaded()
        val gone = OutgoingFile("sumiu.jpg", "image/jpeg", null, open = { error("sem acesso") }, unavailable = true)
        vm.type("com foto")
        vm.addFiles(listOf(sizedFile("bom.bin", 10), gone))

        vm.submit()

        assertTrue(vm.pending.value.isEmpty())
        assertEquals("com foto", vm.draft.text)
        assertEquals(2, vm.state.value.files.size)

        vm.removeFile(gone)
        vm.submit()
        assertEquals(1, vm.pending.first { it.isNotEmpty() }.single().files.size)
    }

    @Test
    fun naoEnviaRascunhoVazio() = runTest {
        val vm = viewModel()
        vm.loaded()
        vm.type("   ")
        vm.submit()
        assertFalse(vm.state.value.savingEdit)
        assertEquals("   ", vm.draft.text) // nada foi enviado: o compositor fica como estava
        assertTrue(vm.pending.value.isEmpty())
        assertTrue(posted.isEmpty())
    }

    @Test
    fun historicoLongoCarregaAosPoucosAteOComeco() = runTest {
        total = 130
        val vm = viewModel()
        vm.loaded()
        assertEquals(40, vm.messages.first { it.size == 40 }.size)
        assertFalse(vm.state.value.reachedStart)

        var rounds = 0
        while (!vm.state.value.reachedStart && rounds++ < 10) {
            vm.loadOlder()
            vm.state.first { !it.loadingOlder }
        }
        assertTrue(vm.state.value.reachedStart)
        val all = vm.messages.first { it.size == 130 }
        assertEquals("m130", all.first().id)
        assertEquals("m1", all.last().id)
    }
}

package chat.papo.mobile

import chat.papo.mobile.account.ServerUrl
import chat.papo.mobile.chat.AttachmentKind
import chat.papo.mobile.chat.Message
import chat.papo.mobile.chat.Outbox
import chat.papo.mobile.chat.PendingMessage
import chat.papo.mobile.chat.attachmentKindOf
import chat.papo.mobile.chat.attachmentLabel
import chat.papo.mobile.chat.previewAttachment
import chat.papo.mobile.chat.previewName
import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.data.api.ChatApi
import chat.papo.mobile.data.api.EmbedInput
import chat.papo.mobile.data.api.MemoryCookieStore
import chat.papo.mobile.data.api.OutgoingEmbed
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.data.api.PapoClient
import chat.papo.mobile.data.api.PapoJson
import chat.papo.mobile.data.api.SPOILER_PREFIX
import chat.papo.mobile.data.api.spoilerFileName
import chat.papo.mobile.ui.media.viewerItems
import chat.papo.mobile.ui.media.viewerKey
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** Anexos de spoiler: o campo da API, o nome com `SPOILER_`, o que a fila leva ao envio e como a lista e a notificação os tratam. */
@OptIn(ExperimentalCoroutinesApi::class)
class SpoilerAttachmentsTest {
    private val created = """{"id":"m1","channel_id":"c1","author_id":"u1","content":"","created_at":"2026-01-01T00:00:00Z"}"""

    private suspend fun send(files: List<OutgoingFile>, spoilers: Set<Int>, embeds: List<OutgoingEmbed> = emptyList()): String {
        var body = ""
        val engine = MockEngine { request ->
            body = request.body.toByteArray().decodeToString()
            respond(created, HttpStatusCode.Created, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        ChatApi(PapoClient(engine, ServerUrl("https://papo.test"), MemoryCookieStore("jwt")))
            .sendMessage("c1", "", replyTo = null, files = files, embeds = embeds, spoilers = spoilers)
        return body
    }

    private fun String.part(name: String): String? =
        Regex("""name="?$name"?[^\r\n]*\r\n(?:[^\r\n]+\r\n)*\r\n([^\r]*)""").find(this)?.groupValues?.get(1)

    private fun String.filenames(): List<String> = Regex("""filename="([^"]*)"""").findAll(this).map { it.groupValues[1] }.toList()

    private fun String.fieldCount(name: String) = Regex("""name="?$name"?""").findAll(this).count()

    private fun three() = listOf(
        bytesFile("a.png", "image/png", byteArrayOf(1)),
        bytesFile("b.png", "image/png", byteArrayOf(2)),
        bytesFile("c.txt", "text/plain", byteArrayOf(3)),
    )

    // --- o envio

    @Test
    fun osIndicesDosSpoilersVaoNoCampoEOsNomesLevamOPrefixo() = runTest {
        val body = send(three(), setOf(2, 0))

        assertEquals("[0,2]", body.part("spoiler_attachments"))
        assertEquals(1, body.fieldCount("spoiler_attachments"))
        assertEquals(listOf("SPOILER_a.png", "b.png", "SPOILER_c.txt"), body.filenames())
        // Os arquivos seguem na ordem, todos no campo `attachments`.
        assertEquals(3, body.fieldCount("attachments"))
    }

    @Test
    fun semSpoilerOCampoNaoVaiEOsNomesFicamComoEstao() = runTest {
        val body = send(three(), emptySet())

        assertNull(body.part("spoiler_attachments"))
        assertEquals(0, body.fieldCount("spoiler_attachments"))
        assertEquals(listOf("a.png", "b.png", "c.txt"), body.filenames())
    }

    @Test
    fun nomeQueJaTemOPrefixoNaoGanhaOutro() = runTest {
        val body = send(listOf(bytesFile("SPOILER_foto.png", "image/png", byteArrayOf(1))), setOf(0))

        assertEquals("[0]", body.part("spoiler_attachments"))
        assertEquals(listOf("SPOILER_foto.png"), body.filenames())
    }

    @Test
    fun nomeComOPrefixoSemAMarcaSaiSemOPrefixo() = runTest {
        // A pessoa tirou a marca de um arquivo que já se chamava `SPOILER_`: ele não sai como spoiler pelo nome.
        val body = send(listOf(bytesFile("SPOILER_foto.png", "image/png", byteArrayOf(1))), emptySet())

        assertNull(body.part("spoiler_attachments"))
        assertEquals(listOf("foto.png"), body.filenames())
    }

    @Test
    fun indiceForaDosArquivosEIgnorado() = runTest {
        val body = send(three(), setOf(1, 7, -1))

        assertEquals("[1]", body.part("spoiler_attachments"))
        assertEquals(listOf("a.png", "SPOILER_b.png", "c.txt"), body.filenames())
        assertNull(send(three(), setOf(3)).part("spoiler_attachments"))
    }

    @Test
    fun arquivosDeEmbedVaoDepoisEFicamComOSeuNome() = runTest {
        val embedFile = bytesFile("capa.png", "image/png", byteArrayOf(9))
        val embed = OutgoingEmbed(EmbedInput(title = "Oi"), listOf(embedFile))

        val body = send(three(), setOf(0), listOf(embed))

        assertEquals("[0]", body.part("spoiler_attachments"))
        assertEquals(listOf("SPOILER_a.png", "b.png", "c.txt", "capa.png"), body.filenames())
    }

    @Test
    fun oPrefixoNaoSeRepete() {
        assertEquals("SPOILER_x.png", spoilerFileName("x.png"))
        assertEquals("SPOILER_x.png", spoilerFileName("SPOILER_x.png"))
        // Maiúsculas e minúsculas contam, como no Discord.
        assertEquals("SPOILER_spoiler_x.png", spoilerFileName("spoiler_x.png"))
    }

    // --- a fila

    @Test
    fun aFilaLevaOsSpoilersAoEnvio() = runTest {
        val delivered = mutableListOf<PendingMessage>()
        val outbox = Outbox(backgroundScope, now = { Instant.parse("2026-03-01T12:00:00Z") }, deliver = { message, _ ->
            delivered += message
            CompletableDeferred<Unit>().await()
        })

        outbox.enqueue("c1", "", null, three(), spoilers = setOf(0, 2))
        outbox.enqueue("c2", "sem", null, emptyList())
        runCurrent()

        assertEquals(setOf(0, 2), outbox.pending.value.first().spoilers)
        assertEquals(setOf(0, 2), delivered.first { it.channelId == "c1" }.spoilers)
        assertTrue(delivered.first { it.channelId == "c2" }.spoilers.isEmpty())
    }

    // --- o servidor

    @Test
    fun anexoSemOCampoVindoDeServidorAntigoNaoEhSpoiler() {
        val old = PapoJson.decodeFromString(AttachmentDto.serializer(), """{"id":"a1","mime_type":"image/png","original_file_name":"x.png"}""")
        assertFalse(old.spoiler)
        assertFalse(old.isSpoiler)
    }

    @Test
    fun campoSpoilerDoServidorMarcaOAnexo() {
        val marked = PapoJson.decodeFromString(AttachmentDto.serializer(), """{"id":"a1","original_file_name":"x.png","spoiler":true}""")
        assertTrue(marked.spoiler)
        assertTrue(marked.isSpoiler)
        val clear = PapoJson.decodeFromString(AttachmentDto.serializer(), """{"id":"a1","original_file_name":"x.png","spoiler":false}""")
        assertFalse(clear.isSpoiler)
    }

    @Test
    fun spoilerIdaEVoltaPeloJsonDoBanco() {
        val marked = AttachmentDto(id = "a1", fileName = "x.png", spoiler = true)
        val text = PapoJson.encodeToString(AttachmentDto.serializer(), marked)
        assertTrue("\"spoiler\":true" in text)
        assertEquals(marked, PapoJson.decodeFromString(AttachmentDto.serializer(), text))
        // Sem a marca o campo nem vai, e volta falso: o que já estava guardado continua valendo.
        val plain = PapoJson.encodeToString(AttachmentDto.serializer(), AttachmentDto(id = "a2", fileName = "y.png"))
        assertFalse("spoiler" in plain)
        assertFalse(PapoJson.decodeFromString(AttachmentDto.serializer(), plain).spoiler)
    }

    @Test
    fun nomeComOPrefixoDoDiscordEhSpoilerSemOCampo() {
        val named = AttachmentDto(id = "a1", fileName = "SPOILER_foto.png")
        assertTrue(named.isSpoiler)
        assertFalse(named.spoiler)
        assertEquals("foto.png", named.displayName)
    }

    @Test
    fun soOPrefixoExatoValeComoSpoiler() {
        assertFalse(AttachmentDto(id = "a", fileName = "spoiler_foto.png").isSpoiler)
        assertFalse(AttachmentDto(id = "a", fileName = "foto_SPOILER_.png").isSpoiler)
        assertFalse(AttachmentDto(id = "a", fileName = "foto.png").isSpoiler)
    }

    @Test
    fun oNomeMostradoNaoTemOPrefixoSoNoComecoENuncaFicaVazio() {
        assertEquals("foto.png", AttachmentDto(id = "a", fileName = "foto.png").displayName)
        assertEquals("a_SPOILER_b.png", AttachmentDto(id = "a", fileName = "SPOILER_a_SPOILER_b.png").displayName)
        assertEquals(SPOILER_PREFIX, AttachmentDto(id = "a", fileName = SPOILER_PREFIX).displayName)
        assertEquals("", AttachmentDto(id = "a", fileName = "").displayName)
    }

    @Test
    fun aPreviaDeUmaLinhaNaoDizONomeDeUmSpoiler() {
        assertEquals("foto.png", AttachmentDto(id = "a", fileName = "foto.png").previewName())
        assertEquals("▇▇▇", AttachmentDto(id = "a", fileName = "foto.png", spoiler = true).previewName())
        assertEquals("▇▇▇", AttachmentDto(id = "a", fileName = "SPOILER_foto.png").previewName())
    }

    // --- o visualizador

    private val server = ServerUrl("https://papo.test")

    private fun image(id: String, name: String = "$id.png", spoiler: Boolean = false) =
        AttachmentDto(id = id, mimeType = "image/png", fileName = name, thumbnailId = "t$id", spoiler = spoiler)

    private fun message(vararg attachments: AttachmentDto) = Message(
        id = "m1", channelId = "c1", authorId = "u1", content = "", createdAt = null, createdAtIso = "2026-01-01T00:00:00Z", edited = false,
        replyTo = null, webhookId = null, externalAuthor = null, attachments = attachments.toList(), embeds = emptyList(), reactions = emptyList(),
        userReactions = emptyList(),
    )

    @Test
    fun oVisualizadorNaoMostraSpoilerQueNaoFoiMostradoNemTocado() {
        val message = message(image("a"), image("b", spoiler = true), image("c", name = "SPOILER_c.png"))

        assertEquals(listOf(viewerKey("a")), viewerItems(server, message, viewerKey("a")).items.map { it.key })
        // O tocado entra: é o que a pessoa acabou de mostrar.
        assertEquals(listOf(viewerKey("a"), viewerKey("b")), viewerItems(server, message, viewerKey("b")).items.map { it.key })
        // O que a conversa já mostrou entra.
        assertEquals(
            listOf(viewerKey("a"), viewerKey("b"), viewerKey("c")),
            viewerItems(server, message, viewerKey("a"), shownSpoilers = setOf("b", "c")).items.map { it.key },
        )
    }

    @Test
    fun oTituloDoVisualizadorNaoTemOPrefixo() {
        val titles = viewerItems(server, message(image("c", name = "SPOILER_c.png")), viewerKey("c"), shownSpoilers = setOf("c")).items.map { it.title }
        assertEquals(listOf("c.png"), titles)
    }

    // --- a notificação

    @Test
    fun notificacaoNaoDizONemMostraOAnexoDeSpoiler() {
        val texts = testTexts()
        val marked = image("a", spoiler = true)
        val named = image("b", name = "SPOILER_b.png")
        assertEquals(AttachmentKind.Generic, attachmentKindOf(marked))
        assertEquals(AttachmentKind.Generic, attachmentKindOf(named))
        assertNull(previewAttachment(listOf(marked, named)))
        assertEquals("Anexo", attachmentLabel(listOf(marked), texts))
        // Uma foto comum ao lado segue aparecendo.
        assertEquals("a1", previewAttachment(listOf(marked, image("a1")))?.id)
    }

    @Test
    fun nomeComPrefixoNaoAtrapalhaOReconhecimentoDoTipo() {
        val voice = AttachmentDto(id = "v", mimeType = "audio/webm", fileName = "SPOILER_audio_2026.webm")
        // Spoiler: a notificação não diz o que é; sem o spoiler diria "mensagem de voz".
        assertEquals(AttachmentKind.Generic, attachmentKindOf(voice))
        assertEquals(AttachmentKind.Voice, attachmentKindOf(voice.copy(fileName = "audio_2026.webm")))
    }
}

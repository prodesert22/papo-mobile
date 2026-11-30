package chat.papo.mobile

import chat.papo.mobile.account.ServerUrl
import chat.papo.mobile.chat.EmbedForm
import chat.papo.mobile.chat.EmbedFormMedia
import chat.papo.mobile.chat.toOutgoing
import chat.papo.mobile.data.api.ChatApi
import chat.papo.mobile.data.api.EmbedInput
import chat.papo.mobile.data.api.MemoryCookieStore
import chat.papo.mobile.data.api.OutgoingEmbed
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.data.api.PapoClient
import chat.papo.mobile.data.api.decodeEmbeds
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** O corpo do `POST /messages` com embeds: o campo `embeds` e os arquivos que ele cita no campo `attachments`. */
class EmbedSendTest {
    private val message = """{"id":"m1","channel_id":"c1","author_id":"u1","content":"","created_at":"2026-01-01T00:00:00Z"}"""

    private suspend fun send(
        embeds: List<OutgoingEmbed>,
        content: String = "",
        files: List<OutgoingFile> = emptyList(),
    ): String {
        var body = ""
        val engine = MockEngine { request ->
            body = request.body.toByteArray().decodeToString()
            respond(message, HttpStatusCode.Created, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        ChatApi(PapoClient(engine, ServerUrl("https://papo.test"), MemoryCookieStore("jwt")))
            .sendMessage("c1", content, replyTo = null, files = files, embeds = embeds)
        return body
    }

    private fun String.part(name: String): String? =
        Regex("""name="?$name"?[^\r\n]*\r\n(?:[^\r\n]+\r\n)*\r\n([^\r]*)""").find(this)?.groupValues?.get(1)

    private fun String.filenames(): List<String> = Regex("""filename="([^"]*)"""").findAll(this).map { it.groupValues[1] }.toList()

    private fun String.fieldCount(name: String) = Regex("""name="?$name"?""").findAll(this).count()

    @Test
    fun oEmbedSoComEnderecosVaiNoCampoEmbedsSemNenhumArquivo() = runTest {
        val embed = EmbedForm(title = "Olá", thumbnail = EmbedFormMedia(url = "https://a.test/t.png")).toOutgoing()!!

        val body = send(listOf(embed))

        assertEquals("""[{"title":"Olá","thumbnail":{"url":"https://a.test/t.png"}}]""", body.part("embeds"))
        assertEquals("c1", body.part("channel_id"))
        assertNull(body.part("content")) // mensagem só de embed: o texto vazio não vai
        assertEquals(0, body.fieldCount("attachments"))
    }

    @Test
    fun oTextoDoCompositorVaiComOEmbed() = runTest {
        val body = send(listOf(EmbedForm(description = "d").toOutgoing()!!), content = "veja isto")

        assertEquals("veja isto", body.part("content"))
        assertEquals("""[{"description":"d"}]""", body.part("embeds"))
    }

    @Test
    fun aImagemDaGaleriaSaiNoCampoAttachmentsComONomeQueOEmbedCita() = runTest {
        val embed = EmbedForm(
            title = "t",
            image = EmbedFormMedia(file = bytesFile("minha foto.PNG", "image/png", byteArrayOf(1, 2, 3))),
            thumbnail = EmbedFormMedia(file = bytesFile("capa.jpg", "image/jpeg", byteArrayOf(4, 5))),
        ).toOutgoing()!!

        val body = send(listOf(embed))

        val cited = decodeEmbeds(body.part("embeds")!!).single().let { listOf(it.image?.attachmentName, it.thumbnail?.attachmentName) }
        assertEquals(listOf("embed-image.png", "embed-thumbnail.jpg"), cited)
        // O servidor lê `attachment_name` pelo nome do arquivo no campo `attachments`.
        assertEquals(2, body.fieldCount("attachments"))
        assertEquals(cited, body.filenames())
        assertTrue("Content-Type: image/png" in body)
        assertTrue("Content-Type: image/jpeg" in body)
    }

    @Test
    fun osAnexosDoCompositorSaemAntesDosArquivosDoEmbedESemRenomear() = runTest {
        val embed = EmbedForm(title = "t", image = EmbedFormMedia(file = bytesFile("foto.png", "image/png", byteArrayOf(1)))).toOutgoing()!!

        val body = send(listOf(embed), files = listOf(bytesFile("foto.png", "image/png", byteArrayOf(9)), bytesFile("nota.txt", "text/plain", "ab".encodeToByteArray())))

        assertEquals(listOf("foto.png", "nota.txt", "embed-image.png"), body.filenames())
        assertEquals("embed-image.png", decodeEmbeds(body.part("embeds")!!).single().image?.attachmentName)
    }

    @Test
    fun semEmbedsOCampoNaoVai() = runTest {
        val body = send(emptyList(), content = "oi")

        assertNull(body.part("embeds"))
        assertEquals("oi", body.part("content"))
    }

    @Test
    fun oConteudoDoArquivoDoEmbedSaiNoCorpo() = runTest {
        val bytes = ByteArray(64) { (it + 100).toByte() }
        val embed = EmbedForm(title = "t", image = EmbedFormMedia(file = bytesFile("a.png", "image/png", bytes))).toOutgoing()!!
        var sent = ByteArray(0)
        val engine = MockEngine { request ->
            sent = request.body.toByteArray()
            respond(message, HttpStatusCode.Created, headersOf(HttpHeaders.ContentType, "application/json"))
        }

        ChatApi(PapoClient(engine, ServerUrl("https://papo.test"), MemoryCookieStore("jwt")))
            .sendMessage("c1", "", replyTo = null, files = emptyList(), embeds = listOf(embed))

        assertTrue(sent.indexOfBytes(bytes) > 0)
    }

    @Test
    fun umEmbedDeVariosQuePassaPorDecodeEmbedsMantemATodos() = runTest {
        val first = OutgoingEmbed(EmbedInput(title = "a"))
        val second = OutgoingEmbed(EmbedInput(description = "b"))

        val body = send(listOf(first, second))

        assertEquals(listOf(first.input, second.input), decodeEmbeds(assertNotNull(body.part("embeds"))))
    }

    private fun ByteArray.indexOfBytes(part: ByteArray): Int {
        for (start in 0..size - part.size) if (part.indices.all { this[start + it] == part[it] }) return start
        return -1
    }
}

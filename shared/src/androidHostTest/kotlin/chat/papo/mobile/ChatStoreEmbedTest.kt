package chat.papo.mobile

import chat.papo.mobile.chat.EmbedForm
import chat.papo.mobile.chat.EmbedFormMedia
import chat.papo.mobile.chat.PendingStatus
import chat.papo.mobile.chat.SendFailure
import chat.papo.mobile.chat.toOutgoing
import chat.papo.mobile.data.api.decodeEmbeds
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** O embed de ponta a ponta no [chat.papo.mobile.chat.ChatStore]: do `enqueue` ao corpo que o motor simulado recebe e à resposta. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatStoreEmbedTest {
    private val bodies = CopyOnWriteArrayList<String>()
    private var reply: () -> Pair<HttpStatusCode, String> = {
        HttpStatusCode.Created to """{"id":"s1","channel_id":"c1","author_id":"u1","created_at":"2026-01-01T00:00:10Z"}"""
    }

    private val engine = MockEngine { request ->
        when (request.url.encodedPath) {
            "/messages" -> {
                bodies += request.body.toByteArray().decodeToString()
                val (status, json) = reply()
                respond(json, status, headersOf(HttpHeaders.ContentType, if (status.value >= 400) "application/problem+json" else "application/json"))
            }
            else -> respond("", HttpStatusCode.NoContent)
        }
    }

    private fun String.part(name: String): String? =
        Regex("""name="?$name"?[^\r\n]*\r\n(?:[^\r\n]+\r\n)*\r\n([^\r]*)""").find(this)?.groupValues?.get(1)

    @Test
    fun oEmbedEOArquivoDaGaleriaChegamAoServidorEAMensagemSaiDaFila() = runTest {
        val chat = TestResources.session(engine, this, open = listOf("c1")).chat
        val embed = EmbedForm(
            title = "Olá",
            image = EmbedFormMedia(file = bytesFile("foto.png", "image/png", byteArrayOf(1, 2, 3))),
        ).toOutgoing()!!

        chat.enqueue("c1", "", null, emptyList(), listOf(embed))
        chat.outbox.first { it.isEmpty() }

        val body = bodies.single()
        assertEquals("c1", body.part("channel_id"))
        assertEquals("embed-image.png", decodeEmbeds(body.part("embeds")!!).single().image?.attachmentName)
        assertTrue("""filename="embed-image.png"""" in body)
    }

    @Test
    fun recusaDoServidorFicaComOTextoDoServidorEOEmbedSegueNaFilaParaReenviar() = runTest {
        val chat = TestResources.session(engine, this, open = listOf("c1")).chat
        reply = {
            HttpStatusCode.BadRequest to """{"type":"t","title":"Parâmetro inválido","status":400,"detail":"embed customizado inválido (embed 1): cor deve usar o formato #RRGGBB"}"""
        }
        val embed = EmbedForm(title = "Olá").toOutgoing()!!

        val id = chat.enqueue("c1", "", null, emptyList(), listOf(embed))
        chat.outbox.first { it.firstOrNull()?.status is PendingStatus.Failed }

        val failed = chat.outbox.value.single()
        assertEquals(
            PendingStatus.Failed(SendFailure.Rejected, "embed customizado inválido (embed 1): cor deve usar o formato #RRGGBB"),
            failed.status,
        )
        assertEquals(1, failed.embeds.size)

        // Só o usuário reenvia, e o embed vai de novo inteiro.
        reply = { HttpStatusCode.Created to """{"id":"s2","channel_id":"c1","author_id":"u1","created_at":"2026-01-01T00:00:20Z"}""" }
        assertTrue(chat.retry(id))
        chat.outbox.first { it.isEmpty() }
        assertEquals(2, bodies.size)
        assertEquals(bodies[0].part("embeds"), bodies[1].part("embeds"))
    }
}

package chat.papo.mobile

import chat.papo.mobile.chat.KlipyClient
import chat.papo.mobile.chat.KlipyException
import chat.papo.mobile.chat.KlipyItem
import chat.papo.mobile.chat.KlipyKind
import chat.papo.mobile.chat.isKlipyMediaUrl
import chat.papo.mobile.chat.isKlipySlug
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** O cliente da KLIPY: o pedido que sai, a leitura da resposta, o que é descartado e que a chave nunca aparece num erro. */
class KlipyClientTest {
    private val key = "TestKey_123-abc"

    private class Api(var status: HttpStatusCode = HttpStatusCode.OK, var body: String = "", var type: String = "application/json") {
        val requests = mutableListOf<HttpRequestData>()
        var failure: Throwable? = null
        var bytes: ByteArray? = null
        val engine = MockEngine { request ->
            requests += request
            failure?.let { throw it }
            respond(bytes ?: body.encodeToByteArray(), status, headersOf(HttpHeaders.ContentType, type))
        }
    }

    private fun file(tier: String, format: String, slug: String, w: Int = 200, h: Int = 100) =
        """"$tier":{"$format":{"url":"https://static.klipy.com/ii/$slug/$tier.$format","width":$w,"height":$h,"size":1000}}"""

    private fun item(slug: String, type: String = "gif", files: String = file("xs", "webp", slug)) =
        """{"slug":"$slug","title":"Title $slug","type":"$type","blur_preview":"x","file":{$files}}"""

    private fun page(vararg items: String, hasNext: Boolean = true) =
        """{"result":true,"data":{"data":[${items.joinToString(",")}],"has_next":$hasNext,"meta":{"item_min_width":50}}}"""

    @Test
    fun trendingWithoutQuery() = runTest {
        val api = Api(body = page(item("cat-1"), item("dog-2")))
        val client = KlipyClient(api.engine, key)
        val result = client.page(KlipyKind.Gifs, "  ", 1, "pt")
        assertEquals(listOf("cat-1", "dog-2"), result.items.map { it.slug })
        assertTrue(result.hasNext)
        val url = api.requests.single().url
        assertEquals("api.klipy.com", url.host)
        assertEquals("/api/v1/$key/gifs/trending", url.encodedPath)
        assertNull(url.parameters["q"])
        assertEquals("1", url.parameters["page"])
        assertEquals(KlipyClient.PER_PAGE.toString(), url.parameters["per_page"])
        assertEquals("pt", url.parameters["locale"])
        // Nada de anúncio nem de identificação do aparelho.
        assertTrue(url.parameters.names().none { it.startsWith("ad-") || it == "customer_id" })
        assertNull(api.requests.single().headers[HttpHeaders.Cookie])
        client.close()
    }

    @Test
    fun searchStickers() = runTest {
        val api = Api(body = page(item("happy", type = "sticker"), hasNext = false))
        val client = KlipyClient(api.engine, key)
        val result = client.page(KlipyKind.Stickers, " good morning ", 3, "en")
        assertEquals(listOf("happy"), result.items.map { it.slug })
        assertEquals(KlipyKind.Stickers, result.items.single().kind)
        assertFalse(result.hasNext)
        val url = api.requests.single().url
        assertEquals("/api/v1/$key/stickers/search", url.encodedPath)
        assertEquals("good morning", url.parameters["q"])
        assertEquals("3", url.parameters["page"])
        client.close()
    }

    @Test
    fun dropsAdsOtherTypesBadSlugsAndForeignMedia() = runTest {
        val api = Api(
            body = page(
                """{"type":"ad","width":300,"height":50,"content":"<iframe></iframe>"}""",
                item("clip-1", type = "clip"),
                item("bad slug"),
                item("evil", files = """"xs":{"webp":{"url":"https://evil.example/x.webp","width":10,"height":10}}"""),
                item("nosize", files = """"xs":{"webp":{"url":"https://static.klipy.com/a.webp","width":0,"height":0}}"""),
                item("good"),
                item("good"),
            ),
        )
        val client = KlipyClient(api.engine, key)
        val result = client.page(KlipyKind.Gifs, "", 1, "pt")
        assertEquals(listOf("good"), result.items.map { it.slug })
        client.close()
    }

    @Test
    fun picksTheSmallWebpPreviewFirst() = runTest {
        // Na KLIPY cada versão traz vários formatos no mesmo objeto.
        fun tier(name: String, vararg formats: Pair<String, Int>) = """"$name":{""" + formats.joinToString(",") { (format, w) ->
            """"$format":{"url":"https://static.klipy.com/ii/x/$name.$format","width":$w,"height":90}"""
        } + "}"
        val api = Api(
            body = page(
                item("a", files = tier("xs", "gif" to 90, "webp" to 91) + "," + tier("sm", "gif" to 220, "webp" to 221, "mp4" to 222)),
                item("b", files = tier("xs", "gif" to 120, "mp4" to 90) + "," + tier("md", "mp4" to 400)),
            ),
        )
        val client = KlipyClient(api.engine, key)
        val (a, b) = client.page(KlipyKind.Gifs, "", 1, "pt").items
        assertEquals("https://static.klipy.com/ii/x/sm.webp", a.previewUrl)
        assertEquals(221, a.width)
        assertEquals(90, a.height)
        assertEquals("https://klipy.com/gifs/a", a.link)
        // Sem WebP nem `sm`, o GIF pequeno; vídeo nunca.
        assertEquals("https://static.klipy.com/ii/x/xs.gif", b.previewUrl)
        client.close()
    }

    @Test
    fun failuresNeverCarryTheKey() = runTest {
        val api = Api(status = HttpStatusCode.Unauthorized, body = """{"result":false,"errors":{"message":"bad key $key"}}""")
        val client = KlipyClient(api.engine, key)
        val http = assertFailsWith<KlipyException> { client.page(KlipyKind.Gifs, "x", 1, "pt") }
        assertEquals(401, http.status)
        assertFalse(http.toString().contains(key))

        api.status = HttpStatusCode.OK
        api.failure = IllegalStateException("Request to https://api.klipy.com/api/v1/$key/gifs/search failed")
        val network = assertFailsWith<KlipyException> { client.page(KlipyKind.Gifs, "x", 1, "pt") }
        assertNull(network.status)
        assertNull(network.cause)
        assertFalse(network.stackTraceToString().contains(key))

        api.failure = null
        api.body = """{"result":false}"""
        assertFailsWith<KlipyException> { client.page(KlipyKind.Gifs, "x", 1, "pt") }
        api.body = "<html>"
        assertFailsWith<KlipyException> { client.page(KlipyKind.Gifs, "x", 1, "pt") }
        client.close()
    }

    @Test
    fun withoutKeyNothingLeaves() = runTest {
        val api = Api(body = page(item("a")))
        for (bad in listOf("", "  ", "has/slash", "a?b")) {
            val client = KlipyClient(api.engine, bad)
            assertFalse(client.enabled)
            assertFailsWith<KlipyException> { client.page(KlipyKind.Gifs, "", 1, "pt") }
            client.share(KlipyItem(KlipyKind.Gifs, "a", "", "https://static.klipy.com/a.webp", 1, 1))
            client.close()
        }
        assertTrue(api.requests.isEmpty())
        assertTrue(KlipyClient(api.engine, key).enabled)
    }

    @Test
    fun shareSendsARandomCustomerIdOnly() = runTest {
        val api = Api(body = "{}")
        val client = KlipyClient(api.engine, key)
        val item = KlipyItem(KlipyKind.Stickers, "wave", "Wave", "https://static.klipy.com/a.webp", 1, 1)
        client.share(item)
        client.share(item)
        val first = api.requests[0]
        assertEquals(HttpMethod.Post, first.method)
        assertEquals("/api/v1/$key/stickers/share/wave", first.url.encodedPath)
        val body = first.body.toByteArray().decodeToString()
        assertTrue(Regex("""^\{"customer_id":"[0-9a-f-]{36}"}$""").matches(body), body)
        // O mesmo id no processo inteiro; outro cliente (outro processo) sorteia outro.
        assertEquals(body, api.requests[1].body.toByteArray().decodeToString())
        KlipyClient(api.engine, key).share(item)
        assertTrue(body != api.requests[2].body.toByteArray().decodeToString())

        api.status = HttpStatusCode.InternalServerError
        assertFailsWith<KlipyException> { client.share(item) }
        client.close()
    }

    @Test
    fun previewOnlyFromKlipyMedia() = runTest {
        val gif = "GIF89a".encodeToByteArray() + ByteArray(16)
        val api = Api(type = "image/gif").apply { bytes = gif }
        val client = KlipyClient(api.engine, key)
        assertContentEquals(gif, client.preview("https://static.klipy.com/ii/a/xs.gif"))
        assertNull(client.preview("https://evil.example/a.gif"))
        assertEquals(1, api.requests.size)
        // Sem chave na mídia, sem cookie.
        assertFalse(api.requests.single().url.toString().contains(key))
        // A mesma miniatura de novo vem da memória, sem outro pedido.
        assertContentEquals(gif, client.preview("https://static.klipy.com/ii/a/xs.gif"))
        assertEquals(1, api.requests.size)

        api.bytes = "not an image".encodeToByteArray()
        assertNull(client.preview("https://static.klipy.com/ii/b1/xs.gif"))
        api.type = "text/html"
        api.bytes = gif
        assertNull(client.preview("https://static.klipy.com/ii/b2/xs.gif"))
        api.type = "image/gif"
        api.bytes = ByteArray(KlipyClient.MAX_IMAGE_BYTES + 1) { 'G'.code.toByte() }
        assertNull(client.preview("https://static.klipy.com/ii/b3/xs.gif"))
        api.bytes = gif
        api.status = HttpStatusCode.NotFound
        assertNull(client.preview("https://static.klipy.com/ii/b4/xs.gif"))
        api.status = HttpStatusCode.TooManyRequests
        assertFailsWith<KlipyException> { client.preview("https://static.klipy.com/ii/b5/xs.gif") }
        client.close()
    }

    @Test
    fun mediaUrlsAndSlugs() {
        assertTrue(isKlipyMediaUrl("https://static.klipy.com/ii/a/b.webp"))
        assertTrue(isKlipyMediaUrl("https://STATIC.klipy.com/x.gif"))
        assertFalse(isKlipyMediaUrl("http://static.klipy.com/x.gif"))
        assertFalse(isKlipyMediaUrl("https://static.klipy.com:8443/x.gif"))
        assertFalse(isKlipyMediaUrl("https://klipy.com/x.gif"))
        assertFalse(isKlipyMediaUrl("https://www.klipy.com/x.gif"))
        assertFalse(isKlipyMediaUrl("https://api.klipy.com/x.gif"))
        assertFalse(isKlipyMediaUrl("https://klipy.com.evil.example/x.gif"))
        assertFalse(isKlipyMediaUrl("https://evilklipy.com/x.gif"))
        assertFalse(isKlipyMediaUrl("https://user@static.klipy.com/x.gif"))
        assertFalse(isKlipyMediaUrl("not a url"))

        assertTrue(isKlipySlug("funny-cat_12"))
        assertFalse(isKlipySlug(""))
        assertFalse(isKlipySlug("a/b"))
        assertFalse(isKlipySlug("a b"))
        assertFalse(isKlipySlug("../x"))
    }
}

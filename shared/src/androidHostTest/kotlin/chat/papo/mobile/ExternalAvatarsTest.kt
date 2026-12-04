package chat.papo.mobile

import chat.papo.mobile.chat.AvatarSource
import chat.papo.mobile.chat.ExternalAvatarClient
import chat.papo.mobile.chat.ExternalAvatars
import chat.papo.mobile.chat.ExternalImageException
import chat.papo.mobile.chat.PushAuthorAvatars
import chat.papo.mobile.chat.PushNotification
import chat.papo.mobile.chat.pushAvatarRequest
import chat.papo.mobile.media.MediaCache
import chat.papo.mobile.media.MediaUnavailableException
import chat.papo.mobile.platform.JcaCrypto
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * A busca de avatares de CDNs fora do servidor da conta: o cliente (limites, cabeçalhos, respostas recusadas) e o cache por
 * conta. O motor HTTP falso responde em outra thread, então o que ele guarda é lido depois de a chamada terminar ou de
 * `waitUntil`; o relógio das falhas é o virtual.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ExternalAvatarsTest {
    private val crypto = JcaCrypto()
    private val hash = "0123456789abcdef0123456789abcdef"
    private val url = "https://cdn.discordapp.com/avatars/123456789012345678/$hash.png"

    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(16)
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(16)
    private val gif = "GIF89a".encodeToByteArray() + ByteArray(16)
    private val webp = "RIFF".encodeToByteArray() + ByteArray(4) + "WEBPVP8 ".encodeToByteArray() + ByteArray(16)

    /** Um Discord falso: responde o que [status], [type], [body] e [extra] mandam e guarda cada pedido que chegou. */
    private class Cdn(@Volatile var body: ByteArray) {
        val requests = CopyOnWriteArrayList<HttpRequestData>()
        @Volatile var status = HttpStatusCode.OK
        @Volatile var type: String? = "image/png"
        @Volatile var extra: Map<String, String> = emptyMap()
        @Volatile var failure: IOException? = null
        @Volatile var gate: CompletableDeferred<Unit>? = null

        val engine = MockEngine { request ->
            requests += request
            gate?.await()
            failure?.let { throw it }
            respond(
                body,
                status,
                headers {
                    type?.let { append(HttpHeaders.ContentType, it) }
                    extra.forEach { (name, value) -> append(name, value) }
                },
            )
        }
    }

    private fun TestScope.cache(key: ByteArray = crypto.randomBytes(32)) =
        MediaCache(TestResources.tempDir(), key, crypto, StandardTestDispatcher(testScheduler), timeSource = testScheduler.timeSource)

    // As rotas públicas do servidor, para o push sem sessão

    private val ana = "0b6f1c1a-4444-4444-8444-444444444441"
    private val bia = "9c1d2e3f-5555-4555-8555-555555555552"
    private val webhook = "1a2b3c4d-6666-4666-8666-666666666663"

    /** O pedido que um push de [server] com a imagem [avatar] permite, pela regra de [pushAvatarRequest]. */
    private suspend fun request(avatar: String, server: String = "https://papo.exemplo.org", authorId: String? = ana, webhookId: String? = null) =
        assertNotNull(
            pushAvatarRequest(
                PushNotification(
                    "7a2e2c1b-2222-4222-8222-222222222222", "5b1d9e7c-3333-4333-8333-333333333333", "ana", "ana: oi", null,
                    authorId = authorId, webhookId = webhookId, authorAvatarUrl = avatar,
                    serverUrl = server, recipientId = "9e8d7c6b-7777-4777-8777-777777777777",
                ),
            ) { false },
        )

    @Test
    fun imagemPublicaDoServidorSaiDaRotaDoUsuarioOuDoWebhookSemNadaDaConta() = runTest {
        val server = Cdn(png)
        val client = ExternalAvatarClient(server.engine)
        val papo = "https://papo.exemplo.org/api"

        assertContentEquals(png, client.fetchPushAvatar(request("$papo/users/$ana/avatar?v=abc", papo)))
        assertContentEquals(png, client.fetchPushAvatar(request("$papo/webhooks/$webhook/avatar", papo, authorId = null, webhookId = webhook)))

        assertEquals(
            listOf("$papo/users/$ana/avatar?v=abc", "$papo/webhooks/$webhook/avatar"),
            server.requests.map { it.url.toString() },
        )
        listOf(HttpHeaders.Cookie, HttpHeaders.Authorization, HttpHeaders.Referrer, HttpHeaders.Origin).forEach { header ->
            assertTrue(server.requests.all { it.headers[header] == null }, header)
        }
        client.close()
    }

    @Test
    fun imagemDaCdnDoWebhookPeloCaminhoDaLista() = runTest {
        val server = Cdn(png)
        val client = ExternalAvatarClient(server.engine)

        assertContentEquals(png, client.fetchPushAvatar(request(url, authorId = null, webhookId = webhook)))
        assertEquals(url, server.requests.single().url.toString())
        client.close()
    }

    @Test
    fun usuarioSemFotoNoServidorDaNuloENaoErro() = runTest {
        val server = Cdn(png).also { it.status = HttpStatusCode.NotFound; it.type = "application/json" }
        val client = ExternalAvatarClient(server.engine)

        assertNull(client.fetchPushAvatar(request("https://papo.exemplo.org/users/$ana/avatar")))
        client.close()
    }

    @Test
    fun pushSemSessaoNaoRepeteABuscaSemImagemNemAQueFalhouAntesDoPrazo() = runTest {
        var answer: () -> ByteArray? = { null }
        val asked = ArrayList<String>()
        val avatars = PushAuthorAvatars({ asked += it.url; answer() }, { it }, testScheduler.timeSource)
        val daAna = request("https://papo.exemplo.org/users/$ana/avatar")
        val daBia = request("https://papo.exemplo.org/users/$bia/avatar", authorId = bia)
        val daAnaEmOutro = request("https://outro.exemplo.org/users/$ana/avatar", "https://outro.exemplo.org")

        assertNull(avatars.of(daAna))
        assertNull(avatars.of(daAna))
        assertEquals(1, asked.size)
        // Outra pessoa, e a mesma pessoa em outro servidor, são outras buscas (regra 4).
        answer = { png }
        assertContentEquals(png, avatars.of(daBia))
        assertContentEquals(png, avatars.of(daAnaEmOutro))
        assertEquals(3, asked.size)
        // Passado o prazo de quem não tinha imagem, pede de novo.
        testScheduler.advanceTimeBy(PushAuthorAvatars.MISS_HOLD + 1.seconds)
        assertContentEquals(png, avatars.of(daAna))
        assertEquals(4, asked.size)

        answer = { throw IOException("rede") }
        val doBot = request("https://papo.exemplo.org/webhooks/$webhook/avatar", authorId = null, webhookId = webhook)
        assertNull(avatars.of(doBot))
        assertNull(avatars.of(doBot))
        assertEquals(5, asked.size)
        testScheduler.advanceTimeBy(PushAuthorAvatars.FAILURE_HOLD + 1.seconds)
        answer = { png }
        assertContentEquals(png, avatars.of(doBot))
        assertEquals(6, asked.size)
    }

    @Test
    fun aImagemTrazidaFicaNaMemoriaReduzidaEAMaisAntigaSai() = runTest {
        val asked = ArrayList<String>()
        val avatars = PushAuthorAvatars({ asked += it.url; png }, { byteArrayOf(1) }, testScheduler.timeSource)
        val primeira = request("https://papo.exemplo.org/users/$ana/avatar?v=0")

        assertContentEquals(byteArrayOf(1), avatars.of(primeira))
        assertContentEquals(byteArrayOf(1), avatars.of(primeira))
        assertEquals(1, asked.size)

        for (i in 1..PushAuthorAvatars.MAX_IMAGES) avatars.of(request("https://papo.exemplo.org/users/$ana/avatar?v=$i"))
        assertEquals(1 + PushAuthorAvatars.MAX_IMAGES, asked.size)
        // A primeira saiu da memória: pede de novo.
        avatars.of(primeira)
        assertEquals(2 + PushAuthorAvatars.MAX_IMAGES, asked.size)
    }

    @Test
    fun imagemQueNaoSeReduzValeComoSemImagem() = runTest {
        val asked = ArrayList<String>()
        val avatars = PushAuthorAvatars({ asked += it.url; png }, { null }, testScheduler.timeSource)
        val daAna = request("https://papo.exemplo.org/users/$ana/avatar")

        assertNull(avatars.of(daAna))
        assertNull(avatars.of(daAna))
        assertEquals(1, asked.size)
        testScheduler.advanceTimeBy(PushAuthorAvatars.MISS_HOLD + 1.seconds)
        avatars.of(daAna)
        assertEquals(2, asked.size)
    }

    @Test
    fun buscaQueDemoraAlemDoTempoVaiComoFalha() = runTest {
        val asked = ArrayList<String>()
        val avatars = PushAuthorAvatars({ asked += it.url; delay(PushAuthorAvatars.WAIT * 2); png }, { it }, testScheduler.timeSource)
        val daAna = request("https://papo.exemplo.org/users/$ana/avatar")

        assertNull(avatars.of(daAna))
        assertNull(avatars.of(daAna))
        assertEquals(1, asked.size)
        testScheduler.advanceTimeBy(PushAuthorAvatars.FAILURE_HOLD + 1.seconds)
        assertNull(avatars.of(daAna))
        assertEquals(2, asked.size)
    }

    @Test
    fun cancelamentoDaBuscaSobe() = runTest {
        val avatars = PushAuthorAvatars({ throw kotlinx.coroutines.CancellationException("fechou") }, { it }, testScheduler.timeSource)

        assertFailsWith<kotlinx.coroutines.CancellationException> { avatars.of(request("https://papo.exemplo.org/users/$ana/avatar")) }
    }

    // O cliente

    @Test
    fun buscaOEnderecoConferidoSemNadaDaContaNoPedido() = runTest {
        val cdn = Cdn(png)
        val client = ExternalAvatarClient(cdn.engine)

        assertContentEquals(png, client.fetch(url))

        val request = cdn.requests.single()
        assertEquals(HttpMethod.Get, request.method)
        assertEquals(url, request.url.toString())
        assertEquals("Papo-Mobile", request.headers[HttpHeaders.UserAgent])
        listOf(HttpHeaders.Cookie, HttpHeaders.Authorization, HttpHeaders.Referrer, HttpHeaders.Origin).forEach {
            assertNull(request.headers[it], it)
        }
        client.close()
    }

    @Test
    fun cookieQueACdnMandaNaoVoltaNoPedidoSeguinte() = runTest {
        val cdn = Cdn(png).also { it.extra = mapOf(HttpHeaders.SetCookie to "sessao=segredo; Path=/") }
        val client = ExternalAvatarClient(cdn.engine)

        client.fetch(url)
        client.fetch("$url?size=64")

        assertEquals(2, cdn.requests.size)
        assertTrue(cdn.requests.all { it.headers[HttpHeaders.Cookie] == null })
        client.close()
    }

    @Test
    fun enderecoForaDaListaOuForaDaFormaConferidaNaoFazPedido() = runTest {
        val cdn = Cdn(png)
        val client = ExternalAvatarClient(cdn.engine)

        assertNull(client.fetch("https://avatars.example.test/a.png"))
        assertNull(client.fetch(url.replace("https://", "http://")))
        assertNull(client.fetch("https://cdn.discordapp.com.exemplo.test/avatars/1/$hash.png"))
        // Só o que `externalAvatarUrl` devolveu: o texto de fora, mesmo que valha, passa antes por ela.
        assertNull(client.fetch(url.replace("cdn.discordapp.com", "CDN.discordapp.com")))
        assertNull(client.fetch("$url?animated=true&size=64"))

        assertTrue(cdn.requests.isEmpty())
        client.close()
    }

    @Test
    fun redirecionamentoNaoESeguidoNemParaOutroServidor() = runTest {
        val cdn = Cdn(png).also {
            it.status = HttpStatusCode.Found
            it.extra = mapOf(HttpHeaders.Location to "https://avatars.example.test/a.png")
        }
        val client = ExternalAvatarClient(cdn.engine)

        assertNull(client.fetch(url))

        assertEquals(1, cdn.requests.size)
        client.close()
    }

    @Test
    fun redirecionamentoParaOutroEnderecoDaListaTambemNaoESeguido() = runTest {
        val cdn = Cdn(png).also {
            it.status = HttpStatusCode.MovedPermanently
            it.extra = mapOf(HttpHeaders.Location to "https://media.discordapp.net/avatars/1/$hash.png")
        }
        val client = ExternalAvatarClient(cdn.engine)

        assertNull(client.fetch(url))

        assertEquals(1, cdn.requests.size)
        client.close()
    }

    @Test
    fun cadaFormatoDeImagemQueOAppDecodificaVale() = runTest {
        val cases = listOf("image/png" to png, "image/jpeg" to jpeg, "image/gif" to gif, "image/webp" to webp, "IMAGE/PNG; charset=binary" to png)
        for ((type, bytes) in cases) {
            val cdn = Cdn(bytes).also { it.type = type }
            val client = ExternalAvatarClient(cdn.engine)
            assertContentEquals(bytes, client.fetch(url), type)
            client.close()
        }
    }

    @Test
    fun tipoQueNaoEImagemDecodificavelNaoVale() = runTest {
        for (type in listOf("text/html", "image/svg+xml", "application/octet-stream", "image/heic", "image/x-icon", null)) {
            val cdn = Cdn(png).also { it.type = type }
            val client = ExternalAvatarClient(cdn.engine)
            assertNull(client.fetch(url), type.toString())
            client.close()
        }
    }

    @Test
    fun corpoQueNaoEImagemNaoValeMesmoComTipoDeImagem() = runTest {
        for (bytes in listOf("<html>ola</html>".encodeToByteArray(), "<svg xmlns='http://www.w3.org/2000/svg'/>".encodeToByteArray(), ByteArray(0), ByteArray(64))) {
            val client = ExternalAvatarClient(Cdn(bytes).engine)
            assertNull(client.fetch(url))
            client.close()
        }
    }

    @Test
    fun imagemNoTetoValeEUmByteAMaisNao() = runTest {
        val atTheLimit = png + ByteArray(ExternalAvatarClient.MAX_IMAGE_BYTES - png.size)
        val tooBig = atTheLimit + byteArrayOf(0)
        val client = ExternalAvatarClient(Cdn(atTheLimit).engine)
        assertContentEquals(atTheLimit, client.fetch(url))
        client.close()

        val oversized = ExternalAvatarClient(Cdn(tooBig).engine)
        assertNull(oversized.fetch(url))
        oversized.close()
    }

    @Test
    fun contentLengthMaiorQueOTetoNaoValeMesmoComCorpoPequeno() = runTest {
        val cdn = Cdn(png).also { it.extra = mapOf(HttpHeaders.ContentLength to (ExternalAvatarClient.MAX_IMAGE_BYTES + 1).toString()) }
        val client = ExternalAvatarClient(cdn.engine)

        assertNull(client.fetch(url))
        client.close()
    }

    @Test
    fun respostaSemImagemDefinitivaDevolveNulo() = runTest {
        for (status in listOf(HttpStatusCode.NotFound, HttpStatusCode.Gone, HttpStatusCode.Forbidden, HttpStatusCode.Unauthorized)) {
            val cdn = Cdn(png).also { it.status = status }
            val client = ExternalAvatarClient(cdn.engine)
            assertNull(client.fetch(url), status.toString())
            client.close()
        }
    }

    @Test
    fun falhaPassageiraLancaComOStatus() = runTest {
        val statuses = listOf(HttpStatusCode.TooManyRequests, HttpStatusCode.RequestTimeout, HttpStatusCode.InternalServerError, HttpStatusCode.ServiceUnavailable)
        for (status in statuses) {
            val cdn = Cdn(png).also { it.status = status }
            val client = ExternalAvatarClient(cdn.engine)
            val failure = assertFailsWith<ExternalImageException>(status.toString()) { client.fetch(url) }
            assertEquals(status.value, failure.status)
            assertEquals(1, cdn.requests.size)
            client.close()
        }
    }

    @Test
    fun falhaDeRedeSobeParaQuemChamaSemRepetirOPedido() = runTest {
        val cdn = Cdn(png).also { it.failure = IOException("sem rede") }
        val client = ExternalAvatarClient(cdn.engine)

        assertFailsWith<IOException> { client.fetch(url) }

        assertEquals(1, cdn.requests.size)
        client.close()
    }

    @Test
    fun cancelarABuscaNaoViraFalhaNemResposta() = runTest {
        val cdn = Cdn(png).also { it.gate = CompletableDeferred() }
        val client = ExternalAvatarClient(cdn.engine)

        val call = launch { client.fetch(url) }
        TestResources.waitUntil { cdn.requests.isNotEmpty() }
        call.cancelAndJoin()

        assertTrue(call.isCancelled)
        client.close()
    }

    // O cache por conta

    @Test
    fun segundaChamadaVemDoCacheESemPedido() = runTest {
        val cdn = Cdn(png)
        val avatars = ExternalAvatars(ExternalAvatarClient(cdn.engine), cache())

        assertContentEquals(png, avatars.get(url))
        cdn.body = jpeg
        assertContentEquals(png, avatars.get(url))

        assertEquals(1, cdn.requests.size)
    }

    @Test
    fun chamadasSimultaneasDoMesmoEnderecoFazemUmPedidoSo() = runTest {
        val cdn = Cdn(png).also { it.gate = CompletableDeferred() }
        val avatars = ExternalAvatars(ExternalAvatarClient(cdn.engine), cache())

        val callers = List(5) { async { avatars.get(url) } }
        TestResources.waitUntil { cdn.requests.isNotEmpty() }
        testScheduler.runCurrent()
        cdn.gate!!.complete(Unit)

        callers.forEach { assertContentEquals(png, it.await()) }
        assertEquals(1, cdn.requests.size)
    }

    @Test
    fun escritasEquivalentesDoMesmoEnderecoSaoUmaEntradaSo() = runTest {
        val cdn = Cdn(png)
        val avatars = ExternalAvatars(ExternalAvatarClient(cdn.engine), cache())

        avatars.get("$url?size=64&animated=true")
        avatars.get("$url?animated=true&size=64")
        avatars.get("$url?animated=true&size=64".replace("cdn.discordapp.com", "CDN.discordapp.com"))

        assertEquals(1, cdn.requests.size)
        assertEquals(ExternalAvatars.cacheName("$url?size=64&animated=true"), ExternalAvatars.cacheName("$url?animated=true&size=64"))
    }

    @Test
    fun enderecosDiferentesTemEntradasEPedidosProprios() = runTest {
        val cdn = Cdn(png)
        val avatars = ExternalAvatars(ExternalAvatarClient(cdn.engine), cache())

        avatars.get(url)
        cdn.body = jpeg.also { cdn.type = "image/jpeg" }
        assertContentEquals(jpeg, avatars.get(url.replace(hash, hash.reversed())))
        assertContentEquals(png, avatars.get(url))

        assertEquals(2, cdn.requests.size)
        assertNotEquals(ExternalAvatars.cacheName(url), ExternalAvatars.cacheName(url.replace(hash, hash.reversed())))
    }

    @Test
    fun enderecoNaoPermitidoNaoPedeNemGuardaNada() = runTest {
        val cdn = Cdn(png)
        val media = cache()
        val avatars = ExternalAvatars(ExternalAvatarClient(cdn.engine), media)

        assertNull(avatars.get("https://avatars.example.test/a.png"))
        assertNull(avatars.get(url.replace("https://", "http://")))

        assertTrue(cdn.requests.isEmpty())
        assertNull(ExternalAvatars.cacheName("https://avatars.example.test/a.png"))
    }

    @Test
    fun aImagemFicaNoCacheDaContaECifradaESobreviveAoAppFechar() = runTest {
        val cdn = Cdn(png)
        val directory = TestResources.tempDir()
        val key = crypto.randomBytes(32)
        fun media() = MediaCache(directory, key, crypto, StandardTestDispatcher(testScheduler))
        val client = ExternalAvatarClient(cdn.engine)

        ExternalAvatars(client, media()).get(url)
        val reopened = ExternalAvatars(client, media())

        assertContentEquals(png, reopened.get(url))
        assertEquals(1, cdn.requests.size)
        // Em disco só o que o cache cifrou: nem o endereço nem a imagem aparecem nos arquivos.
        val files = java.io.File(directory).walkTopDown().filter { it.isFile }.toList()
        assertTrue(files.isNotEmpty())
        files.forEach {
            assertFalse(it.name.contains("discordapp"))
            assertFalse(String(it.readBytes(), Charsets.ISO_8859_1).contains("discordapp"))
            assertFalse(it.readBytes().toList().windowed(png.size).any { part -> part == png.toList() })
        }
    }

    @Test
    fun cadaContaTemOCacheProprioESoOClienteEDividido() = runTest {
        val cdn = Cdn(png)
        val client = ExternalAvatarClient(cdn.engine)
        val first = cache()
        val second = cache()

        ExternalAvatars(client, first).get(url)
        val name = ExternalAvatars.cacheName(url)!!
        // A segunda conta não vê o que a primeira guardou: busca e guarda por conta.
        assertNull(second.peek(name))
        ExternalAvatars(client, second).get(url)

        assertNotNull(second.peek(name))
        assertEquals(2, cdn.requests.size)
    }

    @Test
    fun imagemQueNaoExisteNaoEPedidaDeNovoNaSessaoENaoEGuardada() = runTest {
        val cdn = Cdn(png).also { it.status = HttpStatusCode.NotFound }
        val media = cache()
        val avatars = ExternalAvatars(ExternalAvatarClient(cdn.engine), media)

        assertNull(avatars.get(url))
        assertNull(avatars.get(url))

        assertEquals(1, cdn.requests.size)
        assertNull(media.peek(ExternalAvatars.cacheName(url)!!))
    }

    @Test
    fun aFalhaNaoViraLacoEASoRepeteDepoisDaJanelaDoCache() = runTest {
        val cdn = Cdn(png).also { it.status = HttpStatusCode.ServiceUnavailable }
        val avatars = ExternalAvatars(ExternalAvatarClient(cdn.engine), cache())

        assertFailsWith<ExternalImageException> { avatars.get(url) }
        // Quem pede de novo logo em seguida (uma mensagem por vez, a tela girando) não leva a outro pedido.
        repeat(5) { assertFailsWith<MediaUnavailableException> { avatars.get(url) } }
        assertEquals(1, cdn.requests.size)

        testScheduler.advanceTimeBy(MediaCache.FAILURE_WINDOW + 1.seconds)
        cdn.status = HttpStatusCode.OK
        assertContentEquals(png, avatars.get(url))
        assertEquals(2, cdn.requests.size)
    }

    @Test
    fun falhaDeRedeTambemSeguraOsPedidosDentroDaJanela() = runTest {
        val cdn = Cdn(png).also { it.failure = IOException("sem rede") }
        val avatars = ExternalAvatars(ExternalAvatarClient(cdn.engine), cache())

        assertFailsWith<IOException> { avatars.get(url) }
        assertFailsWith<MediaUnavailableException> { avatars.get(url) }

        assertEquals(1, cdn.requests.size)
    }
}

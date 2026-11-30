package chat.papo.mobile

import chat.papo.mobile.account.ServerUrl
import chat.papo.mobile.chat.EmojiCatalog
import chat.papo.mobile.data.api.ChatApi
import chat.papo.mobile.data.api.EmojiDto
import chat.papo.mobile.data.api.MemoryCookieStore
import chat.papo.mobile.data.api.PapoClient
import chat.papo.mobile.data.db.account.AccountDb
import chat.papo.mobile.data.db.account.MetaQueries
import chat.papo.mobile.data.ws.WsEvent
import chat.papo.mobile.media.MediaCache
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * `insert` e `remove` do [EmojiCatalog]: o emoji que esta conta cria ou exclui aparece ou some na hora, também quando uma carga
 * que já estava lendo o servidor termina depois. O motor HTTP falso responde em outra thread: cada teste espera por um estado.
 */
class EmojiCatalogChangesTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun close() = scope.cancel()

    /** Os emojis que o servidor lista agora, como (id, nome). */
    private val server = CopyOnWriteArrayList<Pair<String, String>>()

    /** Enquanto houver um portão, `GET /emojis` espera ele abrir: a carga fica em andamento. */
    private val gate = AtomicReference<CompletableDeferred<Unit>?>(null)

    /** O `order` de cada `GET /emojis` recebido: `asc` é a leitura inteira, `desc` a dos mais novos depois de um `emoji_created`. */
    private val orders = CopyOnWriteArrayList<String?>()

    /** Com um erro aqui, `GET /emojis` responde com ele. */
    @Volatile private var failure: HttpStatusCode? = null

    private val engine = MockEngine { request ->
        orders += request.url.parameters["order"]
        gate.get()?.await()
        val status = failure
        if (status != null) {
            return@MockEngine respond("""{"title":"erro","status":${status.value}}""", status, headersOf(HttpHeaders.ContentType, "application/problem+json"))
        }
        val items = server.joinToString(",") { (id, name) -> """{"id":"$id","name":"$name","format":"PNG","image_blob":"AQID","created_by":"u1","created_at":"2026-01-01T00:00:00Z"}""" }
        respond("""{"emojis":[$items],"has_more":false}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
    }

    private val meta: MetaQueries = AccountDb(TestResources.driver()).metaQueries

    private val media: MediaCache

    private val catalog: EmojiCatalog

    init {
        val resources = TestResources.inMemory(Dispatchers.IO)
        media = resources.media
        val api = ChatApi(PapoClient(engine, ServerUrl("https://papo.test"), MemoryCookieStore("jwt")))
        catalog = EmojiCatalog(api, media, meta, scope, Dispatchers.IO, pageInterval = 0.milliseconds)
    }

    private fun dto(id: String, name: String, blob: String? = "AQID") = EmojiDto(id, name, "PNG", blob, createdBy = "u1", createdAt = "2026-01-02T00:00:00Z")

    private suspend fun await(until: (chat.papo.mobile.chat.ServerEmojis) -> Boolean) = withTimeout(10.seconds) { catalog.state.first(until) }

    /** A carga publica o estado completo e só depois grava o cache: quem confere o cache espera a gravação, não o estado. */
    private suspend fun awaitCached(expected: Set<String>) = withTimeout(10.seconds) {
        while (EmojiCatalog.cachedMediaKeys(meta).toSet() != expected) delay(10)
    }

    private suspend fun loaded() {
        catalog.start()
        await { it.complete }
    }

    /**
     * Começa uma carga nova (com o portão fechado, ela fica no ar). A anterior pode estar acabando de fechar, e então o pedido é
     * ignorado: repete até a carga começar.
     */
    private suspend fun startForced() = withTimeout(10.seconds) {
        while (!catalog.state.value.loading) {
            catalog.start(force = true)
            delay(5)
        }
    }

    @Test
    fun insertPoeOEmojiNaListaEmOrdemEGuardaAImagemDoServidor() = runBlocking {
        server += "e1" to "zeta"
        loaded()

        catalog.insert(dto("e2", "alfa"))

        val state = catalog.state.value
        assertEquals(listOf("alfa", "zeta"), state.list.map { it.name })
        assertEquals("e2", state.idByName["alfa"])
        assertEquals("u1", state.byId["e2"]?.createdBy)
        assertContentEquals(byteArrayOf(1, 2, 3), media.peek(EmojiCatalog.mediaKey("e2")))
    }

    @Test
    fun insertSemImagemNoEmojiUsaOQueFoiEnviado() = runBlocking {
        loaded()

        catalog.insert(dto("e2", "alfa", blob = null), image = byteArrayOf(9, 8, 7))

        assertContentEquals(byteArrayOf(9, 8, 7), media.peek(EmojiCatalog.mediaKey("e2")))
    }

    @Test
    fun insertSemImagemAlgumaDeixaOEmojiNaListaSemImagem() = runBlocking {
        loaded()

        catalog.insert(dto("e2", "alfa", blob = null))

        assertEquals(listOf("alfa"), catalog.state.value.list.map { it.name })
        assertNull(media.peek(EmojiCatalog.mediaKey("e2")))
    }

    @Test
    fun insertDoMesmoIdDuasVezesNaoDuplica() = runBlocking {
        loaded()

        catalog.insert(dto("e2", "alfa"))
        catalog.insert(dto("e2", "alfa"))

        assertEquals(1, catalog.state.value.list.size)
    }

    @Test
    fun insertDepoisDeUmaListaCompletaGuardaNoCacheDaConta() = runBlocking {
        server += "e1" to "zeta"
        loaded()

        catalog.insert(dto("e2", "alfa"))

        assertEquals(setOf("emoji/e1", "emoji/e2"), EmojiCatalog.cachedMediaKeys(meta).toSet())
    }

    @Test
    fun removeTiraOEmojiDaListaEApagaAImagem() = runBlocking {
        server += "e1" to "zeta"
        server += "e2" to "alfa"
        loaded()
        assertContentEquals(byteArrayOf(1, 2, 3), media.peek(EmojiCatalog.mediaKey("e2")))

        catalog.remove("e2")

        val state = catalog.state.value
        assertEquals(listOf("zeta"), state.list.map { it.name })
        assertNull(state.idByName["alfa"])
        assertNull(state.byId["e2"])
        assertNull(media.peek(EmojiCatalog.mediaKey("e2")))
        assertEquals(listOf("emoji/e1"), EmojiCatalog.cachedMediaKeys(meta))
    }

    @Test
    fun removeDeIdQueNaoEstaNaListaNaoMudaNada() = runBlocking {
        server += "e1" to "zeta"
        loaded()

        catalog.remove("nao-existe")

        assertEquals(listOf("zeta"), catalog.state.value.list.map { it.name })
    }

    @Test
    fun emojiCriadoComUmaCargaEmAndamentoNaoSomeQuandoElaTermina() = runBlocking {
        server += "e1" to "zeta"
        val open = CompletableDeferred<Unit>()
        gate.set(open)
        catalog.start()
        await { it.loading }

        // O servidor ainda não tinha o emoji quando a carga pediu a lista.
        catalog.insert(dto("e2", "alfa"))
        assertEquals(listOf("alfa"), catalog.state.value.list.map { it.name })
        open.complete(Unit)
        val done = await { it.complete }

        assertEquals(listOf("alfa", "zeta"), done.list.map { it.name })
        awaitCached(setOf("emoji/e1", "emoji/e2"))
        assertEquals(setOf("emoji/e1", "emoji/e2"), EmojiCatalog.cachedMediaKeys(meta).toSet())
    }

    @Test
    fun emojiExcluidoComUmaCargaEmAndamentoNaoVoltaQuandoElaTermina() = runBlocking {
        server += "e1" to "zeta"
        server += "e2" to "alfa"
        loaded()
        val open = CompletableDeferred<Unit>()
        gate.set(open)
        startForced()

        // A resposta da lista que está no ar ainda traz o emoji excluído.
        catalog.remove("e2")
        open.complete(Unit)
        val done = await { it.complete && !it.loading }

        assertEquals(listOf("zeta"), done.list.map { it.name })
    }

    @Test
    fun cargaIniciadaDepoisDoInsertConfiaNoServidor() = runBlocking {
        server += "e1" to "zeta"
        loaded()
        catalog.insert(dto("e2", "alfa"))
        // O emoji sumiu do servidor (excluído por outro administrador): a nova carga é a verdade, não o que foi inserido aqui.
        val open = CompletableDeferred<Unit>()
        gate.set(open)
        startForced()
        open.complete(Unit)
        val done = await { it.complete && !it.loading }

        assertEquals(listOf("zeta"), done.list.map { it.name })
    }

    @Test
    fun insertDuranteAPrimeiraLeituraApareceNaListaParcial() = runBlocking {
        val open = CompletableDeferred<Unit>()
        gate.set(open)
        catalog.start()
        await { it.loading }

        catalog.insert(dto("e1", "alfa"))
        val state = catalog.state.value

        assertEquals(listOf("alfa"), state.list.map { it.name })
        assertTrue(state.loading)
        open.complete(Unit)
        // Terminada a leitura, o emoji inserido continua na lista que veio do servidor vazia.
        assertEquals(listOf("alfa"), await { it.complete }.list.map { it.name })
    }

    // emoji_created

    @Test
    fun emojiAnunciadoEntraEmOrdemEBuscaAImagemSoDeQuemEstaNaLista() = runBlocking {
        server += "e1" to "zeta"
        loaded()
        server += "e2" to "alfa"
        server += "e3" to "outro" // está no servidor, mas nenhum evento o anunciou: a lista não o conhece

        catalog.onCreated(dto("e2", "alfa", blob = null))

        assertEquals(listOf("alfa", "zeta"), catalog.state.value.list.map { it.name })
        assertEquals("e2", catalog.state.value.idByName["alfa"])
        assertContentEquals(byteArrayOf(1, 2, 3), catalog.imageBytes("e2"))
        assertNull(media.peek(EmojiCatalog.mediaKey("e3")))
        assertEquals(listOf("asc", "desc"), orders.toList())
    }

    @Test
    fun emojiAnunciadoQueJaEstaNaListaNaoDuplicaNemPedeAImagem() = runBlocking {
        server += "e1" to "zeta"
        server += "e2" to "alfa"
        loaded()

        catalog.onCreated(dto("e2", "alfa", blob = null))

        assertEquals(listOf("alfa", "zeta"), catalog.state.value.list.map { it.name })
        assertContentEquals(byteArrayOf(1, 2, 3), catalog.imageBytes("e2"))
        assertEquals(listOf("asc"), orders.toList())
    }

    @Test
    fun emojiAnunciadoQueOAdminJaInseriuNaoDuplicaENaoPedeAImagem() = runBlocking {
        loaded()
        catalog.insert(dto("e2", "alfa", blob = null), image = byteArrayOf(9, 8, 7))

        catalog.onCreated(dto("e2", "alfa", blob = null))

        assertEquals(listOf("alfa"), catalog.state.value.list.map { it.name })
        assertContentEquals(byteArrayOf(9, 8, 7), catalog.imageBytes("e2"))
        assertEquals(listOf("asc"), orders.toList())
    }

    @Test
    fun emojiAnunciadoComUmaCargaEmAndamentoNaoSomeQuandoElaTermina() = runBlocking {
        server += "e1" to "zeta"
        val open = CompletableDeferred<Unit>()
        gate.set(open)
        catalog.start()
        await { it.loading }

        // O servidor ainda não tinha o emoji quando a carga pediu a lista.
        catalog.onCreated(dto("e2", "alfa", blob = null))
        assertEquals(listOf("alfa"), catalog.state.value.list.map { it.name })
        open.complete(Unit)
        val done = await { it.complete }

        assertEquals(listOf("alfa", "zeta"), done.list.map { it.name })
        awaitCached(setOf("emoji/e1", "emoji/e2"))
    }

    @Test
    fun emojiAnunciadoAntesDeQualquerLeituraEsperaAPrimeiraLeitura() = runBlocking {
        catalog.onCreated(dto("e1", "alfa", blob = null))

        assertTrue(catalog.state.value.list.isEmpty())
        assertTrue(orders.isEmpty())
        server += "e1" to "alfa"
        loaded()
        assertEquals(listOf("alfa"), catalog.state.value.list.map { it.name })
    }

    @Test
    fun emojiAnunciadoAntesDeQualquerLeituraEntraNaListaGuardadaDaConta() = runBlocking {
        meta.put(EmojiCatalog.CACHE_KEY, """[{"id":"e1","name":"zeta","format":"PNG"}]""")

        catalog.onCreated(dto("e2", "alfa", blob = null))

        val state = catalog.state.value
        assertEquals(listOf("alfa", "zeta"), state.list.map { it.name })
        assertTrue(state.complete)
        assertEquals(setOf("emoji/e1", "emoji/e2"), EmojiCatalog.cachedMediaKeys(meta).toSet())
    }

    @Test
    fun emojiAnunciadoSemIdOuSemNomeEDescartado() = runBlocking {
        server += "e1" to "zeta"
        loaded()

        catalog.onCreated(dto("", "alfa", blob = null))
        catalog.onCreated(dto("e2", "", blob = null))
        catalog.onCreated(dto("e3", "  ", blob = null))

        assertEquals(listOf("zeta"), catalog.state.value.list.map { it.name })
        assertEquals(listOf("asc"), orders.toList())
    }

    @Test
    fun falhaAoLerAImagemDeixaOEmojiNaListaSemImagem() = runBlocking {
        server += "e1" to "zeta"
        loaded()
        failure = HttpStatusCode.NotFound

        catalog.onCreated(dto("e2", "alfa", blob = null))

        assertEquals(listOf("alfa", "zeta"), catalog.state.value.list.map { it.name })
        assertNull(catalog.imageBytes("e2"))
        assertEquals(listOf("asc", "desc"), orders.toList())
    }

    @Test
    fun followInsereOsEmojiCriadosEIgnoraOsOutrosEventos() = runBlocking {
        server += "e1" to "zeta"
        loaded()
        server += "e2" to "alfa"
        val events = MutableSharedFlow<WsEvent>()
        catalog.follow(events)
        withTimeout(10.seconds) { events.subscriptionCount.first { it > 0 } }

        events.emit(WsEvent.Typing("c1", "u2"))
        assertEquals(listOf("zeta"), catalog.state.value.list.map { it.name })
        events.emit(WsEvent.EmojiCreated(dto("e2", "alfa", blob = null)))
        await { "e2" in it.byId }

        assertEquals(listOf("alfa", "zeta"), catalog.state.value.list.map { it.name })
        assertContentEquals(byteArrayOf(1, 2, 3), catalog.imageBytes("e2"))
    }
}

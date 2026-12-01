package chat.papo.mobile

import chat.papo.mobile.chat.AvatarFreshness
import chat.papo.mobile.chat.avatarMediaName
import chat.papo.mobile.data.db.account.AccountDb
import chat.papo.mobile.data.ws.WsEvent
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

/** Quando um avatar é pedido de novo ao servidor, e que a foto à vista não se perde por isso. */
@OptIn(ExperimentalCoroutinesApi::class)
class AvatarRefreshTest {
    private sealed interface Reply {
        class Picture(val bytes: ByteArray) : Reply

        data object NoPicture : Reply

        data object Broken : Reply
    }

    @Volatile private var reply: Reply = Reply.Picture(OLD)
    private val avatarRequests = AtomicInteger()

    private val engine = MockEngine { request ->
        val path = request.url.encodedPath
        fun json(text: String, status: HttpStatusCode = HttpStatusCode.OK) =
            respond(text, status, headersOf(HttpHeaders.ContentType, "application/json"))
        when (path) {
            "/users" -> json("""{"users":[{"id":"u1","username":"ana"},{"id":"u2","username":"bia"}],"has_more":false}""")
            "/channels" -> json("""{"channels":[]}""")
            "/dms" -> json("""{"dms":[]}""")
            "/users/u2/profile" -> {
                val blob = (reply as? Reply.Picture)?.bytes?.let { java.util.Base64.getEncoder().encodeToString(it) }
                json("""{"id":"u2","username":"bia"${blob?.let { ""","avatar_blob":"$it"""" } ?: ""}}""")
            }
            "/users/u2/avatar" -> {
                avatarRequests.incrementAndGet()
                when (val now = reply) {
                    is Reply.Picture -> respond(now.bytes, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "image/png"))
                    Reply.NoPicture -> json("""{"type":"t","title":"Não encontrado","status":404}""", HttpStatusCode.NotFound)
                    Reply.Broken -> json("""{"type":"t","title":"Erro","status":500}""", HttpStatusCode.InternalServerError)
                }
            }
            else -> respond("", HttpStatusCode.NoContent)
        }
    }

    private suspend fun TestScope.session() = TestResources.session(engine, this).also {
        it.chat.sync()
        runCurrent()
    }

    private fun chat.papo.mobile.account.AccountSession.version() = chat.users.value.getValue("u2").avatarVersion

    @Test
    fun quemNaoTemFotoNaoEPerguntadoDeNovoAteOAvisoDeFotoNova() = runTest {
        val session = session()
        reply = Reply.NoPicture

        assertNull(session.fetchAvatar("u2"))
        assertNull(session.fetchAvatar("u2"))
        assertEquals(1, avatarRequests.get(), "a segunda vez, na mesma hora, não pergunta")

        // O avatar_update sobe a versão, e o registro da versão anterior não vale mais.
        reply = Reply.Picture(NEW)
        session.chat.handle(WsEvent.AvatarUpdated("u2"))
        runCurrent()
        assertContentEquals(NEW, session.fetchAvatar("u2"))
        assertEquals(2, avatarRequests.get())
    }

    @Test
    fun conferenciaComAMesmaFotoNaoTrocaNadaENaoPerguntaDeNovo() = runTest {
        val session = session()
        val version = session.version()
        session.media.put(avatarMediaName("u2", version), OLD)

        session.revalidateAvatar("u2")
        TestResources.settle(this) { avatarRequests.get() == 1 }
        runCurrent()
        assertEquals(version, session.version())

        session.revalidateAvatar("u2")
        runCurrent()
        assertEquals(1, avatarRequests.get(), "conferida há pouco: nada é pedido")
    }

    @Test
    fun conferenciaComFotoNovaGuardaANovaAntesDeSubirAVersao() = runTest {
        val session = session()
        val version = session.version()
        session.media.put(avatarMediaName("u2", version), OLD)
        reply = Reply.Picture(NEW)

        session.revalidateAvatar("u2")
        TestResources.settle(this) { session.version() == version + 1 }

        assertContentEquals(NEW, session.media.peek(avatarMediaName("u2", version + 1)))
        // A nova versão já está conferida: mostrá-la não pede nada.
        session.revalidateAvatar("u2")
        runCurrent()
        assertEquals(1, avatarRequests.get())
    }

    @Test
    fun conferenciaDeQuemTirouAFotoVoltaAsIniciais() = runTest {
        val session = session()
        val version = session.version()
        session.media.put(avatarMediaName("u2", version), OLD)
        reply = Reply.NoPicture

        session.revalidateAvatar("u2")
        TestResources.settle(this) { session.version() == version + 1 }

        assertNull(session.media.peek(avatarMediaName("u2", version + 1)))
        assertNull(session.fetchAvatar("u2"), "sem foto, e sem perguntar de novo")
        assertEquals(1, avatarRequests.get())
    }

    @Test
    fun conferenciaQueFalhaDeixaAFotoENaoInsisteNaHora() = runTest {
        val session = session()
        val version = session.version()
        session.media.put(avatarMediaName("u2", version), OLD)
        reply = Reply.Broken

        session.revalidateAvatar("u2")
        TestResources.settle(this) { avatarRequests.get() == 1 }
        runCurrent()
        assertEquals(version, session.version())
        assertContentEquals(OLD, session.media.peek(avatarMediaName("u2", version)))

        session.revalidateAvatar("u2")
        runCurrent()
        assertEquals(1, avatarRequests.get(), "depois de falhar, espera antes de tentar de novo")
    }

    @Test
    fun abrirOPerfilConfereAFotoMesmoDentroDaHora() = runTest {
        val session = session()
        val version = session.version()
        session.media.put(avatarMediaName("u2", version), OLD)
        session.avatarFreshness.note("u2", version, none = false)

        // A mesma foto no perfil: nada muda.
        session.profiles.get("u2")
        runCurrent()
        assertEquals(version, session.version())

        // Outra foto no perfil: ela entra no cache com a próxima versão antes de a versão subir.
        reply = Reply.Picture(NEW)
        session.profiles.get("u2", refresh = true)
        TestResources.settle(this) { session.version() == version + 1 }
        assertContentEquals(NEW, session.media.peek(avatarMediaName("u2", version + 1)))
        assertEquals(0, avatarRequests.get(), "a foto veio no perfil, sem outro pedido")
    }

    @Test
    fun perfilSemFotoNaoDizNadaDoAvatar() = runTest {
        val session = session()
        val version = session.version()
        session.media.put(avatarMediaName("u2", version), OLD)
        reply = Reply.NoPicture

        session.profiles.get("u2")
        runCurrent()

        assertEquals(version, session.version())
        assertContentEquals(OLD, session.media.peek(avatarMediaName("u2", version)))
    }

    @Test
    fun registroValeUmaHoraSoParaAMesmaVersaoEVoltaDoBanco() = runTest {
        val meta = AccountDb(TestResources.driver()).metaQueries
        var now = 1_000_000L
        val dispatcher = StandardTestDispatcher(testScheduler)
        val freshness = AvatarFreshness(meta, backgroundScope, dispatcher) { now }

        assertNull(freshness.recent("u2", 3))
        freshness.note("u2", 3, none = true)
        assertEquals(true, freshness.recent("u2", 3)?.none)
        assertNull(freshness.recent("u2", 4), "outra versão: o aviso de foto nova passa na frente")

        now += AvatarFreshness.MAX_AGE.inWholeMilliseconds - 1
        assertNotNull(freshness.recent("u2", 3))
        now += 1
        assertNull(freshness.recent("u2", 3), "uma hora depois, confere de novo")
        assertEquals(1.hours, AvatarFreshness.MAX_AGE)

        now -= 2.hours.inWholeMilliseconds
        freshness.note("u2", 3, none = false)
        now -= 1.milliseconds.inWholeMilliseconds
        assertNull(freshness.recent("u2", 3), "o relógio voltou para antes do registro")

        now += 1
        freshness.flush()
        runCurrent()
        val reopened = AvatarFreshness(meta, backgroundScope, dispatcher) { now }
        assertEquals(false, reopened.recent("u2", 3)?.none)
    }

    @Test
    fun valorEstragadoNoBancoContaComoNadaConferido() {
        assertEquals(emptyMap(), AvatarFreshness.decode("{isto não é json"))
        assertEquals(emptyMap(), AvatarFreshness.decode(null))
    }

    private companion object {
        val OLD = byteArrayOf(1, 2, 3)
        val NEW = byteArrayOf(4, 5, 6)
    }
}

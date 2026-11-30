package chat.papo.mobile

import chat.papo.mobile.core.ProjectRepository
import chat.papo.mobile.security.AppPrefs
import chat.papo.mobile.update.UpdateCheck
import chat.papo.mobile.update.UpdateOutcome
import chat.papo.mobile.update.trustedReleaseUrl
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val releasePage = "${ProjectRepository.RELEASES_URL}/tag/v0.11.0"
private val hour = 60L * 60 * 1000

private fun MockRequestHandleScope.release(tag: String, url: String? = releasePage, etag: String? = "\"e1\"") = respond(
    content = buildString {
        append("""{"id":1,"name":"Papo","draft":false,"prerelease":false,"tag_name":"$tag",""")
        if (url != null) append(""""html_url":"$url",""")
        append(""""body":"notas","assets":[]}""")
    },
    status = HttpStatusCode.OK,
    headers = buildList {
        add(HttpHeaders.ContentType to listOf("application/json"))
        if (etag != null) add(HttpHeaders.ETag to listOf(etag))
    }.let { headersOf(*it.toTypedArray()) },
)

/** O aviso de nova versão contra um GitHub falso: o motor responde numa thread própria, então espera-se o fim da consulta (o `Job`). */
class UpdateCheckTest {
    private class FakePrefs : AppPrefs {
        val map = mutableMapOf<String, String>()
        override fun getString(key: String) = map[key]
        override fun putString(key: String, value: String?) {
            if (value == null) map.remove(key) else map[key] = value
        }
    }

    private class Fixture(val installed: String = "0.10.5", val prefs: FakePrefs = FakePrefs()) {
        @Volatile var now = 1_700_000_000_000L
        val requests = CopyOnWriteArrayList<HttpRequestData>()

        @Volatile var reply: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = { release("v0.11.0") }
        val engine = MockEngine { request ->
            requests += request
            reply(request)
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val updates = UpdateCheck(engine, prefs, installed, scope, Dispatchers.Default, nowMillis = { now })
        val state get() = updates.state.value

        fun close() {
            updates.close()
            scope.cancel()
            engine.close()
        }
    }

    private fun test(installed: String = "0.10.5", prefs: FakePrefs = FakePrefs(), block: suspend Fixture.() -> Unit) = runTest {
        val fixture = Fixture(installed, prefs)
        try {
            fixture.block()
        } finally {
            fixture.close()
        }
    }

    @Test
    fun versaoMaisNovaApareceNaFaixaENoPonto() = test {
        updates.onForeground().join()

        assertEquals("0.11.0", state.update?.version)
        assertEquals(releasePage, state.update?.url)
        assertEquals(state.update, state.banner)
        assertTrue(state.showDot)
        assertEquals(UpdateOutcome.Newer, state.outcome)
        assertFalse(state.checking)
    }

    @Test
    fun oPedidoVaiSoAoGitHubSemNadaDeConta() = test {
        updates.onForeground().join()

        val request = requests.single()
        assertEquals(HttpMethod.Get, request.method)
        assertEquals(ProjectRepository.LATEST_RELEASE_API, request.url.toString())
        assertEquals("Papo-Mobile/0.10.5", request.headers[HttpHeaders.UserAgent])
        assertNull(request.headers[HttpHeaders.Cookie])
        assertNull(request.headers[HttpHeaders.Authorization])
        assertNull(request.headers[HttpHeaders.IfNoneMatch])
    }

    @Test
    fun mesmaVersaoNaoAvisa() = test("0.11.0") {
        updates.onForeground().join()

        assertNull(state.update)
        assertNull(state.banner)
        assertFalse(state.showDot)
        assertEquals(UpdateOutcome.UpToDate, state.outcome)
    }

    @Test
    fun versaoMenorQueAInstaladaNaoAvisa() = test("0.12.0") {
        updates.onForeground().join()

        assertNull(state.update)
        assertEquals(UpdateOutcome.UpToDate, state.outcome)
    }

    @Test
    fun quemTemUmBetaEAvisadoDaFinalDoMesmoNumero() = test("0.11.0-beta.2") {
        updates.onForeground().join()

        assertEquals("0.11.0", state.update?.version)
    }

    @Test
    fun tagDeBetaEIgnorada() = test {
        reply = { release("v0.12.0-beta.1") }
        updates.onForeground().join()

        assertNull(state.update)
        assertEquals(UpdateOutcome.UpToDate, state.outcome)
    }

    @Test
    fun tagForaDoFormatoEIgnoradaENaoQuebraAConsulta() = test {
        reply = { release("nightly") }
        updates.onForeground().join()

        assertNull(state.update)
        assertEquals(UpdateOutcome.UpToDate, state.outcome)
    }

    @Test
    fun semVersaoInstaladaNaoPergunta() = test(installed = "") {
        updates.onForeground().join()
        updates.checkNow().join()

        assertEquals(0, requests.size)
        assertNull(state.update)
    }

    @Test
    fun naoModificadoMantemOQueSeSabiaEEnviaOETag() = test {
        updates.onForeground().join()
        now += 25 * hour
        reply = { respond("", HttpStatusCode.NotModified) }
        updates.onForeground().join()

        assertEquals(2, requests.size)
        assertEquals("\"e1\"", requests[1].headers[HttpHeaders.IfNoneMatch])
        assertEquals("0.11.0", state.update?.version)
        assertEquals(releasePage, state.update?.url)
        assertEquals(UpdateOutcome.Newer, state.outcome)
        // O ETag continua o mesmo: a próxima consulta o reenvia.
        now += 25 * hour
        updates.onForeground().join()
        assertEquals("\"e1\"", requests[2].headers[HttpHeaders.IfNoneMatch])
    }

    @Test
    fun naoModificadoDeQuemJaEstaEmDiaContinuaEmDia() = test("0.11.0") {
        updates.onForeground().join()
        now += 25 * hour
        reply = { respond("", HttpStatusCode.NotModified) }
        updates.onForeground().join()

        assertNull(state.update)
        assertEquals(UpdateOutcome.UpToDate, state.outcome)
    }

    @Test
    fun respostaSemETagApagaOQueEstavaGuardado() = test {
        updates.onForeground().join()
        now += 25 * hour
        reply = { release("v0.11.0", etag = null) }
        updates.onForeground().join()
        now += 25 * hour
        updates.onForeground().join()

        assertNull(requests[2].headers[HttpHeaders.IfNoneMatch])
    }

    @Test
    fun etagGrandeDemaisNaoEReenviado() = test {
        reply = { release("v0.11.0", etag = "\"" + "a".repeat(250) + "\"") }
        updates.onForeground().join()
        now += 25 * hour
        updates.onForeground().join()

        assertNull(requests[1].headers[HttpHeaders.IfNoneMatch])
    }

    @Test
    fun falhasNaoRepetemEMantemOQueSeSabia() {
        val failures: List<suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData> = listOf(
            { respondError(HttpStatusCode.Forbidden) },
            { respondError(HttpStatusCode.TooManyRequests) },
            { respondError(HttpStatusCode.InternalServerError) },
            { respond("", HttpStatusCode.Found) },
            { throw IOException("sem rede") },
            { respond("isto não é json", HttpStatusCode.OK) },
            { respond("""{"html_url":"$releasePage"}""", HttpStatusCode.OK) },
        )
        for (failure in failures) test {
            updates.onForeground().join()
            now += 25 * hour
            reply = failure
            updates.onForeground().join()

            assertEquals(2, requests.size, "uma tentativa por janela, sem repetir")
            assertEquals(UpdateOutcome.Failed, state.outcome)
            assertEquals("0.11.0", state.update?.version, "o que se sabia continua")
            assertFalse(state.checking)
            // A falha também gasta a janela: abrir o app de novo logo depois não pergunta outra vez.
            updates.onForeground().join()
            assertEquals(2, requests.size)
        }
    }

    @Test
    fun respostaComCorpoMaiorQueOTetoEFalhaSemLerTudo() = test {
        reply = {
            respond(
                """{"tag_name":"v0.11.0","body":"${"x".repeat(1_100_000)}"}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        updates.onForeground().join()

        assertEquals(UpdateOutcome.Failed, state.outcome)
        assertNull(state.update)
    }

    @Test
    fun respostaQueDeclaraCorpoMaiorQueOTetoEFalha() = test {
        reply = {
            respond(
                """{"tag_name":"v0.11.0"}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentLength to listOf("5000000")),
            )
        }
        updates.onForeground().join()

        assertEquals(UpdateOutcome.Failed, state.outcome)
        assertNull(state.update)
    }

    @Test
    fun dentroDeUmaHoraNaoPerguntaDeNovoEDepoisPergunta() = test {
        updates.onForeground().join()
        now += hour - 1
        updates.onForeground().join()
        assertEquals(1, requests.size)

        now += 1
        updates.onForeground().join()
        assertEquals(2, requests.size)
    }

    @Test
    fun appAbertoDoZeroTambemRespeitaAJanelaDeUmaHora() = test {
        updates.onOpened().join()
        assertEquals(1, requests.size)
        // Abrir de novo, ou voltar do segundo plano, dentro da hora não pergunta outra vez.
        now += hour - 1
        updates.onOpened().join()
        updates.onForeground().join()
        assertEquals(1, requests.size)

        now += 1
        updates.onOpened().join()
        assertEquals(2, requests.size)
        // A abertura conta como consulta: a volta do segundo plano logo depois espera a janela.
        updates.onForeground().join()
        assertEquals(2, requests.size)
    }

    @Test
    fun appAbertoDoZeroMostraDeNovoAFaixaFechada() = test {
        updates.onForeground().join()
        updates.dismiss()
        assertNull(state.banner)

        updates.onOpened().join()

        assertEquals("0.11.0", state.banner?.version)
    }

    @Test
    fun appAbertoDoZeroComOAvisoDesligadoNaoPergunta() = test {
        updates.setEnabled(false)

        updates.onOpened().join()

        assertEquals(0, requests.size)
        assertNull(state.banner)
    }

    @Test
    fun relogioQueVoltouParaAntesDaUltimaConsultaPergunta() = test {
        updates.onForeground().join()
        now -= 5 * hour
        updates.onForeground().join()

        assertEquals(2, requests.size)
    }

    @Test
    fun aJanelaSobreviveAoReinicioDoApp() {
        val prefs = FakePrefs()
        test(prefs = prefs) { updates.onForeground().join() }
        test(prefs = prefs) {
            now += hour / 2
            // Outra instância sobre as mesmas preferências: sabe da versão e da janela, sem pedir nada.
            assertEquals("0.11.0", state.update?.version)
            updates.onForeground().join()
            assertEquals(0, requests.size)
        }
    }

    @Test
    fun desligadoNaoFazNenhumPedido() = test {
        updates.setEnabled(false)
        updates.onForeground().join()
        updates.checkNow().join()

        assertEquals(0, requests.size)
        assertFalse(state.enabled)
    }

    @Test
    fun desligarEscondeAFaixaEOPontoMasGuardaOQueSeSabia() = test {
        updates.onForeground().join()
        updates.setEnabled(false)

        assertNull(state.banner)
        assertFalse(state.showDot)
        assertEquals("0.11.0", state.update?.version)

        updates.setEnabled(true)
        assertNotNull(state.banner)
        assertTrue(state.showDot)
    }

    @Test
    fun ligadoPorPadraoEGuardadoNasPreferencias() {
        val prefs = FakePrefs()
        test(prefs = prefs) {
            assertTrue(state.enabled)
            updates.setEnabled(false)
        }
        test(prefs = prefs) { assertFalse(state.enabled) }
    }

    @Test
    fun verificarAgoraIgnoraAJanelaEFazUmPedidoSo() = test {
        updates.onForeground().join()
        updates.checkNow().join()

        assertEquals(2, requests.size)
    }

    @Test
    fun verificarAgoraDuasVezesJuntasFazUmPedidoSo() = test {
        val gate = CompletableDeferred<Unit>()
        reply = {
            gate.await()
            release("v0.11.0")
        }
        val first = updates.checkNow()
        TestResources.waitUntil { requests.size == 1 && state.checking }
        updates.checkNow().join()
        updates.onForeground().join()
        assertEquals(1, requests.size)

        gate.complete(Unit)
        first.join()
        assertEquals(1, requests.size)
        assertEquals("0.11.0", state.update?.version)
    }

    @Test
    fun consultaCanceladaLiberaAVezParaAProxima() = test {
        val gate = CompletableDeferred<Unit>()
        reply = {
            gate.await()
            release("v0.11.0")
        }
        val job = updates.checkNow()
        TestResources.waitUntil { requests.size == 1 && state.checking }
        job.cancelAndJoin()

        assertFalse(state.checking)
        assertNull(state.update)

        reply = { release("v0.11.0") }
        updates.checkNow().join()
        assertEquals(2, requests.size)
        assertEquals("0.11.0", state.update?.version)
    }

    @Test
    fun dispensarEscondeSoAQuelaVersao() = test {
        updates.onForeground().join()
        updates.dismiss()

        assertNull(state.banner)
        assertFalse(state.showDot)
        assertEquals("0.11.0", state.update?.version)
        assertTrue(state.dismissed)

        now += 25 * hour
        reply = { release("v0.11.1", url = "${ProjectRepository.RELEASES_URL}/tag/v0.11.1", etag = "\"e2\"") }
        updates.onForeground().join()

        assertEquals("0.11.1", state.banner?.version)
        assertTrue(state.showDot)
        assertFalse(state.dismissed)
    }

    @Test
    fun dispensarSemVersaoNovaNaoFazNada() = test("0.11.0") {
        updates.onForeground().join()
        updates.dismiss()
        updates.markSeen()

        assertNull(state.update)
        assertFalse(state.dismissed)
        assertFalse(state.seen)
    }

    @Test
    fun dispensarFicaGuardadoDepoisDoReinicio() {
        val prefs = FakePrefs()
        test(prefs = prefs) {
            updates.onForeground().join()
            updates.dismiss()
        }
        test(prefs = prefs) {
            assertEquals("0.11.0", state.update?.version)
            assertNull(state.banner)
        }
    }

    @Test
    fun verAVersaoNaTelaSobreTiraOPontoEMantemAFaixa() = test {
        updates.onForeground().join()
        updates.markSeen()

        assertFalse(state.showDot)
        assertNotNull(state.banner)
    }

    @Test
    fun depoisDeAtualizarOAppNaoAvisaMaisDaQuelaVersao() {
        val prefs = FakePrefs()
        test(prefs = prefs) { updates.onForeground().join() }
        test(installed = "0.11.0", prefs = prefs) { assertNull(state.update) }
    }

    @Test
    fun enderecoQueNaoEDoRepositorioCaiNaPaginaDeReleases() {
        val hostile = listOf(
            "http://github.com/prodesert22/papo-mobile/releases/tag/v0.11.0",
            "https://evil.example/prodesert22/papo-mobile/releases/tag/v0.11.0",
            "https://github.com/outro/papo-mobile/releases/tag/v0.11.0",
            "javascript:alert(1)",
            "https://github.com.evil.example/prodesert22/papo-mobile/releases/tag/v0.11.0",
            "https://github.com@evil.example/prodesert22/papo-mobile/releases/tag/v0.11.0",
        )
        for (url in hostile) test {
            reply = { release("v0.11.0", url = url) }
            updates.onForeground().join()

            assertEquals(ProjectRepository.RELEASES_URL, state.update?.url, url)
        }
    }

    @Test
    fun respostaSemEnderecoUsaAPaginaDeReleases() = test {
        reply = { release("v0.11.0", url = null) }
        updates.onForeground().join()

        assertEquals("0.11.0", state.update?.version)
        assertEquals(ProjectRepository.RELEASES_URL, state.update?.url)
    }

    @Test
    fun soEnderecoHttpsDentroDoRepositorioPassa() {
        val base = ProjectRepository.RELEASES_URL
        assertEquals("$base/tag/v0.11.0", trustedReleaseUrl("$base/tag/v0.11.0"))
        assertEquals("$base/", trustedReleaseUrl("$base/"))
        val refused = listOf(
            null,
            "",
            base,
            "$base/tag/v0.11.0?x=1",
            "$base/tag/v0.11.0#x",
            "$base/tag/../../../evil",
            "$base/tag/./v0.11.0",
            "$base/tag/%2e%2e/%2e%2e/evil",
            "$base/tag/v0.11.0 ",
            " $base/tag/v0.11.0",
            "$base/tag/v0.11.0\n",
            "$base/tag/é",
            "$base/tag/v0.11.0\\..\\x",
            "HTTPS://github.com/${ProjectRepository.OWNER}/${ProjectRepository.NAME}/releases/tag/v0.11.0",
            "https://github.com:443/${ProjectRepository.OWNER}/${ProjectRepository.NAME}/releases/tag/v0.11.0",
            "https://github.com/${ProjectRepository.OWNER}/${ProjectRepository.NAME}-fork/releases/tag/v0.11.0",
            "https://github.com/${ProjectRepository.OWNER}/${ProjectRepository.NAME}/issues/1",
        )
        for (url in refused) assertNull(trustedReleaseUrl(url), url)
    }
}

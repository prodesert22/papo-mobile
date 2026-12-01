package chat.papo.mobile

import chat.papo.mobile.core.ProjectRepository
import chat.papo.mobile.core.crypto.toHex
import chat.papo.mobile.update.AppUpdater
import chat.papo.mobile.update.InstallEvent
import chat.papo.mobile.update.UpdateException
import chat.papo.mobile.update.UpdateInstaller
import chat.papo.mobile.update.UpdateProblem
import chat.papo.mobile.update.UpdateSession
import chat.papo.mobile.update.UpdateStage
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val VERSION = "0.13.0"
private const val BASE = "${ProjectRepository.DOWNLOADS_URL}/v$VERSION"
private const val APK_URL = "$BASE/papo-mobile-$VERSION-arm64-v8a.apk"
private const val FILES = "https://release-assets.githubusercontent.com/papo"

/** O atualizador contra um GitHub e um instalador falsos. O motor responde numa thread própria: espera-se o estado que vem dela. */
class AppUpdaterTest {
    private class FakeSession(override val id: Int, private val owner: FakeInstaller) : UpdateSession {
        val bytes = ByteArrayOutputStream()

        @Volatile var committed = false

        @Volatile var abandoned = false

        override fun write(bytes: ByteArray, length: Int) {
            owner.writeProblem?.let { throw UpdateException(it) }
            this.bytes.write(bytes, 0, length)
        }

        override fun finish(): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray())

        override fun commit() {
            owner.commitProblem?.let { throw UpdateException(it) }
            committed = true
        }

        override fun abandon() {
            abandoned = true
        }
    }

    private class FakeInstaller : UpdateInstaller {
        override val packageName = "chat.papo.mobile"
        override val abis = listOf("arm64-v8a")
        override val events = MutableSharedFlow<InstallEvent>(extraBufferCapacity = 8)
        val sessions = CopyOnWriteArrayList<FakeSession>()
        val confirmations = CopyOnWriteArrayList<Int>()

        @Volatile var trusted = true

        @Volatile var openProblem: UpdateProblem? = null

        @Volatile var writeProblem: UpdateProblem? = null

        @Volatile var commitProblem: UpdateProblem? = null

        override fun isSignedLikeThisApp(data: ByteArray, signature: ByteArray) = trusted && signature.decodeToString() == "assinatura"

        override fun openSession(size: Long): UpdateSession {
            openProblem?.let { throw UpdateException(it) }
            return FakeSession(sessions.size + 1, this).also { sessions += it }
        }

        override fun showConfirmation(sessionId: Int): Boolean = confirmations.add(sessionId)
    }

    private class Fixture {
        val apk = ByteArray(200_000) { (it % 251).toByte() }
        val requests = CopyOnWriteArrayList<HttpRequestData>()
        val installer = FakeInstaller()

        @Volatile var enabled = true

        @Volatile var inCall = false

        @Volatile var onScreen = true

        /** Respostas que um teste troca, por endereço. */
        val replies = mutableMapOf<String, suspend MockRequestHandleScope.() -> HttpResponseData>()

        val engine = MockEngine { request ->
            requests += request
            val url = request.url.toString()
            replies[url]?.let { return@MockEngine it() }
            when {
                url.endsWith("/update.json") -> respond(manifest(url.substringBeforeLast("/update.json").substringAfterLast("/v")))
                url.endsWith("/update.json.sig") -> respond("assinatura")
                url.endsWith(".apk") -> respond(apk, headers = headersOf(HttpHeaders.ContentLength, apk.size.toString()))
                else -> respondError(HttpStatusCode.NotFound)
            }
        }
        val main = Dispatchers.Default.limitedParallelism(1)
        val scope = CoroutineScope(SupervisorJob() + main)
        val updater = AppUpdater(
            engine, installer, installedCode = 120399, scope, Dispatchers.Default,
            enabled = { enabled }, inCall = { inCall }, onScreen = { onScreen },
        )
        val state get() = updater.state.value

        fun manifest(version: String = VERSION, sha256: String = MessageDigest.getInstance("SHA-256").digest(apk).toHex()) =
            """{"package":"chat.papo.mobile","version":"$version","versionCode":130099,
                "apks":{"arm64-v8a":{"size":${apk.size},"sha256":"$sha256"}},"notes":{"pt":["Novidade"]}}"""

        /** Chama o atualizador na thread dele, como a interface faz. */
        suspend fun ui(block: AppUpdater.() -> Unit) = withContext(main) { updater.block() }

        suspend fun awaitStage(stage: UpdateStage) = TestResources.waitUntil { state.stage == stage }

        suspend fun open(version: String = VERSION) {
            ui { open(version) }
            TestResources.waitUntil { state.version == version && state.stage != UpdateStage.Loading }
        }

        suspend fun awaitAbandoned(index: Int = 0) = TestResources.waitUntil { installer.sessions.getOrNull(index)?.abandoned == true }

        fun apkRequests() = requests.count { it.url.toString().endsWith(".apk") }

        fun close() {
            updater.close()
            scope.cancel()
            engine.close()
        }
    }

    private fun test(block: suspend Fixture.() -> Unit) = runTest {
        val fixture = Fixture()
        try {
            // O atualizador só recebe os avisos do sistema depois de passar a escutá-los.
            TestResources.waitUntil { fixture.installer.events.subscriptionCount.value == 1 }
            fixture.block()
        } finally {
            fixture.close()
        }
    }

    @Test
    fun mostraAsNotasConferidasEBaixaSoQuandoAPessoaPede() = test {
        open()

        assertTrue(state.open)
        assertEquals(UpdateStage.Offered, state.stage)
        assertEquals(listOf("Novidade"), state.offer?.notes?.inLanguage("pt"))
        assertEquals(listOf("$BASE/update.json", "$BASE/update.json.sig"), requests.map { it.url.toString() })
        for (request in requests) {
            assertEquals("Papo-Mobile", request.headers[HttpHeaders.UserAgent])
            assertNull(request.headers[HttpHeaders.Cookie])
            assertNull(request.headers[HttpHeaders.Authorization])
        }

        ui { start() }
        awaitStage(UpdateStage.Confirming)

        val session = installer.sessions.single()
        TestResources.waitUntil { session.committed }
        assertContentEquals(apk, session.bytes.toByteArray())
        assertFalse(session.abandoned)
        assertEquals(1, apkRequests())
        assertEquals(0, installer.confirmations.size, "a tela só abre quando o sistema a pede")

        installer.events.emit(InstallEvent.NeedsConfirmation(session.id))
        TestResources.waitUntil { installer.confirmations.toList() == listOf(session.id) }
        // "Instalar" reabre a confirmação que ficou por trás.
        ui { install() }
        assertEquals(listOf(session.id, session.id), installer.confirmations.toList())
    }

    @Test
    fun assinaturaQueNaoConfereNaoMostraNadaNemPedeOApk() = test {
        installer.trusted = false
        open()

        assertEquals(UpdateStage.Failed(UpdateProblem.Untrusted), state.stage)
        assertNull(state.offer)
        ui {
            retry()
            start()
        }
        assertEquals(2, requests.size, "sem nova tentativa nem download")
        assertEquals(0, installer.sessions.size)
    }

    @Test
    fun assinaturaOuManifestoGrandeDemaisERecusado() {
        for (name in listOf("update.json", "update.json.sig")) test {
            replies["$BASE/$name"] = { respond("x".repeat(70_000)) }
            open()
            assertEquals(UpdateStage.Failed(UpdateProblem.Untrusted), state.stage, name)
        }
    }

    @Test
    fun manifestoAssinadoDeOutraVersaoNaoServe() = test {
        replies["$BASE/update.json"] = { respond(manifest(version = "0.12.9")) }
        open()

        assertEquals(UpdateStage.Failed(UpdateProblem.Untrusted), state.stage)
    }

    @Test
    fun releaseSemOsArquivosAvisaETentarDeNovoBuscaOutraVez() = test {
        replies["$BASE/update.json"] = { respondError(HttpStatusCode.NotFound) }
        open()
        assertEquals(UpdateStage.Failed(UpdateProblem.Unavailable), state.stage)

        replies.clear()
        ui { retry() }
        awaitStage(UpdateStage.Offered)
        assertNotNull(state.offer)
    }

    @Test
    fun falhaDeRedeNaoRepeteSozinha() {
        val failures: List<suspend MockRequestHandleScope.() -> HttpResponseData> = listOf(
            { throw IOException("sem rede") },
            { respondError(HttpStatusCode.TooManyRequests) },
            { respondError(HttpStatusCode.InternalServerError) },
            { respond("", HttpStatusCode.Found) },
        )
        for (failure in failures) test {
            replies["$BASE/update.json"] = failure
            open()
            assertEquals(UpdateStage.Failed(UpdateProblem.Network), state.stage)
            assertEquals(1, requests.size)
        }
    }

    @Test
    fun segueORedirecionamentoDoGitHub() = test {
        replies[APK_URL] = { respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "$FILES.apk?sig=a%2Bb")) }
        replies["$FILES.apk?sig=a%2Bb"] = { respond(apk) }
        open()
        ui { start() }
        awaitStage(UpdateStage.Confirming)

        assertEquals("$FILES.apk?sig=a%2Bb", requests.last().url.toString(), "o endereço assinado chega intacto")
        assertContentEquals(apk, installer.sessions.single().bytes.toByteArray())
    }

    @Test
    fun redirecionamentoParaForaDoGitHubNaoESeguido() {
        val targets = listOf("https://evil.example/papo.apk", "http://release-assets.githubusercontent.com/papo.apk", "/papo.apk")
        for (target in targets) test {
            replies[APK_URL] = { respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, target)) }
            open()
            ui { start() }
            awaitStage(UpdateStage.Failed(UpdateProblem.Untrusted))

            assertEquals(APK_URL, requests.last().url.toString(), target)
            assertTrue(installer.sessions.single().abandoned)
            assertFalse(installer.sessions.single().committed)
        }
    }

    @Test
    fun redirecionamentosDemaisParam() = test {
        replies[APK_URL] = { respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, APK_URL)) }
        open()
        ui { start() }
        awaitStage(UpdateStage.Failed(UpdateProblem.Network))

        assertEquals(4, apkRequests(), "o pedido e três redirecionamentos")
    }

    @Test
    fun apkQueNaoEODoManifestoNuncaEInstalado() {
        val other = ByteArray(200_000) { 7 }
        val answers: Map<String, suspend MockRequestHandleScope.() -> HttpResponseData> = mapOf(
            "outro conteúdo" to { respond(other) },
            "menor" to { respond(other.copyOf(1000)) },
            "maior, sem dizer o tamanho" to { respond(other + other) },
            "tamanho declarado diferente" to { respond(other.copyOf(5), headers = headersOf(HttpHeaders.ContentLength, "5")) },
        )
        for ((name, answer) in answers) test {
            replies[APK_URL] = answer
            open()
            ui { start() }
            awaitStage(UpdateStage.Failed(UpdateProblem.Corrupted))

            val session = installer.sessions.single()
            assertTrue(session.abandoned, name)
            assertFalse(session.committed, name)
            assertTrue(session.bytes.size() <= apk.size, "$name: nunca grava além do tamanho do manifesto")

            // Tentar de novo baixa tudo outra vez, numa sessão nova.
            replies.clear()
            ui { retry() }
            awaitStage(UpdateStage.Confirming)
            TestResources.waitUntil { installer.sessions[1].committed }
        }
    }

    @Test
    fun cancelarDescartaASessaoEDeixaBaixarDeNovo() = test {
        val body = ByteChannel(autoFlush = true)
        replies[APK_URL] = { respond(body) }
        open()
        ui { start() }
        body.writeFully(apk, 0, 100_000)
        TestResources.waitUntil { (state.stage as? UpdateStage.Downloading)?.percent == 50 }
        // Um toque fora do popup não o fecha no meio do download.
        ui { dismiss() }
        assertTrue(state.open)

        ui { cancel() }
        assertEquals(UpdateStage.Offered, state.stage)
        awaitAbandoned()
        assertFalse(installer.sessions.single().committed)

        replies.clear()
        ui { start() }
        awaitStage(UpdateStage.Confirming)
        TestResources.waitUntil { installer.sessions[1].committed }
        assertEquals(2, installer.sessions.size)
    }

    @Test
    fun semEspacoAvisaEDescartaASessao() {
        test {
            installer.openProblem = UpdateProblem.Storage
            open()
            ui { start() }
            awaitStage(UpdateStage.Failed(UpdateProblem.Storage))
            assertEquals(0, apkRequests(), "sem sessão não há o que baixar")
        }
        test {
            installer.writeProblem = UpdateProblem.Storage
            open()
            ui { start() }
            awaitStage(UpdateStage.Failed(UpdateProblem.Storage))
            assertTrue(installer.sessions.single().abandoned)
        }
    }

    @Test
    fun numaChamadaNaoBaixaNemInstala() = test {
        open()
        inCall = true
        ui { start() }
        assertEquals(UpdateStage.Offered, state.stage)
        assertEquals(0, installer.sessions.size)

        // A chamada que começa no meio do download deixa o APK pronto, sem instalar.
        inCall = false
        val body = ByteChannel(autoFlush = true)
        replies[APK_URL] = { respond(body) }
        ui { start() }
        TestResources.waitUntil { installer.sessions.size == 1 }
        inCall = true
        body.writeFully(apk)
        body.flushAndClose()
        awaitStage(UpdateStage.Ready)
        ui { install() }
        assertEquals(UpdateStage.Ready, state.stage)
        assertFalse(installer.sessions.single().committed)

        inCall = false
        ui { install() }
        awaitStage(UpdateStage.Confirming)
        TestResources.waitUntil { installer.sessions.single().committed }
    }

    @Test
    fun foraDaTelaEsperaAPessoaVoltarParaInstalar() = test {
        open()
        onScreen = false
        ui { start() }
        awaitStage(UpdateStage.Ready)
        assertFalse(installer.sessions.single().committed)
        // Fechar o popup não perde o que foi baixado.
        ui { dismiss() }
        ui { open(VERSION) }
        assertEquals(UpdateStage.Ready, state.stage)

        ui { install() }
        val session = installer.sessions.single()
        TestResources.waitUntil { session.committed }
        installer.events.emit(InstallEvent.NeedsConfirmation(session.id))
        // Um segundo evento só chega depois do primeiro: com ele tratado, o primeiro não abriu a tela.
        installer.events.emit(InstallEvent.Failed(session.id, UpdateProblem.Cancelled))
        awaitStage(UpdateStage.Failed(UpdateProblem.Cancelled))
        assertEquals(0, installer.confirmations.size)
        assertEquals(1, apkRequests())
    }

    @Test
    fun aFalhaDeOutraSessaoNaoMexeNesta() = test {
        open()
        ui { start() }
        awaitStage(UpdateStage.Confirming)
        val session = installer.sessions.single()

        installer.events.emit(InstallEvent.NeedsConfirmation(session.id + 1))
        installer.events.emit(InstallEvent.Failed(session.id + 1, UpdateProblem.Blocked))
        installer.events.emit(InstallEvent.NeedsConfirmation(session.id))
        TestResources.waitUntil { installer.confirmations.isNotEmpty() }
        assertEquals(listOf(session.id), installer.confirmations.toList())
        assertEquals(UpdateStage.Confirming, state.stage)
    }

    @Test
    fun recusaDoSistemaAvisaEDeixaTentarDeNovo() = test {
        open()
        ui { start() }
        awaitStage(UpdateStage.Confirming)
        installer.events.emit(InstallEvent.Failed(installer.sessions.single().id, UpdateProblem.Rejected))
        awaitStage(UpdateStage.Failed(UpdateProblem.Rejected))

        ui { retry() }
        awaitStage(UpdateStage.Confirming)
        assertEquals(2, installer.sessions.size)
    }

    @Test
    fun sessaoQueOSistemaNaoAceitaEDescartada() = test {
        installer.commitProblem = UpdateProblem.Rejected
        open()
        ui { start() }
        awaitStage(UpdateStage.Failed(UpdateProblem.Rejected))
        awaitAbandoned()
    }

    @Test
    fun comOAvisoDesligadoNadaEPedido() = test {
        enabled = false
        ui {
            prepare(VERSION)
            fetch(VERSION)
            open(VERSION)
        }
        assertFalse(state.open)
        assertEquals(0, requests.size)

        enabled = true
        open()
        enabled = false
        ui { start() }
        assertEquals(UpdateStage.Offered, state.stage)
        assertEquals(0, installer.sessions.size)
    }

    @Test
    fun prepararBuscaUmaVezSemAbrirOPopup() = test {
        replies["$BASE/update.json"] = { throw IOException("sem rede") }
        ui { prepare(VERSION) }
        awaitStage(UpdateStage.Failed(UpdateProblem.Network))
        ui { prepare(VERSION) }
        assertFalse(state.open)
        assertEquals(1, requests.size, "a busca sozinha não se repete")

        // A pessoa ainda pode abrir, e aí a busca se refaz.
        replies.clear()
        open()
        assertTrue(state.open)
        assertEquals(UpdateStage.Offered, state.stage)
        assertEquals(3, requests.size)

        // Já conferida, abrir de novo não pede nada.
        ui { dismiss() }
        assertFalse(state.open)
        open()
        assertEquals(3, requests.size)
    }

    @Test
    fun aTelaBuscaAsNotasSemAbrirOPopupESoUmaVez() = test {
        ui {
            fetch(VERSION)
            // O popup que ia abrir sozinho e a tela pedem juntos: é uma busca só.
            prepare(VERSION)
            fetch(VERSION)
        }
        awaitStage(UpdateStage.Offered)
        assertFalse(state.open)
        ui { fetch(VERSION) }
        assertEquals(2, requests.size)
        assertEquals(0, apkRequests())

        // "Atualizar" na tela abre o popup já baixando.
        ui {
            open(VERSION)
            start()
        }
        assertTrue(state.open)
        awaitStage(UpdateStage.Confirming)
        assertEquals(1, apkRequests())
    }

    @Test
    fun voltarATelaTentaDeNovoABuscaQueFalhou() = test {
        replies["$BASE/update.json"] = { throw IOException("sem rede") }
        ui { fetch(VERSION) }
        awaitStage(UpdateStage.Failed(UpdateProblem.Network))
        replies.clear()
        ui { fetch(VERSION) }
        awaitStage(UpdateStage.Offered)
        assertFalse(state.open)
    }

    @Test
    fun versaoAindaMaisNovaDescartaOApkJaBaixado() = test {
        open()
        onScreen = false
        ui { start() }
        awaitStage(UpdateStage.Ready)

        open("0.14.0")

        assertEquals("0.14.0", state.offer?.version)
        assertEquals(UpdateStage.Offered, state.stage)
        assertTrue(installer.sessions.single().abandoned)
    }
}

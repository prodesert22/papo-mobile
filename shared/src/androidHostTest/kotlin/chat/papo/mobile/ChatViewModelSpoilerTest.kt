package chat.papo.mobile

import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.media.CompressedVideo
import chat.papo.mobile.media.CompressibleVideo
import chat.papo.mobile.media.CompressionTarget
import chat.papo.mobile.media.VideoInfo
import chat.papo.mobile.ui.chat.ChatViewModel
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val MIB = 1024L * 1024

/** A marca de spoiler dos arquivos do compositor: ligar e desligar, seguir o arquivo trocado e sair com a mensagem. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelSpoilerTest {
    // Como em ChatViewModelCompressionTest: o motor responde na thread do teste, para nada retomar o Main depois do fim dele.
    private fun TestScope.engine() = MockEngine.create {
        dispatcher = StandardTestDispatcher(testScheduler)
        addHandler { request ->
            if (request.url.encodedPath.endsWith("/messages")) {
                respond(
                    """{"messages":[{"id":"m1","channel_id":"c1","author_id":"u1","content":"oi","created_at":"2026-01-01T00:00:01Z"}],"has_more":false}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
            } else {
                respond("", HttpStatusCode.NoContent)
            }
        }
    }

    private class FakeVideo : CompressibleVideo {
        val results = ArrayList<CompletableDeferred<CompressedVideo>>()

        override suspend fun probe(): VideoInfo? = null

        override suspend fun compress(target: CompressionTarget, onProgress: (Float) -> Unit): CompressedVideo =
            CompletableDeferred<CompressedVideo>().also { results += it }.await()

        fun finish(size: Long) = results.last().complete(CompressedVideo(size, { ByteReadChannel(byteArrayOf(1)) }, {}))
    }

    private val store = ViewModelStore()

    private fun TestScope.viewModel(): ChatViewModel {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val session = TestResources.session(engine(), this)
        return ViewModelProvider.create(store, viewModelFactory { initializer { ChatViewModel(session, "c1") } })[ChatViewModel::class]
    }

    private fun photo(name: String) = sizedFile(name, 10, "image/jpeg")

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun tocarNoOlhoMarcaEDesmarcaSoOArquivoTocado() = runTest {
        val vm = viewModel()
        val a = photo("a.jpg")
        val b = photo("b.jpg")
        vm.addFiles(listOf(a, b))

        vm.toggleSpoiler(b)
        assertEquals(setOf(b), vm.state.value.spoilerFiles)
        assertEquals(setOf(1), vm.state.value.spoilerIndexes)

        vm.toggleSpoiler(a)
        vm.toggleSpoiler(b)
        assertEquals(setOf(a), vm.state.value.spoilerFiles)
        assertEquals(setOf(0), vm.state.value.spoilerIndexes)
    }

    @Test
    fun arquivoComNomeDeSpoilerEntraMarcado() = runTest {
        val vm = viewModel()
        val a = photo("a.jpg")
        vm.addFiles(listOf(a))
        vm.toggleSpoiler(a)
        vm.toggleSpoiler(a)
        val named = photo("SPOILER_b.jpg")

        vm.addFiles(listOf(named, photo("c.jpg")))

        // O olho da bandeja mostra o que vai sair: o `SPOILER_` marcado, e os outros como estavam.
        assertEquals(setOf(named), vm.state.value.spoilerFiles)
        vm.toggleSpoiler(named)
        assertTrue(vm.state.value.spoilerFiles.isEmpty())
    }

    @Test
    fun arquivoQueNaoEstaNoCompositorNaoGanhaMarca() = runTest {
        val vm = viewModel()
        vm.addFiles(listOf(photo("a.jpg")))

        vm.toggleSpoiler(photo("fora.jpg"))

        assertTrue(vm.state.value.spoilerFiles.isEmpty())
    }

    @Test
    fun tirarOArquivoTiraAMarca() = runTest {
        val vm = viewModel()
        val a = photo("a.jpg")
        val b = photo("b.jpg")
        vm.addFiles(listOf(a, b))
        vm.toggleSpoiler(a)

        vm.removeFile(a)

        assertTrue(vm.state.value.spoilerFiles.isEmpty())
        // O b ocupa agora a posição 0 e não herda a marca do que saiu.
        assertTrue(vm.state.value.spoilerIndexes.isEmpty())
    }

    @Test
    fun aMarcaSegueOVideoComprimidoEVoltaComOOriginal() = runTest {
        val vm = viewModel()
        val fake = FakeVideo()
        val original = OutgoingFile("férias.mov", "video/quicktime", 60 * MIB, open = { ByteReadChannel(byteArrayOf(1)) }, video = fake)
        vm.addFiles(listOf(original))
        vm.toggleSpoiler(original)

        vm.compressVideos(listOf(original), CompressionTarget.Mb8)
        runCurrent()
        fake.finish(7 * MIB)
        runCurrent()

        val compressed = vm.state.value.files.single()
        assertSame(original, compressed.original)
        assertEquals(setOf(compressed), vm.state.value.spoilerFiles)
        assertEquals(setOf(0), vm.state.value.spoilerIndexes)

        vm.restoreOriginal(compressed)
        assertEquals(setOf(original), vm.state.value.spoilerFiles)
    }

    @Test
    fun aMensagemSaiComAsPosicoesMarcadasEOCompositorFicaLimpo() = runTest {
        val vm = viewModel()
        vm.state.first { it.loadedOnce }
        val files = listOf(photo("a.jpg"), photo("b.jpg"), photo("c.jpg"))
        vm.onDraftChange(TextFieldValue("veja"))
        vm.addFiles(files)
        vm.toggleSpoiler(files[0])
        vm.toggleSpoiler(files[2])
        vm.toggleSpoiler(files[1])
        vm.toggleSpoiler(files[1]) // ligou e desligou: não vai

        vm.submit()

        val sent = vm.pending.first { it.isNotEmpty() }.single()
        assertEquals(setOf(0, 2), sent.spoilers)
        assertEquals(files, sent.files)
        assertTrue(vm.state.value.files.isEmpty())
        assertTrue(vm.state.value.spoilerFiles.isEmpty())
    }

    @Test
    fun semMarcaAMensagemSaiSemSpoilers() = runTest {
        val vm = viewModel()
        vm.state.first { it.loadedOnce }
        vm.addFiles(listOf(photo("a.jpg")))

        vm.submit()

        assertTrue(vm.pending.first { it.isNotEmpty() }.single().spoilers.isEmpty())
    }
}

package chat.papo.mobile

import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import chat.papo.mobile.chat.AttachmentProblem
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.media.CompressedVideo
import chat.papo.mobile.media.CompressibleVideo
import chat.papo.mobile.media.CompressionFailure
import chat.papo.mobile.media.CompressionState
import chat.papo.mobile.media.CompressionTarget
import chat.papo.mobile.media.VideoCompressionException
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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val MIB = 1024L * 1024

/** A compressão dos vídeos do compositor: a troca pelo resultado, a fila, o cancelamento, a falha e quem solta a memória. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelCompressionTest {
    /**
     * O motor responde na thread do teste. A conversa pede as mensagens e as fixadas ao abrir, e estes testes não as esperam:
     * de outra thread, a resposta retomaria o Main depois do fim do teste, enquanto o [tearDown] o troca.
     */
    private fun TestScope.engine() = MockEngine.create {
        dispatcher = StandardTestDispatcher(testScheduler)
        addHandler { request ->
            val path = request.url.encodedPath
            fun json(text: String) = respond(text, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            when {
                path.endsWith("/messages") -> json(
                    """{"messages":[{"id":"m1","channel_id":"c1","author_id":"u1","content":"oi","created_at":"2026-01-01T00:00:01Z"}],"has_more":false}""",
                )
                else -> respond("", HttpStatusCode.NoContent)
            }
        }
    }

    /** Um vídeo cuja compressão termina quando o teste manda. */
    private class FakeVideo : CompressibleVideo {
        val targets = ArrayList<CompressionTarget>()
        val results = ArrayList<CompletableDeferred<CompressedVideo>>()
        var progress: (Float) -> Unit = {}
        var cancelled = 0
        var released = 0

        override suspend fun probe(): VideoInfo? = null

        override suspend fun compress(target: CompressionTarget, onProgress: (Float) -> Unit): CompressedVideo {
            targets += target
            progress = onProgress
            val result = CompletableDeferred<CompressedVideo>().also { results += it }
            return try {
                result.await()
            } catch (e: kotlinx.coroutines.CancellationException) {
                cancelled++
                throw e
            }
        }

        fun finish(size: Long) = results.last().complete(CompressedVideo(size, { ByteReadChannel(byteArrayOf(1)) }, { released++ }))
    }

    private fun video(fake: FakeVideo, megabytes: Int, name: String = "v$megabytes.mov") =
        OutgoingFile(name, "video/quicktime", megabytes * MIB, open = { ByteReadChannel(byteArrayOf(1)) }, video = fake)

    private val store = ViewModelStore()

    private fun TestScope.viewModel(): ChatViewModel {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val session = TestResources.session(engine(), this)
        return ViewModelProvider.create(store, viewModelFactory { initializer { ChatViewModel(session, "c1") } })[ChatViewModel::class]
    }

    private val ChatViewModel.files get() = state.value.files

    private val ChatViewModel.compressions get() = state.value.compressions

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun oResultadoTomaOLugarDoVideoNaMesmaPosicao() = runTest {
        val vm = viewModel()
        val fake = FakeVideo()
        val file = video(fake, 60, "férias.mov")
        val photo = sizedFile("foto.jpg", 10, "image/jpeg")
        vm.addFiles(listOf(file, photo))

        vm.compressVideos(listOf(file), CompressionTarget.Mb8)
        assertEquals(CompressionState.Waiting, vm.compressions[file])
        assertFalse(vm.state.value.filesReady)
        runCurrent()
        fake.progress(0.4f)
        assertEquals(CompressionState.Running(0.4f), vm.compressions[file])

        fake.finish(7 * MIB)
        runCurrent()

        assertEquals(listOf(CompressionTarget.Mb8), fake.targets)
        assertEquals(listOf("férias.mp4", "foto.jpg"), vm.files.map { it.name })
        assertEquals(7 * MIB, vm.files.first().size)
        assertSame(file, vm.files.first().original)
        assertTrue(vm.compressions.isEmpty())
        assertTrue(vm.state.value.filesReady)
        assertEquals(0, fake.released)
    }

    @Test
    fun comprimirTodosSoMexeNosVideosMaioresQueAOpcao() = runTest {
        val vm = viewModel()
        val big = FakeVideo()
        val small = FakeVideo()
        val exact = FakeVideo()
        val files = listOf(video(big, 60), video(small, 5), video(exact, 10))
        vm.addFiles(files)

        vm.compressVideos(files, CompressionTarget.Mb10)
        runCurrent()

        assertEquals(setOf(files[0]), vm.compressions.keys)
        assertEquals(listOf(CompressionTarget.Mb10), big.targets)
        assertTrue(small.targets.isEmpty() && exact.targets.isEmpty())
    }

    @Test
    fun umVideoNaFilaNaoEntraNelaDeNovo() = runTest {
        val vm = viewModel()
        val fake = FakeVideo()
        val file = video(fake, 60)
        vm.addFiles(listOf(file))
        vm.compressVideos(listOf(file), CompressionTarget.Mb8)
        vm.compressVideos(listOf(file), CompressionTarget.Mb20)
        runCurrent()
        assertEquals(listOf(CompressionTarget.Mb8), fake.targets)
    }

    @Test
    fun comprimirDeNovoParteDoOriginalESoltaOResultadoAnterior() = runTest {
        val vm = viewModel()
        val fake = FakeVideo()
        val file = video(fake, 60)
        vm.addFiles(listOf(file))
        vm.compressVideos(listOf(file), CompressionTarget.Mb8)
        runCurrent()
        fake.finish(7 * MIB)
        runCurrent()

        vm.compressVideos(vm.files, CompressionTarget.Mb20) // maior que o resultado, menor que o original
        runCurrent()
        assertEquals(0, fake.released) // o anterior vale até o novo chegar
        fake.finish(19 * MIB)
        runCurrent()

        assertEquals(listOf(CompressionTarget.Mb8, CompressionTarget.Mb20), fake.targets)
        assertEquals(19 * MIB, vm.files.single().size)
        assertSame(file, vm.files.single().original)
        assertEquals(1, fake.released)
    }

    @Test
    fun voltarAoOriginalSoltaOComprimido() = runTest {
        val vm = viewModel()
        val fake = FakeVideo()
        val file = video(fake, 60)
        vm.addFiles(listOf(file))
        vm.compressVideos(listOf(file), CompressionTarget.Mb8)
        runCurrent()
        fake.finish(7 * MIB)
        runCurrent()

        vm.restoreOriginal(vm.files.single())

        assertSame(file, vm.files.single())
        assertEquals(1, fake.released)
    }

    @Test
    fun cancelarDeixaOVideoComoEstavaEUmProgressoAtrasadoNaoOTrazDeVolta() = runTest {
        val vm = viewModel()
        val fake = FakeVideo()
        val file = video(fake, 60)
        vm.addFiles(listOf(file))
        vm.compressVideos(listOf(file), CompressionTarget.Mb8)
        runCurrent()

        vm.cancelCompression(file)
        fake.progress(0.9f)
        runCurrent()

        assertEquals(1, fake.cancelled)
        assertTrue(vm.compressions.isEmpty())
        assertSame(file, vm.files.single())
        assertTrue(vm.state.value.filesReady)
    }

    @Test
    fun aFalhaDeUmaCompressaoCanceladaNaoAtingeASeguinteDoMesmoVideo() = runTest {
        val vm = viewModel()
        val gate = CompletableDeferred<Unit>()
        val second = FakeVideo()
        var calls = 0
        // A primeira falha depois de cancelada, como um codificador que dá erro no mesmo instante do cancelamento.
        val stubborn = object : CompressibleVideo {
            override suspend fun probe(): VideoInfo? = null

            override suspend fun compress(target: CompressionTarget, onProgress: (Float) -> Unit): CompressedVideo {
                if (calls++ > 0) return second.compress(target, onProgress)
                withContext(NonCancellable) { gate.await() }
                throw VideoCompressionException(CompressionFailure.Unsupported)
            }
        }
        val file = OutgoingFile("v.mov", "video/quicktime", 60 * MIB, open = { ByteReadChannel(byteArrayOf(1)) }, video = stubborn)
        vm.addFiles(listOf(file))
        vm.compressVideos(listOf(file), CompressionTarget.Mb8)
        runCurrent()
        vm.cancelCompression(file)
        vm.compressVideos(listOf(file), CompressionTarget.Mb20)
        runCurrent()

        gate.complete(Unit)
        runCurrent()
        assertEquals<CompressionState?>(CompressionState.Waiting, vm.compressions[file])

        second.finish(19 * MIB)
        runCurrent()
        assertEquals(19 * MIB, vm.files.single().size)
    }

    @Test
    fun cancelarTodasParaAFilaInteiraEDeixaOQueJaTerminou() = runTest {
        val vm = viewModel()
        val fakes = List(3) { FakeVideo() }
        val files = fakes.mapIndexed { index, fake -> video(fake, 20 + index) }
        vm.addFiles(files)
        vm.compressVideos(files, CompressionTarget.Mb8)
        runCurrent()
        fakes[0].finish(7 * MIB)
        runCurrent()

        vm.cancelCompressions()
        runCurrent()

        assertEquals(listOf(7 * MIB, 21 * MIB, 22 * MIB), vm.files.map { it.size })
        assertEquals(listOf(0, 1, 1), fakes.map { it.cancelled })
        assertTrue(vm.compressions.isEmpty())
    }

    @Test
    fun aFalhaMostraOMotivoGuardaOOriginalEDeixaTentarDeNovo() = runTest {
        val vm = viewModel()
        val fake = FakeVideo()
        val file = video(fake, 60)
        vm.addFiles(listOf(file))
        vm.compressVideos(listOf(file), CompressionTarget.Mb8)
        runCurrent()
        fake.results.last().completeExceptionally(VideoCompressionException(CompressionFailure.Unsupported))
        runCurrent()

        assertEquals(CompressionState.Failed(CompressionFailure.Unsupported), vm.compressions[file])
        assertSame(file, vm.files.single())
        assertTrue(vm.state.value.filesReady) // o original cabe e pode sair como está

        vm.compressVideos(listOf(file), CompressionTarget.Mb20)
        runCurrent()
        fake.finish(19 * MIB)
        runCurrent()
        assertEquals(19 * MIB, vm.files.single().size)
        assertTrue(vm.compressions.isEmpty())
    }

    @Test
    fun removerOVideoCancelaACompressaoERemoverOComprimidoSoltaAMemoria() = runTest {
        val vm = viewModel()
        val first = FakeVideo()
        val second = FakeVideo()
        val files = listOf(video(first, 60), video(second, 50))
        vm.addFiles(files)
        vm.compressVideos(files, CompressionTarget.Mb8)
        runCurrent()

        vm.removeFile(files[0])
        second.finish(7 * MIB)
        runCurrent()
        assertEquals(1, first.cancelled)

        vm.removeFile(vm.files.single())
        assertEquals(1, second.released)
        assertTrue(vm.files.isEmpty() && vm.compressions.isEmpty())
    }

    @Test
    fun umVideoAcimaDoLimiteEntraMasSoSaiDepoisDeComprimido() = runTest {
        val vm = viewModel()
        vm.state.first { it.loadedOnce }
        val fake = FakeVideo()
        val file = video(fake, 300)
        vm.onDraftChange(TextFieldValue("olha"))
        vm.addFiles(listOf(file))
        assertNull(vm.state.value.attachProblem)
        assertFalse(vm.state.value.filesReady)
        vm.submit()
        assertTrue(vm.pending.value.isEmpty())
        assertEquals("olha", vm.draft.text)

        vm.compressVideos(listOf(file), CompressionTarget.Mb100)
        runCurrent()
        vm.submit() // no meio da compressão também não sai
        assertTrue(vm.pending.value.isEmpty())
        fake.finish(97 * MIB)
        runCurrent()

        assertTrue(vm.state.value.filesReady)
        vm.submit()
        assertEquals(97 * MIB, vm.pending.first { it.isNotEmpty() }.single().files.single().size)
        assertTrue(vm.files.isEmpty())
    }

    @Test
    fun oQueNaoDaParaComprimirContinuaRecusadoAcimaDoLimite() = runTest {
        val vm = viewModel()
        vm.addFiles(listOf(sizedFile("grande.mp4", 101 * MIB, "video/mp4")))
        assertEquals(AttachmentProblem.FileTooLarge("grande.mp4"), vm.state.value.attachProblem)
        assertTrue(vm.files.isEmpty())
    }

    @Test
    fun sairDaConversaCancelaACompressaoESoltaOsComprimidos() = runTest {
        val vm = viewModel()
        val done = FakeVideo()
        val running = FakeVideo()
        val files = listOf(video(done, 60), video(running, 50))
        vm.addFiles(files)
        vm.compressVideos(files, CompressionTarget.Mb8)
        runCurrent()
        done.finish(7 * MIB)
        runCurrent()

        store.clear() // é também o que o bloqueio do app faz com a conversa
        runCurrent()

        assertEquals(1, done.released)
        assertEquals(1, running.cancelled)
    }

    @Test
    fun editarUmaMensagemSoltaOsArquivosDoCompositor() = runTest {
        val vm = viewModel()
        val message = vm.messages.first { it.isNotEmpty() }.first()
        val fake = FakeVideo()
        val file = video(fake, 60)
        vm.addFiles(listOf(file))
        vm.compressVideos(listOf(file), CompressionTarget.Mb8)
        runCurrent()
        fake.finish(7 * MIB)
        runCurrent()

        vm.startEdit(message)

        assertTrue(vm.files.isEmpty())
        assertEquals(1, fake.released)
    }
}

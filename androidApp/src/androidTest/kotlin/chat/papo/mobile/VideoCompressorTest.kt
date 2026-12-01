package chat.papo.mobile

import android.content.Context
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.system.Os
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import chat.papo.mobile.media.CompressedVideo
import chat.papo.mobile.media.CompressionFailure
import chat.papo.mobile.media.CompressionTarget
import chat.papo.mobile.media.VideoCompressionException
import chat.papo.mobile.platform.AndroidCompressibleVideo
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.readByteArray
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * A compressão de vídeo com o codificador do aparelho: o resultado é um MP4 que o sistema abre, sem a localização do original, e
 * nunca passa pelo disco (regra 8): fica num arquivo anônimo da memória (`memfd`), que some quando é solto ou cancelado. O vídeo de
 * teste (`assets/compress/location.mov`) é sintético: 2 s, 1280 × 720, 60 quadros por segundo, áudio estéreo e uma localização
 * na caixa `©xyz`.
 */
@RunWith(AndroidJUnit4::class)
class VideoCompressorTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(context.cacheDir, "video-compressor-test")
    private val source = File(folder, "location.mov")

    @Before
    fun copySource() {
        folder.mkdirs()
        InstrumentationRegistry.getInstrumentation().context.assets.open("compress/location.mov").use { input ->
            source.outputStream().use { input.copyTo(it) }
        }
        assertTrue(source.readBytes().has(LOCATION), "o vídeo de teste precisa ter a localização")
    }

    @After
    fun deleteSource() {
        folder.deleteRecursively()
    }

    private fun video(file: File = source) = AndroidCompressibleVideo(context, Uri.fromFile(file))

    private fun appFiles(): Map<String, Long> =
        listOfNotNull(context.filesDir, context.cacheDir, context.codeCacheDir, context.noBackupFilesDir, context.externalCacheDir)
            .flatMap { root -> root.walkTopDown().filter { it.isFile }.map { it.absolutePath to it.length() }.toList() }
            .toMap()

    private fun openMemfds(): List<String> = File("/proc/self/fd").listFiles().orEmpty()
        .mapNotNull { runCatching { Os.readlink(it.absolutePath) }.getOrNull() }
        .filter { it.contains("memfd:papo-video") }

    private fun ByteArray.has(text: String) = decodeToString().contains(text)

    private suspend fun CompressedVideo.bytes() = open().readRemaining().readByteArray()

    private class Bytes(private val bytes: ByteArray) : MediaDataSource() {
        override fun getSize() = bytes.size.toLong()

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= bytes.size) return -1
            val count = minOf(size, bytes.size - position.toInt())
            bytes.copyInto(buffer, offset, position.toInt(), position.toInt() + count)
            return count
        }

        override fun close() = Unit
    }

    @Test
    fun leODuracaoOTamanhoOsQuadrosEOAudio() = runBlocking {
        val info = assertNotNull(video().probe())
        assertTrue(info.durationMs in 1_900L..2_200L, "${info.durationMs}")
        assertEquals(1280 to 720, info.width to info.height)
        assertTrue(info.frameRate in 55f..62f, "${info.frameRate}")
        assertTrue(info.hasAudio)
    }

    @Test
    fun oResultadoEUmMp4SemLocalizacaoQueNuncaPassaPeloDisco() = runBlocking {
        val before = appFiles()
        val progress = ArrayList<Float>()
        val result = withTimeout(2.minutes) { video().compress(CompressionTarget.Mb8) { synchronized(progress) { progress += it } } }
        try {
            assertEquals(before, appFiles(), "nada pode ser gravado nas pastas do app")
            assertEquals(1, openMemfds().toSet().size)
            val bytes = result.bytes()
            assertEquals(result.size, bytes.size.toLong())
            assertTrue(result.size in 1..CompressionTarget.Mb8.bytes)
            assertContentEquals(bytes, result.bytes(), "um envio repetido lê tudo de novo, do começo")
            assertEquals("ftyp", bytes.decodeToString(4, 8))
            assertTrue(!bytes.has(LOCATION), "a localização não pode ir para o vídeo comprimido")
            assertTrue(synchronized(progress) { progress.all { it in 0f..1f } && progress.first() == 0f })
            MediaMetadataRetriever().use { retriever ->
                retriever.setDataSource(Bytes(bytes))
                assertNull(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION))
                assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
                assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO))
                val duration = assertNotNull(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)).toLong()
                assertTrue(duration in 1_800L..2_300L, "$duration")
                assertNotNull(retriever.getFrameAtTime(1_000_000L)).recycle()
            }
        } finally {
            result.release()
        }
        assertTrue(openMemfds().isEmpty(), "o arquivo em memória deveria ter sido fechado")
    }

    @Test
    fun depoisDeSoltoOVideoNaoELidoESoltarDeNovoNaoFazNada() = runBlocking {
        val result = withTimeout(2.minutes) { video().compress(CompressionTarget.Mb8) {} }
        result.release()
        result.release()
        assertFails { result.bytes() }
        assertTrue(openMemfds().isEmpty())
    }

    @Test
    fun cancelarNoMeioSoltaTudoEAProximaCompressaoFunciona() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val job = async(Dispatchers.Default) { video().compress(CompressionTarget.Mb8) { started.complete(Unit) } }
        started.await()
        job.cancelAndJoin()
        assertTrue(openMemfds().isEmpty())

        withTimeout(2.minutes) { video().compress(CompressionTarget.Mb8) {} }.release()
        assertTrue(openMemfds().isEmpty())
    }

    @Test
    fun oQueNaoEVideoFalhaSemDeixarNadaAberto() = runBlocking {
        val broken = File(folder, "quebrado.mp4").apply { writeBytes(ByteArray(4096) { it.toByte() }) }
        assertNull(video(broken).probe())
        val error = assertFailsWith<VideoCompressionException> { video(broken).compress(CompressionTarget.Mb8) {} }
        assertEquals(CompressionFailure.Unsupported, error.failure)
        assertNull(video(File(folder, "nao-existe.mp4")).probe())
        assertTrue(openMemfds().isEmpty())
    }

    private companion object {
        const val LOCATION = "-23.5505"
    }
}

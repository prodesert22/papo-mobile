package chat.papo.mobile

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import chat.papo.mobile.platform.PHOTO_CAPTURE_MAX_BYTES
import chat.papo.mobile.platform.PhotoCapture
import chat.papo.mobile.platform.PhotoFinish
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * O provedor que recebe a foto do aplicativo de câmera, no Android de verdade: o manifesto, o descritor "proxy" e o
 * `ContentResolver`. Só usa a memória do processo de teste (o depósito) e nunca toca nos dados do app instalado. Quem escreve
 * aqui tem o mesmo uid do provedor, então a concessão de escrita por endereço (o que só o aplicativo de câmera tem de verdade)
 * não é o que se testa; é o que o provedor aceita e recusa por conta própria.
 */
@RunWith(AndroidJUnit4::class)
class PhotoCaptureProviderTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val store = PhotoCapture.store

    @Before
    @After
    fun clean() = store.cancel()

    private fun payload(size: Int) = ByteArray(size) { (it % 251).toByte() }

    private fun begin(): Uri = PhotoCapture.uri(context, store.begin())

    private fun write(uri: Uri, bytes: ByteArray) = resolver.openOutputStream(uri)!!.use { it.write(bytes) }

    @Test
    fun guardaNaMemoriaOQueOAplicativoDeCameraEscreve() {
        val bytes = payload(3 * 1024 * 1024 + 17) // bem maior que os blocos em que o sistema entrega a escrita
        write(begin(), bytes)

        assertContentEquals(bytes, assertIs<PhotoFinish.Taken>(store.finish(completed = true)).bytes)
    }

    @Test
    fun aceitaEscritaComBuscaEModosDeEscritaQueOsAplicativosUsam() {
        val uri = begin()
        resolver.openFileDescriptor(uri, "rw")!!.use { descriptor ->
            FileOutputStream(descriptor.fileDescriptor).channel.use { channel ->
                channel.position(4)
                channel.write(java.nio.ByteBuffer.wrap(byteArrayOf(5, 6, 7, 8)))
                channel.position(0)
                channel.write(java.nio.ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4)))
            }
        }
        // Os modos de escrita abrem; `w` e `rw` não mexem no que já foi escrito.
        for (mode in listOf("w", "rw")) resolver.openFileDescriptor(uri, mode)!!.close()
        assertEquals(8, store.bufferOf(store.activeToken!!)!!.size)
        // `wt` e `rwt` esvaziam antes de escrever, como num arquivo de verdade.
        for (mode in listOf("wt", "rwt")) resolver.openFileDescriptor(uri, mode)!!.close()
        assertEquals(0, store.bufferOf(store.activeToken!!)!!.size)
        write(uri, byteArrayOf(9, 9))

        assertContentEquals(byteArrayOf(9, 9), assertIs<PhotoFinish.Taken>(store.finish(completed = true)).bytes)
    }

    @Test
    fun recusaOsModosDeAcrescentar() {
        val uri = begin()
        write(uri, payload(100))
        for (mode in listOf("wa", "rwa")) {
            assertFailsWith<FileNotFoundException>(mode) { resolver.openFileDescriptor(uri, mode) }
        }
        // Nada disso mexeu na foto.
        assertContentEquals(payload(100), assertIs<PhotoFinish.Taken>(store.finish(completed = true)).bytes)
    }

    @Test
    fun aCameraReleAFotoQueGravouEnquantoACapturaDura() {
        // Há aplicativos de câmera (o da Samsung) que releem o que gravaram para mostrar a confirmação.
        val uri = begin()
        write(uri, payload(3000))

        assertContentEquals(payload(3000), resolver.openInputStream(uri)!!.use { it.readBytes() })
        resolver.openFileDescriptor(uri, "r")!!.use { descriptor ->
            assertEquals(3000L, descriptor.statSize)
        }
        // Ler não mexe na foto, e depois da captura o endereço não abre mais nem para ler.
        assertContentEquals(payload(3000), assertIs<PhotoFinish.Taken>(store.finish(completed = true)).bytes)
        assertFailsWith<FileNotFoundException> { resolver.openInputStream(uri) }
    }

    @Test
    fun enderecoQueNaoEODaCapturaEmCursoNaoAbreNada() {
        val current = begin()
        val authority = PhotoCapture.authority(context)
        val other = "0123456789abcdef0123456789abcdef"
        for (path in listOf("", "naoETokenNenhum/foto.jpg", "$other/foto.jpg", "../../etc/passwd")) {
            val uri = Uri.parse("content://$authority/$path")
            assertFailsWith<FileNotFoundException>(path) { resolver.openOutputStream(uri) }
            assertNull(resolver.getType(uri), path)
        }
        assertNotNull(resolver.getType(current))
        // O endereço da captura anterior morre quando outra começa.
        val next = begin()
        assertFailsWith<FileNotFoundException> { resolver.openOutputStream(current) }
        write(next, payload(10))
    }

    @Test
    fun depoisDeTerminarOuCancelarNadaMaisSeEscreve() {
        val uri = begin()
        val stream = resolver.openOutputStream(uri)!!
        stream.write(payload(10))
        assertIs<PhotoFinish.Taken>(store.finish(completed = true))

        // O aplicativo que ainda segura o arquivo aberto é recusado, e abrir de novo também.
        assertFailsWith<IOException> { stream.use { it.write(payload(10)) } }
        assertFailsWith<FileNotFoundException> { resolver.openOutputStream(uri) }

        val second = begin()
        val open = resolver.openOutputStream(second)!!
        store.cancel() // o app travou
        assertFailsWith<IOException> { open.use { it.write(payload(10)) } }
        assertFailsWith<FileNotFoundException> { resolver.openOutputStream(second) }
        assertEquals(PhotoFinish.Lost, store.finish(completed = true))
    }

    @Test
    fun recusaAFotoQuePassaDoTeto() {
        val uri = begin()
        val chunk = payload(1024 * 1024)
        assertFailsWith<IOException> {
            resolver.openOutputStream(uri)!!.use { stream -> repeat(PHOTO_CAPTURE_MAX_BYTES / chunk.size + 1) { stream.write(chunk) } }
        }
        // Mesmo que o aplicativo de câmera diga que deu certo, a foto não serve.
        assertEquals(PhotoFinish.TooLarge, store.finish(completed = true))
    }

    @Test
    fun respondeNomeTamanhoETipoSoDaCapturaEmCurso() {
        val uri = begin()
        write(uri, payload(2_048))
        assertEquals("image/jpeg", resolver.getType(uri))
        resolver.query(uri, arrayOf("_data", OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)!!.use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(2, cursor.columnCount) // o que mais se pedir (o caminho `_data`) não é servido
            assertEquals("foto.jpg", cursor.getString(0))
            assertEquals(2_048L, cursor.getLong(1))
        }
        store.cancel()
        assertNull(resolver.getType(uri))
        assertNull(resolver.query(uri, null, null, null, null))
    }

    @Test
    fun inserirEAlterarNaoFazemNadaEApagarSoEsvaziaAFotoDaCaptura() {
        val uri = begin()
        write(uri, payload(50))
        // Nenhuma destas chamadas lança: a exceção chegaria ao aplicativo de câmera.
        assertNull(resolver.insert(uri, ContentValues()))
        assertEquals(0, resolver.update(uri, ContentValues(), null, null))
        assertEquals(50, store.bufferOf(store.activeToken!!)!!.size)

        // Apagar o endereço (tirar a foto de novo) esvazia a foto e deixa a captura aberta para a próxima.
        assertEquals(1, resolver.delete(uri, null, null))
        assertEquals(0, store.bufferOf(store.activeToken!!)!!.size)
        write(uri, payload(20))
        assertContentEquals(payload(20), assertIs<PhotoFinish.Taken>(store.finish(completed = true)).bytes)
        // Depois da captura, apagar não acha nada.
        assertEquals(0, resolver.delete(uri, null, null))
    }

    @Test
    fun oManifestoNaoExportaOProvedorEConcedePorEndereco() {
        val info = assertNotNull(context.packageManager.resolveContentProvider(PhotoCapture.authority(context), 0))
        assertFalse(info.exported)
        assertTrue(info.grantUriPermissions)
        assertEquals(context.packageName, info.packageName)
    }

    @Test
    fun aThreadDoDescritorAcabaQuandoOUltimoFecha() {
        val uri = begin()
        write(uri, payload(100))
        runBlocking {
            withTimeout(5_000) {
                while (Thread.getAllStackTraces().keys.any { it.name == "papo-photo" && it.isAlive }) delay(20)
            }
        }
        // E o provedor segue servindo uma captura nova.
        write(begin(), payload(10))
    }

    @Test
    fun nadaVaiParaODisco() {
        val before = filesOnDisk()
        write(begin(), payload(1_000_000))
        assertEquals(before, filesOnDisk())
    }

    /** Cada arquivo das pastas do app em que um provedor comum gravaria, com o tamanho: o que mudar entre duas fotos é arquivo novo. */
    private fun filesOnDisk(): Map<String, Long> {
        val roots = listOfNotNull(context.filesDir, context.cacheDir, context.codeCacheDir, context.noBackupFilesDir, context.externalCacheDir)
        return roots.flatMap { root -> root.walkTopDown().filter(File::isFile).toList() }.associate { it.path to it.length() }
    }
}

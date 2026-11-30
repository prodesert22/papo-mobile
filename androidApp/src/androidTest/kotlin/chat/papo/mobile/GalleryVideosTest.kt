package chat.papo.mobile

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import chat.papo.mobile.platform.GalleryVideos
import chat.papo.mobile.platform.isGalleryUri
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.io.FileNotFoundException
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A entrada de vídeo que o app cria na galeria para a câmera gravar, no `MediaStore` de verdade e sem câmera: cria (já fora de
 * pendente), escreve, publica, lê de volta e apaga. O teste não tem permissão de armazenamento (o app não declara nenhuma): o que ele
 * faz é o que o app faz com a entrada que ele mesmo criou. Cada teste apaga o que criou, mesmo se falhar.
 */
@RunWith(AndroidJUnit4::class)
class GalleryVideosTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val videos = GalleryVideos(resolver)
    private val created = mutableListOf<Uri>()

    @After
    fun clean() = created.forEach(videos::discard)

    // Um nome por teste: uma rodada interrompida deixa a entrada na galeria (sem dono depois de reinstalar o app), e o
    // MediaStore recusa outra com o mesmo nome na mesma pasta.
    private val name = "video-teste-${System.currentTimeMillis()}-${(0..999_999).random()}.mp4"

    private fun create(): Uri = assertNotNull(videos.create(name)).also { created += it }

    private fun payload(size: Int) = ByteArray(size) { (it % 251).toByte() }

    private fun write(uri: Uri, bytes: ByteArray) = resolver.openOutputStream(uri)!!.use { it.write(bytes) }

    /** Quantas linhas a galeria mostra para [uri], que é o que um aplicativo de galeria vê (as pendentes ficam de fora). */
    private fun visibleRows(uri: Uri): Int =
        resolver.query(
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns._ID} = ?",
            arrayOf(ContentUris.parseId(uri).toString()),
            null,
        )!!.use { it.count }

    @Test
    fun criaEscrevePublicaLeDeVoltaEApaga() {
        val uri = create()
        assertEquals("content", uri.scheme)
        assertFalse(videos.hasBytes(uri)) // recém-criada, vazia

        val bytes = payload(3 * 1024 * 1024 + 17)
        write(uri, bytes)
        assertTrue(videos.hasBytes(uri))
        assertTrue(videos.publish(uri))

        // Publicada: a galeria a mostra com o nome, o tipo, a pasta e o tamanho que o app deu.
        assertEquals(1, visibleRows(uri))
        resolver.query(
            uri,
            arrayOf(
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.MIME_TYPE,
                MediaStore.MediaColumns.RELATIVE_PATH,
                MediaStore.MediaColumns.SIZE,
            ),
            null,
            null,
            null,
        )!!.use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(name, cursor.getString(0))
            assertEquals("video/mp4", cursor.getString(1))
            assertTrue(cursor.getString(2).startsWith("Movies/Papo"), cursor.getString(2))
            assertEquals(bytes.size.toLong(), cursor.getLong(3))
        }
        assertEquals("video/mp4", resolver.getType(uri))
        assertContentEquals(bytes, resolver.openInputStream(uri)!!.use { it.readBytes() })

        videos.discard(uri)

        assertEquals(0, visibleRows(uri))
        assertFailsWith<FileNotFoundException> { resolver.openInputStream(uri) }
    }

    @Test
    fun aEntradaJaNasceForaDePendenteParaACameraPoderEscrever() {
        // Um item pendente só abre para o dono: a câmera AOSP quebrava com "Only owner is able to interact with pending/trashed
        // item". A entrada nasce publicada, e a galeria já a vê (vazia) enquanto a câmera grava.
        val uri = create()
        assertEquals(1, visibleRows(uri))
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.IS_PENDING), null, null, null)!!.use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
        write(uri, payload(1000))
        assertTrue(videos.publish(uri))
        assertEquals(1, visibleRows(uri))
    }

    @Test
    fun apagarUmaEntradaQueNuncaFoiPublicadaNaoDeixaNada() {
        val uri = create()
        write(uri, payload(1000))

        videos.discard(uri)

        assertFalse(videos.hasBytes(uri))
        assertFailsWith<FileNotFoundException> { resolver.openInputStream(uri) }
        assertFalse(videos.publish(uri)) // já se foi: nada a publicar
        assertEquals(0, visibleRows(uri))
    }

    @Test
    fun apagarDeNovoOuUmEnderecoQueNaoExisteNaoLanca() {
        val uri = create()
        videos.discard(uri)
        videos.discard(uri)
        videos.discard(Uri.parse("content://media/external_primary/video/media/2147483000"))
        videos.discard(Uri.parse("content://sem.provedor.nenhum/x"))
        assertFalse(videos.hasBytes(Uri.parse("content://sem.provedor.nenhum/x")))
        assertFalse(videos.publish(Uri.parse("content://sem.provedor.nenhum/x")))
    }

    @Test
    fun soOVideoDevolvidoDaGaleriaDoSistemaEAceito() {
        // O resultado da câmera vem de outro aplicativo: um endereço de um provedor do próprio Papo, ou um arquivo, seria lido
        // com os privilégios do app e enviado como anexo.
        assertTrue(isGalleryUri(Uri.parse("content://media/external_primary/video/media/42")))
        assertFalse(isGalleryUri(Uri.parse("content://${context.packageName}.notification/abc/imagem")))
        assertFalse(isGalleryUri(Uri.parse("content://${context.packageName}.capture/1/foto.jpg")))
        assertFalse(isGalleryUri(Uri.parse("file:///data/data/${context.packageName}/databases/registry.db")))
        assertFalse(isGalleryUri(Uri.parse("content://media.evil/video/1")))
        assertFalse(isGalleryUri(Uri.parse("content://com.outro.app.provider/video/1")))
    }

    @Test
    fun umaEntradaVaziaNaoTemBytesMesmoPublicada() {
        // O aplicativo de câmera que disse que gravou e não escreveu nada: o app a apaga em vez de anexar um arquivo de zero bytes.
        val uri = create()
        assertTrue(videos.publish(uri))
        assertFalse(videos.hasBytes(uri))

        videos.discard(uri)

        assertEquals(0, visibleRows(uri))
    }
}

package chat.papo.mobile

import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import chat.papo.mobile.platform.NotificationImages
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileNotFoundException
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * O provedor que entrega à barra de notificações a miniatura de uma foto, GIF ou vídeo, no Android de verdade: o manifesto, o pipe,
 * o `ContentResolver` e a concessão ao sistema. Só usa a memória do processo de teste (o depósito) e nunca toca nos dados do app
 * instalado. Quem lê aqui tem o mesmo uid do provedor; o que o depósito faz com os limites e as trocas é do `NotificationImageStoreTest`.
 */
@RunWith(AndroidJUnit4::class)
class NotificationImageProviderTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val store = NotificationImages.store

    @Before
    fun open() = NotificationImages.setServing(true)

    @After
    fun close() = NotificationImages.setServing(false)

    private fun payload(size: Int) = ByteArray(size) { (it % 251).toByte() }

    private fun publish(bytes: ByteArray, owner: String = "papo.teste/c:1", line: String = "m1", mime: String = "image/jpeg"): Uri =
        assertNotNull(NotificationImages.uriOf(context, owner, line, mime, bytes))

    private fun read(uri: Uri): ByteArray = resolver.openInputStream(uri)?.use { it.readBytes() } ?: error("o provedor não abriu $uri")

    @Test
    fun entregaOsBytesDaMemoriaMaisDeUmaVez() {
        val bytes = payload(200_000)
        val uri = publish(bytes)

        assertContentEquals(bytes, read(uri))
        // O sistema pode ler de novo (remontar a notificação): não é uma leitura só.
        assertContentEquals(bytes, read(uri))
    }

    @Test
    fun respondeTipoNomeETamanho() {
        val uri = publish(payload(2_048), mime = "image/png")

        assertEquals("image/png", resolver.getType(uri))
        resolver.query(uri, null, null, null, null)!!.use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(NotificationImages.NAME, cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)))
            assertEquals(2_048L, cursor.getLong(cursor.getColumnIndexOrThrow(OpenableColumns.SIZE)))
        }
        // O que mais se pedir (como o caminho `_data`) não é servido.
        resolver.query(uri, arrayOf("_data", OpenableColumns.SIZE), null, null, null)!!.use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.columnCount)
        }
    }

    @Test
    fun comOAppBloqueadoNadaEEntregue() {
        val uri = publish(payload(100))
        assertContentEquals(payload(100), read(uri))

        NotificationImages.setServing(false) // o que o bloqueio do app faz

        assertFailsWith<FileNotFoundException> { resolver.openInputStream(uri) }
        assertNull(resolver.getType(uri))
        assertNull(NotificationImages.uriOf(context, "papo.teste/c:1", "m2", "image/jpeg", payload(10)), "bloqueado, nada novo é guardado")

        NotificationImages.setServing(true)
        assertFailsWith<FileNotFoundException> { resolver.openInputStream(uri) } // o esquecido não volta ao desbloquear
    }

    @Test
    fun imagemQueANotificacaoJaNaoMostraDeixaDeSerEntregue() {
        val m1 = publish(payload(100), line = "m1")
        val m2 = publish(payload(100), line = "m2")

        store.retain("papo.teste/c:1", listOf("m2"))

        assertFailsWith<FileNotFoundException> { resolver.openInputStream(m1) }
        assertContentEquals(payload(100), read(m2))
        store.drop("papo.teste/c:1")
        assertFailsWith<FileNotFoundException> { resolver.openInputStream(m2) }
    }

    @Test
    fun enderecoSemTokenValidoNaoAbreNada() {
        val authority = NotificationImages.authority(context)
        for (path in listOf("", "naoETokenNenhum/imagem", "0123456789abcdef0123456789abcdef/imagem", "../../etc/passwd")) {
            val uri = Uri.parse("content://$authority/$path")
            assertFailsWith<FileNotFoundException>(path) { resolver.openInputStream(uri) }
            assertNull(resolver.getType(uri), path)
        }
    }

    @Test
    fun soLeNaoAceitaEscritaNemAlteracao() {
        val uri = publish(payload(100))

        assertFailsWith<FileNotFoundException> { resolver.openOutputStream(uri) }
        assertFailsWith<UnsupportedOperationException> { resolver.insert(uri, ContentValues()) }
        assertFailsWith<UnsupportedOperationException> { resolver.update(uri, ContentValues(), null, null) }
        assertFailsWith<UnsupportedOperationException> { resolver.delete(uri, null, null) }
        assertContentEquals(payload(100), read(uri))
    }

    @Test
    fun oManifestoNaoExportaOProvedorEConcedeLeituraPorEndereco() {
        val info = assertNotNull(context.packageManager.resolveContentProvider(NotificationImages.authority(context), 0))
        assertFalse(info.exported)
        assertTrue(info.grantUriPermissions)
        assertEquals(context.packageName, info.packageName)
    }

    @Test
    fun aBarraDeNotificacoesRecebeALeituraDoEnderecoEAPerdeQuandoAImagemSai() {
        val systemUi = try {
            context.packageManager.getPackageUid("com.android.systemui", PackageManager.PackageInfoFlags.of(0))
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
        assumeTrue("o aparelho não deixa ver o pacote da barra de notificações", systemUi != null)
        val uri = publish(payload(100))
        val read = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION

        assertEquals(PackageManager.PERMISSION_GRANTED, context.checkUriPermission(uri, -1, systemUi!!, read))
        store.drop("papo.teste/c:1")

        assertEquals(PackageManager.PERMISSION_DENIED, context.checkUriPermission(uri, -1, systemUi, read))
    }

    @Test
    fun nadaVaiParaODiscoNaEntregaDaImagem() {
        val before = filesOnDisk()
        read(publish(payload(1_000_000)))
        assertEquals(before, filesOnDisk())
    }

    /** Cada arquivo das pastas do app em que um provedor comum gravaria, com o tamanho: o que mudar entre duas leituras é arquivo novo. */
    private fun filesOnDisk(): Map<String, Long> {
        val roots = listOfNotNull(context.filesDir, context.cacheDir, context.codeCacheDir, context.noBackupFilesDir, context.externalCacheDir)
        return roots.flatMap { root -> root.walkTopDown().filter(File::isFile).toList() }.associate { it.path to it.length() }
    }
}

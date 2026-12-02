package chat.papo.mobile

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import chat.papo.mobile.chat.MAX_SHARED_TEXT
import chat.papo.mobile.platform.ShareActivity
import chat.papo.mobile.platform.ShareIntents
import chat.papo.mobile.platform.SharedItems
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * O "Compartilhar" do sistema no Android de verdade (`Intent`, `Uri`, o manifesto e o `PackageManager`, que os testes de unidade
 * da JVM não têm): quem aparece na folha, o que a leitura aceita e recusa, e o repasse à activity principal. Só monta e lê
 * `Intent`: não abre activity nem toca nos dados do app instalado.
 */
@RunWith(AndroidJUnit4::class)
class ShareIntentsTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val photo = Uri.parse("content://media/external/images/media/41")
    private val document = Uri.parse("content://com.example.docs/document/7")

    private fun send(type: String) = Intent(Intent.ACTION_SEND).setType(type)

    // Quem aparece na folha

    @Test
    fun oPapoAtendeOCompartilharDeQualquerTipo() {
        for (type in listOf("text/plain", "image/jpeg", "video/mp4", "application/pdf", "audio/mpeg")) {
            for (action in listOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE)) {
                val found = context.packageManager.queryIntentActivities(Intent(action).setType(type).setPackage(context.packageName), 0)
                assertEquals(listOf(ShareActivity::class.java.name), found.map { it.activityInfo.name }, "$action $type")
            }
        }
    }

    // A leitura

    @Test
    fun linkDoSpotifyComoTexto() {
        val intent = send("text/plain")
            .putExtra(Intent.EXTRA_TEXT, "  https://open.spotify.com/track/abc?si=1 \n")
            .putExtra(Intent.EXTRA_SUBJECT, "Uma música")

        assertEquals(SharedItems(emptyList(), "https://open.spotify.com/track/abc?si=1"), ShareIntents.read(context, intent))
    }

    @Test
    fun umArquivoComLegenda() {
        val intent = send("image/jpeg").putExtra(Intent.EXTRA_STREAM, photo).putExtra(Intent.EXTRA_TEXT, "olha")

        assertEquals(SharedItems(listOf(photo), "olha"), ShareIntents.read(context, intent))
    }

    @Test
    fun variosArquivosSemRepetir() {
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE)
            .setType("*/*")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(photo, document, photo))
        intent.clipData = android.content.ClipData.newRawUri(null, document)

        assertEquals(SharedItems(listOf(photo, document), null), ShareIntents.read(context, intent))
    }

    @Test
    fun recusaArquivoDeDentroDoProprioApp() {
        val own = Uri.parse("content://${context.packageName}.shared/abc/foto.jpg")
        val ownOtherUser = Uri.parse("content://10@${context.packageName}.notification/abc")
        val file = Uri.parse("file:///data/data/${context.packageName}/databases/registry.db")
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE)
            .setType("*/*")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(own, ownOtherUser, file, photo))

        assertEquals(SharedItems(listOf(photo), null), ShareIntents.read(context, intent))
        assertNull(ShareIntents.read(context, send("image/jpeg").putExtra(Intent.EXTRA_STREAM, file)))
    }

    @Test
    fun nadaParaEnviarOuOutraAcaoNaoEUmCompartilhamento() {
        assertNull(ShareIntents.read(context, send("text/plain")))
        assertNull(ShareIntents.read(context, send("text/plain").putExtra(Intent.EXTRA_TEXT, "   ")))
        assertNull(ShareIntents.read(context, Intent(Intent.ACTION_VIEW).putExtra(Intent.EXTRA_TEXT, "oi")))
        assertNull(ShareIntents.read(context, null))
    }

    @Test
    fun extraDeTipoErradoNaoDerrubaOResto() {
        val intent = send("image/jpeg").putExtra(Intent.EXTRA_STREAM, "não é um endereço").putExtra(Intent.EXTRA_TEXT, 42)

        assertNull(ShareIntents.read(context, intent))
        val withText = send("image/jpeg").putExtra(Intent.EXTRA_STREAM, 7).putExtra(Intent.EXTRA_TEXT, "ainda vale")
        assertEquals(SharedItems(emptyList(), "ainda vale"), ShareIntents.read(context, withText))
    }

    @Test
    fun textoGrandeECortado() {
        val items = ShareIntents.read(context, send("text/plain").putExtra(Intent.EXTRA_TEXT, "a".repeat(MAX_SHARED_TEXT * 2)))

        assertEquals(MAX_SHARED_TEXT, items?.text?.length)
    }

    // O repasse

    @Test
    fun repasseVaiAoLancadorNaTarefaDoPapo() {
        val forward = assertNotNull(ShareIntents.forward(context, SharedItems(listOf(photo, document), "olha")))

        assertEquals(context.packageManager.getLaunchIntentForPackage(context.packageName)?.component, forward.component)
        assertTrue(forward.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertTrue(forward.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP != 0)
        val uris: List<Uri>? = IntentCompat.getParcelableArrayListExtra(forward, "chat.papo.mobile.extra.SHARED_URIS", Uri::class.java)
        assertEquals(listOf(photo, document), uris)
        // O app não recebeu concessão destes endereços: pedir a concessão faria o sistema recusar o repasse inteiro.
        assertNull(forward.clipData)
        assertEquals(0, forward.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    @Test
    fun aActivityPrincipalLeORepasse() {
        val forward = assertNotNull(ShareIntents.forward(context, SharedItems(listOf(photo, document), "olha")))

        val share = assertNotNull(ShareIntents.receive(context, forward))

        assertEquals("olha", share.text)
        assertEquals(2, share.fileCount)
    }

    @Test
    fun aActivityPrincipalConfereORepasseDeNovo() {
        val own = Uri.parse("content://${context.packageName}.shared/abc/foto.jpg")
        val forged = assertNotNull(ShareIntents.forward(context, SharedItems(listOf(own), null)))

        assertNull(ShareIntents.receive(context, forged))
        // Um "Compartilhar" direto à activity principal não é o repasse.
        assertNull(ShareIntents.receive(context, send("text/plain").putExtra(Intent.EXTRA_TEXT, "oi")))
    }
}

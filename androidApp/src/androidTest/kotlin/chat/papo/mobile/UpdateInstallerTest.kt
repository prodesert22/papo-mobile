package chat.papo.mobile

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.SystemClock
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import chat.papo.mobile.core.crypto.toHex
import chat.papo.mobile.platform.ActivityHolder
import chat.papo.mobile.platform.AndroidUpdateInstaller
import chat.papo.mobile.platform.UpdateStatusReceiver
import chat.papo.mobile.security.AppPrefs
import chat.papo.mobile.update.UpdateException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.security.MessageDigest
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A atualização com o `PackageInstaller` e o certificado de verdade. Nada é instalado: toda sessão é descartada antes de ser
 * entregue ao sistema. As preferências são do teste, e não as do app.
 */
@RunWith(AndroidJUnit4::class)
class UpdateInstallerTest {
    private class FakePrefs : AppPrefs {
        val map = mutableMapOf<String, String>()
        override fun getString(key: String) = map[key]
        override fun putString(key: String, value: String?) {
            if (value == null) map.remove(key) else map[key] = value
        }
    }

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val system = context.packageManager.packageInstaller
    private val prefs = FakePrefs()
    private val installer = AndroidUpdateInstaller(context, prefs, ActivityHolder())
    private val opened = mutableListOf<Int>()

    @After
    fun clean() {
        for (id in opened) runCatching { system.abandonSession(id) }
    }

    private fun open(size: Long) = installer.openSession(size).also { opened += it.id }

    private fun exists(id: Int) = system.mySessions.any { it.sessionId == id }

    /**
     * Espera a sessão [id], já descartada, sair da lista do sistema. O descarte vale na hora, mas o sistema só a tira da lista
     * depois, noutra thread (medido no Android 16: até 87 ms); uma que não sai em [GONE_LIMIT_MS] é um descarte que não aconteceu.
     */
    private fun awaitGone(id: Int) {
        val limit = SystemClock.elapsedRealtime() + GONE_LIMIT_MS
        while (exists(id)) {
            assertTrue(SystemClock.elapsedRealtime() < limit, "a sessão descartada continua no sistema")
            SystemClock.sleep(10)
        }
    }

    @Test
    fun soConfiaNaChaveQueAssinouOAppInstalado() {
        val data = "papo".encodeToByteArray()
        // Feita com `tools/SignUpdate.java` e a keystore de debug do repositório, que assina o APK deste teste.
        val signature = Base64.decode(SIGNATURE, Base64.DEFAULT)

        assertTrue(installer.isSignedLikeThisApp(data, signature))
        assertFalse(installer.isSignedLikeThisApp("Papo".encodeToByteArray(), signature))
        assertFalse(installer.isSignedLikeThisApp(data, ByteArray(signature.size)))
        assertFalse(installer.isSignedLikeThisApp(data, ByteArray(0)))
    }

    @Test
    fun aSessaoEDestePacoteECalculaOHashDoQueFoiGravado() {
        val data = ByteArray(300_000) { (it % 251).toByte() }
        val session = open(data.size.toLong())
        val info = assertNotNull(system.getSessionInfo(session.id))
        assertEquals(context.packageName, info.appPackageName)
        assertEquals(data.size.toLong(), info.size)

        // Em pedaços, e só os primeiros bytes de cada um valem, como na leitura da rede.
        val buffer = ByteArray(64 * 1024)
        var sent = 0
        while (sent < data.size) {
            val count = minOf(buffer.size - 1, data.size - sent)
            data.copyInto(buffer, 0, sent, sent + count)
            session.write(buffer, count)
            sent += count
        }
        assertEquals(MessageDigest.getInstance("SHA-256").digest(data).toHex(), session.finish().toHex())

        session.abandon()
        awaitGone(session.id)
        assertTrue(prefs.map.isEmpty())
        // Descartar de novo não falha, e depois disso não há o que entregar ao sistema.
        session.abandon()
        assertFailsWith<UpdateException> { session.commit() }
    }

    @Test
    fun oProximoDownloadDescartaASessaoQueFicouNoMeio() {
        val left = open(1000)
        left.write(ByteArray(10), 10)
        assertTrue(exists(left.id))

        // O processo morreu aqui: outro instalador, sobre as mesmas preferências, abre a próxima.
        val next = AndroidUpdateInstaller(context, prefs, ActivityHolder()).openSession(1000).also { opened += it.id }
        awaitGone(left.id)
        assertTrue(exists(next.id))
        next.abandon()
    }

    @Test
    fun oReceptorIgnoraUmaSessaoQueOAppNaoEntregou() = runBlocking {
        val session = open(1000)
        val status = Intent(context, UpdateStatusReceiver::class.java)
            .setAction(UpdateStatusReceiver.ACTION)
            .putExtra(PackageInstaller.EXTRA_SESSION_ID, session.id)
            .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
            .putExtra(Intent.EXTRA_INTENT, Intent(Intent.ACTION_VIEW))

        // Escuta antes dos avisos: o fluxo não guarda o que passou.
        val event = async(start = CoroutineStart.UNDISPATCHED) { installer.events.first() }
        UpdateStatusReceiver().onReceive(context, status)
        assertFalse(installer.showConfirmation(session.id), "nenhuma tela é aberta")
        UpdateStatusReceiver().onReceive(context, status.putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE))

        assertNull(withTimeoutOrNull(500) { event.await() })
        event.cancel()
        session.abandon()
    }

    @Test
    fun oReceptorNaoEExportado() {
        assertFalse(context.packageManager.getReceiverInfo(ComponentName(context, UpdateStatusReceiver::class.java), 0).exported)
    }

    private companion object {
        const val GONE_LIMIT_MS = 5_000L
        const val SIGNATURE =
            "PQKUGYPe3jsR5H3JU7Tc43l3BicE598UC6e/mzsqxox78OwmVBfFWDxLyLHOH/d4mLIud56TCD/EwnLpbvSSgh97lw3tpdp/mc418zlXsbJ5ijE8WL6R" +
                "WowUMFXvEt4KZ00VXwg+88F3kXF/bm6zPPHgbV8D0mDPL1D+ii6aw5ObZ4LmP9Ip3NkSXb7YWfsHmChRU6CKXUkIxas4U5gbl+zk4EOnryoY0NWo" +
                "YG7cH1jOAOkOIiihSxUi0KBsPl7x0DN0rSVh24Q05KstJfBJIoQvgzFRtDiZ0vMngzurdp3fp+JBGTPH1UijX+/iHlCJYUm4D/uHTDn6vCoPus4y" +
                "jg=="
    }
}

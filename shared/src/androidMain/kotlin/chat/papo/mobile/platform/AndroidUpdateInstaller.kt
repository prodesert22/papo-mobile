package chat.papo.mobile.platform

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import chat.papo.mobile.security.AppPrefs
import chat.papo.mobile.update.InstallEvent
import chat.papo.mobile.update.UpdateException
import chat.papo.mobile.update.UpdateInstaller
import chat.papo.mobile.update.UpdateProblem
import chat.papo.mobile.update.UpdateSession
import kotlinx.coroutines.flow.Flow
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest

/**
 * A atualização pelo [PackageInstaller] do Android. Os bytes do APK vão direto para a sessão, numa área do sistema fora dos
 * dados do app, e o SHA-256 é calculado enquanto passam. A sessão só aceita este pacote, o sistema confere a assinatura do APK
 * contra a do app instalado, e a confirmação da pessoa é sempre pedida (`USER_ACTION_REQUIRED`): a instalação nunca é silenciosa.
 *
 * Sem biblioteca (regra 13): a que existe para isso, o Ackpine (0.27.0, Apache-2.0), grava as sessões num banco Room sem cifra
 * (regra 8) e só lê o APK de um `Uri`, o que não deixa conferir o conteúdo enquanto ele vai da rede para a sessão.
 *
 * O número da sessão em escrita fica em [prefs] (não é dado de conta): se o processo morre no meio de um download, o próximo a
 * descarta. Uma sessão já entregue ao sistema sai dali e não é tocada, porque ele pode estar esperando a pessoa.
 */
class AndroidUpdateInstaller(context: Context, private val prefs: AppPrefs, private val activities: ActivityHolder) : UpdateInstaller {
    private val app = context.applicationContext
    private val packages = app.packageManager
    private val installer get() = packages.packageInstaller

    override val packageName: String = app.packageName

    override val abis: List<String> = Build.SUPPORTED_ABIS.toList()

    override val events: Flow<InstallEvent> = UpdateStatus.events

    override fun isSignedLikeThisApp(data: ByteArray, signature: ByteArray): Boolean {
        val info = try {
            packages.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
        // Com mais de um signatário não há uma chave só que responda pelo app (as releases têm um).
        val certificate = info?.takeIf { !it.hasMultipleSigners() }?.apkContentsSigners?.singleOrNull() ?: return false
        return isUpdateSignedBy(certificate.toByteArray(), data, signature)
    }

    override fun openSession(size: Long): UpdateSession {
        discardLeftover()
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(packageName)
            setSize(size)
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
            }
        }
        return storing {
            val id = installer.createSession(params)
            prefs.putString(PREF_SESSION, id.toString())
            try {
                val session = installer.openSession(id)
                try {
                    Session(id, session, session.openWrite(APK_NAME, 0, size))
                } catch (e: Exception) {
                    session.close()
                    throw e
                }
            } catch (e: Exception) {
                discardLeftover()
                throw e
            }
        }
    }

    override fun showConfirmation(sessionId: Int): Boolean {
        val confirmation = UpdateStatus.confirmationFor(sessionId) ?: return false
        val activity = activities.current ?: return false
        return try {
            activity.startActivity(confirmation)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    /** Descarta a sessão que ficou em escrita, se alguma ficou. */
    private fun discardLeftover() {
        val id = prefs.getString(PREF_SESSION)?.toIntOrNull() ?: return
        prefs.putString(PREF_SESSION, null)
        try {
            installer.abandonSession(id)
        } catch (_: SecurityException) {
            // O sistema já a tinha apagado.
        }
    }

    private inner class Session(
        override val id: Int,
        private val session: PackageInstaller.Session,
        private val out: OutputStream,
    ) : UpdateSession {
        private val digest = MessageDigest.getInstance("SHA-256")

        override fun write(bytes: ByteArray, length: Int) = storing {
            out.write(bytes, 0, length)
            digest.update(bytes, 0, length)
        }

        override fun finish(): ByteArray = storing {
            session.fsync(out)
            out.close()
            digest.digest()
        }

        override fun commit() {
            val intent = Intent(app, UpdateStatusReceiver::class.java).setAction(UpdateStatusReceiver.ACTION)
            // O sistema escreve o andamento no Intent, por isso ele é mutável; é explícito, para um receptor não exportado.
            val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val status = PendingIntent.getBroadcast(app, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutable)
            UpdateStatus.expect(id)
            rejecting { session.commit(status.intentSender) }
            prefs.putString(PREF_SESSION, null)
            session.close()
        }

        override fun abandon() {
            runCatching { out.close() }
            runCatching { session.abandon() }
            runCatching { session.close() }
            if (prefs.getString(PREF_SESSION) == id.toString()) prefs.putString(PREF_SESSION, null)
        }
    }

    /** Roda [block], que grava na sessão: uma falha de escrita é quase sempre falta de espaço, e as outras são da sessão. */
    private inline fun <T> storing(block: () -> T): T = try {
        block()
    } catch (e: IOException) {
        throw UpdateException(UpdateProblem.Storage, e)
    } catch (e: RuntimeException) {
        throw asRejected(e)
    }

    private inline fun rejecting(block: () -> Unit) = try {
        block()
    } catch (e: RuntimeException) {
        throw asRejected(e)
    }

    /** A sessão que sumiu ([SecurityException]), o estado dela ou um limite do sistema ([IllegalStateException]). O resto é defeito e sobe. */
    private fun asRejected(e: RuntimeException): Exception =
        if (e is SecurityException || e is IllegalStateException || e is IllegalArgumentException) UpdateException(UpdateProblem.Rejected, e) else e

    private companion object {
        const val PREF_SESSION = "update.session"
        const val APK_NAME = "papo.apk"
    }
}

package chat.papo.mobile.platform

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.IntentCompat
import chat.papo.mobile.update.InstallEvent
import chat.papo.mobile.update.UpdateProblem
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * O andamento da instalação que o app entregou ao sistema. O sistema responde ao [UpdateStatusReceiver], que ele mesmo cria, e
 * daqui o [AndroidUpdateInstaller] o lê. Só a sessão de [expect] vale: de qualquer outra (a de um processo anterior, por
 * exemplo) não se abre tela nenhuma.
 */
internal object UpdateStatus {
    private var expected: Int? = null
    private var confirmation: Intent? = null
    private val _events = MutableSharedFlow<InstallEvent>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val events: SharedFlow<InstallEvent> = _events.asSharedFlow()

    /** Passa a valer a sessão [sessionId], sem confirmação ainda. */
    @Synchronized
    fun expect(sessionId: Int) {
        expected = sessionId
        confirmation = null
    }

    /** A tela de confirmação do sistema para [sessionId], enquanto ela ainda espera a pessoa. */
    @Synchronized
    fun confirmationFor(sessionId: Int): Intent? = confirmation?.takeIf { sessionId == expected }

    @Synchronized
    fun needsConfirmation(sessionId: Int, intent: Intent) {
        if (sessionId != expected) return
        confirmation = intent
        _events.tryEmit(InstallEvent.NeedsConfirmation(sessionId))
    }

    @Synchronized
    fun failed(sessionId: Int, problem: UpdateProblem) {
        if (sessionId != expected) return
        expected = null
        confirmation = null
        _events.tryEmit(InstallEvent.Failed(sessionId, problem))
    }
}

/**
 * Recebe do [PackageInstaller] o andamento da sessão de atualização. Não é exportado: só o `PendingIntent` que o app deu à
 * sessão chega aqui, e a tela de confirmação que ele traz é do sistema. Não abre nada: guarda a confirmação em [UpdateStatus],
 * e o código comum decide se ela abre agora (app na tela, sem chamada) ou espera a pessoa tocar em "Instalar". Não há o que
 * fazer com o sucesso: o sistema encerra o app para trocá-lo, e quem o recebe já é a versão nova.
 */
class UpdateStatusReceiver : BroadcastReceiver() {
    // A constante da verificação de desenvolvedor (API 36.1) é só o nome do extra: antes dela, ele nunca vem.
    @SuppressLint("InlinedApi")
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, NO_SESSION)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (sessionId == NO_SESSION || status == PackageInstaller.STATUS_SUCCESS) return
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirmation = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
            if (confirmation != null) {
                UpdateStatus.needsConfirmation(sessionId, confirmation)
            } else {
                UpdateStatus.failed(sessionId, UpdateProblem.Rejected)
            }
            return
        }
        val unverifiedDeveloper = intent.hasExtra(PackageInstaller.EXTRA_DEVELOPER_VERIFICATION_FAILURE_REASON)
        UpdateStatus.failed(sessionId, if (unverifiedDeveloper) UpdateProblem.DeveloperVerification else installProblem(status))
    }

    companion object {
        const val ACTION = "chat.papo.mobile.UPDATE_STATUS"
        private const val NO_SESSION = -1
    }
}

/** O motivo de uma falha do [PackageInstaller]. Uma assinatura diferente da instalada chega como conflito. */
internal fun installProblem(status: Int): UpdateProblem = when (status) {
    PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateProblem.Cancelled
    PackageInstaller.STATUS_FAILURE_BLOCKED -> UpdateProblem.Blocked
    PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateProblem.Storage
    PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> UpdateProblem.Incompatible
    else -> UpdateProblem.Rejected
}

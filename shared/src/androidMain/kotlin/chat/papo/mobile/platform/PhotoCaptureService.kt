package chat.papo.mobile.platform

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.annotation.DrawableRes
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Mantém o processo do app vivo enquanto a câmera do sistema tira a foto que ele pediu ([rememberPhotoCapture]). A câmera
 * ocupa a tela, o app vai para o segundo plano e, num aparelho com pouca memória livre (a própria câmera gasta muita), o
 * sistema mata o processo em segundos; como a foto só existe na memória dele ([PhotoCaptureStore], regra 8), ela se perde: a
 * câmera grava num processo novo, que não sabe da captura, mostra a confirmação preta e nada volta como anexo. Um serviço em
 * primeiro plano tira o processo da fila dos que o sistema mata primeiro.
 *
 * É um serviço curto (`shortService` no Android 14 ou mais; antes disso o tipo não existe e ele roda sem tipo): o sistema dá
 * a ele cerca de três minutos, o mesmo teto que o bloqueio do app espera pela foto, e ao fim chama [onTimeout]. Sobe com a
 * captura e desce com ela (foto, desistência, falha ou bloqueio), por quem observa [PhotoCaptureStore.inFlight]. Não guarda
 * nada: se o sistema o recriar sem captura em curso, ele sai na hora.
 */
class PhotoCaptureService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // O sistema exige o primeiro plano depois de `startForegroundService`, mesmo que seja para sair em seguida.
        val entered = enterForeground()
        inForeground = entered
        if (!entered || !PhotoCapture.store.inFlight.value) leave()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        inForeground = false
        super.onDestroy()
    }

    /** O tempo do serviço curto acabou (Android 14); a captura que ainda estiver aberta segue sem a proteção. */
    override fun onTimeout(startId: Int) = leave()

    /** O mesmo aviso, na forma do Android 15 em diante. */
    override fun onTimeout(startId: Int, fgsType: Int) = leave()

    @SuppressLint("InlinedApi")
    private fun enterForeground(): Boolean = try {
        // Nas versões sem o tipo, o `ServiceCompat` o descarta e o serviço sobe sem tipo.
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notice(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE)
        true
    } catch (_: Exception) {
        // O sistema não deixou entrar em primeiro plano: a captura segue, só sem a proteção.
        false
    }

    private fun leave() {
        inForeground = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        internal const val NOTIFICATION_ID = 4205
        private const val CHANNEL_ID = "papo.capture"

        /** O ícone de uma cor da barra de status, que mora nos recursos do app; o grafo o entrega antes de qualquer captura. */
        @Volatile
        @DrawableRes
        internal var smallIcon: Int = android.R.drawable.stat_sys_upload

        /** O texto da notificação, já lido de `strings.xml` (regra 10); sem ele, só o nome do app aparece. */
        @Volatile
        internal var text: String? = null

        /** Sobe o serviço para a captura que acabou de começar. Chame com o app ainda na tela; uma recusa do sistema não impede a captura. */
        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, PhotoCaptureService::class.java))
            } catch (_: Exception) {
                // Sem o serviço a captura continua como antes, só mais exposta a o sistema matar o processo.
            }
        }

        /**
         * O serviço já entrou em primeiro plano. Até lá ele não pode ser parado de fora: um `stopService` antes de
         * `startForeground` faz o sistema derrubar o processo (`ForegroundServiceDidNotStartInTimeException`). Só a thread
         * principal mexe nele (o serviço e quem observa a captura rodam nela).
         */
        @Volatile
        private var inForeground = false

        /**
         * A captura acabou: o serviço desce. Se ele ainda não começou (a captura acabou logo depois de pedir o serviço), não há
         * o que parar: ao começar ele entra em primeiro plano, vê que não há captura em curso e sai sozinho.
         */
        fun stop(context: Context) {
            if (!inForeground) return
            try {
                context.stopService(Intent(context, PhotoCaptureService::class.java))
            } catch (_: Exception) {
            }
        }

        private fun notice(context: Context): Notification {
            val appName = context.applicationInfo.loadLabel(context.packageManager).toString()
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, text ?: appName, NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(false)
                },
            )
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(smallIcon)
                .setContentTitle(appName)
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setShowWhen(false)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .build()
        }
    }
}

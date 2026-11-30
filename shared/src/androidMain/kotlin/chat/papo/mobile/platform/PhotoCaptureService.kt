package chat.papo.mobile.platform

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.annotation.DrawableRes
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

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
 *
 * Sobe por `startService`, com o app ainda na tela, e só então entra em primeiro plano: assim nada promete ao sistema um
 * `startForeground`. Com `startForegroundService`, toda saída sem ele (o sistema recusou o primeiro plano, a captura acabou
 * antes de o serviço começar) fazia o sistema derrubar o processo (`ForegroundServiceDidNotStartInTimeException`); agora uma
 * recusa só deixa a captura sem a proteção.
 */
class PhotoCaptureService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!PhotoCapture.store.inFlight.value || !enterForeground()) leave()
        return START_NOT_STICKY
    }

    /** O tempo do serviço curto acabou (Android 14); a captura que ainda estiver aberta segue sem a proteção. */
    override fun onTimeout(startId: Int) = leave()

    /** O mesmo aviso, na forma do Android 15 em diante. */
    override fun onTimeout(startId: Int, fgsType: Int) = leave()

    private fun enterForeground(): Boolean = try {
        // O `ServiceCompat` repassa o tipo como veio: do Android 10 ao 13 o `shortService` não existe, e o sistema recusaria
        // o primeiro plano. Ali o serviço sobe sem tipo.
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notice(this), type)
        true
    } catch (_: Exception) {
        // O sistema não deixou entrar em primeiro plano: a captura segue, só sem a proteção.
        false
    }

    private fun leave() {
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

        /**
         * Sobe o serviço para a captura que acabou de começar. Chame com o app ainda na tela: fora dela o sistema não deixa um
         * app subir serviço, e a recusa só deixa a captura sem a proteção.
         */
        fun start(context: Context) {
            try {
                context.startService(Intent(context, PhotoCaptureService::class.java))
            } catch (_: Exception) {
                // Sem o serviço a captura continua como antes, só mais exposta a o sistema matar o processo.
            }
        }

        /** A captura acabou: o serviço desce (um que ainda não começou nem chega a começar). */
        fun stop(context: Context) {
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

package chat.papo.mobile.platform

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.annotation.DrawableRes
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import chat.papo.mobile.chat.BackgroundService
import chat.papo.mobile.chat.ServiceVerdict
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.background_notice_channel
import chat.papo.mobile.resources.background_notice_reopen
import chat.papo.mobile.resources.background_notice_reopen_channel
import chat.papo.mobile.resources.background_notice_stop
import chat.papo.mobile.resources.background_notice_text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString

/**
 * O serviço em primeiro plano das "Notificações em segundo plano": mantém o processo vivo para o tempo real seguir ligado com
 * o app fora da tela. Não faz nada de rede nem de dados: quem decide e quem conecta é o código comum (`BackgroundNotifications`
 * e as sessões das contas); aqui só se sobe e se desce o serviço do Android. Um serviço só, para todas as contas.
 *
 * O tipo é `remoteMessaging` (permissão `FOREGROUND_SERVICE_REMOTE_MESSAGING`, sem limite de horas e permitido a partir do
 * `BOOT_COMPLETED`). Antes do Android 14 esse tipo não existe: o `ServiceCompat` o descarta e o serviço roda sem tipo.
 *
 * O sistema pode subir o serviço sozinho (reiniciar o aparelho, atualizar o app, reiniciar depois de matar o processo). Nesses
 * casos o processo nasce sem tela, e quem abre os dados é [BackgroundNotifications.onServiceStarted]. Se o sistema não deixar
 * o serviço entrar em primeiro plano (`ForegroundServiceStartNotAllowedException`, Android 12 ou mais), o código comum mostra o
 * aviso "Abra o Papo para voltar a receber notificações" em vez de fingir que está conectado.
 *
 * A notificação permanente é de importância baixa, sem som, com a ação "Desligar", que desliga a opção. O Android 13 deixa a
 * pessoa dispensá-la sem parar o serviço; o "Parar" do gerenciador de tarefas mata o processo sem aviso.
 */
class BackgroundSyncService : Service() {
    // O dono do que o serviço carrega e atualiza: nasce e morre com ele.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** As decisões do código comum; nulas se a `Application` não expõe o grafo ou a plataforma não tem a opção. */
    private val common get() = (application as? NotificationActionHost)?.graph?.background

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val decisions = common
        if (intent?.action == ACTION_STOP) {
            decisions?.setEnabled(false)
            leave()
            return START_NOT_STICKY
        }
        requested = true
        if (!enterForeground(null)) {
            requested = false
            decisions?.onServiceRefused()
            stopSelf()
            return START_NOT_STICKY
        }
        if (decisions == null) {
            // O sistema exige o primeiro plano depois de `startForegroundService`; sem o que decidir, sai logo.
            leave()
            return START_NOT_STICKY
        }
        scope.launch {
            // Os textos vêm de `strings.xml` (regra 10) e levam um instante; a notificação já está de pé sem eles.
            val texts = loadTexts()
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, permanent(this@BackgroundSyncService, texts))
            if (decisions.onServiceStarted() == ServiceVerdict.Stop) leave()
        }
        // O sistema recria o serviço depois de matar o processo; ao recriar, `onServiceStarted` decide de novo.
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        // Acabou sem ninguém pedir (o sistema o derrubou): o código comum precisa saber.
        if (requested) common?.onServiceStopped()
        super.onDestroy()
    }

    /** `false` se o sistema não deixou entrar em primeiro plano. Qualquer falha aqui significa que o serviço não pode subir. */
    @SuppressLint("InlinedApi")
    private fun enterForeground(texts: Texts?): Boolean = try {
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            permanent(this, texts),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
        )
        true
    } catch (_: Exception) {
        false
    }

    private fun leave() {
        requested = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Os textos já lidos de `strings.xml`. */
    internal class Texts(val channel: String, val connected: String, val stop: String, val reopen: String, val reopenChannel: String)

    internal companion object {
        const val NOTIFICATION_ID = 4203
        const val REOPEN_NOTIFICATION_ID = 4204
        private const val CHANNEL_ID = "papo.background"
        private const val REOPEN_CHANNEL_ID = "papo.background.reopen"
        private const val ACTION_STOP = "chat.papo.mobile.background.STOP"

        /** O ícone de uma cor da barra de status, que mora nos recursos do app; o grafo o entrega antes de qualquer serviço subir. */
        @Volatile
        @DrawableRes
        var smallIcon: Int = android.R.drawable.stat_sys_data_bluetooth

        /**
         * O código comum quer o serviço de pé. Serve para o [onDestroy] distinguir o fim pedido do que o sistema impôs, e
         * é refeito pelo sistema ao reiniciar o serviço.
         */
        @Volatile
        var requested = false

        suspend fun loadTexts() = Texts(
            channel = getString(Res.string.background_notice_channel),
            connected = getString(Res.string.background_notice_text),
            stop = getString(Res.string.background_notice_stop),
            reopen = getString(Res.string.background_notice_reopen),
            reopenChannel = getString(Res.string.background_notice_reopen_channel),
        )

        /** O toque em "Desligar": chega ao serviço, que desliga a opção. */
        private fun stopIntent(context: Context): PendingIntent = PendingIntent.getService(
            context,
            1,
            Intent(context, BackgroundSyncService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private fun openApp(context: Context): PendingIntent? = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

        /** O canal precisa existir antes de a notificação do primeiro plano aparecer; sem os textos, usa o nome do app e o troca depois. */
        private fun permanent(context: Context, texts: Texts?): Notification {
            val appName = context.applicationInfo.loadLabel(context.packageManager).toString()
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, texts?.channel ?: appName, NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(false)
                },
            )
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(smallIcon)
                .setContentTitle(appName)
                .setContentText(texts?.connected)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setShowWhen(false)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(openApp(context))
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .apply {
                    texts?.let {
                        addAction(NotificationCompat.Action.Builder(0, it.stop, stopIntent(context)).setAuthenticationRequired(false).build())
                    }
                }
                .build()
        }

        /** O aviso comum de que o serviço não subiu sozinho. Sem conteúdo do app: nada de conta nem de mensagem. */
        fun reopenNotice(context: Context, texts: Texts): Notification {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(REOPEN_CHANNEL_ID, texts.reopenChannel, NotificationManager.IMPORTANCE_DEFAULT).apply {
                    setShowBadge(false)
                },
            )
            return NotificationCompat.Builder(context, REOPEN_CHANNEL_ID)
                .setSmallIcon(smallIcon)
                .setContentTitle(context.applicationInfo.loadLabel(context.packageManager).toString())
                .setContentText(texts.reopen)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setContentIntent(openApp(context))
                .build()
        }
    }
}

/**
 * Executa o que o código comum decide sobre o serviço ([chat.papo.mobile.chat.BackgroundNotifications]): sobe e para o
 * [BackgroundSyncService] e mostra ou tira o aviso de reabrir. [smallIcon] é o ícone de uma cor da barra de status, dos
 * recursos do aplicativo.
 */
class AndroidBackgroundService(context: Context, @DrawableRes smallIcon: Int) : BackgroundService {
    private val app = context.applicationContext

    // Dono da leitura dos textos do aviso; o grafo, dono deste objeto, o fecha em [close].
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        BackgroundSyncService.smallIcon = smallIcon
    }

    override fun start(): Boolean {
        BackgroundSyncService.requested = true
        return try {
            app.startForegroundService(Intent(app, BackgroundSyncService::class.java))
            true
        } catch (_: Exception) {
            // `ForegroundServiceStartNotAllowedException` (Android 12 ou mais) ou o equivalente antigo: início em segundo plano sem permissão.
            BackgroundSyncService.requested = false
            false
        }
    }

    override fun stop() {
        BackgroundSyncService.requested = false
        app.stopService(Intent(app, BackgroundSyncService::class.java))
    }

    override fun showReopenNotice() {
        scope.launch {
            try {
                val texts = BackgroundSyncService.loadTexts()
                // Sem a permissão de notificar o aviso não aparece, e `notify` falharia.
                val manager = app.getSystemService(NotificationManager::class.java)
                if (manager.areNotificationsEnabled()) manager.notify(BackgroundSyncService.REOPEN_NOTIFICATION_ID, BackgroundSyncService.reopenNotice(app, texts))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Um aviso que não saiu não pode derrubar quem o pediu: a pessoa só não é lembrada.
            }
        }
    }

    override fun clearReopenNotice() {
        app.getSystemService(NotificationManager::class.java).cancel(BackgroundSyncService.REOPEN_NOTIFICATION_ID)
    }

    override fun close() = scope.cancel()
}

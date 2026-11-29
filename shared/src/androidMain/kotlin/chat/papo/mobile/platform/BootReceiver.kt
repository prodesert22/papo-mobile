package chat.papo.mobile.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Recebe `BOOT_COMPLETED` (o aparelho reiniciou e a pessoa o destravou) e `MY_PACKAGE_REPLACED` (o app foi atualizado, o que
 * também derruba o serviço). Não é exportado: só o sistema o chama. Não decide nada: o código comum
 * ([chat.papo.mobile.chat.BackgroundNotifications.onBoot]) vê a opção, a permissão e o bloqueio do app e sobe o serviço ou
 * mostra o aviso de reabrir. Roda e acaba no `onReceive`, que não espera por rede nem por banco.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        (context.applicationContext as? NotificationActionHost)?.graph?.background?.onBoot()
    }
}

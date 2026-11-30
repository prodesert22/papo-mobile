package chat.papo.mobile.platform

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import chat.papo.mobile.AppGraph
import chat.papo.mobile.chat.NotificationAction
import chat.papo.mobile.chat.NotificationActionOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * A `Application` do app, de onde o receptor, a activity das ações (e o [BootReceiver] e o [BackgroundSyncService]) tiram o
 * grafo e o dono da activity da frente: o sistema é quem cria cada um deles, e não há outro caminho até lá.
 */
interface NotificationActionHost {
    val graph: AppGraph

    /** A activity em primeiro plano, de onde a biometria se mostra: a activity das ações se põe aqui enquanto pede a digital. */
    val activities: ActivityHolder
}

/**
 * Recebe "Marcar como lida" e "Responder" das notificações do app que uma sessão, ou o app sem bloqueio, atende sem tela
 * ([chat.papo.mobile.chat.ActionVariant.Receiver]). Não é exportado: só os `PendingIntent` do próprio app chegam aqui, mas o
 * que vem no `Intent` não é confiável e passa por [NotificationIntents.parseAction]. Não decide nada: leva a ação ao grafo,
 * que a entrega à conta, abrindo a sessão sem a pessoa se o bloqueio está desligado (e, com o app bloqueado, devolve
 * [NotificationActionOutcome.OpenApp]).
 *
 * O trabalho segue depois de `onReceive` (o pedido ao servidor leva tempo), preso por [goAsync] e limitado a [BUDGET],
 * bem abaixo do que o sistema dá a um receptor; se a sessão não abre a tempo, o que se tenta é abrir o app, como no
 * bloqueado, e o trabalho em curso termina por conta do grafo. Abrir o app é um esforço: no Android 12 ou mais um receptor
 * lançado por uma notificação não pode iniciar uma activity, e então só a pessoa tocar na notificação abre o app.
 */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = NotificationIntents.parseAction(intent) ?: return
        val app = context.applicationContext
        val graph = (app as? NotificationActionHost)?.graph ?: return
        val result = goAsync()
        graph.scope.launch {
            try {
                val outcome = withTimeoutOrNull(BUDGET) { graph.notificationActions.handle(action) }
                if (outcome == null || outcome == NotificationActionOutcome.OpenApp) openApp(app, action)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Nada daqui sobe para o app: a ação falha sem conteúdo no registro (regra 5) e a notificação segue como está.
            } finally {
                result.finish()
            }
        }
    }

    private fun openApp(context: Context, action: NotificationAction) {
        val open = NotificationIntents.openApp(context, action) ?: return
        try {
            context.startActivity(open)
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
    }

    private companion object {
        /** O tempo que a ação tem, com folga sobre os 10 s que o sistema dá a um receptor em primeiro plano. */
        val BUDGET = 8.seconds
    }
}

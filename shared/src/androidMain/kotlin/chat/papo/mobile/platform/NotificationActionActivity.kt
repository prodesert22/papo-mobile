package chat.papo.mobile.platform

import android.content.ActivityNotFoundException
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import chat.papo.mobile.AppGraph
import chat.papo.mobile.chat.NotificationAction
import chat.papo.mobile.chat.NotificationActionOutcome
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.notif_action_mark_read
import chat.papo.mobile.resources.notif_action_reply
import chat.papo.mobile.resources.notif_action_unlock_subtitle
import chat.papo.mobile.security.AuthPrompt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString

/**
 * Faz "Marcar como lida" e "Responder" quando só a digital abre a sessão: o app bloqueado, sem sessão, não pode agir pelo
 * receptor (que não tem tela para o pedido). Sem conteúdo e transparente (tema `Theme.Papo.Invisible`), fora dos recentes, sem
 * histórico e numa tarefa própria: a pessoa não vê o app, só o pedido de digital do sistema, que diz o que vai ser feito.
 *
 * Quem decide é o [chat.papo.mobile.chat.NotificationActionRunner]: com a sessão já aberta (a notificação é de antes de um
 * desbloqueio) a ação roda na hora e sem pedido; com o bloqueio desligado, abre a sessão sem a pessoa; com ele ligado, pede a
 * digital. Cancelar ou falhar o pedido não faz nada e a notificação fica como está. Nada aparece antes de o pedido passar.
 *
 * Depois de agir a activity fecha, e o app já não tem tela: o `ProcessLifecycleOwner` conta esta activity como o app na tela e
 * o fim dela como a saída, então o bloqueio automático vale como numa saída comum ("na hora" fecha a sessão de novo). Se há
 * uma resposta ainda saindo, o grafo segura o bloqueio até ela sair (ver `AppGraph.notificationActionRunner`), sem manter esta
 * activity aberta por cima do que a pessoa estava fazendo.
 *
 * Não é exportada: só os `PendingIntent` do próprio app chegam aqui, e o que vem no `Intent` passa por
 * [NotificationIntents.parseAction].
 */
class NotificationActionActivity : FragmentActivity() {
    /** O dono do que esta activity inicia: nasce e morre com ela. A ação em curso é do grafo e segue sem ela. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var host: NotificationActionHost? = null
    private var action: NotificationAction? = null
    private var started = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val host = application as? NotificationActionHost
        val action = NotificationIntents.parseAction(intent)
        // Recriada pelo sistema (o processo morreu no meio do pedido): a ação não se repete, porque o texto da resposta se perdeu.
        if (host == null || action == null || savedInstanceState != null) {
            finish()
            return
        }
        this.host = host
        this.action = action
        // O pedido de digital se mostra na activity da frente: esta.
        host.activities.attach(this)
    }

    override fun onStart() {
        super.onStart()
        val host = host ?: return
        val action = action ?: return
        if (started) return
        started = true
        scope.launch { run(host.graph, action) }
    }

    private suspend fun run(graph: AppGraph, action: NotificationAction) {
        try {
            val outcome = graph.notificationActionRunner.run(action, prompt(action))
            if (outcome == NotificationActionOutcome.OpenApp) openApp(action)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Nada daqui sobe para o app: a ação falha sem conteúdo no registro (regra 5) e a notificação segue como está.
        } finally {
            finish()
        }
    }

    /** O pedido de digital diz o que vai ser feito, sem dizer onde: nada da conversa aparece antes de a digital passar. */
    private suspend fun prompt(action: NotificationAction): AuthPrompt {
        val title = when (action) {
            is NotificationAction.MarkRead -> getString(Res.string.notif_action_mark_read)
            is NotificationAction.Reply -> getString(Res.string.notif_action_reply)
        }
        return AuthPrompt(title, getString(Res.string.notif_action_unlock_subtitle))
    }

    private fun openApp(action: NotificationAction) {
        val open = NotificationIntents.openApp(this, action) ?: return
        try {
            startActivity(open)
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
    }

    override fun onDestroy() {
        host?.activities?.detach(this)
        scope.cancel()
        super.onDestroy()
    }
}

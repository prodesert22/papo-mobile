package chat.papo.mobile

import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.Intent
import chat.papo.mobile.chat.RecentPushes
import chat.papo.mobile.chat.readPush
import chat.papo.mobile.platform.NotificationActionHost
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

/**
 * O serviço do Firebase Cloud Messaging. O papo-push manda mensagens com bloco de notificação (título e texto) e, em
 * `data`, o canal e a mensagem. Com o app em segundo plano ou fechado o SDK, sozinho, mostraria a notificação (canal, ícone e
 * cor vêm do manifesto) e nenhum código do app rodaria, sem como pôr "Marcar como lida" e "Responder" nela. Por isso o app
 * a mostra: [handleIntent] pega o push antes do SDK e monta a notificação do app, equivalente à do sistema e com os botões
 * (ver `AppGraph.showPush`).
 *
 * `handleIntent` é público e sobrescrevível no `firebase-messaging` 26.0.2, e é o único ponto antes de o SDK mostrar a
 * notificação: com o app fora da tela, o SDK a mostra dentro do próprio `handleIntent` e nunca chama [onMessageReceived].
 * O que sobrescrever custa, no caminho em que o app mostra o push (o `super` não roda):
 *  - a conferência de duplicata pelo `google.message_id` (os dez últimos): [RecentPushes] a substitui, com as últimas 32;
 *  - o relatório de entrega do FCM (`MessagingAnalytics.logNotificationReceived`, só vale com `google.c.a.e`, que o servidor
 *    não manda, ou com a exportação das métricas de entrega ao BigQuery, que o app não liga; a classe não é pública);
 *  - a confirmação "mensagem tratada" aos Serviços do Google (`Rpc.messageHandled`): a classe vem de uma dependência só de
 *    execução do SDK (`play-services-cloud-messaging`), que o app não enxerga ao compilar, e não é chamada por reflexão;
 *  - o `gcm.n.noui` (notificação sem tela), a imagem (`gcm.n.image`) e as opções de som e vibração do bloco de notificação,
 *    que o servidor não usa: o som e a vibração vêm do canal, que a pessoa configura no Android.
 * Qualquer coisa que não seja um push de mensagem que dê para mostrar (renovação de token, outras ações, dados que não se
 * leem, qualquer falha) segue ao `super` sem mudança, e o SDK faz o que sempre fez: nenhum push se perde por este código.
 *
 * Com o app na frente nada muda: o WebSocket já tratou a mensagem, e o push é largado, como antes. Uma mensagem só de dados,
 * que o servidor não manda hoje, cairia em [onMessageReceived] e passa pela mesma função ([showOwn]); sem texto não há o que
 * mostrar, e ela é largada. Nada do que o push traz vai para registro (regra 5).
 */
class PapoMessagingService : FirebaseMessagingService() {
    /**
     * Roda sem sessão de conta e até sem o app desbloqueado: só publica o token. Cada conta o registra no servidor dela
     * quando a sessão existe. O token não vai para log.
     *
     * O Firebase 26 marcou este método como obsoleto em favor de `onRegistered`, que entrega o id da instalação (envio
     * direto, só com `firebase_messaging_installation_id_enabled` no manifesto). O papo-push manda para o token do FCM
     * (`PushDeviceRequest.token`), então é o `onNewToken` que serve, e ele continua sendo chamado por padrão.
     */
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onNewToken(token: String) {
        (application as PapoApplication).pushTokens.onNewToken(token)
    }

    /** O Firebase entrega os intents numa thread só (`Firebase-Messaging-Intent-Handle`), e fora da principal. */
    override fun handleIntent(intent: Intent) {
        if (!showOwn(intent)) super.handleIntent(intent)
    }

    /** O app cuidou do intent? Só uma mensagem comum do FCM entra; o resto, e qualquer falha, é do Firebase. */
    private fun showOwn(intent: Intent): Boolean {
        if (intent.action != ACTION_RECEIVE || !isMessageType(intent)) return false
        val extras = intent.extras ?: return false
        return try {
            showOwn(RemoteMessage(extras))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Nenhuma falha daqui pode perder o push: o Firebase o mostra do jeito de sempre. O conteúdo não vai para registro.
            false
        }
    }

    /** Com o app na frente, o push é largado de propósito (ver a classe); uma mensagem só de dados sem texto também. */
    override fun onMessageReceived(message: RemoteMessage) {
        showOwn(message)
    }

    /**
     * A única função que mostra um push, por [handleIntent] e por [onMessageReceived]. Verdadeiro se o app cuidou da
     * mensagem (mostrou, ou largou a duplicata); falso se ela não é do app ou não dá para mostrar, e então o Firebase a trata.
     */
    private fun showOwn(message: RemoteMessage): Boolean {
        val graph = (application as? NotificationActionHost)?.graph ?: return false
        // Como o Firebase: com o app na frente o WebSocket já avisou.
        if (isAppForeground()) return false
        val notification = message.notification
        val push = readPush(notification?.title, notification?.body, message.data, message.sentTime) ?: return false
        // A duplicata é pela mensagem do Papo, não pelo id do Firebase: um reenvio do servidor para a mesma mensagem chega com
        // outro id do Firebase e, numa notificação que junta as mensagens da conversa, viraria uma linha repetida.
        synchronized(recent) { if (!recent.firstSight(push.messageId)) return true }
        // Já numa thread do Firebase: o que bloqueia aqui não segura a principal. O texto dos botões vem dos recursos, que só têm API suspensa.
        // O push sai logo; depois, com uma sessão que atende sem a pessoa, espera até 8 s pela imagem de quem escreveu, e o serviço
        // fica de pé nesse tempo (ver `AppGraph.showPush`).
        return runBlocking { graph.showPush(push) }
    }

    /** O mesmo teste do Firebase: tela de bloqueio à vista ou app fora da frente contam como segundo plano. */
    private fun isAppForeground(): Boolean {
        if (getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true) return false
        val pid = android.os.Process.myPid()
        val processes = getSystemService(ActivityManager::class.java)?.runningAppProcesses ?: return false
        return processes.any { it.pid == pid && it.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND }
    }

    /** O Firebase só entrega ao app, como mensagem comum, a de tipo `gcm` (ou sem tipo); os outros tipos são dele. */
    private fun isMessageType(intent: Intent): Boolean = intent.getStringExtra("message_type").let { it == null || it == "gcm" }

    private companion object {
        /** A ação do intent de uma mensagem do FCM (`FirebaseMessagingService.ACTION_REMOTE_INTENT`, que não é pública). */
        const val ACTION_RECEIVE = "com.google.android.c2dm.intent.RECEIVE"

        /** Os últimos pushes mostrados, do processo todo (o serviço nasce e morre a cada mensagem). */
        val recent = RecentPushes()
    }
}

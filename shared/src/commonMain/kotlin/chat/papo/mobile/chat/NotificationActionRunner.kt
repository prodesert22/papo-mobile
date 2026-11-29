package chat.papo.mobile.chat

import chat.papo.mobile.security.AuthPrompt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Como uma ação de notificação chega a uma sessão que a atenda, conforme o que há no momento de agir. */
enum class ActionAccess {
    /** Há sessão aberta (a da tela, ou a que ficou atrás do bloqueio com o serviço do segundo plano): age na hora. */
    UseSession,

    /** Sem sessão e sem bloqueio no app: abre a sessão sem a pessoa (o mesmo caminho do receptor de boot) e age. */
    OpenWithoutUser,

    /** Sem sessão e com o bloqueio ligado, mas com tela para pedir a digital: pede, abre a sessão e age. */
    Unlock,

    /** Sem sessão, com o bloqueio ligado e sem tela para a digital: só dá para abrir o app. */
    OpenApp,
}

/** O que decide como a ação chega a uma sessão: [canPrompt] é ter uma tela para pedir a digital (a activity das ações). */
fun actionAccess(sessionOpen: Boolean, lockEnabled: Boolean, canPrompt: Boolean): ActionAccess = when {
    sessionOpen -> ActionAccess.UseSession
    !lockEnabled -> ActionAccess.OpenWithoutUser
    canPrompt -> ActionAccess.Unlock
    else -> ActionAccess.OpenApp
}

/**
 * Por onde os botões de uma notificação chegam ao app. O Android não deixa um receptor lançado por notificação abrir uma
 * tela (Android 12 ou mais), então a escolha é feita quando a notificação é montada ou montada de novo.
 */
enum class ActionVariant {
    /** O receptor de broadcast, sem tela: serve quando uma sessão aberta, ou o app sem bloqueio, atende o botão. */
    Receiver,

    /** A activity sem conteúdo que pede a digital e age: serve quando só a digital abre a sessão. */
    Activity,
}

/** O receptor serve quando o botão chega a uma sessão sem a pessoa; senão, só a activity, que pode pedir a digital. */
fun actionVariant(sessionOpen: Boolean, lockEnabled: Boolean): ActionVariant =
    if (actionAccess(sessionOpen, lockEnabled, canPrompt = false) == ActionAccess.OpenApp) ActionVariant.Activity else ActionVariant.Receiver

/** Há mensagem de [conversationId] ainda na fila de envio ou saindo? (Falhada e incerta já têm resposta, e não contam.) */
fun hasOutgoing(pending: List<PendingMessage>, conversationId: String): Boolean =
    pending.any { it.channelId == conversationId && (it.status == PendingStatus.Queued || it.status == PendingStatus.Sending) }

/** As contas de uma sessão aberta, como as ações de notificação precisam delas. Quem a implementa é o [AppGraph][chat.papo.mobile.AppGraph]. */
interface ActionAccounts {
    /** Os ids das contas desta sessão que conhecem a conversa [conversationId] (pelo banco da conta). */
    suspend fun accountsWith(conversationId: String): List<String>

    /** As ações da conta [accountId], ou nulo se ela não tem sessão aqui. */
    fun actionsOf(accountId: String): AccountNotificationActions?

    /** Espera a fila de envio da conta [accountId] largar as mensagens de [conversationId] (entregues ou falhadas). */
    suspend fun awaitSent(accountId: String, conversationId: String)

    /**
     * Espera a conta [accountId] ter lido do banco dela o que uma resposta em [conversationId] consulta: a conversa e as
     * permissões. Numa sessão que acabou de abrir (pela digital ou sem a pessoa) isso leva um instante, e responder antes
     * disso acharia a conversa desconhecida. Tem teto: passado ele, a ação segue e o que faltar a recusa.
     */
    suspend fun awaitReady(accountId: String, conversationId: String)
}

/** O que o [NotificationActionRunner] precisa do bloqueio do app, das sessões e das notificações. */
interface ActionEnvironment {
    /** O bloqueio do app está ligado: só a digital abre a sessão. */
    val lockEnabled: Boolean

    /** A sessão que atende ações agora (a da tela ou a mantida atrás do bloqueio); nula sem sessão. */
    fun serving(): ActionAccounts?

    /** Abre a sessão sem a pessoa, só com o bloqueio desligado. Nulo se não abriu. */
    suspend fun openWithoutUser(): ActionAccounts?

    /** Pede a digital com [prompt] e abre a sessão. Nulo se a pessoa cancelou ou o pedido falhou: nada abriu. */
    suspend fun unlock(prompt: AuthPrompt): ActionAccounts?

    /**
     * Segura o bloqueio automático e devolve o que o solta. A sessão que a digital abriu para uma ação não pode fechar no
     * meio do envio de uma resposta (a fila está na memória da sessão) mesmo com o app "na hora"; ao soltar, o bloqueio
     * volta a contar como se o app tivesse acabado de sair da tela.
     */
    fun holdLock(): () -> Unit

    /** A ação não fez nada: repõe as notificações da conversa, para o campo de resposta não ficar "enviando". */
    fun abandoned(action: NotificationAction)
}

/**
 * Leva uma ação de notificação à conta dela e diz o que aconteceu ([NotificationActionOutcome]). É o que escolhe, entre as
 * [ActionAccess], como chegar a uma sessão, e a regra 4: uma ação de push traz só o canal e a mensagem, então a conta é a
 * única do aparelho que conhece a conversa; nenhuma ou mais de uma e a ação não age ([NotificationActionOutcome.OpenApp]).
 *
 * Nunca enfraquece o bloqueio: com ele ligado, só abre a sessão quem passa pelo [ActionEnvironment.unlock].
 *
 * Todo o trabalho roda no [scope] (o do grafo, que é o dono): quem chama só espera, e se desistir de esperar (a activity
 * fechou, o receptor passou do prazo) a digital pedida e a ação em curso terminam do mesmo jeito, sem deixar a sessão
 * aberta nem a fila de envio pela metade.
 */
class NotificationActionRunner(
    private val env: ActionEnvironment,
    private val scope: CoroutineScope,
    /** Quanto a sessão aberta pela digital espera uma resposta sair da fila antes de o bloqueio voltar a contar. */
    private val settleLimit: Duration = SETTLE_LIMIT,
    private val quickSettleLimit: Duration = QUICK_SETTLE_LIMIT,
) {
    /** Faz [action]; [prompt] é o pedido de digital, nulo onde não há tela para ele (o receptor). */
    suspend fun run(action: NotificationAction, prompt: AuthPrompt? = null): NotificationActionOutcome =
        scope.async { perform(action, prompt) }.await()

    private suspend fun perform(action: NotificationAction, prompt: AuthPrompt?): NotificationActionOutcome {
        val outcome = attempt(action, prompt)
        if (outcome == NotificationActionOutcome.OpenApp || outcome == NotificationActionOutcome.Cancelled) env.abandoned(action)
        return outcome
    }

    private suspend fun attempt(action: NotificationAction, prompt: AuthPrompt?): NotificationActionOutcome {
        val serving = env.serving()
        return when (actionAccess(sessionOpen = serving != null, lockEnabled = env.lockEnabled, canPrompt = prompt != null)) {
            ActionAccess.UseSession -> serving?.let { actAndSettle(it, action) }
            ActionAccess.OpenWithoutUser -> env.openWithoutUser()?.let { actAndSettle(it, action) }
            ActionAccess.Unlock -> prompt?.let { unlockAndAct(action, it) }
            ActionAccess.OpenApp -> null
        } ?: NotificationActionOutcome.OpenApp
    }

    private suspend fun unlockAndAct(action: NotificationAction, prompt: AuthPrompt): NotificationActionOutcome {
        val accounts = env.unlock(prompt) ?: return NotificationActionOutcome.Cancelled
        val release = env.holdLock()
        var kept = false
        try {
            val acted = act(accounts, action)
            val account = acted.accountId
            if (action is NotificationAction.Reply && acted.outcome == NotificationActionOutcome.Done && account != null) {
                kept = true
                scope.launch {
                    try {
                        withTimeoutOrNull(settleLimit) { accounts.awaitSent(account, action.conversationId) }
                    } finally {
                        release()
                    }
                }
            }
            return acted.outcome
        } finally {
            if (!kept) release()
        }
    }

    /**
     * A ação sem pedido de digital, que é a do receptor: quando ela devolve, o sistema pode congelar o processo, e a
     * notificação ficaria com a resposta "enviando" para sempre. Por isso uma resposta aceita espera aqui sair da fila (com
     * teto, dentro do prazo do receptor) e mais um instante, para o despachante atualizar ou tirar a notificação.
     */
    private suspend fun actAndSettle(accounts: ActionAccounts, action: NotificationAction): NotificationActionOutcome {
        val acted = act(accounts, action)
        val account = acted.accountId
        if (action is NotificationAction.Reply && acted.outcome == NotificationActionOutcome.Done && account != null) {
            withTimeoutOrNull(quickSettleLimit) { accounts.awaitSent(account, action.conversationId) }
            delay(SETTLE_GRACE)
        }
        return acted.outcome
    }

    private class Acted(val outcome: NotificationActionOutcome, val accountId: String?)

    private suspend fun act(accounts: ActionAccounts, action: NotificationAction): Acted {
        val account = action.accountId
            ?: accounts.accountsWith(action.conversationId).distinct().singleOrNull()
            ?: return Acted(NotificationActionOutcome.OpenApp, null)
        // Só a resposta consulta a conversa e as permissões; marcar como lida não espera por nada.
        if (action is NotificationAction.Reply) accounts.awaitReady(account, action.conversationId)
        return Acted(routeNotificationAction(action.forAccount(account)) { accounts.actionsOf(it) }, account)
    }

    private companion object {
        val SETTLE_LIMIT = 30.seconds

        /** O teto da espera pela fila quando quem age é o receptor, que tem poucos segundos antes de o sistema o encerrar. */
        val QUICK_SETTLE_LIMIT = 5.seconds

        /** O instante que o despachante leva para atualizar a notificação depois de a fila soltar a resposta. */
        val SETTLE_GRACE = 300.milliseconds
    }
}

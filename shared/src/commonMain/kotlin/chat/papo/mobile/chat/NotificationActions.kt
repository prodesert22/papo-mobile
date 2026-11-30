package chat.papo.mobile.chat

import chat.papo.mobile.security.NotificationContent

/** O título e o texto pequeno de uma notificação de conversa. */
data class NotificationHeading(val title: String, val subText: String?)

/**
 * Como a notificação se apresenta, à moda do Discord: num canal o título é `Servidor #canal` e o texto pequeno só leva o
 * `@usuário` quando há mais de uma conta no aparelho; numa conversa direta o título é o nome da pessoa e o texto pequeno
 * leva o servidor (e o `@usuário`, pela mesma regra). [name] é o nome do canal (sem o `#`) ou da pessoa.
 */
fun notificationHeading(kind: ConversationKind, name: String, account: NotificationAccountInfo): NotificationHeading {
    val user = if (account.multipleAccounts) "@${account.username}" else null
    return when (kind) {
        ConversationKind.Channel -> NotificationHeading("${account.serverName} #$name", user)
        ConversationKind.Dm -> NotificationHeading(name, listOfNotNull(account.serverName, user).joinToString(" · "))
    }
}

/**
 * O ícone grande: num canal o do servidor, numa conversa direta a foto da pessoa ([personAvatar], que o despachante já
 * pediu para a linha dela); sem imagem, as iniciais. A cor das iniciais vem da conta no canal e da pessoa ([personId], ou
 * o nome se ela não tem id) na conversa direta.
 */
fun largeIconFor(
    kind: ConversationKind,
    accountId: String,
    account: NotificationAccountInfo,
    name: String,
    personId: String?,
    personAvatar: NotificationAvatar?,
): NotificationIcon = when (kind) {
    ConversationKind.Channel -> account.serverIcon?.let { NotificationIcon.Image(it) } ?: NotificationIcon.Initials(account.serverName, accountId)
    ConversationKind.Dm -> personAvatar?.let { NotificationIcon.Image(it) } ?: NotificationIcon.Initials(name, personId ?: name)
}

/** "Responder" só aparece com permissão certa de enviar e com o conteúdo à mostra: "ocultar sempre" deixa a notificação genérica. */
fun offersReply(canSend: Boolean, content: NotificationContent): Boolean = canSend && !content.genericAlways

/**
 * Uma ação tocada na notificação de uma conversa. Os campos já passaram pela conferência de [markRead] ou de [reply]: o
 * que chega num `Intent` vem de fora do app e não é confiável.
 */
sealed interface NotificationAction {
    /**
     * A conta da ação. É nula na ação de um push que o app mostrou: o servidor só diz o canal e a mensagem, não de que
     * servidor nem de que usuário, e a conta é escolhida quando a ação roda ([forAccount]).
     */
    val accountId: String?
    val conversationId: String

    /** A mesma ação, já com a conta que a atende. */
    fun forAccount(accountId: String): NotificationAction

    /**
     * "Marcar como lida". [target] é a mensagem mais nova que a notificação tinha quando foi montada; só vale se o app não
     * a conhece mais (a sessão recomeçou): quando conhece, a leitura vai até a mais nova de agora.
     */
    data class MarkRead(
        override val accountId: String?,
        override val conversationId: String,
        val target: NotificationTarget?,
    ) : NotificationAction {
        override fun forAccount(accountId: String): NotificationAction = copy(accountId = accountId)
    }

    /** "Responder" com [text], já aparado e não vazio: uma mensagem comum no canal ou na conversa direta. */
    data class Reply(
        override val accountId: String?,
        override val conversationId: String,
        val text: String,
    ) : NotificationAction {
        override fun forAccount(accountId: String): NotificationAction = copy(accountId = accountId)
    }

    companion object {
        /** Lê o que o botão levou. Ids fora do formato dos do servidor invalidam a ação (nulo), como no toque que abre a conversa. */
        fun markRead(
            accountId: String?,
            conversationId: String?,
            messageId: String?,
            createdAt: String?,
            approximate: Boolean,
        ): MarkRead? {
            val open = NotificationOpen.parse(accountId, conversationId, messageId, createdAt, approximate) ?: return null
            val account = open.accountId ?: return null
            return MarkRead(account, open.conversationId, open.target)
        }

        /** Lê o que o campo de resposta levou. Texto vazio ou só de espaços não é resposta (nulo). */
        fun reply(accountId: String?, conversationId: String?, text: CharSequence?): Reply? {
            val open = NotificationOpen.parse(accountId, conversationId, null, null, false) ?: return null
            val account = open.accountId ?: return null
            val trimmed = text?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return Reply(account, open.conversationId, trimmed)
        }

        /**
         * Como [markRead], para o botão de uma notificação de push: sem conta, que o push não traz. [createdAt] é o instante
         * aproximado do toque no push ([NotificationOpen.fromPush]), e a conta se escolhe quando a ação roda.
         */
        fun markReadOfPush(conversationId: String?, messageId: String?, createdAt: String?, approximate: Boolean): MarkRead? {
            val open = NotificationOpen.parseOfPush(conversationId, messageId, createdAt, approximate) ?: return null
            return MarkRead(null, open.conversationId, open.target)
        }

        /** Como [reply], para o campo de resposta de uma notificação de push: sem conta, que o push não traz. */
        fun replyOfPush(conversationId: String?, text: CharSequence?): Reply? {
            val open = NotificationOpen.parseOfPush(conversationId, null, null, false) ?: return null
            val trimmed = text?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return Reply(null, open.conversationId, trimmed)
        }
    }
}

/**
 * O que identifica as ações ("Marcar como lida" e "Responder") de uma notificação, para montá-las de novo sem a
 * notificação inteira (quando o app bloqueia, ver [SystemNotifier.moveActionsToUnlock]). [accountId] é nulo numa notificação de
 * push. [canReply] diz se a notificação tem "Responder".
 */
data class NotificationActionSpec(
    val accountId: String?,
    val conversationId: String,
    val target: NotificationTarget?,
    val canReply: Boolean,
)

/** As ações da notificação de conversa que o app montou, para uma conta. */
fun ConversationNotification.actionSpec(): NotificationActionSpec =
    NotificationActionSpec(accountId, conversationId, target, canReply)

/** O que aconteceu com uma [NotificationAction]; quem a recebeu só age sobre [OpenApp] e [Cancelled]. */
enum class NotificationActionOutcome {
    /** Foi feita: a leitura registrada, ou a resposta posta na fila de envio. */
    Done,

    /** "Marcar como lida" não chegou ao servidor: a notificação voltou, sem tocar. Nada é repetido. */
    Failed,

    /** A resposta não foi enviada: sem permissão certa, grande demais para o servidor ou conversa desconhecida. */
    Rejected,

    /**
     * A ação não age e quem a recebeu abre o app: ele está bloqueado e não há como pedir a digital sem tela, ou o push não
     * diz de que conta é (nenhuma ou mais de uma conta daqui tem a conversa).
     */
    OpenApp,

    /** A pessoa não se identificou (cancelou ou falhou o pedido de digital): nada foi feito e a notificação fica como está. */
    Cancelled,

    /** A conta ou a conversa não existe mais aqui, ou não havia o que fazer. */
    Ignored,
}

/** A conta que atende as ações das notificações dela; é o [NotificationDispatcher]. */
interface AccountNotificationActions {
    suspend fun perform(action: NotificationAction): NotificationActionOutcome
}

/**
 * Leva [action] à conta dela. [accounts] é nulo com o app bloqueado (sem sessão não há chaves nem conta a usar), e então a
 * ação não age e pede para abrir o app; senão devolve as ações da conta, ou nulo se a conta não tem sessão aqui. Uma ação
 * sem conta (de um push que ainda não foi atribuída, ver [NotificationAction.forAccount]) também pede para abrir o app: sem
 * conta não há a quem entregá-la.
 */
suspend fun routeNotificationAction(
    action: NotificationAction,
    accounts: ((accountId: String) -> AccountNotificationActions?)?,
): NotificationActionOutcome {
    if (accounts == null) return NotificationActionOutcome.OpenApp
    val account = action.accountId ?: return NotificationActionOutcome.OpenApp
    return accounts(account)?.perform(action) ?: NotificationActionOutcome.Ignored
}

/** Quem recebe as ações da notificação e as leva à conta; o grafo do app. */
fun interface NotificationActionSink {
    suspend fun handle(action: NotificationAction): NotificationActionOutcome
}

/**
 * O que a conta faz por uma ação, sobre o que o [ChatStore] dela guarda. Quem a implementa é o [AccountSession]; o
 * despachante só decide, e os testes põem um falso.
 */
interface ConversationActions {
    /**
     * A conta pode, com certeza, enviar em [conversationId]? Ao contrário do compositor, o que não se sabe vale não: a
     * ação não pode ser uma tentativa que o servidor recusa sem a pessoa ver.
     */
    fun canReply(conversationId: String, kind: ConversationKind): Boolean

    /** Registra a leitura de [conversationId] até [messageId]: um pedido ao servidor, que lança se falhar. */
    suspend fun markRead(conversationId: String, messageId: String, createdAt: String?)

    /** Põe [content] na fila de envio da conta, como uma mensagem comum, e devolve o id local dela. */
    fun reply(conversationId: String, content: String): String

    /** Espera a mensagem [localId] sair da fila; devolve se ela foi entregue (falso se falhou ou ficou incerta). */
    suspend fun awaitSent(localId: String): Boolean
}

/**
 * Como terminou o envio de [localId], pelo estado da fila: verdadeiro se já não está nela (entregue, ou confirmada pelo
 * tempo real), falso se falhou ou ficou incerta, nulo enquanto espera a vez ou sai.
 */
fun replyDelivered(pending: List<PendingMessage>, localId: String): Boolean? {
    val entry = pending.firstOrNull { it.localId == localId } ?: return true
    return when (entry.status) {
        PendingStatus.Queued, PendingStatus.Sending -> null
        is PendingStatus.Failed, PendingStatus.Uncertain -> false
    }
}

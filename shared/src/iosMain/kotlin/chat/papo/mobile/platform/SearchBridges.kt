package chat.papo.mobile.platform

import androidx.lifecycle.ViewModelStore
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.AttachmentFilter
import chat.papo.mobile.chat.InboxState
import chat.papo.mobile.chat.NotificationItem
import chat.papo.mobile.chat.SearchFilters
import chat.papo.mobile.chat.SearchHit
import chat.papo.mobile.chat.SearchOrder
import chat.papo.mobile.chat.TriggerKind
import chat.papo.mobile.chat.classify
import chat.papo.mobile.core.formatDate
import chat.papo.mobile.core.formatDateTime
import chat.papo.mobile.core.parseInstant
import chat.papo.mobile.ui.chat.MessageTarget
import chat.papo.mobile.ui.notifications.InboxViewModel
import chat.papo.mobile.ui.search.SearchViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.LocalDate

class SearchHandle internal constructor(val viewModel: SearchViewModel, store: ViewModelStore) : ScreenHandle(store)

class InboxHandle internal constructor(val viewModel: InboxViewModel, store: ViewModelStore) : ScreenHandle(store)

/** A busca de mensagens e a caixa de notificações do Android para o iOS. */
object SearchScreens {
    fun search(session: AccountSession, channelId: String?): SearchHandle {
        val (viewModel, store) = storedViewModel { SearchViewModel(session, channelId) }
        return SearchHandle(viewModel, store)
    }

    fun inbox(session: AccountSession): InboxHandle {
        val (viewModel, store) = storedViewModel { InboxViewModel(session) }
        return InboxHandle(viewModel, store)
    }

    fun inboxState(session: AccountSession): StateFlow<InboxState> = session.inbox.state

    // Os filtros, que o Swift muda por aqui (a cópia de um data class não chega bem ao Swift).

    fun withChannel(filters: SearchFilters, channelId: String?): SearchFilters = filters.copy(channelId = channelId)

    fun withAuthor(filters: SearchFilters, userId: String?): SearchFilters = filters.copy(authorId = userId)

    fun withMention(filters: SearchFilters, userId: String?): SearchFilters = filters.copy(mentionId = userId)

    fun withLink(filters: SearchFilters, hasLink: Boolean): SearchFilters = filters.copy(hasLink = hasLink)

    fun withAttachments(filters: SearchFilters, attachments: AttachmentFilter): SearchFilters = filters.copy(attachments = attachments)

    fun withOrder(filters: SearchFilters, order: SearchOrder): SearchFilters = filters.copy(order = order)

    /** As datas em `AAAA-MM-DD` (dias inteiros, em UTC no servidor); null tira o extremo. */
    fun withDates(filters: SearchFilters, start: String?, end: String?): SearchFilters =
        filters.copy(dateStart = start?.let(::dayOrNull), dateEnd = end?.let(::dayOrNull))

    fun cleared(): SearchFilters = SearchFilters()

    fun attachmentFilters(): List<AttachmentFilter> = AttachmentFilter.entries

    fun dateText(filters: SearchFilters, start: Boolean): String? = (if (start) filters.dateStart else filters.dateEnd)?.toString()

    /** A data e a hora de um resultado, pelo `core/Time.kt`. */
    fun hitTime(hit: SearchHit): String = hit.createdAt?.formatDateTime() ?: ""

    fun target(hit: SearchHit): MessageTarget = MessageTarget(hit.id, hit.createdAtIso)

    /** A data e a hora de uma notificação. */
    fun itemTime(item: NotificationItem): String = parseInstant(item.createdAt)?.formatDateTime() ?: ""

    fun itemDate(item: NotificationItem): String = parseInstant(item.createdAt)?.formatDate() ?: ""

    /** Por que a linha da caixa existe (menção, resposta, `@everyone` ou mensagem direta); o servidor não diz, e o app a deduz como o Android. */
    fun reason(session: AccountSession, item: NotificationItem): TriggerKind =
        classify(item, session.userId, isDm = session.chat.dms.value.any { it.id == item.channelId })

    /** O nome de uma conversa da conta: `#canal`, o nome da pessoa numa direta, ou null se a conta não a conhece. */
    fun conversationName(session: AccountSession, channelId: String): String? {
        session.chat.channels.value.firstOrNull { it.id == channelId }?.let { return "#${it.name}" }
        val dm = session.chat.dms.value.firstOrNull { it.id == channelId } ?: return null
        return session.chat.users.value[dm.userId]?.displayName
    }

    private fun dayOrNull(text: String): LocalDate? = try {
        LocalDate.parse(text)
    } catch (_: IllegalArgumentException) {
        null
    }
}

class QuickSwitcherHandle internal constructor(val viewModel: chat.papo.mobile.ui.switcher.QuickSwitcherViewModel, store: ViewModelStore) :
    ScreenHandle(store)

/** A troca rápida de conversa, de todas as contas, na ordem do Android. */
object SwitcherScreens {
    fun switcher(accounts: chat.papo.mobile.account.AccountManager): QuickSwitcherHandle {
        val (viewModel, store) = storedViewModel { chat.papo.mobile.ui.switcher.QuickSwitcherViewModel(accounts) }
        return QuickSwitcherHandle(viewModel, store)
    }

    fun filter(entries: List<chat.papo.mobile.chat.SwitchEntry>, query: String): List<chat.papo.mobile.chat.SwitchEntry> =
        chat.papo.mobile.chat.filterSwitchEntries(entries, query)
}

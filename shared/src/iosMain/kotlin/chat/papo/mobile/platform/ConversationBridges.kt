package chat.papo.mobile.platform

import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.MemberListing
import chat.papo.mobile.chat.groupMembers
import chat.papo.mobile.chat.membersOf
import chat.papo.mobile.chat.restrictsReading
import chat.papo.mobile.ui.channel.ChannelSettingsViewModel
import chat.papo.mobile.ui.profile.BlockActionViewModel
import chat.papo.mobile.ui.profile.OwnStatus
import chat.papo.mobile.ui.profile.OwnStatusViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import androidx.lifecycle.ViewModelStore

class ChannelSettingsHandle internal constructor(val viewModel: ChannelSettingsViewModel, store: ViewModelStore) : ScreenHandle(store)

class BlockActionHandle internal constructor(val viewModel: BlockActionViewModel, store: ViewModelStore) : ScreenHandle(store)

class OwnStatusHandle internal constructor(val viewModel: OwnStatusViewModel, store: ViewModelStore) : ScreenHandle(store)

/** As telas da conversa e das pessoas do iOS, sobre os ViewModels do Android. */
object ConversationScreens {
    fun channelSettings(session: AccountSession, channelId: String): ChannelSettingsHandle {
        val (viewModel, store) = storedViewModel { ChannelSettingsViewModel(session.chat, session.userId, channelId) }
        return ChannelSettingsHandle(viewModel, store)
    }

    fun blockAction(session: AccountSession, userId: String): BlockActionHandle {
        val (viewModel, store) = storedViewModel { BlockActionViewModel(session.blocks, userId) }
        return BlockActionHandle(viewModel, store)
    }

    fun ownStatus(session: AccountSession): OwnStatusHandle {
        val (viewModel, store) = storedViewModel { OwnStatusViewModel(session) }
        return OwnStatusHandle(viewModel, store)
    }

    fun statuses(): List<OwnStatus> = OwnStatus.entries

    /** As pessoas que leem a conversa ([channelId] null: o servidor todo), por status e filtradas por [query]. */
    fun members(session: AccountSession, channelId: String?, query: Flow<String>): Flow<MemberListing> =
        combine(session.chat.users, session.chat.presence, session.permissions.snapshot, query) { users, presence, permissions, text ->
            groupMembers(membersOf(channelId, users.values, permissions), presence, text, session.userId)
        }

    /** O nome do canal quando a leitura dele é restrita (a lista mostra só quem lê), ou null. */
    fun restrictedTo(session: AccountSession, channelId: String): String? =
        if (restrictsReading(channelId, session.permissions.snapshot.value)) {
            session.chat.channels.value.firstOrNull { it.id == channelId }?.name
        } else {
            null
        }

    /** A pessoa está bloqueada pela conta. */
    fun blocked(session: AccountSession, userId: String): Flow<Boolean> = session.blocks.blocked.map { userId in it }
}

/** Ações curtas de uma conversa, cada uma com o seu escopo até terminar (a tela não espera por elas). */
class ConversationListActions(private val session: AccountSession) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** Marca a conversa como lida no servidor (o mesmo pedido do "marcar como lida" do Android). */
    fun markRead(channelId: String) = quietly { session.chat.markChannelRead(channelId) }

    /** Fecha a conversa direta: ela sai da lista até chegar mensagem nova. */
    fun closeDm(dmId: String) = quietly { session.chat.closeDm(dmId) }

    /** Uma falha não tem onde aparecer (a lista se corrige no próximo evento); o cancelamento segue (regra 7). */
    private fun quietly(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    fun close() = scope.cancel()
}

/** Um texto que a tela do iOS muda (a busca), como Flow para o Kotlin. */
class QueryFlow(initial: String) {
    private val state = kotlinx.coroutines.flow.MutableStateFlow(initial)

    val flow: Flow<String> get() = state

    fun send(text: String) {
        state.value = text
    }
}

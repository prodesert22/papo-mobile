package chat.papo.mobile.platform

import androidx.lifecycle.ViewModelStore
import chat.papo.mobile.AppGraph
import chat.papo.mobile.account.AccountManager
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.BlockedUser
import chat.papo.mobile.chat.DoubleTapAction
import chat.papo.mobile.chat.PasswordCheck
import chat.papo.mobile.chat.PasswordProblem
import chat.papo.mobile.media.AutoMedia
import chat.papo.mobile.media.NetworkKind
import chat.papo.mobile.ui.settings.BlockedUsersViewModel
import chat.papo.mobile.ui.settings.ChangePasswordViewModel
import kotlinx.coroutines.flow.StateFlow

class BlockedUsersHandle internal constructor(val viewModel: BlockedUsersViewModel, store: ViewModelStore) : ScreenHandle(store)

class ChangePasswordHandle internal constructor(val viewModel: ChangePasswordViewModel, store: ViewModelStore) : ScreenHandle(store)

/** As telas de ajustes do iOS sobre os ViewModels e as preferências do Android. */
object SettingsScreens {
    fun blockedUsers(session: AccountSession): BlockedUsersHandle {
        val (viewModel, store) = storedViewModel { BlockedUsersViewModel(session.blocks) }
        return BlockedUsersHandle(viewModel, store)
    }

    fun blockedList(session: AccountSession): StateFlow<List<BlockedUser>> = session.blocks.users

    /** Trocar a senha: a mudança encerra as outras sessões, e a desta conta termina como no Android. */
    fun changePassword(accounts: AccountManager, session: AccountSession): ChangePasswordHandle {
        val (viewModel, store) = storedViewModel {
            ChangePasswordViewModel(session, endSession = { accounts.endSession(session.accountId) })
        }
        return ChangePasswordHandle(viewModel, store)
    }

    /** As chaves de texto do que falta à senha nova (`password_problem_*`, `password_mismatch`); vazio quando está certa. */
    fun passwordProblems(check: PasswordCheck): List<String> = when (check) {
        PasswordCheck.Ok -> emptyList()
        PasswordCheck.Mismatch -> listOf("password_mismatch")
        is PasswordCheck.Weak -> check.problems.map {
            when (it) {
                PasswordProblem.TooShort -> "password_problem_short"
                PasswordProblem.NoUppercase -> "password_problem_upper"
                PasswordProblem.NoSymbol -> "password_problem_symbol"
            }
        }
    }

    // O toque duplo do app (preferência do aparelho, como no Android).

    fun doubleTapActions(): List<DoubleTapAction> = DoubleTapAction.entries

    fun doubleTapAction(graph: AppGraph): DoubleTapAction = graph.doubleTap.choice.value.action

    fun doubleTapEmoji(graph: AppGraph): String = graph.doubleTap.choice.value.emoji

    fun setDoubleTapAction(graph: AppGraph, action: DoubleTapAction) = graph.doubleTap.setAction(action)

    fun setDoubleTapEmoji(graph: AppGraph, emoji: String) = graph.doubleTap.setEmoji(emoji)

    // O download automático por rede.

    fun networks(): List<NetworkKind> = NetworkKind.entries

    fun media(): List<AutoMedia> = AutoMedia.entries

    fun currentNetwork(graph: AppGraph): NetworkKind = graph.autoDownload.network.kind.value

    fun autoDownloads(graph: AppGraph, network: NetworkKind, media: AutoMedia): Boolean =
        media in graph.autoDownload.choice.value.on(network)

    fun setAutoDownload(graph: AppGraph, network: NetworkKind, media: AutoMedia, on: Boolean) {
        val current = graph.autoDownload.choice.value.on(network)
        graph.autoDownload.set(network, if (on) current + media else current - media)
    }
}

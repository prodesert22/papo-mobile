package chat.papo.mobile.platform

import androidx.lifecycle.ViewModelStore
import chat.papo.mobile.AppGraph
import chat.papo.mobile.account.AccountManager
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.BlockedUser
import chat.papo.mobile.chat.DoubleTapAction
import chat.papo.mobile.chat.PasswordCheck
import chat.papo.mobile.chat.PasswordProblem
import chat.papo.mobile.core.formatDate
import chat.papo.mobile.core.parseInstant
import chat.papo.mobile.data.api.ServerDto
import chat.papo.mobile.media.AutoMedia
import chat.papo.mobile.media.NetworkKind
import chat.papo.mobile.ui.about.VersionSummary
import chat.papo.mobile.ui.components.UiError
import chat.papo.mobile.ui.components.toUiError
import chat.papo.mobile.ui.settings.BlockedUsersViewModel
import chat.papo.mobile.ui.settings.ChangePasswordViewModel
import chat.papo.mobile.ui.settings.ServerEntry
import chat.papo.mobile.ui.settings.serverEntries as sharedServerEntries
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow

class BlockedUsersHandle internal constructor(val viewModel: BlockedUsersViewModel, store: ViewModelStore) : ScreenHandle(store)

class ChangePasswordHandle internal constructor(val viewModel: ChangePasswordViewModel, store: ViewModelStore) : ScreenHandle(store)

/** As telas de ajustes do iOS sobre os ViewModels e as preferências do Android. */
object SettingsScreens {
    /**
     * O `X.Y.Z` de [summary]. A propriedade chama-se `release`, que no Objective-C é o método de contagem de referências do
     * NSObject: o Swift não a alcança pelo nome.
     */
    fun versionName(summary: VersionSummary): String? = summary.release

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

    /** Os itens da aba do servidor da conta, os mesmos e na mesma ordem do Android (`serverEntries`). */
    fun serverEntries(hasSession: Boolean, expired: Boolean, administers: Boolean, signedOut: Boolean): List<ServerEntry> =
        sharedServerEntries(hasSession = hasSession, expired = expired, administers = administers, signedOut = signedOut)

    // O toque duplo do app (preferência do aparelho, como no Android).

    fun doubleTapActions(): List<DoubleTapAction> = DoubleTapAction.entries

    fun doubleTapAction(graph: AppGraph): DoubleTapAction = graph.doubleTap.choice.value.action

    fun doubleTapEmoji(graph: AppGraph): String = graph.doubleTap.choice.value.emoji

    fun setDoubleTapAction(graph: AppGraph, action: DoubleTapAction) = graph.doubleTap.setAction(action)

    fun setDoubleTapEmoji(graph: AppGraph, emoji: String) = graph.doubleTap.setEmoji(emoji)

    // O download automático por rede. O iOS não diz a um app se a conexão é de roaming (nem o `NWPath` nem o
    // `CTTelephonyNetworkInfo` trazem isso), então o `IosNetworkMonitor` nunca devolve [NetworkKind.Roaming] e a tela não o oferece.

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

/** O que a leitura do servidor da conta deu: [server] com os dados, ou [error]; os dois nulos é uma conta sem sessão. */
class ServerInfoResult(val server: ServerDto?, val error: UiError?)

/** "Informações do servidor" para o Swift, com a leitura de `GET /server` que a tela do Android faz ao abrir. */
object IosServerInfo {
    /**
     * Lê o servidor da conta [accountId] e grava nome e ícone no registro (`AccountManager.refreshServer`). Sem sessão devolve os
     * dois nulos; uma falha vira [ServerInfoResult.error]. Cada chamada é um pedido: nenhum se repete sozinho (regra 15).
     */
    @Throws(CancellationException::class)
    suspend fun refresh(accounts: AccountManager, accountId: String): ServerInfoResult = try {
        ServerInfoResult(accounts.refreshServer(accountId), null)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        ServerInfoResult(null, e.toUiError())
    }

    /** A data de criação do servidor, pelo `core/Time.kt`; nula se o servidor não a mandou ou mandou algo ilegível. */
    fun createdAt(server: ServerDto): String? = parseInstant(server.createdAt)?.formatDate()

    /** O dono, se o servidor o disse e não está em branco. */
    fun owner(server: ServerDto): String? = server.ownerUsername?.takeIf { it.isNotBlank() }
}

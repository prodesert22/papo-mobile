package chat.papo.mobile.ui.share

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import chat.papo.mobile.account.AccountManager
import chat.papo.mobile.chat.ShareGroup
import chat.papo.mobile.chat.ShareSource
import chat.papo.mobile.chat.shareGroups
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Os destinos de um compartilhamento, de todas as contas abertas, agrupados por conta. Só lê o que as sessões já têm guardado
 * (canais, permissões, conversas diretas e usuários); não faz nenhuma requisição. Com [withFiles] ficam de fora os canais onde
 * o anexo foi negado.
 */
class ShareTargetViewModel(accounts: AccountManager, withFiles: Boolean) : ViewModel() {
    /** Um grupo por conta, na ordem das contas; nulo até a primeira leitura. */
    val groups: StateFlow<List<ShareGroup>?> = sources(accounts)
        .map { shareGroups(it, withFiles) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}

/**
 * Uma fonte por conta com sessão aberta. Conta com a sessão expirada fica de fora: a tela principal também não abre conversas
 * dela até entrar de novo.
 */
@OptIn(ExperimentalCoroutinesApi::class)
private fun sources(accounts: AccountManager): Flow<List<ShareSource>> =
    combine(accounts.accounts, accounts.sessionMap) { list, sessions ->
        list.filterNot { it.sessionExpired }.mapNotNull { account -> sessions[account.id]?.let { account to it } }
    }.flatMapLatest { open ->
        if (open.isEmpty()) {
            flowOf(emptyList())
        } else {
            combine(
                open.map { (account, session) ->
                    val chat = session.chat
                    combine(chat.channels, chat.access, chat.dms, chat.users) { channels, permissions, dms, users ->
                        ShareSource(account.id, account.title, account.handle, session.userId, channels, permissions, dms, users)
                    }
                },
            ) { it.toList() }
        }
    }

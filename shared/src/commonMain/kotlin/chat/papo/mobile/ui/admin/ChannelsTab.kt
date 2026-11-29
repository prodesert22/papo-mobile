package chat.papo.mobile.ui.admin

import androidx.compose.runtime.Composable
import chat.papo.mobile.account.AccountSession

/** A aba [chat.papo.mobile.admin.AdminArea.Channels]: canais (A3). O espaço é desta aba; ver [OverviewTab]. */
@Composable
internal fun ChannelsTab(session: AccountSession) {
    AdminEmptyState()
}

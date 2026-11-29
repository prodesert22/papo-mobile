package chat.papo.mobile.ui.admin

import androidx.compose.runtime.Composable
import chat.papo.mobile.account.AccountSession

/** A aba [chat.papo.mobile.admin.AdminArea.Members]: membros, cargos e banimentos (A2). O espaço é desta aba; ver [OverviewTab]. */
@Composable
internal fun MembersTab(session: AccountSession) {
    AdminEmptyState()
}

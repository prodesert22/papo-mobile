package chat.papo.mobile.ui.admin

import androidx.compose.runtime.Composable
import chat.papo.mobile.account.AccountSession

/** A aba [chat.papo.mobile.admin.AdminArea.Audit]: auditoria (A6). O espaço é desta aba; ver [OverviewTab]. */
@Composable
internal fun AuditTab(session: AccountSession) {
    AdminEmptyState()
}

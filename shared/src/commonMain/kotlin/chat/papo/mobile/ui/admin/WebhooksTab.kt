package chat.papo.mobile.ui.admin

import androidx.compose.runtime.Composable
import chat.papo.mobile.account.AccountSession

/** A aba [chat.papo.mobile.admin.AdminArea.Webhooks]: webhooks (A5). O espaço é desta aba; ver [OverviewTab]. */
@Composable
internal fun WebhooksTab(session: AccountSession) {
    AdminEmptyState()
}

package chat.papo.mobile.ui.admin

import androidx.compose.runtime.Composable
import chat.papo.mobile.account.AccountSession

/**
 * A aba [chat.papo.mobile.admin.AdminArea.Server]: editar o servidor (A7). O espaço é desta aba: quem a preenche troca só
 * este arquivo (e, se mudar a assinatura, a linha dela em [ServerAdminScreen]).
 */
@Composable
internal fun OverviewTab(session: AccountSession) {
    AdminEmptyState()
}

package chat.papo.mobile.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.papo.mobile.AppSession
import chat.papo.mobile.admin.AdminArea
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.settings_server_info
import chat.papo.mobile.ui.admin.rememberAdminAreas
import org.jetbrains.compose.resources.stringResource

/**
 * Nome, ícone, endereço, dono e contagens do servidor da conta [accountId], e a entrada da administração para quem pode
 * ([onAdmin] abre a administração na área escolhida). Conta com a sessão expirada não administra: o servidor recusaria tudo.
 */
@Composable
fun ServerInfoScreen(session: AppSession, accountId: String, onBack: () -> Unit, onAdmin: (AdminArea) -> Unit) {
    val accounts by session.accounts.accounts.collectAsStateWithLifecycle()
    val sessions by session.accounts.sessionMap.collectAsStateWithLifecycle()
    val account = accounts.firstOrNull { it.id == accountId }
    val areas = rememberAdminAreas(sessions[accountId]?.takeIf { account?.sessionExpired == false })
    SettingsDetailScaffold(stringResource(Res.string.settings_server_info), onBack) {
        if (account != null) ServerSection(session.accounts, account, areas, onAdmin)
    }
}

package chat.papo.mobile.ui.admin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import chat.papo.mobile.account.AccountManager
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.AdminAccess
import chat.papo.mobile.admin.AdminArea
import chat.papo.mobile.admin.adminAccess
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.action_close
import chat.papo.mobile.resources.admin_access_lost_all
import chat.papo.mobile.resources.admin_access_lost_area
import chat.papo.mobile.resources.admin_access_lost_title
import chat.papo.mobile.resources.admin_empty
import chat.papo.mobile.resources.admin_title
import chat.papo.mobile.ui.settings.SettingsDetailScaffold
import org.jetbrains.compose.resources.stringResource

/**
 * A administração do servidor da conta de [session]: uma aba por área que a conta pode ver, na ordem do TUI ([AdminArea]),
 * abrindo em [initial]. O conteúdo de cada aba é a função `<Area>Tab` do próprio arquivo dela.
 *
 * As permissões são acompanhadas com a tela aberta ([rememberAdminAreas]): perdida a aba atual, a tela passa à primeira que
 * sobrou e avisa; perdidas todas, avisa e fecha ([onBack]).
 */
@Composable
fun ServerAdminScreen(
    session: AccountSession,
    accounts: AccountManager,
    initial: AdminArea,
    onBack: () -> Unit,
    /** A administração encerrou as sessões do servidor, a desta conta inclusive: sai para a tela principal, que leva ao "Entrar de novo". */
    onSessionEnded: () -> Unit,
    /** Abre a tela de edição de nome e descrição de um canal, que já existe fora da administração. */
    onOpenChannelSettings: (channelId: String) -> Unit,
) {
    val allowed = rememberAdminAreas(session)
    // O ordinal, não o enum: é o que a plataforma sabe guardar ao girar o aparelho.
    var selectedOrdinal by rememberSaveable { mutableIntStateOf(initial.ordinal) }
    val access = adminAccess(allowed, AdminArea.entries[selectedOrdinal])

    SettingsDetailScaffold(stringResource(Res.string.admin_title), onBack, scroll = false) { padding ->
        if (access is AdminAccess.Show) {
            PrimaryScrollableTabRow(selectedTabIndex = allowed.indexOf(access.area), edgePadding = 12.dp) {
                allowed.forEach { area ->
                    Tab(
                        selected = area == access.area,
                        onClick = { selectedOrdinal = area.ordinal },
                        text = { Text(stringResource(area.titleRes()), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
            // As bordas que o Scaffold já descontou não contam de novo para o teclado de uma aba com campos (`imePadding`).
            Box(Modifier.weight(1f).fillMaxWidth().consumeWindowInsets(padding)) {
                AreaContent(session, accounts, access.area, onOpenChannelSettings, onSessionEnded)
            }
        }
    }

    when (access) {
        is AdminAccess.Show -> if (access.lostSelected) {
            AccessLostDialog(stringResource(Res.string.admin_access_lost_area)) { selectedOrdinal = access.area.ordinal }
        }
        AdminAccess.None -> AccessLostDialog(stringResource(Res.string.admin_access_lost_all), onBack)
    }
}

/** O conteúdo de [area]: cada uma é uma função de um arquivo só dela, para as áreas serem preenchidas sem se tocarem. */
@Composable
private fun AreaContent(
    session: AccountSession,
    accounts: AccountManager,
    area: AdminArea,
    onOpenChannelSettings: (channelId: String) -> Unit,
    onSessionEnded: () -> Unit,
) {
    when (area) {
        AdminArea.Server -> OverviewTab(session, accounts, onSessionEnded)
        AdminArea.Roles -> RolesTab(session)
        AdminArea.Channels -> ChannelsTab(session, onOpenChannelSettings)
        AdminArea.Emojis -> EmojisTab(session)
        AdminArea.Webhooks -> WebhooksTab(session)
        AdminArea.Members -> MembersTab(session)
        AdminArea.Audit -> AuditTab(session)
    }
}

@Composable
private fun AccessLostDialog(text: String, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(Res.string.admin_access_lost_title)) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(Res.string.action_close)) } },
    )
}

/** O que uma aba sem conteúdo (ou com a lista vazia) mostra no meio da área. */
@Composable
internal fun AdminEmptyState() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(stringResource(Res.string.admin_empty), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

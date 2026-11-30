package chat.papo.mobile.ui.admin

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.AdminArea
import chat.papo.mobile.admin.adminAreas
import chat.papo.mobile.chat.PermissionSnapshot
import chat.papo.mobile.ui.settings.SettingsItem
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.compose.resources.stringResource

/** O que uma conta sem sessão enxerga: nada, e portanto nenhuma área. */
private val NoPermissions = MutableStateFlow(PermissionSnapshot.EMPTY)

/**
 * As áreas de administração que [session] pode ver agora, na ordem das abas, acompanhando as permissões enquanto a tela está
 * aberta. Sem sessão, ou com as permissões ainda desconhecidas, a lista é vazia ([adminAreas] esconde o que não é certo).
 */
@Composable
fun rememberAdminAreas(session: AccountSession?): List<AdminArea> {
    val snapshot by (session?.permissions?.snapshot ?: NoPermissions).collectAsStateWithLifecycle()
    val userId = session?.userId
    return remember(snapshot, userId) { if (userId == null) emptyList() else adminAreas(snapshot, userId) }
}

fun AdminArea.icon(): ImageVector = when (this) {
    AdminArea.Server -> Icons.Filled.Settings
    AdminArea.Roles -> Icons.Filled.Shield
    AdminArea.Channels -> Icons.Filled.Tag
    AdminArea.Emojis -> Icons.Filled.EmojiEmotions
    AdminArea.Webhooks -> Icons.Filled.Link
    AdminArea.Members -> Icons.Filled.Group
    AdminArea.Audit -> Icons.Filled.History
}

/** Uma linha por área de [areas], no estilo das configurações; tocar abre a administração naquela aba. */
@Composable
fun AdminAreaRows(areas: List<AdminArea>, onOpen: (AdminArea) -> Unit) {
    areas.forEach { area ->
        SettingsItem(area.icon(), stringResource(area.titleRes()), stringResource(area.summaryRes()), onClick = { onOpen(area) })
    }
}

package chat.papo.mobile.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.papo.mobile.media.AutoDownloadSettings
import chat.papo.mobile.media.AutoMedia
import chat.papo.mobile.media.NetworkKind
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.action_cancel
import chat.papo.mobile.resources.action_save
import chat.papo.mobile.resources.settings_storage
import chat.papo.mobile.resources.settings_storage_body
import chat.papo.mobile.resources.storage_auto_all
import chat.papo.mobile.resources.storage_auto_body
import chat.papo.mobile.resources.storage_auto_links
import chat.papo.mobile.resources.storage_auto_mobile
import chat.papo.mobile.resources.storage_auto_none
import chat.papo.mobile.resources.storage_auto_now
import chat.papo.mobile.resources.storage_auto_photos
import chat.papo.mobile.resources.storage_auto_roaming
import chat.papo.mobile.resources.storage_auto_title
import chat.papo.mobile.resources.storage_auto_videos
import chat.papo.mobile.resources.storage_auto_wifi
import chat.papo.mobile.resources.storage_device_title
import chat.papo.mobile.resources.storage_network_mobile
import chat.papo.mobile.resources.storage_network_roaming
import chat.papo.mobile.resources.storage_network_wifi
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** As redes na ordem do WhatsApp. */
private val Networks = listOf(NetworkKind.Mobile, NetworkKind.WiFi, NetworkKind.Roaming)

/**
 * Armazenamento e dados: o download automático de mídia em cada rede (dados móveis, Wi‑Fi e roaming), com a rede de agora, e
 * o que fica guardado neste aparelho e como. Sem [autoDownload] só a segunda parte aparece.
 */
@Composable
fun DeviceDataScreen(autoDownload: AutoDownloadSettings?, onBack: () -> Unit) {
    SettingsDetailScaffold(stringResource(Res.string.settings_storage), onBack) {
        if (autoDownload != null) {
            AutoDownloadSection(autoDownload)
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SettingsSectionTitle(stringResource(Res.string.storage_device_title))
        }
        Text(
            stringResource(Res.string.settings_storage_body),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsPadding, vertical = 16.dp),
        )
    }
}

@Composable
private fun AutoDownloadSection(settings: AutoDownloadSettings) {
    val choice by settings.choice.collectAsStateWithLifecycle()
    val now by settings.network.kind.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf<NetworkKind?>(null) }

    SettingsSectionTitle(stringResource(Res.string.storage_auto_title))
    Text(
        stringResource(Res.string.storage_auto_body),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsPadding).padding(bottom = 8.dp),
    )
    for (network in Networks) {
        SettingsItem(
            icon = network.icon(),
            title = stringResource(network.title()),
            summary = kindsSummary(choice.on(network)),
            onClick = { editing = network },
        )
    }
    Text(
        stringResource(Res.string.storage_auto_now, stringResource(now.label())),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsPadding, vertical = 8.dp),
    )

    editing?.let { network ->
        KindsDialog(
            title = stringResource(network.title()),
            initial = choice.on(network),
            onDismiss = { editing = null },
            onSave = { kinds ->
                settings.set(network, kinds)
                editing = null
            },
        )
    }
}

/** As caixas de cada categoria para uma rede, como no WhatsApp; só grava ao salvar. */
@Composable
private fun KindsDialog(title: String, initial: Set<AutoMedia>, onDismiss: () -> Unit, onSave: (Set<AutoMedia>) -> Unit) {
    var selected by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                for (kind in AutoMedia.entries) {
                    val checked = kind in selected
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .toggleable(checked, role = Role.Checkbox) { selected = if (it) selected + kind else selected - kind }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null)
                        Text(stringResource(kind.label()), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(selected) }) { Text(stringResource(Res.string.action_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_cancel)) } },
    )
}

/** O resumo de uma rede: todas, nenhuma, ou as categorias na ordem da lista. */
@Composable
private fun kindsSummary(kinds: Set<AutoMedia>): String = when {
    kinds.isEmpty() -> stringResource(Res.string.storage_auto_none)
    kinds.containsAll(AutoMedia.entries) -> stringResource(Res.string.storage_auto_all)
    else -> AutoMedia.entries.filter { it in kinds }.map { stringResource(it.label()) }.joinToString(", ")
}

private fun NetworkKind.title(): StringResource = when (this) {
    NetworkKind.Mobile -> Res.string.storage_auto_mobile
    NetworkKind.WiFi -> Res.string.storage_auto_wifi
    NetworkKind.Roaming -> Res.string.storage_auto_roaming
}

private fun NetworkKind.label(): StringResource = when (this) {
    NetworkKind.Mobile -> Res.string.storage_network_mobile
    NetworkKind.WiFi -> Res.string.storage_network_wifi
    NetworkKind.Roaming -> Res.string.storage_network_roaming
}

private fun NetworkKind.icon() = when (this) {
    NetworkKind.Mobile -> Icons.Filled.SignalCellularAlt
    NetworkKind.WiFi -> Icons.Filled.Wifi
    NetworkKind.Roaming -> Icons.Filled.Public
}

private fun AutoMedia.label(): StringResource = when (this) {
    AutoMedia.Photos -> Res.string.storage_auto_photos
    AutoMedia.Videos -> Res.string.storage_auto_videos
    AutoMedia.Links -> Res.string.storage_auto_links
}

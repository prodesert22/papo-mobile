package chat.papo.mobile.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.papo.mobile.chat.BackgroundNotifications
import chat.papo.mobile.chat.BatteryExemption
import chat.papo.mobile.chat.LinkStatus
import chat.papo.mobile.chat.NotificationPermission
import chat.papo.mobile.core.formatDateTime
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.settings_background
import chat.papo.mobile.resources.settings_background_battery_action
import chat.papo.mobile.resources.settings_background_battery_exempt
import chat.papo.mobile.resources.settings_background_battery_restricted
import chat.papo.mobile.resources.settings_background_battery_title
import chat.papo.mobile.resources.settings_background_body
import chat.papo.mobile.resources.settings_background_lock_note
import chat.papo.mobile.resources.settings_background_open_settings
import chat.papo.mobile.resources.settings_background_permission_needed
import chat.papo.mobile.resources.settings_background_push_note
import chat.papo.mobile.resources.settings_background_status_connected
import chat.papo.mobile.resources.settings_background_status_off
import chat.papo.mobile.resources.settings_background_status_reconnecting
import chat.papo.mobile.resources.settings_background_status_title
import chat.papo.mobile.security.AppLock
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

/**
 * A opção "Notificações em segundo plano": a chave, o que ela faz e custa, o estado da conexão e o pedido para o Android
 * não restringir o app. Ligar exige a permissão de notificar: sem ela o serviço rodaria sem ter como avisar.
 */
@Composable
fun BackgroundNotificationsScreen(
    background: BackgroundNotifications,
    battery: BatteryExemption?,
    permission: NotificationPermission?,
    lock: AppLock,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val enabled by background.enabled.collectAsStateWithLifecycle()
    var denied by remember { mutableStateOf(false) }
    // A pessoa pode ter mudado a isenção na caixa do sistema ou nas configurações: relê quando a tela volta.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { battery?.refresh() }

    SettingsDetailScaffold(stringResource(Res.string.settings_background), onBack) {
        SettingsSwitchRow(
            title = stringResource(Res.string.settings_background),
            body = stringResource(Res.string.settings_background_body),
            checked = enabled,
            enabled = true,
            onChange = { on ->
                if (!on) {
                    denied = false
                    background.setEnabled(false)
                } else {
                    scope.launch {
                        val granted = permission?.granted?.value == true || permission?.request() == true
                        denied = !granted
                        if (granted) background.setEnabled(true)
                    }
                }
            },
        )
        if (denied && !enabled) {
            Note(stringResource(Res.string.settings_background_permission_needed), error = true)
            if (permission != null) {
                TextButton(onClick = permission::openSettings, modifier = Modifier.padding(horizontal = SettingsPadding - 12.dp)) {
                    Text(stringResource(Res.string.settings_background_open_settings))
                }
            }
        }
        if (enabled) {
            Note(stringResource(Res.string.settings_background_push_note))
            val lockEnabled by lock.lockEnabled.collectAsStateWithLifecycle()
            if (lockEnabled) Note(stringResource(Res.string.settings_background_lock_note))
            StatusSection(background)
            if (battery != null) BatterySection(battery)
        }
    }
}

@Composable
private fun StatusSection(background: BackgroundNotifications) {
    val status by background.status.collectAsStateWithLifecycle()
    SettingsSectionTitle(stringResource(Res.string.settings_background_status_title))
    Note(
        when (val current = status) {
            LinkStatus.Off -> stringResource(Res.string.settings_background_status_off)
            is LinkStatus.Connected -> stringResource(Res.string.settings_background_status_connected, since(current.since))
            is LinkStatus.Reconnecting -> stringResource(Res.string.settings_background_status_reconnecting, since(current.since))
        },
    )
}

@Composable
private fun BatterySection(battery: BatteryExemption) {
    val exempt by battery.exempt.collectAsStateWithLifecycle()
    SettingsSectionTitle(stringResource(Res.string.settings_background_battery_title))
    Note(stringResource(if (exempt) Res.string.settings_background_battery_exempt else Res.string.settings_background_battery_restricted))
    if (!exempt) {
        TextButton(onClick = battery::request, modifier = Modifier.padding(horizontal = SettingsPadding - 12.dp)) {
            Text(stringResource(Res.string.settings_background_battery_action))
        }
    }
}

private fun since(epochMillis: Long): String = Instant.fromEpochMilliseconds(epochMillis).formatDateTime()

/** Um parágrafo de apoio, no recuo das telas de configuração. */
@Composable
private fun Note(text: String, error: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsPadding, vertical = 6.dp),
    )
}

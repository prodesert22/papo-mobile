package chat.papo.mobile.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.papo.mobile.AppSession
import chat.papo.mobile.data.api.UserConfig
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.account_prefs_density
import chat.papo.mobile.resources.account_prefs_density_comfortable
import chat.papo.mobile.resources.account_prefs_density_compact
import chat.papo.mobile.resources.account_prefs_density_normal
import chat.papo.mobile.resources.account_prefs_failed
import chat.papo.mobile.resources.account_prefs_font
import chat.papo.mobile.resources.account_prefs_font_huge
import chat.papo.mobile.resources.account_prefs_font_medium
import chat.papo.mobile.resources.account_prefs_font_small
import chat.papo.mobile.resources.account_prefs_intro
import chat.papo.mobile.resources.account_prefs_messages
import chat.papo.mobile.resources.account_prefs_notif_enabled
import chat.papo.mobile.resources.account_prefs_notif_enabled_body
import chat.papo.mobile.resources.account_prefs_notif_mentions
import chat.papo.mobile.resources.account_prefs_notif_mentions_body
import chat.papo.mobile.resources.account_prefs_notif_preview
import chat.papo.mobile.resources.account_prefs_notif_preview_body
import chat.papo.mobile.resources.account_prefs_notif_sound
import chat.papo.mobile.resources.account_prefs_notif_sound_body
import chat.papo.mobile.resources.account_prefs_notifications
import chat.papo.mobile.resources.account_prefs_show_avatars
import chat.papo.mobile.resources.account_prefs_show_avatars_body
import chat.papo.mobile.resources.account_prefs_show_timestamps
import chat.papo.mobile.resources.account_prefs_show_timestamps_body
import chat.papo.mobile.resources.account_prefs_theme
import chat.papo.mobile.resources.account_prefs_theme_dark
import chat.papo.mobile.resources.account_prefs_theme_hint
import chat.papo.mobile.resources.account_prefs_theme_light
import chat.papo.mobile.resources.account_prefs_theme_system
import chat.papo.mobile.resources.settings_account_prefs
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * As preferências que o servidor guarda da conta [accountId] (tema, notificações e exibição), as mesmas que a web e o TUI
 * usam. Cada mudança vale já e vai ao servidor logo depois ([chat.papo.mobile.account.AccountSettings]); se ele recusa, o valor
 * volta e um aviso aparece.
 */
@Composable
fun AccountPrefsScreen(session: AppSession, accountId: String, onBack: () -> Unit) {
    val sessions by session.accounts.sessionMap.collectAsStateWithLifecycle()
    val settings = sessions[accountId]?.settings
    if (settings == null) {
        // A conta foi removida, ou saiu, enquanto a tela estava aberta.
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val config by settings.config.collectAsStateWithLifecycle()
    val failed by settings.failed.collectAsStateWithLifecycle()
    val update: ((UserConfig) -> UserConfig) -> Unit = settings::update

    SettingsDetailScaffold(stringResource(Res.string.settings_account_prefs), onBack) {
        Text(
            stringResource(Res.string.account_prefs_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = SettingsPadding, vertical = 12.dp),
        )
        if (failed) {
            Text(
                stringResource(Res.string.account_prefs_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = SettingsPadding, vertical = 4.dp),
            )
        }

        SettingsSectionTitle(stringResource(Res.string.account_prefs_theme))
        Text(
            stringResource(Res.string.account_prefs_theme_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = SettingsPadding, vertical = 4.dp),
        )
        Choices(
            current = config.theme,
            options = listOf(
                "system" to Res.string.account_prefs_theme_system,
                "light" to Res.string.account_prefs_theme_light,
                "dark" to Res.string.account_prefs_theme_dark,
            ),
        ) { value -> update { it.copy(theme = value) } }

        SettingsSectionTitle(stringResource(Res.string.account_prefs_notifications))
        val notifications = config.notifications
        SettingsSwitchRow(
            stringResource(Res.string.account_prefs_notif_enabled),
            stringResource(Res.string.account_prefs_notif_enabled_body),
            checked = notifications.enabled,
            enabled = true,
            onChange = { on -> update { it.copy(notifications = it.notifications.copy(enabled = on)) } },
        )
        SettingsSwitchRow(
            stringResource(Res.string.account_prefs_notif_mentions),
            stringResource(Res.string.account_prefs_notif_mentions_body),
            checked = notifications.mentions,
            enabled = notifications.enabled,
            onChange = { on -> update { it.copy(notifications = it.notifications.copy(mentions = on)) } },
        )
        SettingsSwitchRow(
            stringResource(Res.string.account_prefs_notif_sound),
            stringResource(Res.string.account_prefs_notif_sound_body),
            checked = notifications.sound,
            enabled = notifications.enabled,
            onChange = { on -> update { it.copy(notifications = it.notifications.copy(sound = on)) } },
        )
        SettingsSwitchRow(
            stringResource(Res.string.account_prefs_notif_preview),
            stringResource(Res.string.account_prefs_notif_preview_body),
            checked = notifications.messagePreview,
            enabled = notifications.enabled,
            onChange = { on -> update { it.copy(notifications = it.notifications.copy(messagePreview = on)) } },
        )

        SettingsSectionTitle(stringResource(Res.string.account_prefs_messages))
        val display = config.display
        Text(
            stringResource(Res.string.account_prefs_font),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(start = SettingsPadding, end = SettingsPadding, top = 8.dp),
        )
        Choices(
            current = display.fontSize,
            options = listOf(
                "small" to Res.string.account_prefs_font_small,
                "medium" to Res.string.account_prefs_font_medium,
                "huge" to Res.string.account_prefs_font_huge,
            ),
        ) { value -> update { it.copy(display = it.display.copy(fontSize = value)) } }
        Text(
            stringResource(Res.string.account_prefs_density),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(start = SettingsPadding, end = SettingsPadding, top = 8.dp),
        )
        Choices(
            current = display.messageDensity,
            options = listOf(
                "compact" to Res.string.account_prefs_density_compact,
                "normal" to Res.string.account_prefs_density_normal,
                "comfortable" to Res.string.account_prefs_density_comfortable,
            ),
        ) { value -> update { it.copy(display = it.display.copy(messageDensity = value)) } }
        SettingsSwitchRow(
            stringResource(Res.string.account_prefs_show_timestamps),
            stringResource(Res.string.account_prefs_show_timestamps_body),
            checked = display.showTimestamps,
            enabled = true,
            onChange = { on -> update { it.copy(display = it.display.copy(showTimestamps = on)) } },
        )
        SettingsSwitchRow(
            stringResource(Res.string.account_prefs_show_avatars),
            stringResource(Res.string.account_prefs_show_avatars_body),
            checked = display.showAvatars,
            enabled = true,
            onChange = { on -> update { it.copy(display = it.display.copy(showAvatars = on)) } },
        )
    }
}

/** Uma escolha entre valores do servidor; um valor que o app não conhece não marca nenhuma opção. */
@Composable
private fun Choices(current: String, options: List<Pair<String, StringResource>>, onPick: (String) -> Unit) {
    for ((value, label) in options) {
        SettingsChoiceRow(selected = current == value, title = stringResource(label)) { onPick(value) }
    }
}

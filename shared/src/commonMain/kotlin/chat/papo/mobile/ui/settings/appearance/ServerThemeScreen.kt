package chat.papo.mobile.ui.settings.appearance

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.papo.mobile.AppSession
import chat.papo.mobile.account.ServerTheme
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.settings_server_theme
import chat.papo.mobile.resources.theme_server_own
import chat.papo.mobile.resources.theme_server_own_hint
import chat.papo.mobile.resources.theme_server_use_app
import chat.papo.mobile.resources.theme_server_use_app_hint
import chat.papo.mobile.ui.settings.SettingsChoiceRow
import chat.papo.mobile.ui.settings.SettingsDetailScaffold
import chat.papo.mobile.ui.settings.SettingsPadding
import chat.papo.mobile.ui.theme.AppThemeStore
import org.jetbrains.compose.resources.stringResource

/**
 * O tema só do servidor da conta [accountId]: seguir o do app (padrão) ou ter um próprio, com os mesmos controles do tema
 * global. Fica gravado no banco cifrado da conta, só neste aparelho.
 */
@Composable
fun ServerThemeScreen(session: AppSession, accountId: String, appTheme: AppThemeStore, onBack: () -> Unit) {
    val sessions by session.accounts.sessionMap.collectAsStateWithLifecycle()
    val store = sessions[accountId]?.theme
    if (store == null) {
        // A conta foi removida enquanto a tela estava aberta.
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val chosen by store.state.collectAsStateWithLifecycle()
    val global by appTheme.spec.collectAsStateWithLifecycle()

    SettingsDetailScaffold(stringResource(Res.string.settings_server_theme), onBack) {
        val current = chosen ?: return@SettingsDetailScaffold // ainda lendo o banco
        val own = current as? ServerTheme.Own
        SettingsChoiceRow(
            selected = own == null,
            title = stringResource(Res.string.theme_server_use_app),
            hint = stringResource(Res.string.theme_server_use_app_hint),
            onClick = { store.set(ServerTheme.UseApp) },
        )
        SettingsChoiceRow(
            selected = own != null,
            title = stringResource(Res.string.theme_server_own),
            hint = stringResource(Res.string.theme_server_own_hint),
            // Começa do tema do app, para o primeiro ajuste partir do que a pessoa já vê.
            onClick = { if (own == null) store.set(ServerTheme.Own(global)) },
        )
        if (own != null) {
            ThemeEditor(own.spec, onChange = { store.set(ServerTheme.Own(it)) })
        } else {
            // Sem tema próprio mostra o do app, que é o que este servidor usa, sem controles.
            Column(Modifier.padding(horizontal = SettingsPadding, vertical = 12.dp)) {
                ThemePreview(global, systemDark = isSystemInDarkTheme())
            }
        }
        // O fundo das conversas é desta conta, com o tema do app ou com o próprio.
        sessions[accountId]?.chatBackground?.let { ChatBackgroundSection(it) }
    }
}

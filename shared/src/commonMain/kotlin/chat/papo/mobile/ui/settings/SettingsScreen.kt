package chat.papo.mobile.ui.settings

import chat.papo.mobile.resources.settings_gifs
import chat.papo.mobile.chat.KlipyKeyStore
import chat.papo.mobile.chat.KlipyClient
import androidx.compose.material.icons.filled.Gif
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.papo.mobile.AppSession
import chat.papo.mobile.admin.AdminArea
import chat.papo.mobile.chat.BackgroundNotifications
import chat.papo.mobile.chat.DoubleTapChoice
import chat.papo.mobile.resources.settings_account_prefs_summary
import chat.papo.mobile.resources.settings_account_prefs
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.about_update_available
import chat.papo.mobile.resources.account_blocked_users
import chat.papo.mobile.resources.account_change_password
import chat.papo.mobile.resources.account_devices
import chat.papo.mobile.resources.account_delete
import chat.papo.mobile.resources.account_delete_body
import chat.papo.mobile.resources.account_delete_confirm
import chat.papo.mobile.resources.account_delete_title
import chat.papo.mobile.resources.account_remove
import chat.papo.mobile.resources.account_remove_body
import chat.papo.mobile.resources.account_remove_confirm
import chat.papo.mobile.resources.account_remove_title
import chat.papo.mobile.resources.action_back
import chat.papo.mobile.resources.admin_entry_summary
import chat.papo.mobile.resources.admin_title
import chat.papo.mobile.resources.notif_account_open
import chat.papo.mobile.resources.notif_account_section
import chat.papo.mobile.resources.profile_edit_row_body
import chat.papo.mobile.resources.rail_settings
import chat.papo.mobile.resources.settings_about
import chat.papo.mobile.resources.settings_account_local
import chat.papo.mobile.resources.settings_account_local_summary
import chat.papo.mobile.resources.settings_android_notifications
import chat.papo.mobile.resources.settings_android_notifications_summary
import chat.papo.mobile.resources.settings_appearance
import chat.papo.mobile.resources.settings_background
import chat.papo.mobile.resources.settings_background_summary_off
import chat.papo.mobile.resources.settings_background_summary_on
import chat.papo.mobile.resources.settings_blocked_summary
import chat.papo.mobile.resources.settings_devices_summary
import chat.papo.mobile.resources.settings_double_tap
import chat.papo.mobile.resources.settings_password_summary
import chat.papo.mobile.resources.settings_privacy
import chat.papo.mobile.resources.settings_privacy_summary
import chat.papo.mobile.resources.settings_profile
import chat.papo.mobile.resources.settings_delete_summary
import chat.papo.mobile.resources.settings_remove_summary
import chat.papo.mobile.resources.settings_server_info
import chat.papo.mobile.resources.settings_server_theme
import chat.papo.mobile.resources.settings_server_theme_summary
import chat.papo.mobile.resources.settings_server_title
import chat.papo.mobile.resources.settings_storage
import chat.papo.mobile.resources.settings_storage_summary
import chat.papo.mobile.resources.settings_updates
import chat.papo.mobile.resources.settings_updates_off
import chat.papo.mobile.resources.settings_updates_summary
import chat.papo.mobile.resources.settings_version
import chat.papo.mobile.ui.components.AccountAvatar
import chat.papo.mobile.ui.admin.rememberAdminAreas
import chat.papo.mobile.ui.components.LocalDoubleTap
import chat.papo.mobile.ui.components.LocalNotificationPermission
import chat.papo.mobile.ui.settings.appearance.themeSummary
import chat.papo.mobile.ui.theme.ThemeSpec
import chat.papo.mobile.update.UpdateCheck
import chat.papo.mobile.update.UpdateState
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.compose.resources.stringResource

/** Qual das duas telas de configurações: as do app (do aparelho) ou as do servidor de uma conta. */
enum class SettingsPage { App, Server }

/**
 * Para onde a tela de configurações leva. As funções com conta recebem o id dela: é a conta que a aba Servidor mostra.
 */
class SettingsNavigation(
    val back: () -> Unit,
    val appearance: () -> Unit,
    val security: () -> Unit,
    val backgroundNotifications: () -> Unit,
    val deviceData: () -> Unit,
    val doubleTap: () -> Unit,
    /** A chave da KLIPY da pessoa (GIFs e figurinhas). */
    val gifs: () -> Unit,
    val updates: () -> Unit,
    val about: () -> Unit,
    val editProfile: (accountId: String) -> Unit,
    val accountLocal: (accountId: String) -> Unit,
    val serverTheme: (accountId: String) -> Unit,
    val accountPrefs: (accountId: String) -> Unit,
    val notifications: (accountId: String) -> Unit,
    val blocked: (accountId: String) -> Unit,
    val password: (accountId: String) -> Unit,
    val devices: (accountId: String) -> Unit,
    val serverInfo: (accountId: String) -> Unit,
    /** A administração do servidor da conta, aberta na [AdminArea] pedida. */
    val serverAdmin: (accountId: String, area: AdminArea) -> Unit,
)

/**
 * As configurações de um lado só: as do app (a engrenagem da faixa de servidores) ou as do servidor da conta [accountId]
 * (os três pontos do topo da lista), cada uma uma lista de itens com resumo. Sem conta, só as do app.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    session: AppSession,
    appVersion: String,
    /** O tema do app, para o resumo do item Aparência. */
    appTheme: ThemeSpec,
    /** O aviso de nova versão, para o resumo do item Atualizações. */
    updates: UpdateCheck,
    /** As notificações em segundo plano, de que a aba do app mostra o item; nulo onde a plataforma não as tem. */
    background: BackgroundNotifications?,
    accountId: String?,
    page: SettingsPage,
    nav: SettingsNavigation,
    /** A busca de GIFs e figurinhas, de que a aba do app mostra o item da chave; nulo onde não existe. */
    klipy: KlipyClient? = null,
) {
    val shown = settingsPage(page, accountId)
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(if (shown == SettingsPage.Server) Res.string.settings_server_title else Res.string.rail_settings))
                },
                navigationIcon = {
                    IconButton(onClick = nav.back) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (shown == SettingsPage.Server && accountId != null) ServerTab(session, accountId, nav) else AppTab(appVersion, appTheme, updates, background, nav, klipy, session.klipyKey)
        }
    }
}

@Composable
private fun AppTab(
    appVersion: String,
    appTheme: ThemeSpec,
    updates: UpdateCheck,
    background: BackgroundNotifications?,
    nav: SettingsNavigation,
    klipy: KlipyClient?,
    klipyKey: KlipyKeyStore?,
) {
    val klipyOwn by (klipyKey?.own ?: remember { MutableStateFlow(false) }).collectAsStateWithLifecycle()
    val klipyOn by (klipy?.available ?: remember { MutableStateFlow(false) }).collectAsStateWithLifecycle()
    val permission = LocalNotificationPermission.current
    val updateState by updates.state.collectAsStateWithLifecycle()
    val backgroundOn by (background?.enabled ?: remember { MutableStateFlow(false) }).collectAsStateWithLifecycle()
    val doubleTap by (LocalDoubleTap.current?.choice ?: remember { MutableStateFlow(DoubleTapChoice.Default) }).collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        val language = LocalAppLanguage.current
        appEntries(
            systemSettings = permission != null,
            backgroundNotifications = background != null && permission != null,
            language = language != null,
            gifs = klipy != null && klipyKey != null,
        ).forEach { entry ->
            when (entry) {
                AppEntry.Language -> if (language != null) LanguageItem(language)
                AppEntry.Appearance -> SettingsItem(
                    Icons.Filled.Palette,
                    stringResource(Res.string.settings_appearance),
                    themeSummary(appTheme),
                    nav.appearance,
                )
                AppEntry.DoubleTap -> SettingsItem(
                    Icons.Filled.TouchApp,
                    stringResource(Res.string.settings_double_tap),
                    doubleTapSummary(doubleTap),
                    nav.doubleTap,
                )
                AppEntry.Gifs -> SettingsItem(
                    Icons.Filled.Gif,
                    stringResource(Res.string.settings_gifs),
                    stringResource(klipySummary(klipyOwn, klipyOn)),
                    nav.gifs,
                )
                AppEntry.Security -> SettingsItem(
                    Icons.Filled.Lock,
                    stringResource(Res.string.settings_privacy),
                    stringResource(Res.string.settings_privacy_summary),
                    nav.security,
                )
                AppEntry.AndroidNotifications -> SettingsItem(
                    Icons.Filled.Notifications,
                    stringResource(Res.string.settings_android_notifications),
                    stringResource(Res.string.settings_android_notifications_summary),
                    onClick = { permission?.openSettings() },
                )
                AppEntry.BackgroundNotifications -> SettingsItem(
                    Icons.Filled.NotificationsActive,
                    stringResource(Res.string.settings_background),
                    stringResource(if (backgroundOn) Res.string.settings_background_summary_on else Res.string.settings_background_summary_off),
                    nav.backgroundNotifications,
                )
                AppEntry.DeviceData -> SettingsItem(
                    Icons.Filled.Storage,
                    stringResource(Res.string.settings_storage),
                    stringResource(Res.string.settings_storage_summary),
                    nav.deviceData,
                )
                AppEntry.Updates -> SettingsItem(
                    Icons.Filled.SystemUpdate,
                    stringResource(Res.string.settings_updates),
                    updatesSummary(updateState),
                    nav.updates,
                )
                AppEntry.About -> SettingsItem(
                    Icons.Filled.Info,
                    stringResource(Res.string.settings_about),
                    appVersion.takeIf { it.isNotEmpty() }?.let { stringResource(Res.string.settings_version, it) },
                    nav.about,
                )
            }
        }
    }
}

/** O resumo do item Atualizações: a versão nova, se há uma a avisar; senão, o que a tela tem. */
@Composable
private fun updatesSummary(state: UpdateState): String {
    val update = state.update
    return when {
        !state.enabled -> stringResource(Res.string.settings_updates_off)
        update != null -> stringResource(Res.string.about_update_available, update.version)
        else -> stringResource(Res.string.settings_updates_summary)
    }
}

@Composable
private fun ServerTab(session: AppSession, accountId: String, nav: SettingsNavigation) {
    val accounts by session.accounts.accounts.collectAsStateWithLifecycle()
    val sessions by session.accounts.sessionMap.collectAsStateWithLifecycle()
    var confirmRemove by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    // As áreas seguem as permissões com a tela aberta: perdida a última, a entrada some da lista.
    val areas = rememberAdminAreas(sessions[accountId])
    val account = accounts.firstOrNull { it.id == accountId } ?: return

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        // De qual servidor e usuário são estas configurações: a aba vale para a conta pedida, não para a ativa.
        Row(Modifier.padding(horizontal = SettingsPadding, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            AccountAvatar(account, selected = true, ringBackground = MaterialTheme.colorScheme.background, size = 56.dp)
            Spacer(Modifier.width(16.dp))
            Column {
                Text(account.title, style = MaterialTheme.typography.titleLarge)
                Text(account.handle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        serverEntries(
            hasSession = sessions[accountId] != null,
            expired = account.sessionExpired,
            administers = areas.isNotEmpty(),
            signedOut = account.signedOut,
        ).forEach { entry ->
            when (entry) {
                ServerEntry.Profile -> SettingsItem(
                    Icons.Filled.Person,
                    stringResource(Res.string.settings_profile),
                    stringResource(Res.string.profile_edit_row_body),
                    { nav.editProfile(accountId) },
                )
                ServerEntry.AccountLocal -> SettingsItem(
                    Icons.Filled.PhoneAndroid,
                    stringResource(Res.string.settings_account_local),
                    stringResource(Res.string.settings_account_local_summary),
                    { nav.accountLocal(accountId) },
                )
                ServerEntry.ServerTheme -> SettingsItem(
                    Icons.Filled.Brush,
                    stringResource(Res.string.settings_server_theme),
                    stringResource(Res.string.settings_server_theme_summary),
                    { nav.serverTheme(accountId) },
                )
                ServerEntry.AccountPrefs -> SettingsItem(
                    Icons.Filled.Tune,
                    stringResource(Res.string.settings_account_prefs),
                    stringResource(Res.string.settings_account_prefs_summary),
                    { nav.accountPrefs(accountId) },
                )
                ServerEntry.Notifications -> SettingsItem(
                    Icons.Filled.Notifications,
                    stringResource(Res.string.notif_account_section),
                    stringResource(Res.string.notif_account_open),
                    { nav.notifications(accountId) },
                )
                ServerEntry.Blocked -> SettingsItem(
                    Icons.Filled.Block,
                    stringResource(Res.string.account_blocked_users),
                    stringResource(Res.string.settings_blocked_summary),
                    { nav.blocked(accountId) },
                )
                ServerEntry.Password -> SettingsItem(
                    Icons.Filled.Key,
                    stringResource(Res.string.account_change_password),
                    stringResource(Res.string.settings_password_summary),
                    { nav.password(accountId) },
                )
                ServerEntry.Devices -> SettingsItem(
                    Icons.Filled.Devices,
                    stringResource(Res.string.account_devices),
                    stringResource(Res.string.settings_devices_summary),
                    { nav.devices(accountId) },
                )
                ServerEntry.ServerInfo -> SettingsItem(
                    Icons.Filled.Dns,
                    stringResource(Res.string.settings_server_info),
                    account.server.display,
                    { nav.serverInfo(accountId) },
                )
                ServerEntry.Administration -> SettingsItem(
                    Icons.Filled.AdminPanelSettings,
                    stringResource(Res.string.admin_title),
                    stringResource(Res.string.admin_entry_summary),
                    // Abre na primeira área permitida; as outras são abas da própria tela.
                    { areas.firstOrNull()?.let { nav.serverAdmin(accountId, it) } },
                )
                ServerEntry.SignOut -> SettingsItem(
                    Icons.AutoMirrored.Filled.Logout,
                    stringResource(Res.string.account_remove),
                    stringResource(Res.string.settings_remove_summary),
                    { confirmRemove = true },
                    danger = true,
                )
                ServerEntry.Delete -> SettingsItem(
                    Icons.Filled.Delete,
                    stringResource(Res.string.account_delete),
                    stringResource(Res.string.settings_delete_summary),
                    { confirmDelete = true },
                    danger = true,
                )
            }
        }
    }

    if (confirmRemove) {
        ConfirmDialog(
            title = stringResource(Res.string.account_remove_title, account.handle),
            body = stringResource(Res.string.account_remove_body),
            confirm = stringResource(Res.string.account_remove_confirm),
            onDismiss = { confirmRemove = false },
            onConfirm = {
                confirmRemove = false
                nav.back()
                // O servidor fica na lista: a tela principal mostra que a pessoa saiu e oferece entrar de novo.
                session.accounts.signOutInBackground(account.id)
            },
        )
    }

    if (confirmDelete) {
        ConfirmDialog(
            title = stringResource(Res.string.account_delete_title, account.handle),
            body = stringResource(Res.string.account_delete_body),
            confirm = stringResource(Res.string.account_delete_confirm),
            onDismiss = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                nav.back()
                session.accounts.removeInBackground(account.id)
            },
        )
    }
}

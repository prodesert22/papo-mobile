package chat.papo.mobile.ui.home

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.papo.mobile.AppSession
import chat.papo.mobile.account.Account
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.User
import chat.papo.mobile.chat.badgeText
import chat.papo.mobile.chat.hasUnreadDot
import chat.papo.mobile.chat.readableChannels
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.rail_add
import chat.papo.mobile.resources.rail_mentions
import chat.papo.mobile.resources.rail_settings
import chat.papo.mobile.resources.rail_settings_update
import chat.papo.mobile.resources.rail_unread
import chat.papo.mobile.resources.security_alert_body
import chat.papo.mobile.resources.security_alert_dismiss
import chat.papo.mobile.resources.security_alert_title
import chat.papo.mobile.resources.session_expired_action
import chat.papo.mobile.resources.session_expired_body
import chat.papo.mobile.resources.session_expired_title
import chat.papo.mobile.ui.components.rememberOffline
import chat.papo.mobile.ui.components.AccountAvatar
import chat.papo.mobile.ui.notifications.ServerMuteMenu
import chat.papo.mobile.ui.theme.LocalPapoColors
import chat.papo.mobile.update.UpdateCheck
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

/** Tela principal: trilho de contas à esquerda e o conteúdo da conta ativa à direita. */
@Composable
fun HomeScreen(
    session: AppSession,
    onAddServer: () -> Unit,
    onReauthenticate: (Account) -> Unit,
    onAccountSettings: (Account) -> Unit,
    onSearch: (Account) -> Unit,
    /** Abre a caixa de notificações da conta. */
    onInbox: (Account) -> Unit,
    /** Abre a edição do perfil da conta. */
    onEditProfile: (Account) -> Unit,
    /** Troca rápida de conversa; vale para todas as contas, não só a ativa. */
    onSwitch: () -> Unit,
    onAppSettings: () -> Unit,
    /** O aviso de nova versão: a faixa abaixo do cabeçalho da conta e o ponto no ícone de configurações. */
    updates: UpdateCheck,
    /** Abre o popup de uma versão nova; null onde o app não se atualiza, e então a faixa não aparece. */
    onOpenUpdate: ((String) -> Unit)?,
    content: @Composable (Account) -> Unit,
) {
    val updateState by updates.state.collectAsStateWithLifecycle()
    val accounts by session.accounts.accounts.collectAsStateWithLifecycle()
    val activeId by session.accounts.activeId.collectAsStateWithLifecycle()
    val alerts by session.accounts.securityAlerts.collectAsStateWithLifecycle()
    val sessions by session.accounts.sessionMap.collectAsStateWithLifecycle()
    val active = accounts.firstOrNull { it.id == activeId } ?: accounts.firstOrNull()

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      Row(Modifier.fillMaxSize()) {
        AccountRail(
            session = session,
            accounts = accounts,
            activeId = active?.id,
            onSelect = { session.accounts.select(it.id) },
            onAdd = onAddServer,
            onSettings = onAppSettings,
            settingsDot = updateState.showDot && onOpenUpdate != null,
        )
        if (active != null) {
            Column(
                Modifier.fillMaxSize().windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End + WindowInsetsSides.Bottom),
                ),
            ) {
                AccountHeader(
                    account = active,
                    // Sem sessão aberta (conta expirada) não há avatar nem perfil a editar.
                    accountSession = if (active.sessionExpired) null else sessions[active.id],
                    // Sem sessão não há o que buscar: a conta precisa entrar de novo antes.
                    onSearch = if (active.sessionExpired) null else ({ onSearch(active) }),
                    onInbox = { onInbox(active) },
                    onSwitch = onSwitch,
                    onSettings = { onAccountSettings(active) },
                    onEditProfile = { onEditProfile(active) },
                )
                if (active.sessionExpired) {
                    Notice(
                        title = stringResource(Res.string.session_expired_title),
                        body = stringResource(Res.string.session_expired_body),
                        action = stringResource(Res.string.session_expired_action),
                        onAction = { onReauthenticate(active) },
                        error = true,
                    )
                } else {
                    val update = updateState.banner
                    if (update != null && onOpenUpdate != null) {
                        UpdateBanner(update, onOpen = { onOpenUpdate(update.version) }, onDismiss = updates::dismiss)
                    }
                    if (active.id in alerts) {
                        Notice(
                            title = stringResource(Res.string.security_alert_title),
                            body = stringResource(Res.string.security_alert_body),
                            action = stringResource(Res.string.security_alert_dismiss),
                            onAction = { session.accounts.dismissSecurityAlert(active.id) },
                            error = true,
                        )
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) { content(active) }
                }
            }
        }
      }
    }
}

@Composable
private fun AccountRail(
    session: AppSession,
    accounts: List<Account>,
    activeId: String?,
    onSelect: (Account) -> Unit,
    onAdd: () -> Unit,
    onSettings: () -> Unit,
    settingsDot: Boolean,
) {
    val colors = LocalPapoColors.current
    val sessions by session.accounts.sessionMap.collectAsStateWithLifecycle()
    Column(
        Modifier
            .fillMaxHeight()
            .background(colors.rail)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start))
            .width(76.dp)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LazyColumn(
            Modifier.weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally,
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            items(accounts, key = { it.id }) { account ->
                val accountSession = sessions[account.id]
                val badge = railBadge(accountSession)
                RailItem(account, accountSession, selected = account.id == activeId, badge = badge, onClick = { onSelect(account) })
            }
            item {
                RailAction(Icons.Filled.Add, stringResource(Res.string.rail_add), onAdd)
            }
        }
        RailAction(
            Icons.Filled.Settings,
            stringResource(if (settingsDot) Res.string.rail_settings_update else Res.string.rail_settings),
            onSettings,
            dot = settingsDot,
        )
    }
}

/** O que o ícone de uma conta no trilho mostra: o ponto de mensagem nova e o número de menções (nulo sem menções). */
private class RailBadge(val unread: Boolean, val mentions: String?)

/**
 * O que a conta mostra no trilho. O ponto some com o canal, a conversa ou o servidor silenciado ([hasUnreadDot]); o número
 * de menções fica mesmo silenciado, e só some quando a menção é suprimida (ver `MentionBadges`).
 */
@Composable
private fun railBadge(account: AccountSession?): RailBadge {
    if (account == null) return RailBadge(false, null)
    val channels by account.chat.channels.collectAsStateWithLifecycle()
    val permissions by account.chat.access.collectAsStateWithLifecycle()
    val dms by account.chat.dms.collectAsStateWithLifecycle()
    val server by account.notificationPrefs.server.collectAsStateWithLifecycle()
    val channelSettings by account.notificationPrefs.channels.collectAsStateWithLifecycle()
    val dmSettings by account.notificationPrefs.dms.collectAsStateWithLifecycle()
    val counts by account.mentions.mentions.collectAsStateWithLifecycle()
    val unread = hasUnreadDot(readableChannels(channels, permissions, account.userId), dms, server, channelSettings, dmSettings, Clock.System.now())
    return RailBadge(unread, badgeText(counts.total, counts.capped))
}

/** O próprio usuário da conta, para o avatar do canto; só muda a composição quando o perfil dele muda, não a cada usuário que o servidor atualiza. */
@Composable
private fun rememberOwnUser(session: AccountSession): User? {
    val own = remember(session) { session.chat.users.map { it[session.userId] }.distinctUntilChanged() }
    return own.collectAsStateWithLifecycle(session.chat.users.value[session.userId]).value
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RailItem(account: Account, accountSession: AccountSession?, selected: Boolean, badge: RailBadge, onClick: () -> Unit) {
    val colors = LocalPapoColors.current
    val haptics = LocalHapticFeedback.current
    val indicator by animateDpAsState(if (selected) 32.dp else 0.dp)
    var muteMenu by remember { mutableStateOf(false) }
    val ownUser = accountSession?.let { rememberOwnUser(it) }
    val label = account.handle + (account.label?.let { " ($it)" } ?: "") +
        (badge.mentions?.let { stringResource(Res.string.rail_mentions, it) } ?: if (badge.unread) stringResource(Res.string.rail_unread) else "")
    Box(
        Modifier
            .fillMaxWidth()
            .height(66.dp)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Tab,
                onClick = onClick,
                // Sem sessão aberta (conta expirada) não há configuração a mudar.
                onLongClick = accountSession?.let {
                    {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        muteMenu = true
                    }
                },
            )
            .semantics {
                contentDescription = label
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .width(4.dp)
                .height(indicator)
                .background(colors.accent, RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)),
        )
        AccountAvatar(
            account,
            selected = selected,
            ringBackground = colors.rail,
            unread = badge.unread,
            unreadColor = colors.accent,
            mentions = badge.mentions,
            avatarSession = accountSession,
            avatarUser = ownUser,
            offline = rememberOffline(accountSession),
        )
        if (accountSession != null) ServerMuteMenu(accountSession.notificationPrefs, expanded = muteMenu, onDismiss = { muteMenu = false })
    }
}

@Composable
private fun RailAction(icon: ImageVector, label: String, onClick: () -> Unit, dot: Boolean = false) {
    val colors = LocalPapoColors.current
    Box(Modifier.fillMaxWidth().height(60.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(48.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.08f)).clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = label, tint = colors.onRail)
        }
        // Fora do círculo recortado, para o ponto não ser cortado; o anel na cor do trilho o separa do botão.
        if (dot) {
            Box(
                Modifier
                    .align(Alignment.Center)
                    .offset(x = 16.dp, y = (-16).dp)
                    .size(14.dp)
                    .background(colors.rail, CircleShape)
                    .padding(2.dp)
                    .background(colors.accent, CircleShape),
            )
        }
    }
}

@Composable
private fun Notice(title: String, body: String, action: String, onAction: () -> Unit, error: Boolean) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        color = if (error) scheme.errorContainer else scheme.surfaceContainer,
        contentColor = if (error) scheme.onErrorContainer else scheme.onSurface,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(body, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(6.dp))
            if (error && action == stringResource(Res.string.session_expired_action)) {
                Button(onClick = onAction, modifier = Modifier.padding(bottom = 6.dp)) { Text(action) }
            } else {
                TextButton(onClick = onAction, modifier = Modifier.align(Alignment.End)) { Text(action) }
            }
        }
    }
}

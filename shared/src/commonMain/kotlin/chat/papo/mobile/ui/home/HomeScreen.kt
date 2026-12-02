package chat.papo.mobile.ui.home

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.papo.mobile.AppSession
import chat.papo.mobile.account.Account
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.account.arrangedBy
import chat.papo.mobile.account.moved
import chat.papo.mobile.chat.ChatStore
import chat.papo.mobile.chat.User
import chat.papo.mobile.chat.badgeText
import chat.papo.mobile.chat.hasUnreadDot
import chat.papo.mobile.chat.readableChannels
import chat.papo.mobile.chat.unreadConversations
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.account_delete
import chat.papo.mobile.resources.account_delete_body
import chat.papo.mobile.resources.account_delete_confirm
import chat.papo.mobile.resources.account_delete_title
import chat.papo.mobile.resources.account_remove_body
import chat.papo.mobile.resources.account_remove_confirm
import chat.papo.mobile.resources.account_remove_title
import chat.papo.mobile.resources.action_close
import chat.papo.mobile.resources.channel_mark_read
import chat.papo.mobile.resources.rail_add
import chat.papo.mobile.resources.rail_mentions
import chat.papo.mobile.resources.rail_menu_label
import chat.papo.mobile.resources.rail_menu_mute
import chat.papo.mobile.resources.rail_menu_sign_out
import chat.papo.mobile.resources.rail_move_down
import chat.papo.mobile.resources.rail_move_up
import chat.papo.mobile.resources.rail_settings
import chat.papo.mobile.resources.rail_settings_update
import chat.papo.mobile.resources.rail_unread
import chat.papo.mobile.resources.security_alert_body
import chat.papo.mobile.resources.security_alert_dismiss
import chat.papo.mobile.resources.security_alert_title
import chat.papo.mobile.resources.session_expired_action
import chat.papo.mobile.resources.session_expired_body
import chat.papo.mobile.resources.session_expired_title
import chat.papo.mobile.resources.signed_out_body
import chat.papo.mobile.resources.signed_out_title
import chat.papo.mobile.ui.components.AccountAvatar
import chat.papo.mobile.ui.components.PapoDropdownMenu
import chat.papo.mobile.ui.components.UiError
import chat.papo.mobile.ui.components.rememberOffline
import chat.papo.mobile.ui.components.text
import chat.papo.mobile.ui.components.toUiError
import chat.papo.mobile.ui.notifications.ServerMuteItems
import chat.papo.mobile.ui.settings.ConfirmDialog
import chat.papo.mobile.ui.theme.LocalPapoColors
import chat.papo.mobile.update.UpdateCheck
import kotlin.time.Clock
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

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
                    // Quem saiu pelo app sabe o que fez: o aviso não é de erro e não culpa o servidor.
                    Notice(
                        title = stringResource(if (active.signedOut) Res.string.signed_out_title else Res.string.session_expired_title),
                        body = stringResource(if (active.signedOut) Res.string.signed_out_body else Res.string.session_expired_body),
                        action = stringResource(Res.string.session_expired_action),
                        onAction = { onReauthenticate(active) },
                        error = !active.signedOut,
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
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val manager = session.accounts
    val sessions by manager.sessionMap.collectAsStateWithLifecycle()
    // A ordem do arrastar: enquanto o dedo está no ícone e até o registro devolver a ordem gravada; nula fora disso.
    var dragOrder by remember { mutableStateOf<List<String>?>(null) }
    var dragging by remember { mutableStateOf(false) }
    var moved by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<RailConfirm?>(null) }
    var actionError by remember { mutableStateOf<UiError?>(null) }
    // A lista mudou com o dedo solto: é a ordem que acabou de ser gravada, ou uma conta que entrou ou saiu. Ela vale de novo.
    LaunchedEffect(accounts) { if (!dragging) dragOrder = null }
    val shown = dragOrder?.let { accounts.arrangedBy(it) } ?: accounts
    // O gesto guarda as funções do começo dele; elas leem a lista de agora por aqui.
    val currentShown by rememberUpdatedState(shown)

    val listState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        val moving = from.key as? String ?: return@rememberReorderableLazyListState
        val target = to.key as? String ?: return@rememberReorderableLazyListState
        dragOrder = (dragOrder ?: currentShown.map { it.id }).moved(moving, target)
        moved = true
        haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
    }

    /** Sobe ([delta] negativo) ou desce a conta [id] uma posição, pelas ações de acessibilidade; grava na hora. */
    fun moveBy(id: String, delta: Int) {
        val ids = currentShown.map { it.id }
        val target = ids.getOrNull(ids.indexOf(id) + delta) ?: return
        val next = ids.moved(id, target)
        dragOrder = next
        manager.reorder(next)
    }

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
            state = listState,
            horizontalAlignment = Alignment.CenterHorizontally,
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            itemsIndexed(shown, key = { _, account -> account.id }) { index, account ->
                ReorderableItem(reorderState, key = account.id) { isDragging ->
                    val accountSession = sessions[account.id]
                    val badge = railBadge(accountSession)
                    RailItem(
                        account,
                        accountSession,
                        selected = account.id == activeId,
                        badge = badge,
                        dragging = isDragging,
                        onClick = { onSelect(account) },
                        // Segurar ergue o ícone: arrastado, ele muda de lugar; solto sem mover, abre o menu.
                        dragHandle = Modifier.longPressDraggableHandle(
                            onDragStarted = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                menuFor = null
                                dragging = true
                                moved = false
                                dragOrder = currentShown.map { it.id }
                            },
                            onDragStopped = {
                                dragging = false
                                val order = dragOrder
                                if (moved && order != null) {
                                    manager.reorder(order)
                                } else {
                                    dragOrder = null
                                    menuFor = account.id
                                }
                            },
                        ),
                        onMenu = { menuFor = account.id },
                        onMoveUp = if (index > 0) ({ moveBy(account.id, -1) }) else null,
                        onMoveDown = if (index < shown.lastIndex) ({ moveBy(account.id, 1) }) else null,
                    ) {
                        RailMenu(
                            account = account,
                            accountSession = accountSession,
                            toMarkRead = badge.toMarkRead,
                            expanded = menuFor == account.id,
                            onDismiss = { menuFor = null },
                            onMarkRead = { chat, ids ->
                                scope.launch {
                                    try {
                                        chat.markAllRead(ids)
                                    } catch (e: Throwable) {
                                        // Sem rede ou um 429: o aviso aparece e nada é repetido sozinho; o que já foi marcado fica.
                                        actionError = e.toUiError() // relança o cancelamento
                                    }
                                }
                            },
                            onSignOut = { confirm = RailConfirm(account, delete = false) },
                            onDelete = { confirm = RailConfirm(account, delete = true) },
                        )
                    }
                }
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

    confirm?.let { (account, delete) ->
        ConfirmDialog(
            title = stringResource(if (delete) Res.string.account_delete_title else Res.string.account_remove_title, account.handle),
            body = stringResource(if (delete) Res.string.account_delete_body else Res.string.account_remove_body),
            confirm = stringResource(if (delete) Res.string.account_delete_confirm else Res.string.account_remove_confirm),
            onDismiss = { confirm = null },
            onConfirm = {
                confirm = null
                // No escopo do gerenciador: a saída termina mesmo que a tela mude no meio.
                if (delete) manager.removeInBackground(account.id) else manager.signOutInBackground(account.id)
            },
        )
    }
    actionError?.let { error ->
        AlertDialog(
            onDismissRequest = { actionError = null },
            text = { Text(error.text()) },
            confirmButton = { TextButton(onClick = { actionError = null }) { Text(stringResource(Res.string.action_close)) } },
        )
    }
}

/** A confirmação pedida pelo menu de um ícone: sair da conta ou, com [delete], também tirar o servidor da lista. */
private data class RailConfirm(val account: Account, val delete: Boolean)

/**
 * O que a conta mostra no trilho: o ponto de mensagem nova, o número de menções (nulo sem menções) e as conversas que o
 * "Marcar como lido" marcaria ([unreadConversations]).
 */
private class RailBadge(val unread: Boolean, val mentions: String?, val toMarkRead: List<String> = emptyList())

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
    val readable = readableChannels(channels, permissions, account.userId)
    val unread = hasUnreadDot(readable, dms, server, channelSettings, dmSettings, Clock.System.now())
    return RailBadge(unread, badgeText(counts.total, counts.capped), unreadConversations(readable, dms, counts))
}

/** O próprio usuário da conta, para o avatar do canto; só muda a composição quando o perfil dele muda, não a cada usuário que o servidor atualiza. */
@Composable
private fun rememberOwnUser(session: AccountSession): User? {
    val own = remember(session) { session.chat.users.map { it[session.userId] }.distinctUntilChanged() }
    return own.collectAsStateWithLifecycle(session.chat.users.value[session.userId]).value
}

@Composable
private fun RailItem(
    account: Account,
    accountSession: AccountSession?,
    selected: Boolean,
    badge: RailBadge,
    dragging: Boolean,
    onClick: () -> Unit,
    /** O toque longo que ergue o ícone para arrastar; vem do item reordenável. */
    dragHandle: Modifier,
    /** Abre o menu sem gesto, pela ação de toque longo da acessibilidade. */
    onMenu: () -> Unit,
    onMoveUp: (() -> Unit)?,
    onMoveDown: (() -> Unit)?,
    menu: @Composable () -> Unit,
) {
    val colors = LocalPapoColors.current
    val indicator by animateDpAsState(if (selected) 32.dp else 0.dp)
    val lift by animateFloatAsState(if (dragging) 1.12f else 1f)
    val ownUser = accountSession?.let { rememberOwnUser(it) }
    val label = account.handle + (account.label?.let { " ($it)" } ?: "") +
        (badge.mentions?.let { stringResource(Res.string.rail_mentions, it) } ?: if (badge.unread) stringResource(Res.string.rail_unread) else "")
    val menuLabel = stringResource(Res.string.rail_menu_label)
    val upLabel = stringResource(Res.string.rail_move_up)
    val downLabel = stringResource(Res.string.rail_move_down)
    Box(
        Modifier
            .fillMaxWidth()
            .height(66.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            // Depois do clique na cadeia: o arrastar vê o soltar antes e o consome, e o toque longo não vira toque.
            .then(dragHandle)
            .semantics {
                contentDescription = label
                this.selected = selected
                onLongClick(menuLabel) {
                    onMenu()
                    true
                }
                customActions = listOfNotNull(
                    onMoveUp?.let { CustomAccessibilityAction(upLabel) { it(); true } },
                    onMoveDown?.let { CustomAccessibilityAction(downLabel) { it(); true } },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .width(4.dp)
                .height(if (dragging) 0.dp else indicator)
                .background(colors.accent, RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)),
        )
        AccountAvatar(
            account,
            selected = selected,
            ringBackground = colors.rail,
            modifier = Modifier.graphicsLayer {
                scaleX = lift
                scaleY = lift
            },
            unread = badge.unread,
            unreadColor = colors.accent,
            mentions = badge.mentions,
            avatarSession = accountSession,
            avatarUser = ownUser,
            offline = rememberOffline(accountSession),
        )
        menu()
    }
}

/**
 * O menu do toque longo num ícone do trilho: marcar o servidor como lido, silenciar as notificações dele (os tempos abrem
 * no lugar das opções), sair da conta (o servidor fica na lista) e apagar o servidor (sai da conta e da lista). Sem sessão
 * viva não há o que marcar nem silenciar; da conta de que a pessoa já saiu só se pode apagar.
 */
@Composable
private fun RailMenu(
    account: Account,
    accountSession: AccountSession?,
    toMarkRead: List<String>,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onMarkRead: (ChatStore, List<String>) -> Unit,
    onSignOut: () -> Unit,
    onDelete: () -> Unit,
) {
    // Cada abertura começa nas opções, não nos tempos de silêncio da vez anterior.
    var mutePage by remember(expanded) { mutableStateOf(false) }
    val live = accountSession?.takeIf { !account.sessionExpired }
    PapoDropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        if (mutePage && accountSession != null) {
            ServerMuteItems(accountSession.notificationPrefs, onDone = onDismiss)
            return@PapoDropdownMenu
        }
        Text(
            account.title,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp).semantics { heading() },
        )
        if (live != null) {
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.channel_mark_read)) },
                leadingIcon = { Icon(Icons.Filled.DoneAll, contentDescription = null) },
                // Sem nada não lido não há o que marcar.
                enabled = toMarkRead.isNotEmpty(),
                onClick = {
                    onDismiss()
                    onMarkRead(live.chat, toMarkRead)
                },
            )
        }
        if (accountSession != null) {
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.rail_menu_mute)) },
                leadingIcon = { Icon(Icons.Filled.NotificationsOff, contentDescription = null) },
                trailingIcon = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
                onClick = { mutePage = true },
            )
        }
        if (!account.signedOut) {
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.rail_menu_sign_out)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null) },
                onClick = {
                    onDismiss()
                    onSignOut()
                },
            )
        }
        DropdownMenuItem(
            text = { Text(stringResource(Res.string.account_delete), color = MaterialTheme.colorScheme.error) },
            leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            onClick = {
                onDismiss()
                onDelete()
            },
        )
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
            if (action == stringResource(Res.string.session_expired_action)) {
                Button(onClick = onAction, modifier = Modifier.padding(bottom = 6.dp)) { Text(action) }
            } else {
                TextButton(onClick = onAction, modifier = Modifier.align(Alignment.End)) { Text(action) }
            }
        }
    }
}

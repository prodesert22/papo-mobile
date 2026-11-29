package chat.papo.mobile.ui.admin

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.adminMembers
import chat.papo.mobile.admin.memberActions
import chat.papo.mobile.admin.memberRoleIds
import chat.papo.mobile.chat.User
import chat.papo.mobile.data.api.PasswordResetLink
import chat.papo.mobile.data.api.RoleDto
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.action_close
import chat.papo.mobile.resources.action_retry
import chat.papo.mobile.resources.admin_member_ban
import chat.papo.mobile.resources.admin_member_ban_body
import chat.papo.mobile.resources.admin_member_ban_title
import chat.papo.mobile.resources.admin_member_no_actions
import chat.papo.mobile.resources.admin_member_reset
import chat.papo.mobile.resources.admin_member_reset_summary
import chat.papo.mobile.resources.admin_member_roles_empty
import chat.papo.mobile.resources.admin_member_roles_failed
import chat.papo.mobile.resources.admin_member_roles_title
import chat.papo.mobile.resources.admin_member_roles_unknown
import chat.papo.mobile.resources.admin_member_unban
import chat.papo.mobile.resources.admin_member_unban_body
import chat.papo.mobile.resources.admin_member_unban_title
import chat.papo.mobile.resources.admin_members_banned_badge
import chat.papo.mobile.resources.admin_members_section_active
import chat.papo.mobile.resources.admin_members_section_banned
import chat.papo.mobile.resources.admin_reset_body
import chat.papo.mobile.resources.admin_reset_copied
import chat.papo.mobile.resources.admin_reset_copy
import chat.papo.mobile.resources.admin_reset_copy_failed
import chat.papo.mobile.resources.admin_reset_title
import chat.papo.mobile.resources.members_none
import chat.papo.mobile.resources.members_search
import chat.papo.mobile.resources.members_you
import chat.papo.mobile.resources.search_clear_text
import chat.papo.mobile.ui.components.LocalPlatformUi
import chat.papo.mobile.ui.components.UserAvatar
import chat.papo.mobile.ui.components.parseHexColor
import chat.papo.mobile.ui.settings.ConfirmDialog
import org.jetbrains.compose.resources.stringResource

/**
 * A aba [chat.papo.mobile.admin.AdminArea.Members]: os usuários já sincronizados da conta, com busca, e a folha de cada um
 * com o que a conta pode fazer ali (cargos, banir ou desbanir, link de redefinição de senha). A lógica é do
 * [MembersViewModel]. Nomes, apelidos e cargos vêm do servidor e vão sempre como texto puro.
 */
@Composable
internal fun MembersTab(session: AccountSession) {
    // A sessão entra na chave: o que se faz numa sessão nunca passa para outra conta.
    val viewModel = viewModel(key = "admin-members/${session.accountId}/${session.hashCode()}") { MembersViewModel(session) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val users by session.chat.users.collectAsStateWithLifecycle()
    val listing = remember(users, state.query) { adminMembers(users.values, state.query) }

    // O link de redefinição é um segredo de uso único: não fica guardado depois que a pessoa sai desta aba.
    DisposableEffect(viewModel) { onDispose { viewModel.dismissResetLink() } }

    Column(Modifier.fillMaxSize().imePadding()) {
        AdminSearchField(state.query, stringResource(Res.string.members_search), viewModel::setQuery)
        if (listing.isEmpty) {
            Text(
                stringResource(Res.string.members_none),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(20.dp),
            )
        } else {
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                if (listing.active.isNotEmpty()) {
                    item(key = "active", contentType = "header") { SectionHeader(stringResource(Res.string.admin_members_section_active, listing.active.size)) }
                    items(listing.active, key = { it.id }, contentType = { "member" }) { MemberRow(session, it, onClick = { id -> viewModel.open(id) }) }
                }
                if (listing.banned.isNotEmpty()) {
                    item(key = "banned", contentType = "header") { SectionHeader(stringResource(Res.string.admin_members_section_banned, listing.banned.size)) }
                    items(listing.banned, key = { it.id }, contentType = { "member" }) { MemberRow(session, it, onClick = { id -> viewModel.open(id) }) }
                }
            }
        }
    }

    state.selected?.let { id ->
        val user = users[id]
        if (user == null) {
            // Quem saiu do servidor (ou nunca foi lido) não tem folha.
            LaunchedEffect(id) { viewModel.close() }
        } else {
            MemberSheet(session, viewModel, user, state)
        }
    }
}

/** O campo de busca das abas da administração: filtra a lista enquanto se digita. [label] diz o que se busca. */
@Composable
internal fun AdminSearchField(query: String, label: String, onChange: (String) -> Unit) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = query,
        onValueChange = onChange,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onChange("") }) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(Res.string.search_clear_text))
                }
            }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        // A lista já acompanha o que se digita; a ação do teclado só o recolhe para ver o resto dela.
        keyboardActions = KeyboardActions(onSearch = {
            keyboard?.hide()
            focus.clearFocus()
        }),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp).semantics { heading() },
    )
}

/** Avatar, nome na cor do cargo e `@usuário`; "você" e "Banido" marcam a própria conta e quem está banido. */
@Composable
private fun MemberRow(session: AccountSession, user: User, onClick: (String) -> Unit) {
    Row(
        // 56 dp de altura (avatar de 40 dp e 8 dp em cima e embaixo), acima dos 48 dp do alvo de toque.
        Modifier.fillMaxWidth().clickable { onClick(user.id) }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        UserAvatar(session, user, size = 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    user.displayName,
                    style = MaterialTheme.typography.bodyLarge,
                    color = parseHexColor(user.roleColor) ?: MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (user.id == session.userId) {
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(Res.string.members_you), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
            Text("@${user.username}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (user.banned) {
            Spacer(Modifier.width(8.dp))
            BannedBadge()
        }
    }
}

@Composable
private fun BannedBadge() {
    Text(
        stringResource(Res.string.admin_members_banned_badge),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onErrorContainer,
        maxLines = 1,
        modifier = Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/** A folha do membro [user]: só as ações que [memberActions] permite à conta, relidas a cada mudança das permissões. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MemberSheet(session: AccountSession, viewModel: MembersViewModel, user: User, state: MembersState) {
    val snapshot by session.permissions.snapshot.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val failure by viewModel.failure.collectAsStateWithLifecycle()
    val actions = memberActions(snapshot, session.userId, user.id)

    ModalBottomSheet(onDismissRequest = viewModel::close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            SheetHeader(session, user)
            AdminFailureNotice(failure, viewModel::dismissFailure)
            if (!actions.assignRoles && !actions.ban && !actions.resetLink) {
                Text(
                    stringResource(Res.string.admin_member_no_actions),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                )
            }
            if (actions.assignRoles) {
                RolesSection(state.roles, held = memberRoleIds(snapshot, user.id), busy = busy, onToggle = viewModel::toggleRole, onRetry = viewModel::reloadRoles)
            }
            if (actions.ban) {
                OutlinedButton(
                    onClick = viewModel::askBan,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                ) {
                    Text(
                        stringResource(if (user.banned) Res.string.admin_member_unban else Res.string.admin_member_ban),
                        color = if (user.banned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                }
            }
            if (actions.resetLink) {
                OutlinedButton(
                    onClick = viewModel::createResetLink,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                ) { Text(stringResource(Res.string.admin_member_reset)) }
                Text(
                    stringResource(Res.string.admin_member_reset_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
        }
    }

    state.confirm?.let { confirm ->
        val banning = confirm == BanConfirm.Ban
        ConfirmDialog(
            title = stringResource(if (banning) Res.string.admin_member_ban_title else Res.string.admin_member_unban_title, user.displayName),
            body = stringResource(if (banning) Res.string.admin_member_ban_body else Res.string.admin_member_unban_body),
            confirm = stringResource(if (banning) Res.string.admin_member_ban else Res.string.admin_member_unban),
            onDismiss = viewModel::cancelConfirm,
            onConfirm = viewModel::confirmBan,
        )
    }
    state.resetLink?.let { link -> ResetLinkDialog(link, user.displayName, viewModel::dismissResetLink) }
}

@Composable
private fun SheetHeader(session: AccountSession, user: User) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        UserAvatar(session, user, size = 48.dp)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                user.displayName,
                style = MaterialTheme.typography.titleMedium,
                color = parseHexColor(user.roleColor) ?: MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            Text("@${user.username}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (user.banned) {
            Spacer(Modifier.width(8.dp))
            BannedBadge()
        }
    }
}

@Composable
private fun RolesSection(roles: RolesLoad, held: Set<String>?, busy: Boolean, onToggle: (String) -> Unit, onRetry: () -> Unit) {
    Text(
        stringResource(Res.string.admin_member_roles_title),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp).semantics { heading() },
    )
    when (roles) {
        RolesLoad.Idle, RolesLoad.Loading -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) }
        RolesLoad.Failed -> Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(Res.string.admin_member_roles_failed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            TextButton(onClick = onRetry) { Text(stringResource(Res.string.action_retry)) }
        }
        is RolesLoad.Ready -> when {
            roles.roles.isEmpty() -> Text(
                stringResource(Res.string.admin_member_roles_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            else -> {
                if (held == null) {
                    Text(
                        stringResource(Res.string.admin_member_roles_unknown),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                    )
                }
                roles.roles.forEach { role -> RoleRow(role, checked = held?.contains(role.id) == true, enabled = held != null && !busy, onToggle = { onToggle(role.id) }) }
            }
        }
    }
}

/** Um cargo com a bolinha da cor dele; o nome vem do servidor, como texto puro. */
@Composable
private fun RoleRow(role: RoleDto, checked: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() })
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Box(Modifier.size(12.dp).clip(CircleShape).background(parseHexColor(role.color) ?: MaterialTheme.colorScheme.outline))
        Text(role.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

/**
 * O link de redefinição de senha de [name]: um segredo de uso único. "Copiar" o põe na área de transferência marcado como
 * sensível; o link não vai a log nem a mensagem de erro, e sai do estado quando o diálogo fecha ([onDismiss]).
 */
@Composable
private fun ResetLinkDialog(link: PasswordResetLink, name: String, onDismiss: () -> Unit) {
    val platform = LocalPlatformUi.current
    var copied by remember(link) { mutableStateOf<Boolean?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.admin_reset_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(Res.string.admin_reset_body, name), style = MaterialTheme.typography.bodyMedium)
                Text(
                    link.resetUrl,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp),
                )
                if (copied == false) {
                    Text(stringResource(Res.string.admin_reset_copy_failed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { copied = platform.copySecret(link.resetUrl) }) {
                Text(stringResource(if (copied == true) Res.string.admin_reset_copied else Res.string.admin_reset_copy))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_close)) } },
    )
}

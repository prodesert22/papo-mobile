package chat.papo.mobile.ui.admin

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.AdminRolesLoad
import chat.papo.mobile.admin.MAX_ROLE_NAME
import chat.papo.mobile.admin.RoleColorInput
import chat.papo.mobile.admin.RoleForm
import chat.papo.mobile.admin.RoleNameProblem
import chat.papo.mobile.admin.adminMembers
import chat.papo.mobile.admin.roleFlags
import chat.papo.mobile.chat.RoleFlag
import chat.papo.mobile.chat.User
import chat.papo.mobile.chat.codePointLength
import chat.papo.mobile.data.api.AdminRoleDto
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.action_close
import chat.papo.mobile.resources.action_retry
import chat.papo.mobile.resources.admin_member_roles_empty
import chat.papo.mobile.resources.admin_member_roles_failed
import chat.papo.mobile.resources.admin_perm_ban_members
import chat.papo.mobile.resources.admin_perm_ban_members_note
import chat.papo.mobile.resources.admin_perm_everyone_message
import chat.papo.mobile.resources.admin_perm_everyone_message_note
import chat.papo.mobile.resources.admin_perm_manage_channels
import chat.papo.mobile.resources.admin_perm_manage_channels_note
import chat.papo.mobile.resources.admin_perm_manage_roles
import chat.papo.mobile.resources.admin_perm_manage_roles_note
import chat.papo.mobile.resources.admin_perm_manage_server
import chat.papo.mobile.resources.admin_perm_manage_server_note
import chat.papo.mobile.resources.admin_perm_manage_webhooks
import chat.papo.mobile.resources.admin_perm_manage_webhooks_note
import chat.papo.mobile.resources.admin_perm_pin_message
import chat.papo.mobile.resources.admin_perm_pin_message_note
import chat.papo.mobile.resources.admin_perm_send_attachment
import chat.papo.mobile.resources.admin_perm_send_attachment_note
import chat.papo.mobile.resources.admin_role_delete_body
import chat.papo.mobile.resources.admin_role_delete_confirm
import chat.papo.mobile.resources.admin_role_delete_description
import chat.papo.mobile.resources.admin_role_delete_title
import chat.papo.mobile.resources.admin_role_edit_description
import chat.papo.mobile.resources.admin_role_form_color
import chat.papo.mobile.resources.admin_role_form_color_hint
import chat.papo.mobile.resources.admin_role_form_color_invalid
import chat.papo.mobile.resources.admin_role_form_color_none
import chat.papo.mobile.resources.admin_role_form_create
import chat.papo.mobile.resources.admin_role_form_edit_title
import chat.papo.mobile.resources.admin_role_form_members
import chat.papo.mobile.resources.admin_role_form_members_chosen
import chat.papo.mobile.resources.admin_role_form_members_none
import chat.papo.mobile.resources.admin_role_form_members_pick
import chat.papo.mobile.resources.admin_role_form_name
import chat.papo.mobile.resources.admin_role_form_new_title
import chat.papo.mobile.resources.admin_role_form_permissions
import chat.papo.mobile.resources.admin_role_form_save
import chat.papo.mobile.resources.admin_role_members_search
import chat.papo.mobile.resources.admin_role_no_permissions
import chat.papo.mobile.resources.admin_roles_new
import chat.papo.mobile.resources.admin_roles_note
import chat.papo.mobile.resources.channel_edit_counter
import chat.papo.mobile.resources.channel_edit_name_empty
import chat.papo.mobile.resources.members_none
import chat.papo.mobile.resources.theme_color_swatch_description
import chat.papo.mobile.resources.theme_color_swatches
import chat.papo.mobile.ui.components.UserAvatar
import chat.papo.mobile.ui.components.parseHexColor
import chat.papo.mobile.ui.settings.ConfirmDialog
import chat.papo.mobile.ui.settings.SettingsPadding
import chat.papo.mobile.ui.settings.SettingsSwitchRow
import chat.papo.mobile.ui.settings.appearance.Swatch
import chat.papo.mobile.ui.theme.QuickSwatches
import chat.papo.mobile.ui.theme.formatHexColor
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * A aba [chat.papo.mobile.admin.AdminArea.Roles]: os cargos do servidor, com "Novo cargo" e, em cada um, editar e excluir
 * (sempre com confirmação). A lógica é do [RolesViewModel]; aqui só se desenha. Nomes de cargo vêm do servidor e vão como
 * texto puro.
 */
@Composable
internal fun RolesTab(session: AccountSession) {
    // A sessão entra na chave: o que se faz numa sessão nunca passa para outra conta.
    val viewModel = viewModel(key = "admin-roles/${session.accountId}/${session.hashCode()}") { RolesViewModel(session) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val failure by viewModel.failure.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize()) {
        // Com a janela do cargo aberta, o motivo aparece nela.
        AdminFailureNotice(failure.takeIf { state.editor == null }, viewModel::dismissFailure)
        FilledTonalButton(
            onClick = viewModel::openCreate,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Icon(Icons.Filled.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(Res.string.admin_roles_new))
        }
        when (val roles = state.roles) {
            AdminRolesLoad.Idle, AdminRolesLoad.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            AdminRolesLoad.Failed -> Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(Res.string.admin_member_roles_failed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = viewModel::reload) { Text(stringResource(Res.string.action_retry)) }
            }
            is AdminRolesLoad.Ready -> LazyColumn(Modifier.fillMaxSize()) {
                item(key = "note", contentType = "note") {
                    Text(
                        stringResource(Res.string.admin_roles_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                    )
                }
                if (roles.roles.isEmpty()) {
                    item(key = "empty", contentType = "empty") {
                        Text(
                            stringResource(Res.string.admin_member_roles_empty),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                        )
                    }
                }
                items(roles.roles, key = { it.id }, contentType = { "role" }) { role ->
                    RoleRow(role, enabled = !busy, onEdit = { viewModel.openEdit(role) }, onDelete = { viewModel.askDelete(role) })
                }
            }
        }
    }

    state.editor?.let { form -> RoleEditorDialog(session, viewModel, form, busy) }
    state.deleting?.let { role ->
        ConfirmDialog(
            title = stringResource(Res.string.admin_role_delete_title, role.name),
            body = stringResource(Res.string.admin_role_delete_body),
            confirm = stringResource(Res.string.admin_role_delete_confirm),
            onDismiss = viewModel::cancelDelete,
            onConfirm = viewModel::confirmDelete,
        )
    }
}

/** A bolinha da cor do cargo (o contorno aparece quando ele não tem cor), o nome e as permissões ligadas, tudo como texto. */
@Composable
private fun RoleRow(role: AdminRoleDto, enabled: Boolean, onEdit: () -> Unit, onDelete: () -> Unit) {
    val granted = role.permissions.roleFlags()
    val summary = if (granted.isEmpty()) {
        stringResource(Res.string.admin_role_no_permissions)
    } else {
        granted.map { stringResource(it.labelRes()) }.joinToString(", ")
    }
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onEdit).padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(14.dp).clip(CircleShape).background(parseHexColor(role.color) ?: MaterialTheme.colorScheme.outline))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(role.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onEdit, enabled = enabled) {
            Icon(Icons.Filled.Edit, contentDescription = stringResource(Res.string.admin_role_edit_description, role.name))
        }
        IconButton(onClick = onDelete, enabled = enabled) {
            Icon(Icons.Filled.Delete, contentDescription = stringResource(Res.string.admin_role_delete_description, role.name))
        }
    }
}

/**
 * O formulário de cargo em tela cheia: nome, cor, as permissões e, num cargo novo, quem já o recebe. A área rolável encolhe
 * com o teclado ([WindowInsets.safeDrawing]) para o campo em foco ficar à vista.
 */
@Composable
private fun RoleEditorDialog(session: AccountSession, viewModel: RolesViewModel, form: RoleForm, busy: Boolean) {
    val failure by viewModel.failure.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = viewModel::closeEditor, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // A janela do diálogo vai até atrás da barra de status e mantém os ícones claros: uma faixa escura atrás deles os
        // deixa legíveis também no tema claro.
        val statusBar = WindowInsets.statusBars.getTop(LocalDensity.current).toFloat()
        val scrim = Color.Black.copy(alpha = 0.35f)
        Surface(
            Modifier.fillMaxSize().drawWithContent {
                drawContent()
                drawRect(scrim, size = Size(size.width, statusBar))
            },
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = viewModel::closeEditor, enabled = !busy) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(Res.string.action_close))
                    }
                    Text(
                        stringResource(if (form.isNew) Res.string.admin_role_form_new_title else Res.string.admin_role_form_edit_title),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    if (busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Button(onClick = viewModel::save, enabled = form.canSave && !busy) {
                        Text(stringResource(if (form.isNew) Res.string.admin_role_form_create else Res.string.admin_role_form_save))
                    }
                    Spacer(Modifier.width(12.dp))
                }
                AdminFailureNotice(failure, viewModel::dismissFailure)
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.padding(horizontal = SettingsPadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        NameField(form, !busy, viewModel::setName)
                        ColorField(form, !busy, viewModel::setColor)
                    }
                    Text(
                        stringResource(Res.string.admin_role_form_permissions),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsPadding).semantics { heading() },
                    )
                    RoleFlag.entries.forEach { flag ->
                        // "Banir membros" o servidor nunca confere: aparece desligado para mexer, com o motivo, e o valor guardado volta como veio.
                        SettingsSwitchRow(
                            title = stringResource(flag.labelRes()),
                            body = stringResource(flag.noteRes()),
                            checked = flag in form.granted,
                            enabled = !busy && flag != RoleFlag.BanMembers,
                            onChange = { viewModel.toggleFlag(flag) },
                        )
                    }
                    if (form.isNew) {
                        MembersField(form, enabled = !busy, onPick = { picking = true })
                    }
                }
            }
        }
    }
    if (picking) MembersPickerDialog(session, form, viewModel::toggleMember, onDone = { picking = false })
}

@Composable
private fun NameField(form: RoleForm, enabled: Boolean, onChange: (String) -> Unit) {
    val problem = form.nameProblem
    OutlinedTextField(
        value = form.name,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(Res.string.admin_role_form_name)) },
        enabled = enabled,
        singleLine = true,
        isError = problem == RoleNameProblem.TooLong || (problem == RoleNameProblem.Empty && form.name.isNotEmpty()),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        supportingText = {
            Row(Modifier.fillMaxWidth()) {
                Text(if (problem == RoleNameProblem.Empty && form.name.isNotEmpty()) stringResource(Res.string.channel_edit_name_empty) else "", Modifier.weight(1f))
                Text(stringResource(Res.string.channel_edit_counter, codePointLength(form.name.trim()), MAX_ROLE_NAME))
            }
        },
    )
}

/** O campo `#RRGGBB` com a cor ao lado, as amostras prontas e "Sem cor". Só o texto que o servidor aceita deixa salvar. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorField(form: RoleForm, enabled: Boolean, onChange: (String) -> Unit) {
    val input = form.colorInput
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = form.color,
                onValueChange = { onChange(it.take(MaxColorInput)) },
                modifier = Modifier.weight(1f),
                label = { Text(stringResource(Res.string.admin_role_form_color)) },
                supportingText = {
                    Text(stringResource(if (input == RoleColorInput.Invalid) Res.string.admin_role_form_color_invalid else Res.string.admin_role_form_color_hint))
                },
                isError = input == RoleColorInput.Invalid,
                enabled = enabled,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
            )
            val shown = (input as? RoleColorInput.Valid)?.let { parseHexColor(it.hex) }
            Swatch(shown ?: Color.Transparent, Modifier.size(40.dp))
        }
        Text(stringResource(Res.string.theme_color_swatches), style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            QuickSwatches.forEach { argb ->
                val hex = formatHexColor(argb)
                val description = stringResource(Res.string.theme_color_swatch_description, hex)
                Swatch(
                    Color(argb),
                    Modifier
                        .size(40.dp)
                        .clickable(enabled = enabled, role = Role.Button, onClick = { onChange(hex) })
                        .semantics { contentDescription = description },
                )
            }
            TextButton(onClick = { onChange("") }, enabled = enabled && form.color.isNotEmpty()) { Text(stringResource(Res.string.admin_role_form_color_none)) }
        }
    }
}

private const val MaxColorInput = 16

/** Quem recebe o cargo ao ser criado: o servidor atribui na mesma operação (e um usuário que não existe cancela tudo). */
@Composable
private fun MembersField(form: RoleForm, enabled: Boolean, onPick: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = SettingsPadding), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(Res.string.admin_role_form_members),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            if (form.members.isEmpty()) stringResource(Res.string.admin_role_form_members_none) else stringResource(Res.string.admin_role_form_members_chosen, form.members.size),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(onClick = onPick, enabled = enabled) { Text(stringResource(Res.string.admin_role_form_members_pick)) }
    }
}

/** A lista dos membros ativos já sincronizados, com busca; marcar e desmarcar muda o formulário na hora. */
@Composable
private fun MembersPickerDialog(session: AccountSession, form: RoleForm, onToggle: (String) -> Unit, onDone: () -> Unit) {
    val users by session.chat.users.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    val listing = remember(users, query) { adminMembers(users.values, query) }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(stringResource(Res.string.admin_role_form_members)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(stringResource(Res.string.admin_role_members_search)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (listing.active.isEmpty()) {
                    Text(stringResource(Res.string.members_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                        items(listing.active, key = { it.id }, contentType = { "member" }) { user ->
                            MemberCheckRow(session, user, checked = user.id in form.members, onToggle = { onToggle(user.id) })
                        }
                    }
                }
            }
        },
        // Marcar e desmarcar já mudou o formulário: não há o que cancelar, só fechar a lista.
        confirmButton = { TextButton(onClick = onDone) { Text(stringResource(Res.string.action_close)) } },
    )
}

@Composable
private fun MemberCheckRow(session: AccountSession, user: User, checked: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() }),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        UserAvatar(session, user, size = 32.dp)
        Column(Modifier.weight(1f)) {
            Text(user.displayName, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("@${user.username}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

internal fun RoleFlag.labelRes(): StringResource = when (this) {
    RoleFlag.ManageServer -> Res.string.admin_perm_manage_server
    RoleFlag.ManageChannels -> Res.string.admin_perm_manage_channels
    RoleFlag.ManageRoles -> Res.string.admin_perm_manage_roles
    RoleFlag.ManageWebhooks -> Res.string.admin_perm_manage_webhooks
    RoleFlag.BanMembers -> Res.string.admin_perm_ban_members
    RoleFlag.PinMessage -> Res.string.admin_perm_pin_message
    RoleFlag.EveryoneMessage -> Res.string.admin_perm_everyone_message
    RoleFlag.SendAttachment -> Res.string.admin_perm_send_attachment
}

internal fun RoleFlag.noteRes(): StringResource = when (this) {
    RoleFlag.ManageServer -> Res.string.admin_perm_manage_server_note
    RoleFlag.ManageChannels -> Res.string.admin_perm_manage_channels_note
    RoleFlag.ManageRoles -> Res.string.admin_perm_manage_roles_note
    RoleFlag.ManageWebhooks -> Res.string.admin_perm_manage_webhooks_note
    RoleFlag.BanMembers -> Res.string.admin_perm_ban_members_note
    RoleFlag.PinMessage -> Res.string.admin_perm_pin_message_note
    RoleFlag.EveryoneMessage -> Res.string.admin_perm_everyone_message_note
    RoleFlag.SendAttachment -> Res.string.admin_perm_send_attachment_note
}

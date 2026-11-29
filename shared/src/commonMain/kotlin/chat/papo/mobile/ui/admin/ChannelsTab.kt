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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import androidx.lifecycle.viewmodel.compose.viewModel
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.AdminChannelListing
import chat.papo.mobile.admin.AdminRolesLoad
import chat.papo.mobile.admin.ChannelEntryDraft
import chat.papo.mobile.admin.MoveDirection
import chat.papo.mobile.admin.NewChannelForm
import chat.papo.mobile.admin.adminChannelListing
import chat.papo.mobile.admin.displayedOrder
import chat.papo.mobile.admin.draftChangedIds
import chat.papo.mobile.admin.groupsOfOrder
import chat.papo.mobile.admin.hasRolePermissions
import chat.papo.mobile.admin.isOpenChannel
import chat.papo.mobile.admin.misplacedChannels
import chat.papo.mobile.admin.moveInOrder
import chat.papo.mobile.admin.rolesWithoutEntry
import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.ChannelFlag
import chat.papo.mobile.chat.ChannelNameProblem
import chat.papo.mobile.chat.ChannelType
import chat.papo.mobile.chat.MAX_CHANNEL_NAME
import chat.papo.mobile.chat.MAX_CHANNEL_TOPIC
import chat.papo.mobile.chat.codePointLength
import chat.papo.mobile.data.api.AdminRoleDto
import chat.papo.mobile.data.api.ChannelParent
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.action_cancel
import chat.papo.mobile.resources.action_retry
import chat.papo.mobile.resources.admin_access_add
import chat.papo.mobile.resources.admin_access_add_none
import chat.papo.mobile.resources.admin_access_flag_delete
import chat.papo.mobile.resources.admin_access_flag_read
import chat.papo.mobile.resources.admin_access_flag_send
import chat.papo.mobile.resources.admin_access_flag_voice
import chat.papo.mobile.resources.admin_access_load_failed
import chat.papo.mobile.resources.admin_access_open
import chat.papo.mobile.resources.admin_access_remove
import chat.papo.mobile.resources.admin_access_remove_body
import chat.papo.mobile.resources.admin_access_remove_confirm
import chat.papo.mobile.resources.admin_access_remove_last_body
import chat.papo.mobile.resources.admin_access_remove_title
import chat.papo.mobile.resources.admin_access_restricted
import chat.papo.mobile.resources.admin_access_save
import chat.papo.mobile.resources.admin_access_title
import chat.papo.mobile.resources.admin_access_unsaved
import chat.papo.mobile.resources.admin_channel_action_access
import chat.papo.mobile.resources.admin_channel_action_delete
import chat.papo.mobile.resources.admin_channel_action_edit
import chat.papo.mobile.resources.admin_channel_action_edit_category
import chat.papo.mobile.resources.admin_channel_action_move
import chat.papo.mobile.resources.admin_channel_delete_body
import chat.papo.mobile.resources.admin_channel_delete_category_body
import chat.papo.mobile.resources.admin_channel_delete_confirm
import chat.papo.mobile.resources.admin_channel_delete_title
import chat.papo.mobile.resources.admin_channel_form_access
import chat.papo.mobile.resources.admin_channel_form_access_help
import chat.papo.mobile.resources.admin_channel_form_create
import chat.papo.mobile.resources.admin_channel_form_name
import chat.papo.mobile.resources.admin_channel_form_parent
import chat.papo.mobile.resources.admin_channel_form_title
import chat.papo.mobile.resources.admin_channel_form_topic
import chat.papo.mobile.resources.admin_channel_form_type
import chat.papo.mobile.resources.admin_channel_more
import chat.papo.mobile.resources.admin_channel_move_down
import chat.papo.mobile.resources.admin_channel_move_help
import chat.papo.mobile.resources.admin_channel_move_title
import chat.papo.mobile.resources.admin_channel_move_up
import chat.papo.mobile.resources.admin_channel_type_category
import chat.papo.mobile.resources.admin_channel_type_text
import chat.papo.mobile.resources.admin_channel_type_voice
import chat.papo.mobile.resources.admin_channels_category_empty
import chat.papo.mobile.resources.admin_channels_load_failed
import chat.papo.mobile.resources.admin_channels_new
import chat.papo.mobile.resources.action_close
import chat.papo.mobile.resources.admin_channels_align
import chat.papo.mobile.resources.admin_channels_created_elsewhere
import chat.papo.mobile.resources.admin_channels_discard
import chat.papo.mobile.resources.admin_channels_misplaced
import chat.papo.mobile.resources.admin_channels_moving
import chat.papo.mobile.resources.admin_channels_save
import chat.papo.mobile.resources.admin_channels_unsaved
import chat.papo.mobile.resources.admin_channels_unsaved_hint
import chat.papo.mobile.resources.admin_channels_section_root
import chat.papo.mobile.resources.admin_member_roles_failed
import chat.papo.mobile.resources.channel_edit_counter
import chat.papo.mobile.resources.channel_edit_name_empty
import chat.papo.mobile.resources.server_channels
import chat.papo.mobile.ui.components.parseHexColor
import chat.papo.mobile.ui.settings.ConfirmDialog
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * A aba [chat.papo.mobile.admin.AdminArea.Channels]: os canais do servidor por categoria, na ordem dele, com "Novo canal" e,
 * em cada um, subir e descer, editar (a tela de edição de canal que já existe), mudar de categoria, as permissões por cargo e
 * excluir. A lógica é do [ChannelsViewModel]; aqui só se desenha. Nomes e descrições vêm do servidor e vão como texto puro.
 */
@Composable
internal fun ChannelsTab(session: AccountSession, onOpenChannelSettings: (channelId: String) -> Unit) {
    // A sessão entra na chave: o que se faz numa sessão nunca passa para outra conta.
    val viewModel = viewModel(key = "admin-channels/${session.accountId}/${session.hashCode()}") { ChannelsViewModel(session) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val failure by viewModel.failure.collectAsStateWithLifecycle()
    val channels by session.chat.channels.collectAsStateWithLifecycle()
    // A lista mostra o rascunho, se há um, e senão a ordem do servidor.
    val draft = state.draft
    val listing = remember(channels, draft) {
        if (draft == null) adminChannelListing(channels) else AdminChannelListing(groupsOfOrder(channels, draft), channels.size)
    }
    val changed = remember(channels, draft) { draft?.let { draftChangedIds(channels, it) }.orEmpty() }
    val misplaced = remember(channels) { misplacedChannels(channels) }

    // Salvar com vários pedidos não se interrompe pelo voltar do sistema: sair no meio deixaria o servidor pela metade.
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = state.moveProgress != null,
        onBackCompleted = {},
    )

    Column(Modifier.fillMaxSize()) {
        // Com uma janela aberta, o motivo aparece nela.
        AdminFailureNotice(failure.takeIf { state.form == null && state.access == null }, viewModel::dismissFailure)
        state.createdElsewhere?.let { name ->
            AdminNotice(stringResource(Res.string.admin_channels_created_elsewhere, name), viewModel::dismissCreatedElsewhere)
        }
        FilledTonalButton(
            onClick = viewModel::openForm,
            enabled = !busy && !state.locked,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Icon(Icons.Filled.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(Res.string.admin_channels_new))
        }
        if (state.loadFailed) {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(Res.string.admin_channels_load_failed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = viewModel::reload) { Text(stringResource(Res.string.action_retry)) }
            }
        }
        if (misplaced > 0 && draft == null) {
            Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    pluralStringResource(Res.plurals.admin_channels_misplaced, misplaced, misplaced),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = viewModel::align, enabled = !busy) { Text(stringResource(Res.string.admin_channels_align)) }
            }
        }
        state.moveProgress?.let { progress ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
                Text(stringResource(Res.string.admin_channels_moving, progress.current, progress.total), style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(progress = { progress.current.toFloat() / progress.total }, modifier = Modifier.fillMaxWidth())
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (listing.isEmpty) {
                AdminEmptyState()
            } else {
                ChannelList(listing, viewModel, enabled = !busy, locked = state.locked, changed = changed, onEdit = onOpenChannelSettings)
            }
        }
        if (draft != null) DraftBar(busy = busy, onDiscard = viewModel::discard, onSave = viewModel::save)
    }

    state.form?.let { form -> NewChannelDialog(viewModel, form, state.roles, listing, busy) }
    state.moving?.let { channel -> MoveToCategoryDialog(viewModel, channel, channels, draft ?: displayedOrder(channels), listing) }
    state.deleting?.let { channel ->
        ConfirmDialog(
            title = stringResource(Res.string.admin_channel_delete_title, channel.name),
            body = stringResource(if (channel.type == ChannelType.Category) Res.string.admin_channel_delete_category_body else Res.string.admin_channel_delete_body),
            confirm = stringResource(Res.string.admin_channel_delete_confirm),
            onDismiss = viewModel::cancelDelete,
            onConfirm = viewModel::confirmDelete,
        )
    }
    state.access?.let { access -> AccessSheet(viewModel, access, busy) }
}

@Composable
private fun ChannelList(
    listing: AdminChannelListing,
    viewModel: ChannelsViewModel,
    enabled: Boolean,
    locked: Boolean,
    changed: Set<String>,
    onEdit: (String) -> Unit,
) {
    val categoryIds = remember(listing) { listing.sections.mapNotNull { it.category?.id } }
    LazyColumn(Modifier.fillMaxSize()) {
        listing.sections.forEach { section ->
            val category = section.category
            if (category == null) {
                item(key = "root", contentType = "header") { RootHeader(section.channels.size) }
            } else {
                val index = categoryIds.indexOf(category.id)
                item(key = category.id, contentType = "category") {
                    ChannelItem(
                        category,
                        channelCount = section.channels.size,
                        canUp = index > 0,
                        canDown = index < categoryIds.lastIndex,
                        enabled = enabled,
                        locked = locked,
                        changed = category.id in changed,
                        viewModel = viewModel,
                        onEdit = onEdit,
                    )
                }
                if (section.channels.isEmpty()) {
                    item(key = "empty/${category.id}", contentType = "empty") {
                        Text(
                            stringResource(Res.string.admin_channels_category_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().padding(start = ChannelIndent, end = 16.dp, top = 12.dp, bottom = 12.dp),
                        )
                    }
                }
            }
            items(section.channels.size, key = { section.channels[it].id }, contentType = { "channel" }) { index ->
                ChannelItem(
                    section.channels[index],
                    channelCount = null,
                    canUp = index > 0,
                    canDown = index < section.channels.lastIndex,
                    enabled = enabled,
                    locked = locked,
                    changed = section.channels[index].id in changed,
                    viewModel = viewModel,
                    onEdit = onEdit,
                )
            }
        }
    }
}

/**
 * A barra fixa de alterações de ordem, no rodapé da aba: elas só vão ao servidor no Salvar, e Descartar volta à ordem dele sem
 * pedido nenhum. Enquanto ela está aí, criar, excluir, editar e as permissões esperam; o texto diz isso.
 */
@Composable
private fun DraftBar(busy: Boolean, onDiscard: () -> Unit, onSave: () -> Unit) {
    Surface(tonalElevation = 3.dp, shadowElevation = 6.dp, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(Res.string.admin_channels_unsaved), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(Res.string.admin_channels_unsaved_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onDiscard, enabled = !busy) { Text(stringResource(Res.string.admin_channels_discard)) }
            Button(onClick = onSave, enabled = !busy) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(stringResource(Res.string.admin_channels_save))
            }
        }
    }
}

/** Um aviso que não é falha de pedido (como um canal criado fora da categoria escolhida), com a opção de fechá-lo. */
@Composable
private fun AdminNotice(text: String, onDismiss: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.errorContainer)
            .padding(start = 16.dp, top = 4.dp, bottom = 4.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.weight(1f))
        IconButton(onClick = onDismiss) {
            Icon(Icons.Filled.Close, contentDescription = stringResource(Res.string.action_close), tint = MaterialTheme.colorScheme.onErrorContainer)
        }
    }
}

/** Quanto os canais ficam recuados em relação ao cabeçalho da categoria. */
private val ChannelIndent = 32.dp

/** O cabeçalho de "Sem categoria", com o mesmo fundo dos de categoria e sem ações: não é um canal e não tem o que editar. */
@Composable
private fun RootHeader(channelCount: Int) {
    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(
            stringResource(Res.string.admin_channels_section_root),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            pluralStringResource(Res.plurals.server_channels, channelCount, channelCount),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Uma linha de categoria ([channelCount] é quantos canais ela mostra) ou de canal (nulo). A categoria é uma faixa com fundo
 * próprio, ícone de pasta, nome em destaque e a contagem; o canal vem recuado logo abaixo, com o ícone do tipo e só o nome (a
 * descrição fica na tela de edição). Ao lado, subir, descer e o menu das outras ações.
 */
@Composable
private fun ChannelItem(
    channel: Channel,
    channelCount: Int?,
    canUp: Boolean,
    canDown: Boolean,
    enabled: Boolean,
    locked: Boolean,
    changed: Boolean,
    viewModel: ChannelsViewModel,
    onEdit: (String) -> Unit,
) {
    val isCategory = channel.type == ChannelType.Category
    var menu by remember { mutableStateOf(false) }
    // [changed]: o rascunho mexeu nesta linha; fica com um tom do tema. [locked]: com alterações por salvar, só a ordem se mexe.
    val tint = MaterialTheme.colorScheme.secondaryContainer
    Row(
        if (isCategory) {
            Modifier.fillMaxWidth().padding(top = 8.dp).background(if (changed) tint else MaterialTheme.colorScheme.surfaceVariant).padding(start = 16.dp, end = 4.dp)
        } else {
            Modifier.fillMaxWidth().then(if (changed) Modifier.background(tint.copy(alpha = 0.6f)) else Modifier).padding(start = ChannelIndent, end = 4.dp)
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            channel.type.icon(),
            contentDescription = stringResource(channel.type.labelRes()),
            tint = if (isCategory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(
                channel.name,
                style = if (isCategory) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = if (isCategory) Modifier.semantics { heading() } else Modifier,
            )
            if (channelCount != null) {
                Text(
                    pluralStringResource(Res.plurals.server_channels, channelCount, channelCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        IconButton(onClick = { viewModel.move(channel.id, MoveDirection.Up) }, enabled = enabled && canUp) {
            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = stringResource(Res.string.admin_channel_move_up, channel.name))
        }
        IconButton(onClick = { viewModel.move(channel.id, MoveDirection.Down) }, enabled = enabled && canDown) {
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = stringResource(Res.string.admin_channel_move_down, channel.name))
        }
        Box {
            IconButton(onClick = { menu = true }, enabled = enabled) {
                Icon(Icons.Filled.MoreVert, contentDescription = stringResource(Res.string.admin_channel_more, channel.name))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(if (isCategory) Res.string.admin_channel_action_edit_category else Res.string.admin_channel_action_edit)) },
                    enabled = !locked,
                    onClick = {
                        menu = false
                        onEdit(channel.id)
                    },
                )
                if (!isCategory) {
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.admin_channel_action_move)) },
                        onClick = {
                            menu = false
                            viewModel.askMoveToCategory(channel)
                        },
                    )
                }
                if (channel.type.hasRolePermissions) {
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.admin_channel_action_access)) },
                        enabled = !locked,
                        onClick = {
                            menu = false
                            viewModel.openAccess(channel)
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.admin_channel_action_delete), color = MaterialTheme.colorScheme.error) },
                    enabled = !locked,
                    onClick = {
                        menu = false
                        viewModel.askDelete(channel)
                    },
                )
            }
        }
    }
}

private fun ChannelType.icon(): ImageVector = when (this) {
    ChannelType.Text -> Icons.Filled.Tag
    ChannelType.Voice -> Icons.AutoMirrored.Filled.VolumeUp
    ChannelType.Category -> Icons.Filled.Folder
}

private fun ChannelType.labelRes(): StringResource = when (this) {
    ChannelType.Text -> Res.string.admin_channel_type_text
    ChannelType.Voice -> Res.string.admin_channel_type_voice
    ChannelType.Category -> Res.string.admin_channel_type_category
}

// Novo canal

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewChannelDialog(viewModel: ChannelsViewModel, form: NewChannelForm, roles: AdminRolesLoad, listing: AdminChannelListing, busy: Boolean) {
    val failure by viewModel.failure.collectAsStateWithLifecycle()
    val categories = remember(listing) { listing.sections.mapNotNull { it.category } }
    val isCategory = form.type == ChannelType.Category
    // O formulário é alto: a janela não se ajusta sozinha ao teclado, então o diálogo recua com ele para os botões
    // ficarem ao alcance (o conteúdo rola por dentro).
    AlertDialog(
        onDismissRequest = viewModel::closeForm,
        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
        properties = DialogProperties(decorFitsSystemWindows = false),
        title = { Text(stringResource(Res.string.admin_channel_form_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(Res.string.admin_channel_form_type), style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChannelType.entries.forEach { type ->
                        FilterChip(
                            selected = form.type == type,
                            onClick = { viewModel.setType(type) },
                            enabled = !busy,
                            label = { Text(stringResource(type.labelRes())) },
                        )
                    }
                }
                OutlinedTextField(
                    value = form.name,
                    onValueChange = viewModel::setName,
                    label = { Text(stringResource(Res.string.admin_channel_form_name)) },
                    supportingText = {
                        Row(Modifier.fillMaxWidth()) {
                            Text(
                                if (form.nameProblem == ChannelNameProblem.Empty && form.name.isNotEmpty()) stringResource(Res.string.channel_edit_name_empty) else "",
                                Modifier.weight(1f),
                            )
                            Text(stringResource(Res.string.channel_edit_counter, codePointLength(form.name.trim()), MAX_CHANNEL_NAME))
                        }
                    },
                    isError = form.nameProblem == ChannelNameProblem.TooLong || (form.nameProblem == ChannelNameProblem.Empty && form.name.isNotEmpty()),
                    singleLine = true,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!isCategory) {
                    OutlinedTextField(
                        value = form.topic,
                        onValueChange = viewModel::setTopic,
                        label = { Text(stringResource(Res.string.admin_channel_form_topic)) },
                        supportingText = {
                            Row(Modifier.fillMaxWidth()) {
                                Spacer(Modifier.weight(1f))
                                Text(stringResource(Res.string.channel_edit_counter, codePointLength(form.topic.trim()), MAX_CHANNEL_TOPIC))
                            }
                        },
                        isError = !form.topicFits,
                        minLines = 2,
                        maxLines = 5,
                        enabled = !busy,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ParentChoice(form.parentId, categories, enabled = !busy, onChoose = viewModel::setParent)
                    AccessRolesChoice(form, roles, enabled = !busy, onToggle = viewModel::toggleAccessRole, onRetry = viewModel::loadRoles)
                }
                failure?.let { Text(it.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = viewModel::create, enabled = form.canCreate && !busy) { Text(stringResource(Res.string.admin_channel_form_create)) } },
        dismissButton = { TextButton(onClick = viewModel::closeForm, enabled = !busy) { Text(stringResource(Res.string.action_cancel)) } },
    )
}

/** "Sem categoria" ou uma das categorias; a escolha vale só para este canal novo. */
@Composable
private fun ParentChoice(parentId: String?, categories: List<Channel>, enabled: Boolean, onChoose: (String?) -> Unit) {
    Column {
        Text(stringResource(Res.string.admin_channel_form_parent), style = MaterialTheme.typography.labelMedium)
        ChoiceRow(stringResource(Res.string.admin_channels_section_root), selected = parentId == null, enabled = enabled, onClick = { onChoose(null) })
        categories.forEach { category ->
            ChoiceRow(category.name, selected = parentId == category.id, enabled = enabled, onClick = { onChoose(category.id) })
        }
    }
}

@Composable
private fun ChoiceRow(text: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = selected, enabled = enabled, role = Role.RadioButton, onValueChange = { onClick() }),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Text(text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Os cargos que já nascem com acesso (ler, enviar e voz); nenhum marcado deixa o canal aberto. */
@Composable
private fun AccessRolesChoice(form: NewChannelForm, roles: AdminRolesLoad, enabled: Boolean, onToggle: (String) -> Unit, onRetry: () -> Unit) {
    Column {
        Text(stringResource(Res.string.admin_channel_form_access), style = MaterialTheme.typography.labelMedium)
        Text(
            stringResource(Res.string.admin_channel_form_access_help),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 4.dp),
        )
        when (roles) {
            AdminRolesLoad.Idle, AdminRolesLoad.Loading -> Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp)) }
            AdminRolesLoad.Failed -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.admin_member_roles_failed), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onRetry) { Text(stringResource(Res.string.action_retry)) }
            }
            is AdminRolesLoad.Ready -> roles.roles.forEach { role ->
                RoleCheckRow(role, checked = role.id in form.accessRoles, enabled = enabled, onToggle = { onToggle(role.id) })
            }
        }
    }
}

@Composable
private fun RoleCheckRow(role: AdminRoleDto, checked: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() }),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Box(Modifier.size(12.dp).clip(CircleShape).background(parseHexColor(role.color) ?: MaterialTheme.colorScheme.outline))
        Text(role.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

// Mover para outra categoria

/**
 * As categorias (e "Sem categoria") para onde [channel] pode ir a partir de [order], a ordem que a lista mostra agora (o
 * rascunho, se há): só as que mudam alguma coisa, como [moveInOrder] decide. A em que ele está some da lista.
 */
@Composable
private fun MoveToCategoryDialog(viewModel: ChannelsViewModel, channel: Channel, channels: List<Channel>, order: List<String>, listing: AdminChannelListing) {
    val targets = remember(channels, order, listing, channel.id) {
        buildList<Pair<ChannelParent, String?>> {
            add(ChannelParent.Root to null)
            listing.sections.mapNotNull { it.category }.forEach { add(ChannelParent.Category(it.id) to it.name) }
        }.filter { (target, _) -> moveInOrder(channels, order, channel.id, target) != null }
    }
    AlertDialog(
        onDismissRequest = viewModel::cancelMoveToCategory,
        title = { Text(stringResource(Res.string.admin_channel_move_title, channel.name)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(Res.string.admin_channel_move_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                targets.forEach { (target, name) ->
                    Text(
                        name ?: stringResource(Res.string.admin_channels_section_root),
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { viewModel.moveToCategory(target) }.padding(vertical = 12.dp),
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = viewModel::cancelMoveToCategory) { Text(stringResource(Res.string.action_cancel)) } },
    )
}

// Permissões por cargo

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccessSheet(viewModel: ChannelsViewModel, access: ChannelAccessState, busy: Boolean) {
    val failure by viewModel.failure.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = viewModel::closeAccess, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Text(
                stringResource(Res.string.admin_access_title, access.channelName),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp).semantics { heading() },
            )
            AdminFailureNotice(failure, viewModel::dismissFailure)
            when (val load = access.load) {
                ChannelAccessLoad.Loading -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                ChannelAccessLoad.Failed -> Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.admin_access_load_failed), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = viewModel::loadAccess) { Text(stringResource(Res.string.action_retry)) }
                }
                is ChannelAccessLoad.Ready -> AccessContent(viewModel, load, busy)
            }
        }
    }
    val removing = access.removing
    val ready = access.load as? ChannelAccessLoad.Ready
    val entry = ready?.drafts?.firstOrNull { it.roleId == removing }
    if (removing != null && entry != null) {
        val last = ready.drafts.count { !it.isNew } == 1
        ConfirmDialog(
            title = stringResource(Res.string.admin_access_remove_title, entry.roleName),
            body = stringResource(if (last) Res.string.admin_access_remove_last_body else Res.string.admin_access_remove_body),
            confirm = stringResource(Res.string.admin_access_remove_confirm),
            onDismiss = viewModel::cancelRemoveEntry,
            onConfirm = viewModel::confirmRemoveEntry,
        )
    }
}

@Composable
private fun AccessContent(viewModel: ChannelsViewModel, load: ChannelAccessLoad.Ready, busy: Boolean) {
    Text(
        stringResource(if (isOpenChannel(load.drafts)) Res.string.admin_access_open else Res.string.admin_access_restricted),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
    )
    load.drafts.forEach { draft ->
        EntryCard(draft, enabled = !busy, onToggle = { viewModel.toggleFlag(draft.roleId, it) }, onSave = { viewModel.saveEntry(draft.roleId) }, onRemove = { viewModel.askRemoveEntry(draft.roleId) })
    }
    val addable = rolesWithoutEntry(load.roles, load.drafts)
    var menu by remember { mutableStateOf(false) }
    if (addable.isEmpty()) {
        Text(
            stringResource(Res.string.admin_access_add_none),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        )
    } else {
        Box(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            OutlinedButton(onClick = { menu = true }, enabled = !busy) { Text(stringResource(Res.string.admin_access_add)) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                addable.forEach { role ->
                    DropdownMenuItem(
                        text = { Text(role.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        onClick = {
                            menu = false
                            viewModel.addEntry(role.id)
                        },
                    )
                }
            }
        }
    }
}

/** A entrada de um cargo: as quatro opções mudam na memória e "Salvar" envia a entrada inteira, uma vez. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntryCard(draft: ChannelEntryDraft, enabled: Boolean, onToggle: (ChannelFlag) -> Unit, onSave: () -> Unit, onRemove: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(draft.roleName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (draft.isNew) {
                Spacer(Modifier.width(8.dp))
                Text(stringResource(Res.string.admin_access_unsaved), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChannelFlag.entries.forEach { flag ->
                FilterChip(selected = flag in draft.flags, onClick = { onToggle(flag) }, enabled = enabled, label = { Text(stringResource(flag.labelRes())) })
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onRemove, enabled = enabled) { Text(stringResource(Res.string.admin_access_remove), color = MaterialTheme.colorScheme.error) }
            Spacer(Modifier.weight(1f))
            Button(onClick = onSave, enabled = enabled && draft.dirty) { Text(stringResource(Res.string.admin_access_save)) }
        }
    }
}

private fun ChannelFlag.labelRes(): StringResource = when (this) {
    ChannelFlag.Read -> Res.string.admin_access_flag_read
    ChannelFlag.Send -> Res.string.admin_access_flag_send
    ChannelFlag.Delete -> Res.string.admin_access_flag_delete
    ChannelFlag.Voice -> Res.string.admin_access_flag_voice
}

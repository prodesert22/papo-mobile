package chat.papo.mobile.ui.admin

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.AvatarDraft
import chat.papo.mobile.admin.NewWebhookForm
import chat.papo.mobile.admin.WEBHOOK_DISPLAY_NAME_MAX
import chat.papo.mobile.admin.WEBHOOK_NAME_MAX
import chat.papo.mobile.admin.WebhookEditForm
import chat.papo.mobile.admin.WebhookNameProblem
import chat.papo.mobile.admin.AdminFailure
import chat.papo.mobile.admin.webhookChannels
import chat.papo.mobile.chat.Channel
import chat.papo.mobile.data.api.CreatedWebhookDto
import chat.papo.mobile.data.api.WebhookDto
import chat.papo.mobile.media.ReducedImage
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.action_cancel
import chat.papo.mobile.resources.action_close
import chat.papo.mobile.resources.action_retry
import chat.papo.mobile.resources.action_save
import chat.papo.mobile.resources.webhook_author_unknown
import chat.papo.mobile.resources.webhook_channel_missing
import chat.papo.mobile.resources.webhook_edit_avatar
import chat.papo.mobile.resources.webhook_edit_avatar_change
import chat.papo.mobile.resources.webhook_edit_avatar_help
import chat.papo.mobile.resources.webhook_edit_avatar_pick
import chat.papo.mobile.resources.webhook_edit_avatar_remove
import chat.papo.mobile.resources.webhook_edit_avatar_removed
import chat.papo.mobile.resources.webhook_edit_avatar_undo
import chat.papo.mobile.resources.webhook_edit_description
import chat.papo.mobile.resources.webhook_edit_display
import chat.papo.mobile.resources.webhook_edit_display_help
import chat.papo.mobile.resources.webhook_edit_display_too_long
import chat.papo.mobile.resources.webhook_edit_preparing
import chat.papo.mobile.resources.webhook_edit_preview_description
import chat.papo.mobile.resources.webhook_edit_title
import chat.papo.mobile.resources.webhook_error_channel_missing
import chat.papo.mobile.resources.webhook_form_channel
import chat.papo.mobile.resources.webhook_form_channel_help
import chat.papo.mobile.resources.webhook_form_create
import chat.papo.mobile.resources.webhook_form_name
import chat.papo.mobile.resources.webhook_form_name_empty
import chat.papo.mobile.resources.webhook_form_name_help
import chat.papo.mobile.resources.webhook_form_name_too_long
import chat.papo.mobile.resources.webhook_form_title
import chat.papo.mobile.resources.webhook_revoke_body
import chat.papo.mobile.resources.webhook_revoke_confirm
import chat.papo.mobile.resources.webhook_revoke_description
import chat.papo.mobile.resources.webhook_revoke_title
import chat.papo.mobile.resources.webhook_row_detail
import chat.papo.mobile.resources.webhook_row_detail_no_author
import chat.papo.mobile.resources.webhook_row_display
import chat.papo.mobile.resources.webhook_secret_body
import chat.papo.mobile.resources.webhook_secret_copied
import chat.papo.mobile.resources.webhook_secret_copy_failed
import chat.papo.mobile.resources.webhook_secret_copy_token
import chat.papo.mobile.resources.webhook_secret_copy_url
import chat.papo.mobile.resources.webhook_secret_howto
import chat.papo.mobile.resources.webhook_secret_title
import chat.papo.mobile.resources.webhook_secret_token
import chat.papo.mobile.resources.webhook_secret_url
import chat.papo.mobile.resources.webhooks_load_failed
import chat.papo.mobile.resources.webhooks_new
import chat.papo.mobile.resources.webhooks_no_channels
import chat.papo.mobile.ui.components.LocalIoDispatcher
import chat.papo.mobile.ui.components.LocalPlatformUi
import chat.papo.mobile.ui.components.WebhookAvatar
import chat.papo.mobile.ui.profile.text
import chat.papo.mobile.ui.settings.ConfirmDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.jetbrains.compose.resources.stringResource

private val AvatarSize = 40.dp

/**
 * A aba [chat.papo.mobile.admin.AdminArea.Webhooks]: os webhooks ativos do servidor, com "Novo webhook" e, em cada um, editar
 * (nome de exibição e avatar) e revogar (sempre com confirmação). A lógica é do [WebhooksViewModel]; aqui só se desenha. Nomes
 * e canais vêm do servidor e vão como texto puro. O token de um webhook novo aparece só no diálogo da criação.
 */
@Composable
internal fun WebhooksTab(session: AccountSession) {
    val reducer = LocalPlatformUi.current.imageReducer
    val io = LocalIoDispatcher.current
    // A sessão entra na chave: o que se faz numa sessão nunca passa para outra conta.
    val viewModel = viewModel(key = "admin-webhooks/${session.accountId}/${session.hashCode()}") { WebhooksViewModel(session, reducer, io) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val failure by viewModel.failure.collectAsStateWithLifecycle()
    val channels by session.chat.channels.collectAsStateWithLifecycle()
    val users by session.chat.users.collectAsStateWithLifecycle()
    val options = remember(channels) { webhookChannels(channels) }
    val channelNames = remember(channels) { channels.associate { it.id to it.name } }

    Column(Modifier.fillMaxSize()) {
        // Com uma janela aberta, o motivo aparece nela.
        AdminFailureNotice(failure.takeIf { state.form == null && state.editing == null }, viewModel::dismissFailure)
        FilledTonalButton(
            onClick = viewModel::openForm,
            enabled = !busy && options.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Icon(Icons.Filled.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(Res.string.webhooks_new))
        }
        if (options.isEmpty()) {
            Text(
                stringResource(Res.string.webhooks_no_channels),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        when (val load = state.load) {
            WebhooksLoad.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            WebhooksLoad.Failed -> LoadFailed(viewModel::reload)
            is WebhooksLoad.Ready ->
                if (load.webhooks.isEmpty()) {
                    AdminEmptyState()
                } else {
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(load.webhooks, key = { it.id }, contentType = { "webhook" }) { webhook ->
                            WebhookRow(
                                session,
                                webhook,
                                channelName = channelNames[webhook.channelId],
                                authorName = webhook.createdBy?.let { users[it]?.displayName },
                                avatarVersion = state.avatarVersions[webhook.id] ?: 0,
                                enabled = !busy,
                                onEdit = { viewModel.openEdit(webhook) },
                                onRevoke = { viewModel.askRevoke(webhook) },
                            )
                        }
                    }
                }
        }
    }

    state.form?.let { form -> NewWebhookDialog(viewModel, form, options, busy) }
    state.editing?.let { form -> EditWebhookDialog(session, viewModel, form, state.avatarVersions[form.webhook.id] ?: 0, busy) }
    state.created?.let { created -> SecretDialog(created, viewModel.urlOf(created.id), viewModel::dismissCreated) }
    state.revoking?.let { webhook ->
        ConfirmDialog(
            title = stringResource(Res.string.webhook_revoke_title, webhook.name),
            body = stringResource(Res.string.webhook_revoke_body),
            confirm = stringResource(Res.string.webhook_revoke_confirm),
            onDismiss = viewModel::cancelRevoke,
            onConfirm = viewModel::confirmRevoke,
        )
    }
}

@Composable
private fun LoadFailed(onRetry: () -> Unit) {
    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(Res.string.webhooks_load_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRetry) { Text(stringResource(Res.string.action_retry)) }
    }
}

/** Uma linha de webhook: avatar, nome, como aparece nas mensagens, o canal e quem o criou. [channelName] nulo é um canal que já não existe. */
@Composable
private fun WebhookRow(
    session: AccountSession,
    webhook: WebhookDto,
    channelName: String?,
    authorName: String?,
    avatarVersion: Int,
    enabled: Boolean,
    onEdit: () -> Unit,
    onRevoke: () -> Unit,
) {
    val shown = webhook.displayName?.takeIf { it.isNotBlank() }
    val channel = channelName?.let { "#$it" } ?: stringResource(Res.string.webhook_channel_missing)
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        // A versão na chave refaz o avatar quando este aparelho o troca ou o tira.
        key(avatarVersion) { WebhookAvatar(session, webhook.id, "/webhooks/${webhook.id}/avatar", shown ?: webhook.name, size = AvatarSize) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(webhook.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (shown != null) {
                Text(
                    stringResource(Res.string.webhook_row_display, shown),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                if (webhook.createdBy == null) {
                    stringResource(Res.string.webhook_row_detail_no_author, channel)
                } else {
                    stringResource(Res.string.webhook_row_detail, channel, authorName ?: stringResource(Res.string.webhook_author_unknown))
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onEdit, enabled = enabled) {
            Icon(Icons.Filled.Edit, contentDescription = stringResource(Res.string.webhook_edit_description, webhook.name))
        }
        IconButton(onClick = onRevoke, enabled = enabled) {
            Icon(Icons.Filled.Delete, contentDescription = stringResource(Res.string.webhook_revoke_description, webhook.name))
        }
    }
}

@Composable
private fun NewWebhookDialog(viewModel: WebhooksViewModel, form: NewWebhookForm, channels: List<Channel>, busy: Boolean) {
    val failure by viewModel.failure.collectAsStateWithLifecycle()
    // O formulário é alto (nome e a lista de canais): a janela não se ajusta sozinha ao teclado, então o diálogo recua com ele
    // para os botões ficarem ao alcance (o conteúdo rola por dentro).
    AlertDialog(
        onDismissRequest = viewModel::closeForm,
        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
        properties = LocalPlatformUi.current.edgeToEdgeDialog(),
        title = { Text(stringResource(Res.string.webhook_form_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = form.name,
                    onValueChange = viewModel::setName,
                    label = { Text(stringResource(Res.string.webhook_form_name)) },
                    supportingText = { Text(nameHelp(form)) },
                    isError = form.name.isNotEmpty() && form.nameProblem != null,
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(Res.string.webhook_form_channel), style = MaterialTheme.typography.labelMedium)
                Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                    channels.forEach { channel ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .selectable(selected = form.channelId == channel.id, enabled = !busy, role = Role.RadioButton, onClick = { viewModel.setChannel(channel.id) })
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = form.channelId == channel.id, onClick = null, enabled = !busy)
                            Spacer(Modifier.width(12.dp))
                            Text("#${channel.name}", style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Text(
                    stringResource(Res.string.webhook_form_channel_help),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                failure?.let { Text(it.createText(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = viewModel::create, enabled = form.canCreate && !busy) { Text(stringResource(Res.string.webhook_form_create)) } },
        dismissButton = { TextButton(onClick = viewModel::closeForm, enabled = !busy) { Text(stringResource(Res.string.action_cancel)) } },
    )
}

/** Um 404 ao criar quer dizer que o canal sumiu; os outros motivos têm o texto de sempre. */
@Composable
private fun AdminFailure.createText(): String =
    if (this == AdminFailure.NotFound) stringResource(Res.string.webhook_error_channel_missing) else text()

/** A dica do campo de nome; com um nome que não serve, o motivo no lugar dela. */
@Composable
private fun nameHelp(form: NewWebhookForm): String {
    val problem = if (form.name.isEmpty()) null else form.nameProblem
    return when (problem) {
        WebhookNameProblem.Empty -> stringResource(Res.string.webhook_form_name_empty)
        WebhookNameProblem.TooLong -> stringResource(Res.string.webhook_form_name_too_long, WEBHOOK_NAME_MAX)
        null -> stringResource(Res.string.webhook_form_name_help)
    }
}

@Composable
private fun EditWebhookDialog(session: AccountSession, viewModel: WebhooksViewModel, form: WebhookEditForm, avatarVersion: Int, busy: Boolean) {
    val failure by viewModel.failure.collectAsStateWithLifecycle()
    val pickImage = LocalPlatformUi.current.rememberImagePicker(viewModel::pickAvatar)
    val webhook = form.webhook
    AlertDialog(
        onDismissRequest = viewModel::closeEdit,
        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
        properties = LocalPlatformUi.current.edgeToEdgeDialog(),
        title = { Text(stringResource(Res.string.webhook_edit_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = form.displayName,
                    onValueChange = viewModel::setDisplayName,
                    label = { Text(stringResource(Res.string.webhook_edit_display)) },
                    supportingText = {
                        Text(
                            if (form.displayNameTooLong) {
                                stringResource(Res.string.webhook_edit_display_too_long, WEBHOOK_DISPLAY_NAME_MAX)
                            } else {
                                stringResource(Res.string.webhook_edit_display_help, webhook.name)
                            },
                        )
                    },
                    isError = form.displayNameTooLong,
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(Res.string.webhook_edit_avatar), style = MaterialTheme.typography.labelMedium)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                        if (form.preparing) {
                            CircularProgressIndicator(Modifier.size(28.dp))
                        } else {
                            when (val avatar = form.avatar) {
                                is AvatarDraft.Picked -> PickedAvatarPreview(avatar.avatar.image, Modifier.size(64.dp))
                                AvatarDraft.Remove -> WebhookAvatar(session, null, null, form.displayName.ifBlank { webhook.name }, size = 64.dp)
                                AvatarDraft.Keep ->
                                    key(avatarVersion) { WebhookAvatar(session, webhook.id, "/webhooks/${webhook.id}/avatar", webhook.displayName ?: webhook.name, size = 64.dp) }
                            }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedButton(onClick = pickImage, enabled = !busy && !form.preparing) {
                            Text(stringResource(if (form.avatar is AvatarDraft.Picked) Res.string.webhook_edit_avatar_change else Res.string.webhook_edit_avatar_pick))
                        }
                        if (form.avatar == AvatarDraft.Keep || form.avatar is AvatarDraft.Picked) {
                            TextButton(onClick = viewModel::removeAvatar, enabled = !busy && !form.preparing) { Text(stringResource(Res.string.webhook_edit_avatar_remove)) }
                        }
                        if (form.avatar != AvatarDraft.Keep) {
                            TextButton(onClick = viewModel::keepAvatar, enabled = !busy && !form.preparing) { Text(stringResource(Res.string.webhook_edit_avatar_undo)) }
                        }
                    }
                }
                Text(
                    stringResource(
                        when {
                            form.preparing -> Res.string.webhook_edit_preparing
                            form.avatar == AvatarDraft.Remove -> Res.string.webhook_edit_avatar_removed
                            else -> Res.string.webhook_edit_avatar_help
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                form.refusal?.let { Text(it.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
                failure?.let { Text(it.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = viewModel::save, enabled = form.canSave && !busy) { Text(stringResource(Res.string.action_save)) } },
        dismissButton = { TextButton(onClick = viewModel::closeEdit, enabled = !busy) { Text(stringResource(Res.string.action_cancel)) } },
    )
}

/** A imagem já reduzida que vai ao servidor, parada (uma animação mostra o primeiro quadro), recortada em círculo como o avatar. */
@Composable
private fun PickedAvatarPreview(image: ReducedImage, modifier: Modifier) {
    val bitmap by produceState<ImageBitmap?>(null, image) {
        value = try {
            withContext(Dispatchers.Default) { image.bytes.decodeToImageBitmap() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            null
        }
    }
    bitmap?.let {
        Image(
            it,
            contentDescription = stringResource(Res.string.webhook_edit_preview_description),
            modifier = modifier.clip(CircleShape),
            contentScale = ContentScale.Crop,
        )
    }
}

/**
 * O token e o endereço do webhook recém-criado. O token é um segredo que o servidor só mostra agora: "Copiar token" o põe na
 * área de transferência marcado como sensível, ele não vai a log nem a mensagem de erro, e sai do estado quando o diálogo fecha
 * ([onDismiss]). Tocar fora não fecha, para um toque sem querer não perder o único lugar onde o token aparece.
 */
@Composable
private fun SecretDialog(created: CreatedWebhookDto, url: String, onDismiss: () -> Unit) {
    val platform = LocalPlatformUi.current
    var tokenCopied by remember(created) { mutableStateOf<Boolean?>(null) }
    var urlCopied by remember(created) { mutableStateOf<Boolean?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
        properties = LocalPlatformUi.current.edgeToEdgeDialog(dismissOnClickOutside = false),
        title = { Text(stringResource(Res.string.webhook_secret_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(Res.string.webhook_secret_body), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(Res.string.webhook_secret_token), style = MaterialTheme.typography.labelMedium)
                MonospaceBox(created.token)
                Text(stringResource(Res.string.webhook_secret_url), style = MaterialTheme.typography.labelMedium)
                MonospaceBox(url)
                TextButton(onClick = { urlCopied = platform.copySecret(url) }) {
                    Text(stringResource(if (urlCopied == true) Res.string.webhook_secret_copied else Res.string.webhook_secret_copy_url))
                }
                Text(stringResource(Res.string.webhook_secret_howto), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (tokenCopied == false || urlCopied == false) {
                    Text(stringResource(Res.string.webhook_secret_copy_failed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { tokenCopied = platform.copySecret(created.token) }) {
                Text(stringResource(if (tokenCopied == true) Res.string.webhook_secret_copied else Res.string.webhook_secret_copy_token))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_close)) } },
    )
}

@Composable
private fun MonospaceBox(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp),
    )
}

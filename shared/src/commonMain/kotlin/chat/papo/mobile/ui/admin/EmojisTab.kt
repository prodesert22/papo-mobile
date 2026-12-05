package chat.papo.mobile.ui.admin

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.EMOJI_NAME_MAX
import chat.papo.mobile.admin.EmojiNameProblem
import chat.papo.mobile.admin.canDeleteEmoji
import chat.papo.mobile.admin.emojiNameMatches
import chat.papo.mobile.chat.ServerEmoji
import chat.papo.mobile.media.ImageRefusal
import chat.papo.mobile.media.ReducedImage
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.action_cancel
import chat.papo.mobile.resources.action_retry
import chat.papo.mobile.resources.admin_emojis_add
import chat.papo.mobile.resources.admin_emojis_create
import chat.papo.mobile.resources.admin_emojis_delete_body
import chat.papo.mobile.resources.admin_emojis_delete_confirm
import chat.papo.mobile.resources.admin_emojis_delete_description
import chat.papo.mobile.resources.admin_emojis_delete_title
import chat.papo.mobile.resources.admin_emojis_form_title
import chat.papo.mobile.resources.admin_emojis_image_help
import chat.papo.mobile.resources.admin_emojis_load_failed
import chat.papo.mobile.resources.admin_emojis_name_help
import chat.papo.mobile.resources.admin_emojis_name_invalid
import chat.papo.mobile.resources.admin_emojis_name_label
import chat.papo.mobile.resources.admin_emojis_name_too_long
import chat.papo.mobile.resources.admin_emojis_pick
import chat.papo.mobile.resources.admin_emojis_pick_change
import chat.papo.mobile.resources.admin_emojis_preparing
import chat.papo.mobile.resources.admin_emojis_preview_description
import chat.papo.mobile.resources.admin_emojis_refused_animation
import chat.papo.mobile.resources.admin_emojis_refused_too_heavy
import chat.papo.mobile.resources.admin_emojis_search
import chat.papo.mobile.resources.admin_emojis_search_none
import chat.papo.mobile.ui.chat.EmojiImage
import chat.papo.mobile.ui.components.LocalIoDispatcher
import chat.papo.mobile.ui.components.LocalPlatformUi
import chat.papo.mobile.ui.profile.text
import chat.papo.mobile.ui.settings.ConfirmDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.jetbrains.compose.resources.stringResource

private val EmojiSize = 40.dp

/**
 * A aba [chat.papo.mobile.admin.AdminArea.Emojis]: os emojis do servidor, com "Adicionar emoji" e, em cada um que a conta pode
 * excluir, o botão de excluir (sempre com confirmação). A lógica é do [EmojisViewModel]; aqui só se desenha.
 */
@Composable
internal fun EmojisTab(session: AccountSession) {
    val reducer = LocalPlatformUi.current.imageReducer
    val io = LocalIoDispatcher.current
    // A sessão entra na chave: o que se faz numa sessão nunca passa para outra conta.
    val viewModel = viewModel(key = "admin-emojis/${session.accountId}/${session.hashCode()}") { EmojisViewModel(session, reducer, io) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val failure by viewModel.failure.collectAsStateWithLifecycle()
    val emojis by session.emojis.state.collectAsStateWithLifecycle()
    val snapshot by session.permissions.snapshot.collectAsStateWithLifecycle()
    // A busca é só da tela: filtra a lista que já está no aparelho, sem pedir nada ao servidor.
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(emojis.list, query) { emojis.list.filter { emojiNameMatches(it.name, query) } }

    Column(Modifier.fillMaxSize().imePadding()) {
        // Com a janela de novo emoji aberta, o motivo aparece nela.
        AdminFailureNotice(failure.takeIf { state.form == null }, viewModel::dismissFailure)
        FilledTonalButton(
            onClick = viewModel::openForm,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Icon(Icons.Filled.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(Res.string.admin_emojis_add))
        }
        when {
            emojis.list.isEmpty() && emojis.failed -> LoadFailed(viewModel::reload, Modifier.fillMaxWidth())
            emojis.list.isEmpty() && !emojis.complete -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            emojis.list.isEmpty() -> AdminEmptyState()
            else -> LazyColumn(Modifier.fillMaxSize()) {
                item(key = "search", contentType = "search") {
                    AdminSearchField(query, stringResource(Res.string.admin_emojis_search)) { query = it }
                }
                if (emojis.failed) item(key = "failed", contentType = "failed") { LoadFailed(viewModel::reload, Modifier.fillMaxWidth()) }
                if (shown.isEmpty()) {
                    item(key = "none", contentType = "none") {
                        Text(
                            stringResource(Res.string.admin_emojis_search_none),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                        )
                    }
                }
                items(shown, key = { it.id }, contentType = { "emoji" }) { emoji ->
                    EmojiRow(
                        session,
                        emoji,
                        canDelete = canDeleteEmoji(snapshot, session.userId, emoji.createdBy),
                        enabled = !busy,
                        onDelete = { viewModel.askDelete(emoji) },
                    )
                }
            }
        }
    }

    state.form?.let { form -> NewEmojiDialog(viewModel, form, busy) }
    state.deleting?.let { emoji ->
        ConfirmDialog(
            title = stringResource(Res.string.admin_emojis_delete_title, emoji.name),
            body = stringResource(Res.string.admin_emojis_delete_body),
            confirm = stringResource(Res.string.admin_emojis_delete_confirm),
            onDismiss = viewModel::cancelDelete,
            onConfirm = viewModel::confirmDelete,
        )
    }
}

@Composable
private fun LoadFailed(onRetry: () -> Unit, modifier: Modifier) {
    Row(modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(Res.string.admin_emojis_load_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRetry) { Text(stringResource(Res.string.action_retry)) }
    }
}

/** O nome vem do servidor: vai como texto, entre dois-pontos como se escreve na mensagem. */
@Composable
private fun EmojiRow(session: AccountSession, emoji: ServerEmoji, canDelete: Boolean, enabled: Boolean, onDelete: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(56.dp).padding(start = 16.dp, end = if (canDelete) 4.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EmojiImage(session, emoji.id, Modifier.size(EmojiSize), animate = false)
        Spacer(Modifier.width(16.dp))
        Text(":${emoji.name}:", style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (canDelete) {
            IconButton(onClick = onDelete, enabled = enabled) {
                Icon(Icons.Filled.Delete, contentDescription = stringResource(Res.string.admin_emojis_delete_description, emoji.name))
            }
        }
    }
}

@Composable
private fun NewEmojiDialog(viewModel: EmojisViewModel, form: EmojiForm, busy: Boolean) {
    val failure by viewModel.failure.collectAsStateWithLifecycle()
    val pickImage = LocalPlatformUi.current.rememberImagePicker(viewModel::pick)
    AlertDialog(
        onDismissRequest = viewModel::closeForm,
        title = { Text(stringResource(Res.string.admin_emojis_form_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = form.name,
                    onValueChange = viewModel::setName,
                    label = { Text(stringResource(Res.string.admin_emojis_name_label)) },
                    supportingText = { Text(nameHelp(form)) },
                    isError = form.name.isNotEmpty() && form.nameProblem != null,
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                        val image = form.image
                        when {
                            form.preparing -> CircularProgressIndicator(Modifier.size(28.dp))
                            image != null -> EmojiPreview(image.image, Modifier.size(64.dp))
                        }
                    }
                    OutlinedButton(onClick = pickImage, enabled = !busy && !form.preparing) {
                        Text(stringResource(if (form.image == null) Res.string.admin_emojis_pick else Res.string.admin_emojis_pick_change))
                    }
                }
                Text(
                    stringResource(if (form.preparing) Res.string.admin_emojis_preparing else Res.string.admin_emojis_image_help),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                form.refusal?.let { Text(it.emojiText(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
                failure?.let { Text(it.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = viewModel::create, enabled = form.canCreate && !busy) { Text(stringResource(Res.string.admin_emojis_create)) } },
        dismissButton = { TextButton(onClick = viewModel::closeForm, enabled = !busy) { Text(stringResource(Res.string.action_cancel)) } },
    )
}

/** A dica do campo de nome; com um nome que não serve, o motivo no lugar dela. */
@Composable
private fun nameHelp(form: EmojiForm): String {
    val problem = if (form.name.isEmpty()) null else form.nameProblem
    return when (problem) {
        EmojiNameProblem.InvalidCharacters -> stringResource(Res.string.admin_emojis_name_invalid)
        EmojiNameProblem.TooLong -> stringResource(Res.string.admin_emojis_name_too_long, EMOJI_NAME_MAX)
        EmojiNameProblem.Empty, null -> stringResource(Res.string.admin_emojis_name_help)
    }
}

/** A imagem já reduzida que vai ao servidor, parada (uma animação mostra o primeiro quadro). */
@Composable
private fun EmojiPreview(image: ReducedImage, modifier: Modifier) {
    val bitmap by produceState<ImageBitmap?>(null, image) {
        value = try {
            withContext(Dispatchers.Default) { image.bytes.decodeToImageBitmap() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            null
        }
    }
    bitmap?.let { Image(it, contentDescription = stringResource(Res.string.admin_emojis_preview_description), modifier = modifier) }
}

/** Os limites de emoji (256 KB) não são os do avatar que os textos de perfil citam: só a animação e a imagem pesada têm texto próprio. */
@Composable
private fun ImageRefusal.emojiText(): String = when (this) {
    ImageRefusal.AnimationTooLarge -> stringResource(Res.string.admin_emojis_refused_animation)
    ImageRefusal.StillTooHeavy -> stringResource(Res.string.admin_emojis_refused_too_heavy)
    ImageRefusal.NotAnImage, ImageRefusal.SourceTooLarge, ImageRefusal.Unreadable -> text()
}

package chat.papo.mobile.ui.profile

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.EmojiCompletion
import chat.papo.mobile.chat.emojiInsertText
import chat.papo.mobile.chat.emojiSuggestions
import chat.papo.mobile.media.ProfileField
import chat.papo.mobile.media.codePoints
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.chat_emoji
import chat.papo.mobile.resources.profile_edit_counter
import chat.papo.mobile.ui.chat.DraftEmojis
import chat.papo.mobile.ui.chat.EmojiEditor
import chat.papo.mobile.ui.chat.EmojiPickerSheet
import chat.papo.mobile.ui.chat.EmojiShortcodeEffect
import chat.papo.mobile.ui.chat.EmojiSuggestionRow
import chat.papo.mobile.ui.chat.rememberDrawableEmojis
import org.jetbrains.compose.resources.stringResource

/**
 * Um campo de texto do perfil que aceita emoji, Unicode e do servidor: a frase de status e a descrição. Como no compositor
 * de mensagens, o `:abc` digitado sugere emojis e o `:nome:` do servidor fica como texto, desenhado como imagem no campo;
 * o botão do fim abre o seletor e põe o escolhido no cursor. O contador conta o texto guardado (o `:nome:` com os dois-pontos),
 * que é o que o servidor conta.
 */
@Composable
internal fun EmojiProfileField(
    session: AccountSession,
    field: ProfileField,
    label: String,
    state: EditProfileState,
    viewModel: EditProfileViewModel,
    singleLine: Boolean,
) {
    val textState = viewModel.textStates.getValue(field)
    val enabled = !state.saving
    val serverEmojis by session.emojis.state.collectAsStateWithLifecycle()
    val catalog = rememberDrawableEmojis()
    val draftEmojis = remember(serverEmojis.idByName) { DraftEmojis(serverEmojis.idByName) }
    var picking by remember { mutableStateOf(false) }

    // Com o texto e o cursor lidos aqui, a fileira de sugestões acompanha cada tecla.
    val text = textState.text.toString()
    val selection = textState.selection
    val query = if (enabled && selection.collapsed) EmojiCompletion.queryBefore(text, selection.start) else null
    val suggestions = remember(query?.text, catalog, serverEmojis) {
        if (query == null) emptyList() else emojiSuggestions(query.text, catalog, serverEmojis)
    }
    EmojiShortcodeEffect(
        state = textState,
        catalog = catalog,
        idByName = serverEmojis.idByName,
        onClosed = { edit -> viewModel.applyEdit(field, edit) },
        onEdited = { viewModel.fieldEdited(field) },
    )

    val colors = OutlinedTextFieldDefaults.colors()
    val over = field in state.overLimit
    Column {
        if (suggestions.isNotEmpty() && query != null) {
            EmojiSuggestionRow(session, suggestions) { suggestion -> viewModel.completeEmoji(field, query, suggestion.insert) }
        }
        EmojiEditor(
            session = session,
            state = textState,
            emojis = draftEmojis,
            enabled = enabled,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            colors = colors,
            lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(minHeightInLines = 3, maxHeightInLines = 8),
            // O recuo de cima deixa o rótulo, que sobe sobre a borda, dentro do campo, como no OutlinedTextField do Material.
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        ) { innerTextField, interactionSource ->
            OutlinedTextFieldDefaults.DecorationBox(
                value = text,
                innerTextField = innerTextField,
                enabled = enabled,
                singleLine = singleLine,
                visualTransformation = draftEmojis,
                interactionSource = interactionSource,
                isError = over,
                label = { Text(label) },
                trailingIcon = {
                    IconButton(onClick = { picking = true }, enabled = enabled) {
                        Icon(Icons.Filled.EmojiEmotions, contentDescription = stringResource(Res.string.chat_emoji))
                    }
                },
                supportingText = {
                    Row(Modifier.fillMaxWidth()) {
                        Spacer(Modifier.weight(1f))
                        Text(stringResource(Res.string.profile_edit_counter, codePoints(state.draft[field].trim()), field.limit))
                    }
                },
                colors = colors,
            )
        }
    }
    if (picking) {
        EmojiPickerSheet(
            session = session,
            onPick = { ref ->
                emojiInsertText(ref, serverEmojis)?.let { viewModel.insertAtCursor(field, it) }
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}

package chat.papo.mobile.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.EmojiCompletion
import chat.papo.mobile.chat.EmojiEdit
import chat.papo.mobile.chat.emojiSuggestions

/**
 * Um campo de texto de várias linhas que aceita emoji como o compositor de mensagens: o `:abc` digitado sugere emojis
 * (do servidor e Unicode), um `:atalho:` Unicode completo vira o emoji ao digitar o segundo dois-pontos, e o `:nome:` de
 * um emoji do servidor fica como texto, desenhado como imagem no campo. Escolher uma sugestão põe o mesmo texto que o
 * compositor põe: `:nome:` para o emoji do servidor e o próprio caractere para o Unicode.
 *
 * [value] é o texto de quem usa o campo e [onValueChange] recebe cada mudança dele. O campo parte de [value] ao entrar
 * na composição; depois disso quem digita manda, então [value] não pode mudar por outro caminho enquanto o campo está
 * na tela. [counter] é o texto do contador, que quem usa conta como o servidor conta, e [isError] marca o campo.
 * Não impõe tamanho: quem usa decide o que fazer com um texto longo.
 */
@Composable
fun EmojiTextField(
    session: AccountSession,
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    counter: String,
    enabled: Boolean,
    isError: Boolean,
    minLines: Int,
    maxLines: Int,
    modifier: Modifier = Modifier,
) {
    val state = remember { TextFieldState(value) }
    // Os emojis do servidor chegam aos poucos (uma vez por sessão): a lista fica pronta para o campo e para as sugestões.
    LaunchedEffect(session) { session.emojis.start() }
    val serverEmojis by session.emojis.state.collectAsStateWithLifecycle()
    val catalog = rememberDrawableEmojis()
    val draftEmojis = remember(serverEmojis.idByName) { DraftEmojis(serverEmojis.idByName) }

    // Com o texto e o cursor lidos aqui, a fileira de sugestões acompanha cada tecla.
    val text = state.text.toString()
    val selection = state.selection
    val query = if (enabled && selection.collapsed) EmojiCompletion.queryBefore(text, selection.start) else null
    val suggestions = remember(query?.text, catalog, serverEmojis) {
        if (query == null) emptyList() else emojiSuggestions(query.text, catalog, serverEmojis)
    }
    EmojiShortcodeEffect(
        state = state,
        catalog = catalog,
        idByName = serverEmojis.idByName,
        onClosed = { edit -> state.applyEmojiEdit(edit) },
        onEdited = {
            // Só o texto novo sobe: um cursor que andou não é uma edição.
            val typed = state.text.toString()
            if (typed != value) onValueChange(typed)
        },
    )

    val colors = OutlinedTextFieldDefaults.colors()
    Column(modifier) {
        if (suggestions.isNotEmpty() && query != null) {
            EmojiSuggestionRow(session, suggestions) { suggestion ->
                state.applyEmojiEdit(EmojiCompletion.replace(state.text.toString(), state.selection.start, query, suggestion.insert))
            }
        }
        EmojiEditor(
            session = session,
            state = state,
            emojis = draftEmojis,
            enabled = enabled,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            colors = colors,
            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = minLines, maxHeightInLines = maxLines),
            // O recuo de cima deixa o rótulo, que sobe sobre a borda, dentro do campo, como no OutlinedTextField do Material.
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        ) { innerTextField, interactionSource ->
            OutlinedTextFieldDefaults.DecorationBox(
                value = text,
                innerTextField = innerTextField,
                enabled = enabled,
                singleLine = false,
                visualTransformation = draftEmojis,
                interactionSource = interactionSource,
                isError = isError,
                label = { Text(label) },
                supportingText = {
                    Row(Modifier.fillMaxWidth()) {
                        Spacer(Modifier.weight(1f))
                        Text(counter)
                    }
                },
                colors = colors,
            )
        }
    }
}

/**
 * Põe no campo o texto e o cursor de [edit] (um emoji escolhido, um `:atalho:` fechado). Só troca o texto se ele mudou,
 * para não interromper a composição do teclado à toa.
 */
fun TextFieldState.applyEmojiEdit(edit: EmojiEdit) {
    edit {
        if (toString() != edit.text) replace(0, length, edit.text)
        selection = TextRange(edit.cursor.coerceIn(0, length))
    }
}

package chat.papo.mobile.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.EmojiCompletion
import chat.papo.mobile.chat.EmojiEdit
import chat.papo.mobile.chat.EmojiSuggestion
import chat.papo.mobile.chat.UnicodeEmojiCatalog

/**
 * A fileira de sugestões de quem digitou `:abc`: cada uma é um emoji do servidor (a imagem) ou Unicode, com o atalho
 * ao lado. Tocar numa a registra nos emojis recentes da conta e chama [onPick], que troca o `:abc` no texto.
 */
@Composable
fun EmojiSuggestionRow(session: AccountSession, suggestions: List<EmojiSuggestion>, modifier: Modifier = Modifier, onPick: (EmojiSuggestion) -> Unit) {
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        suggestions.forEach { suggestion ->
            Row(
                Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable {
                        session.recentEmojis.used(suggestion.ref)
                        onPick(suggestion)
                    }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                suggestion.unicode?.let { Text(it.char, fontSize = 22.sp) }
                suggestion.server?.let { EmojiImage(session, it.id, Modifier.size(24.dp), animate = false) }
                Spacer(Modifier.width(6.dp))
                Text(suggestion.label, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/**
 * Acompanha cada mudança de [state] depois de feita: `:atalho:` completo vira o emoji ao digitar o segundo dois-pontos
 * ([onClosed] recebe o texto novo; um nome de emoji do servidor fica como texto), e qualquer outra mudança chama [onEdited].
 * Uma mudança em andamento no teclado (composição) espera: o atalho só vale para uma tecla `:` digitada, nunca no meio de
 * uma sugestão.
 */
@Composable
fun EmojiShortcodeEffect(
    state: TextFieldState,
    catalog: UnicodeEmojiCatalog?,
    idByName: Map<String, String>,
    onClosed: (EmojiEdit) -> Unit,
    onEdited: () -> Unit,
) {
    val latestOnClosed by rememberUpdatedState(onClosed)
    val latestOnEdited by rememberUpdatedState(onEdited)
    LaunchedEffect(state, catalog, idByName) {
        var previous = state.text.toString()
        snapshotFlow { Triple(state.text.toString(), state.selection, state.composition) }.collect { (text, selection, composition) ->
            val edit = EmojiCompletion.closeTypedShortcode(
                previous, text, selection.start, selection.end, composition != null, catalog, idByName.keys,
            )
            if (edit != null) latestOnClosed(edit) else latestOnEdited()
            previous = state.text.toString()
        }
    }
}

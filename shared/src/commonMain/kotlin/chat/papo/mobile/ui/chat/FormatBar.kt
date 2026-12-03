package chat.papo.mobile.ui.chat

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.FormatStrikethrough
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import chat.papo.mobile.chat.FormatEdit
import chat.papo.mobile.chat.MarkdownFormat
import chat.papo.mobile.chat.isFormatted
import chat.papo.mobile.chat.toggleFormat
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.format_bold
import chat.papo.mobile.resources.format_bullets
import chat.papo.mobile.resources.format_code
import chat.papo.mobile.resources.format_code_block
import chat.papo.mobile.resources.format_italic
import chat.papo.mobile.resources.format_link
import chat.papo.mobile.resources.format_numbers
import chat.papo.mobile.resources.format_quote
import chat.papo.mobile.resources.format_spoiler
import chat.papo.mobile.resources.format_strike
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** A altura da barra e o lado de cada botão dela: uma fileira só, para o campo de mensagem quase não encolher. */
private val FORMAT_BAR_HEIGHT = 40.dp

/**
 * A barra de formatação do compositor, uma fileira que rola para o lado logo abaixo do campo, com um botão para cada
 * [MarkdownFormat] (na ordem do enum: spoiler, negrito, itálico, riscado, código, bloco de código, citação, link, lista com
 * marcadores e lista numerada). Quem a mostra só o faz com um trecho selecionado, de [start] até [end] em [text]. Cada botão
 * liga e desliga ([toggleFormat]): fica marcado quando a seleção já está assim ([isFormatted]), e o resultado vai para [onEdit].
 */
@Composable
internal fun FormatBar(text: String, start: Int, end: Int, onEdit: (FormatEdit) -> Unit) {
    // Os botões de 40 dp cabem na altura da barra: o mínimo de 48 dp de um alvo de toque a deixaria mais alta.
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides FORMAT_BAR_HEIGHT) {
        Row(
            Modifier.fillMaxWidth().height(FORMAT_BAR_HEIGHT).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (format in MarkdownFormat.entries) {
                IconToggleButton(
                    checked = isFormatted(format, text, start, end),
                    onCheckedChange = { toggleFormat(format, text, start, end)?.let(onEdit) },
                    modifier = Modifier.size(FORMAT_BAR_HEIGHT),
                    colors = IconButtonDefaults.iconToggleButtonColors(
                        checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                ) {
                    Icon(format.icon(), contentDescription = stringResource(format.label()), modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

private fun MarkdownFormat.icon(): ImageVector = when (this) {
    MarkdownFormat.Spoiler -> Icons.Filled.VisibilityOff
    MarkdownFormat.Bold -> Icons.Filled.FormatBold
    MarkdownFormat.Italic -> Icons.Filled.FormatItalic
    MarkdownFormat.Strike -> Icons.Filled.FormatStrikethrough
    MarkdownFormat.Code -> Icons.Filled.Code
    MarkdownFormat.CodeBlock -> Icons.Filled.DataObject
    MarkdownFormat.Quote -> Icons.Filled.FormatQuote
    MarkdownFormat.Link -> Icons.Filled.Link
    MarkdownFormat.Bullets -> Icons.AutoMirrored.Filled.FormatListBulleted
    MarkdownFormat.Numbers -> Icons.Filled.FormatListNumbered
}

private fun MarkdownFormat.label(): StringResource = when (this) {
    MarkdownFormat.Spoiler -> Res.string.format_spoiler
    MarkdownFormat.Bold -> Res.string.format_bold
    MarkdownFormat.Italic -> Res.string.format_italic
    MarkdownFormat.Strike -> Res.string.format_strike
    MarkdownFormat.Code -> Res.string.format_code
    MarkdownFormat.CodeBlock -> Res.string.format_code_block
    MarkdownFormat.Quote -> Res.string.format_quote
    MarkdownFormat.Link -> Res.string.format_link
    MarkdownFormat.Bullets -> Res.string.format_bullets
    MarkdownFormat.Numbers -> Res.string.format_numbers
}

package chat.papo.mobile.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

/**
 * O menu suspenso do app. O Material pinta o menu com `surfaceContainer`, a cor das áreas de itens: quando ela é a
 * mesma do fundo (o modo OLED, ou um tema com as duas cores iguais), o menu ganha um contorno discreto para não se
 * misturar ao que está por baixo. Nos outros temas ele é o menu de sempre.
 */
@Composable
fun PapoDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val border = if (scheme.surfaceContainer == scheme.background) BorderStroke(1.dp, scheme.outlineVariant) else null
    DropdownMenu(expanded = expanded, onDismissRequest = onDismissRequest, modifier = modifier, border = border, content = content)
}

/**
 * O mesmo menu, mas encostado no botão que o abre: logo acima dele quando cabe, senão logo abaixo, alinhado pela borda
 * esquerda do botão e sem sair da janela. O [DropdownMenu] do Material escolhe a posição sozinho e, num botão no pé da
 * tela (o clipe do campo de mensagem), deixava o menu solto, longe do botão. Coloque-o no mesmo `Box` do botão.
 */
@Composable
fun PapoAnchoredMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!expanded) return
    val scheme = MaterialTheme.colorScheme
    val border = if (scheme.surfaceContainer == scheme.background) BorderStroke(1.dp, scheme.outlineVariant) else null
    val gap = with(LocalDensity.current) { ANCHORED_MENU_GAP.roundToPx() }
    val position = remember(gap) { AnchoredMenuPosition(gap) }
    Popup(popupPositionProvider = position, onDismissRequest = onDismissRequest, properties = PopupProperties(focusable = true)) {
        Surface(
            shape = MenuDefaults.shape,
            color = MenuDefaults.containerColor,
            tonalElevation = MenuDefaults.TonalElevation,
            shadowElevation = MenuDefaults.ShadowElevation,
            border = border,
        ) {
            Column(
                modifier = modifier.width(IntrinsicSize.Max).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                content = content,
            )
        }
    }
}

/**
 * Um cartão encostado no botão que o abre, no mesmo lugar de [PapoAnchoredMenu], para quem tem um conteúdo próprio em vez de uma
 * lista de itens (a grade do clipe do compositor). Cantos mais redondos que os do menu, a cor e a sombra do menu, e o mesmo
 * contorno discreto quando a cor do cartão é a do fundo.
 */
@Composable
fun PapoAnchoredCard(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    content: @Composable () -> Unit,
) {
    if (!expanded) return
    val scheme = MaterialTheme.colorScheme
    val border = if (scheme.surfaceContainer == scheme.background) BorderStroke(1.dp, scheme.outlineVariant) else null
    val gap = with(LocalDensity.current) { ANCHORED_MENU_GAP.roundToPx() }
    val position = remember(gap) { AnchoredMenuPosition(gap) }
    Popup(popupPositionProvider = position, onDismissRequest = onDismissRequest, properties = PopupProperties(focusable = true)) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MenuDefaults.containerColor,
            tonalElevation = MenuDefaults.TonalElevation,
            shadowElevation = MenuDefaults.ShadowElevation,
            border = border,
            content = content,
        )
    }
}

/** O vão entre o menu e o botão. */
private val ANCHORED_MENU_GAP = 4.dp

/** Acima do botão quando cabe; senão abaixo; sempre dentro da janela. */
private class AnchoredMenuPosition(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val above = anchorBounds.top - gap - popupContentSize.height
        val y = if (above >= 0) above else (anchorBounds.bottom + gap).coerceAtMost((windowSize.height - popupContentSize.height).coerceAtLeast(0))
        val start = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.left else anchorBounds.right - popupContentSize.width
        val x = start.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
        return IntOffset(x, y)
    }
}

package chat.papo.mobile.ui.chat

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import chat.papo.mobile.data.api.DisplayConfig

/**
 * Como as mensagens de uma conta aparecem, pelas preferências de exibição que o servidor guarda dela
 * ([chat.papo.mobile.account.AccountSettings]): [textScale] multiplica o tamanho do texto, [groupTop] é o espaço acima da
 * primeira mensagem de um grupo e [followTop] o das seguintes; [showTimestamps] e [showAvatars] mostram a hora e a foto.
 */
data class MessageDisplay(
    val textScale: Float = 1f,
    val groupTop: Dp = 8.dp,
    val followTop: Dp = 1.dp,
    val showTimestamps: Boolean = true,
    val showAvatars: Boolean = true,
)

/** A exibição de [config]; um valor que o app não conhece (de uma versão mais nova do servidor) vale como o padrão. */
fun messageDisplayOf(config: DisplayConfig): MessageDisplay {
    val scale = when (config.fontSize) {
        "small" -> 0.875f
        "huge" -> 1.25f
        else -> 1f
    }
    val (groupTop, followTop) = when (config.messageDensity) {
        "compact" -> 4.dp to 0.dp
        "comfortable" -> 14.dp to 3.dp
        else -> 8.dp to 1.dp
    }
    return MessageDisplay(scale, groupTop, followTop, config.showTimestamps, config.showAvatars)
}

/** A exibição da conta da conversa aberta; fora de uma conversa, o padrão. */
val LocalMessageDisplay = staticCompositionLocalOf { MessageDisplay() }

package chat.papo.mobile.ui.components

import androidx.compose.runtime.staticCompositionLocalOf
import chat.papo.mobile.chat.DoubleTapSettings

/** A escolha do toque duplo numa mensagem, do app; nulo fora dele (as prévias), e então vale o padrão. */
val LocalDoubleTap = staticCompositionLocalOf<DoubleTapSettings?> { null }

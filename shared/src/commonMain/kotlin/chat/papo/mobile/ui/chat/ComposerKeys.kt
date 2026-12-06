package chat.papo.mobile.ui.chat

/** O que uma tecla do teclado físico faz no campo de mensagem. */
enum class ComposerKey { Send, QuickSwitch }

/**
 * A tecla do teclado físico no campo de mensagem: Enter sozinho envia; Shift+Enter (ou Alt+Enter) quebra a linha como sempre;
 * Ctrl+K abre a troca rápida de conversa. Null deixa a tecla seguir para o campo. Teclas de teclados virtuais nunca chegam
 * aqui (ver `PlatformUi.isHardwareKey`): neles o Enter continua quebrando a linha.
 */
fun composerKey(enter: Boolean, k: Boolean, shift: Boolean, ctrl: Boolean, alt: Boolean): ComposerKey? = when {
    enter && !shift && !ctrl && !alt -> ComposerKey.Send
    k && ctrl && !shift && !alt -> ComposerKey.QuickSwitch
    else -> null
}

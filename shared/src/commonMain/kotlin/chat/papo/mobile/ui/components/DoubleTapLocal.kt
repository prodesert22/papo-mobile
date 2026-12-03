package chat.papo.mobile.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import chat.papo.mobile.chat.DoubleTapSettings
import chat.papo.mobile.chat.EmojiRef
import chat.papo.mobile.chat.ServerEmojis
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.double_tap_server_emoji
import org.jetbrains.compose.resources.stringResource

/** A escolha do toque duplo numa mensagem, do app; nulo fora dele (as prévias), e então vale o padrão. */
val LocalDoubleTap = staticCompositionLocalOf<DoubleTapSettings?> { null }

/**
 * Um emoji como texto, para um rótulo: o próprio emoji Unicode, ou o `:nome:` de um do servidor ([server]); de um que a lista
 * ainda não tem, "um emoji do servidor".
 */
@Composable
fun emojiLabel(ref: EmojiRef, server: ServerEmojis): String = when (ref) {
    is EmojiRef.Unicode -> ref.char
    is EmojiRef.Custom -> server.byId[ref.id]?.let { ":${it.name}:" } ?: stringResource(Res.string.double_tap_server_emoji)
}

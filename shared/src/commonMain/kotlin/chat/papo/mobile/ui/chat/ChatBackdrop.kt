package chat.papo.mobile.ui.chat

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import chat.papo.mobile.account.ChatBackground
import chat.papo.mobile.account.ChatBackgroundStore
import chat.papo.mobile.ui.components.LocalPlatformUi
import chat.papo.mobile.ui.components.PlatformImage
import kotlinx.coroutines.CancellationException

/** O fundo das conversas do app inteiro, que vale nas contas sem o seu; fora de uma sessão destravada, nenhum. */
val LocalAppChatBackground = staticCompositionLocalOf<StateFlow<ChatBackground?>> { MutableStateFlow(null) }

/**
 * A imagem de fundo da conversa, recortada para cobrir a área, com a cor de fundo do tema por cima na proporção
 * [ChatBackground.dim]: no escuro ela escurece a foto, no claro a clareia, e o texto das mensagens continua legível. Sem
 * imagem, ou enquanto ela decodifica, não desenha nada e vale o fundo do tema. Esta função é a dona da imagem decodificada e a
 * fecha ao trocar ou sair da composição (travar o app a tira).
 */
@Composable
fun ChatBackdrop(background: ChatBackground?, modifier: Modifier = Modifier) {
    background ?: return
    val image = rememberBackgroundImage(background)
    val decoded = image ?: return
    Box(modifier) {
        Image(decoded.painter, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha = background.dim)))
    }
}

/**
 * A imagem de [background] decodificada (parada, sem animação), refeita só quando a imagem muda, não o escurecimento. A chave
 * é o próprio array de bytes: o fundo do app e o de uma conta são lojas diferentes e as versões delas se repetem.
 */
@Composable
fun rememberBackgroundImage(background: ChatBackground, maxPx: Int = ChatBackgroundStore.MAX_PX): PlatformImage? {
    val platform = LocalPlatformUi.current
    val image by produceState<PlatformImage?>(null, background.image, maxPx) {
        value = try {
            platform.decodeImage(background.image, maxPx, animate = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }
    val current = image
    DisposableEffect(current) { onDispose { current?.close() } }
    return current
}

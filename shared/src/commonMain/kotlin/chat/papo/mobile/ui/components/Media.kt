package chat.papo.mobile.ui.components

import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.User
import chat.papo.mobile.chat.avatarMediaName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap

/**
 * Imagem vinda do cache cifrado da conta; null enquanto carrega ou se não existir. Com [holdFailures] uma
 * busca que falhou não é repetida por um tempo ([chat.papo.mobile.media.MediaCache.get]).
 */
@Composable
fun rememberMediaImage(
    session: AccountSession,
    name: String?,
    holdFailures: Boolean = false,
    fetch: suspend () -> ByteArray?,
): State<ImageBitmap?> =
    produceState<ImageBitmap?>(null, session.accountId, name) {
        value = null
        if (name == null) return@produceState
        value = try {
            val bytes = session.media.get(name, holdFailures, fetch)
            bytes?.let { withContext(Dispatchers.Default) { it.decodeToImageBitmap() } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            null
        }
    }

/** Uma imagem que se busca: [Loading] até chegar, [Empty] sem nome, ausente ou com falha, [Ready] com a imagem. */
sealed interface MediaLoad {
    data object Loading : MediaLoad

    data object Empty : MediaLoad

    class Ready(val image: ImageBitmap) : MediaLoad
}

/** Como [rememberMediaImage], mas diz quando ainda busca, para a tela mostrar o carregamento. */
@Composable
fun rememberMediaLoad(
    session: AccountSession,
    name: String?,
    holdFailures: Boolean = false,
    fetch: suspend () -> ByteArray?,
): State<MediaLoad> =
    produceState<MediaLoad>(if (name == null) MediaLoad.Empty else MediaLoad.Loading, session.accountId, name) {
        if (name == null) {
            value = MediaLoad.Empty
            return@produceState
        }
        value = MediaLoad.Loading
        value = try {
            val bytes = session.media.get(name, holdFailures, fetch)
            bytes?.let { MediaLoad.Ready(withContext(Dispatchers.Default) { it.decodeToImageBitmap() }) } ?: MediaLoad.Empty
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            MediaLoad.Empty
        }
    }

/**
 * Como [rememberMediaImage], mas decodificada pela plataforma ([PlatformUi.decodeImage]), então uma
 * imagem animada anima. Esta função é a dona da imagem: fecha-a ao trocar ou sair da composição, e só
 * a deixa animar com a tela à vista (para em segundo plano, ou com outra tela por cima). Quem desenha usa
 * [rememberedPainter]. Com [animate] falso mostra o primeiro quadro, sem custo de animação.
 */
@Composable
fun rememberMediaPainter(
    session: AccountSession,
    name: String,
    maxPx: Int,
    animate: Boolean,
    fetch: suspend () -> ByteArray?,
): State<PlatformImage?> {
    val load = rememberPainterLoad(session, name, maxPx, animate, fetch)
    return remember(load) { derivedStateOf { (load.value as? PainterLoad.Ready)?.image } }
}

/** Como vai o carregamento de uma imagem do cache de mídia: ainda vem, chegou, ou não veio (não existe, falhou ou não decodificou). */
sealed interface PainterLoad {
    data object Loading : PainterLoad

    data object Failed : PainterLoad

    class Ready(val image: PlatformImage) : PainterLoad
}

/**
 * Como [rememberMediaPainter], mas dizendo também se a imagem ainda está carregando ou se não veio: quem mostra um indicador
 * de carregamento para quando ela falha, em vez de girar para sempre. É a dona da imagem, como [rememberMediaPainter].
 */
@Composable
fun rememberPainterLoad(
    session: AccountSession,
    name: String,
    maxPx: Int,
    animate: Boolean,
    fetch: suspend () -> ByteArray?,
): State<PainterLoad> {
    val platform = LocalPlatformUi.current
    val load = produceState<PainterLoad>(PainterLoad.Loading, session.accountId, name, maxPx, animate) {
        value = PainterLoad.Loading
        value = try {
            session.media.get(name, fetch = fetch)?.let { platform.decodeImage(it, maxPx, animate) }
                ?.let { PainterLoad.Ready(it) } ?: PainterLoad.Failed
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            PainterLoad.Failed
        }
    }
    val current = (load.value as? PainterLoad.Ready)?.image
    DisposableEffect(current) { onDispose { current?.close() } }
    LifecycleStartEffect(current) {
        current?.start()
        onStopOrDispose { current?.stop() }
    }
    return load
}

/**
 * A imagem do avatar de [user], pelo cache de mídia da conta de [session] (nula sem usuário, sem avatar ou enquanto a primeira
 * carrega). Avatares aparecem às dezenas (conversa, lista de membros): a falha de um não é repetida a cada exibição.
 *
 * A imagem é da pessoa, não da versão: quando a versão sobe (o `avatar_update`, ou a conferência de
 * [AccountSession.revalidateAvatar]) a foto que está à vista fica até a nova chegar, e fica também se a nova falhar. Só some se o
 * servidor disser que a pessoa não tem mais foto. Depois de mostrada, a foto é conferida com o servidor se a última conferência
 * tem uma hora ou mais; senão nada é pedido.
 */
@Composable
fun rememberUserAvatarImage(session: AccountSession, user: User?): State<ImageBitmap?> {
    val userId = user?.id
    val name = user?.let { avatarMediaName(it.id, it.avatarVersion) }
    val image = remember(session.accountId, userId) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(session.accountId, userId, name) {
        if (userId == null || name == null) {
            image.value = null
            return@LaunchedEffect
        }
        image.value = try {
            session.media.get(name, holdFailures = true) { session.fetchAvatar(userId) }
                ?.let { withContext(Dispatchers.Default) { it.decodeToImageBitmap() } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Falhou buscar ou decodificar a versão nova: fica a que estava à vista.
            return@LaunchedEffect
        }
        session.revalidateAvatar(userId)
    }
    return image
}

@Composable
fun UserAvatar(session: AccountSession, user: User?, modifier: Modifier = Modifier, size: Dp = 40.dp, fallbackName: String = "?") {
    val image = rememberUserAvatarImage(session, user)
    val color = colorFor(user?.id ?: fallbackName)
    val bitmap = image.value
    // A cor de fundo é só das iniciais: uma foto com transparência mostra o que está atrás dela, não um círculo colorido.
    val circle = modifier.size(size).clip(CircleShape)
    Box(if (bitmap == null) circle.background(color.copy(alpha = 0.35f)) else circle, contentAlignment = Alignment.Center) {
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Text(
                initials(user?.displayName ?: fallbackName),
                fontSize = (size.value * 0.38f).sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/** Cor `#RRGGBB` de um cargo; null se o texto não for uma cor. */
fun parseHexColor(hex: String?): Color? {
    val value = hex?.removePrefix("#")?.takeIf { it.length == 6 }?.toLongOrNull(16) ?: return null
    return Color(0xFF000000 or value)
}

fun formatBytes(size: Long): String = when {
    size >= 1_048_576 -> "${(size * 10 / 1_048_576) / 10.0} MB"
    size >= 1024 -> "${size / 1024} KB"
    else -> "$size B"
}

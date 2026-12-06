package chat.papo.mobile.ui.chat

import chat.papo.mobile.media.isSvg
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.BoxWithConstraints
import chat.papo.mobile.media.ImageTurn
import chat.papo.mobile.media.AutoMedia
import chat.papo.mobile.ui.components.AutoDownloadPlaceholder
import chat.papo.mobile.ui.components.rememberAutoDownloadGate
import chat.papo.mobile.ui.components.rememberCached
import chat.papo.mobile.ui.components.rememberPainterLoad
import chat.papo.mobile.ui.components.PainterLoad
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.Message
import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.media.ImagePreview
import chat.papo.mobile.media.ModerationView
import chat.papo.mobile.media.aspectOrNull
import chat.papo.mobile.media.attachmentOriginalKey
import chat.papo.mobile.media.attachmentThumbKey
import chat.papo.mobile.media.guardGone
import chat.papo.mobile.media.isAudioAttachment
import chat.papo.mobile.media.imagePreview
import chat.papo.mobile.media.listUsesOriginalGif
import chat.papo.mobile.media.moderationView
import chat.papo.mobile.media.playableAttachment
import chat.papo.mobile.media.playableAudio
import chat.papo.mobile.media.sniffImage
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.attachment_blocked
import chat.papo.mobile.resources.attachment_gif_badge
import chat.papo.mobile.resources.chat_sensitive
import chat.papo.mobile.resources.chat_spoiler_cover
import chat.papo.mobile.resources.msg_download
import chat.papo.mobile.ui.components.LocalAudioPlayback
import chat.papo.mobile.ui.components.LocalPlatformUi
import chat.papo.mobile.ui.components.PlatformImage
import chat.papo.mobile.ui.components.formatBytes
import chat.papo.mobile.ui.components.rememberMediaPainter
import chat.papo.mobile.ui.components.rememberedPainter
import chat.papo.mobile.ui.media.VideoHost
import chat.papo.mobile.ui.media.LocalChatTransfers
import chat.papo.mobile.ui.media.rememberAttachmentDownload
import kotlinx.coroutines.CancellationException
import org.jetbrains.compose.resources.stringResource

/**
 * Um anexo da [message]: imagem com miniatura (um GIF anima), áudio que o player toca (cartão com ▶ e barra de busca), vídeo
 * que o player toca (cartão com ▶) ou, para o resto, o cartão de arquivo com **Baixar**. O áudio vem antes do vídeo, como no
 * web: uma gravação de voz que o servidor farejou como `video/webm` é um áudio. Um anexo que a moderação bloqueou
 * ([ModerationView.Blocked]) vira o aviso e nada é pedido ao servidor. Um spoiler ([AttachmentDto.isSpoiler]) fica
 * coberto ([SpoilerCover]) até o toque, qualquer que seja o tipo, e só então aparece como o anexo que é.
 */
@Composable
internal fun MessageAttachment(
    session: AccountSession,
    message: Message,
    attachment: AttachmentDto,
    onOpenImage: (AttachmentDto) -> Unit,
    videos: VideoHost,
    spoilers: SpoilerReveals,
) {
    if (moderationView(attachment.moderationStatus) == ModerationView.Blocked) {
        BlockedAttachment()
        return
    }
    // Um anexo de spoiler fica coberto, sem pedir nada ao servidor, até o toque; o que foi mostrado segue mostrado ao rolar.
    if (attachment.isSpoiler && attachment.id !in spoilers.filesOf(message.id)) {
        SpoilerCover(attachment) { spoilers.revealFile(message.id, attachment.id) }
        return
    }
    // Sem motor de áudio na plataforma o áudio cai no cartão de arquivo.
    val audio = LocalAudioPlayback.current
    val audioMedia = audio?.let { playableAudio(session.client.server, attachment) }
    val video = playableAttachment(session.client.server, attachment)
    val preview = imagePreview(attachment)
    when {
        preview == ImagePreview.Thumbnail -> ImageAttachment(session, message.id, attachment, onOpen = { onOpenImage(attachment) })
        preview != ImagePreview.None -> OriginalImageAttachment(session, message.id, attachment, preview, onOpen = { onOpenImage(attachment) })
        audio != null && audioMedia != null -> AudioAttachment(session, message, attachment, audioMedia, audio)
        video != null -> VideoAttachment(session, message.id, attachment, video, videos)
        else -> FileAttachment(session, attachment)
    }
}

/**
 * O lugar de um anexo de spoiler até o toque, com o aspecto do anexo sensível escondido: o olho cortado e o aviso. Imagem e vídeo
 * ocupam o quadro que o anexo teria (pelas medidas dele); áudio e arquivo, a linha de um cartão de arquivo. Nada do anexo
 * é pedido nem desenhado (nem a miniatura, nem o nome do arquivo) antes de [onShow].
 */
@Composable
private fun SpoilerCover(attachment: AttachmentDto, onShow: () -> Unit) {
    val label = stringResource(Res.string.chat_spoiler_cover)
    val visual = attachment.isImage || attachment.isVideo
    val shape = RoundedCornerShape(12.dp)
    val base = Modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable(role = Role.Button, onClick = onShow)
    if (visual) {
        val ratio = aspectOrNull(attachment.thumbnailWidth, attachment.thumbnailHeight) ?: aspectOrNull(attachment.width, attachment.height)
            ?: if (attachment.isVideo) 16f / 9f else 4f / 3f
        Box(base.widthIn(max = 280.dp).heightIn(max = 320.dp).aspectRatio(ratio), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(12.dp)) {
                Icon(Icons.Filled.VisibilityOff, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    } else {
        Row(base.widthIn(max = 320.dp).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.VisibilityOff, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(10.dp))
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** O aviso no lugar de um anexo que a moderação removeu. */
@Composable
internal fun BlockedAttachment() {
    Row(
        Modifier
            .widthIn(max = 320.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Block, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(10.dp))
        Text(
            stringResource(Res.string.attachment_blocked),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Lado maior da miniatura decodificada: a caixa da lista tem até 280 dp, e a miniatura do servidor, até 640 px. */
private const val THUMBNAIL_PX = 640

/**
 * A miniatura de uma imagem anexada. Um GIF anima em laço (a miniatura que o servidor gera de um GIF também é um GIF; quando
 * ela vem parada, o original anima no lugar, [listUsesOriginalGif]) e leva o selo **GIF**, mesmo com as animações do sistema removidas, quando ele fica no primeiro quadro. Anexo sensível
 * fica escondido, sem pedir nada, até o toque; virar sensível depois de aberto esconde de novo. Se o servidor responde 410
 * à miniatura, o anexo foi bloqueado ([guardGone]) e o aviso o substitui.
 */
@Composable
internal fun ImageAttachment(session: AccountSession, messageId: String, attachment: AttachmentDto, onOpen: () -> Unit) {
    val sensitive = moderationView(attachment.moderationStatus) == ModerationView.Sensitive
    var revealed by remember(attachment.id, sensitive) { mutableStateOf(!sensitive) }
    val ratio = aspectOrNull(attachment.thumbnailWidth, attachment.thumbnailHeight) ?: (4f / 3f)
    val name = attachmentThumbKey(attachment.id)
    // Sem o download automático de fotos na rede de agora, só vem o que já está no aparelho, até o toque.
    val gate = rememberAutoDownloadGate(AutoMedia.Photos, attachment.id)
    val thumbnailCached = rememberCached(session, name.takeUnless { gate.open })
    val fetchesThumbnail = gate.open || thumbnailCached == true
    val blocked = revealed && !fetchesThumbnail && thumbnailCached == false
    val thumbnailLoad = if (revealed && fetchesThumbnail) {
        rememberPainterLoad(session, name, THUMBNAIL_PX, animate = true) {
            session.guardGone(messageId, attachment.id) { session.api.attachmentThumbnail(attachment.id) }
        }.value
    } else {
        null
    }
    val thumbnail = (thumbnailLoad as? PainterLoad.Ready)?.image
    // O formato vem dos bytes (não do MIME do servidor) e só se lê depois que a imagem chegou, já no cache.
    val thumbnailMayAnimate by produceState<Boolean?>(null, thumbnail) {
        value = if (thumbnail == null) null else session.media.peek(name)?.let { sniffImage(it).mayAnimate } == true
    }
    // Miniatura parada de um GIF (o servidor desiste da animada quando o GIF é grande): a lista anima o original, o mesmo
    // que o visualizador abre, e mostra a miniatura enquanto ele chega.
    // Enquanto a miniatura não chegou (nulo) ainda não se sabe: nada é buscado.
    val wantsOriginal = listUsesOriginalGif(attachment, thumbnailMayAnimate ?: true)
    val originalCached = rememberCached(session, attachmentOriginalKey(attachment.id).takeIf { wantsOriginal && !gate.open })
    val original = if (wantsOriginal && (gate.open || originalCached == true)) {
        rememberMediaPainter(session, attachmentOriginalKey(attachment.id), THUMBNAIL_PX, animate = true) {
            session.guardGone(messageId, attachment.id) { session.api.attachment(attachment.id) }
        }.value
    } else {
        null
    }
    val image = original ?: thumbnail
    // Foto de retrato cuja miniatura o servidor não endireitou (gerada antes de papo-backend#55): a lista a gira aqui.
    val turn by produceState<ImageTurn?>(null, attachment.id, revealed && gate.open) {
        // Só com o download automático de fotos na rede de agora: com ele fechado, nada novo é baixado só para girar.
        if (!revealed || !gate.open) return@produceState
        value = try {
            session.thumbnailTurn(messageId, attachment)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null // sem saber, a miniatura fica como veio
        }
    }
    val shownTurn = turn.takeIf { original == null }
    val shownRatio = if (shownTurn?.swapsSides == true) 1f / ratio else ratio
    val isGif = thumbnailMayAnimate == true || ((thumbnail != null || blocked) && attachment.mimeType.equals("image/gif", ignoreCase = true))
    // A proporção vem dos metadados: a caixa já nasce do tamanho certo e a lista não pula ao carregar.
    Box(
        Modifier
            .widthIn(max = 280.dp)
            .heightIn(max = 320.dp)
            .aspectRatio(shownRatio)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable {
                when {
                    !revealed -> revealed = true
                    blocked -> gate.request()
                    else -> onOpen()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        when {
            !revealed -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(12.dp)) {
                Icon(Icons.Filled.VisibilityOff, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(Res.string.chat_sensitive),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            image != null -> TurnedImage(image, shownTurn, attachment.displayName)
            blocked -> AutoDownloadPlaceholder(attachment.sizeBytes)
            // Conferindo se já está no aparelho: o quadro fica vazio por um instante.
            thumbnailLoad == null && thumbnailCached == null -> Unit
            thumbnailLoad == PainterLoad.Loading -> LoadingImage()
            // Não veio: o quadro fica com o ícone, e o toque ainda abre a tela cheia, que tenta o original.
            else -> Icon(Icons.Filled.Image, contentDescription = attachment.displayName, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (isGif) GifBadge(Modifier.align(Alignment.BottomStart).padding(6.dp))
    }
}

/** O que a lista conseguiu do original de uma imagem sem miniatura. */
private sealed interface OriginalLoad {
    data object Loading : OriginalLoad

    class Ready(val image: PlatformImage) : OriginalLoad

    /** Não chegou ou não decodificou: o cartão de arquivo fica no lugar, com o download. */
    data object Failed : OriginalLoad
}

/**
 * Uma imagem que o servidor deixou sem miniatura (ver [imagePreview]). Com [ImagePreview.Original] o original vem do cache
 * cifrado da conta (ou do servidor) e aparece reduzido, como a miniatura; com [ImagePreview.OnTap] aparece só o quadro, ou a
 * miniatura que o app gerou quando o original foi aberto ([chat.papo.mobile.media.LocalThumbnails]), e o toque abre o visualizador. Se o original não chega ou o aparelho não o decodifica, fica o cartão de arquivo, que
 * baixa. Anexo sensível fica escondido até o toque, sem pedir nada, como em [ImageAttachment].
 */
@Composable
private fun OriginalImageAttachment(session: AccountSession, messageId: String, attachment: AttachmentDto, preview: ImagePreview, onOpen: () -> Unit) {
    val sensitive = moderationView(attachment.moderationStatus) == ModerationView.Sensitive
    var revealed by remember(attachment.id, sensitive) { mutableStateOf(!sensitive) }
    val platform = LocalPlatformUi.current
    val wanted = revealed && preview == ImagePreview.Original
    // Sem o download automático de fotos na rede de agora, só vem o original que já está no aparelho, até o toque.
    val gate = rememberAutoDownloadGate(AutoMedia.Photos, attachment.id)
    val cached = rememberCached(session, attachmentOriginalKey(attachment.id).takeIf { wanted && !gate.open })
    val fetches = wanted && (gate.open || cached == true)
    val blocked = wanted && !gate.open && cached == false
    // Grande demais para a conversa baixar: vale a miniatura que o app gerou quando o original foi aberto, relida a cada nova.
    val localMade by session.localThumbnails.made.collectAsStateWithLifecycle()
    val local = if (revealed && preview == ImagePreview.OnTap) localMade else null
    val load by produceState<OriginalLoad>(OriginalLoad.Loading, session.accountId, attachment.id, fetches, local) {
        if (local != null) {
            // Só o cache: nada vai à rede. Sem miniatura gerada fica o quadro, como antes.
            session.localThumbnails.get(attachment.id)
                ?.let { platform.decodeImage(it, THUMBNAIL_PX, animate = false) }
                ?.let { value = OriginalLoad.Ready(it) }
            return@produceState
        }
        if (!fetches) return@produceState
        value = try {
            session.media.get(attachmentOriginalKey(attachment.id)) {
                session.guardGone(messageId, attachment.id) { session.api.attachment(attachment.id) }
            }?.let { platform.decodeImage(it, THUMBNAIL_PX, animate = true, svg = isSvg(attachment)) }?.let { OriginalLoad.Ready(it) } ?: OriginalLoad.Failed
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            OriginalLoad.Failed
        }
    }
    val image = (load as? OriginalLoad.Ready)?.image
    DisposableEffect(image) { onDispose { image?.close() } }
    LifecycleStartEffect(image) {
        image?.start()
        onStopOrDispose { image?.stop() }
    }
    if (load == OriginalLoad.Failed) {
        FileAttachment(session, attachment)
        return
    }
    // Sem miniatura não há as medidas dela: a proporção vem do anexo, ou da imagem quando chega.
    val ratio = aspectOrNull(attachment.width, attachment.height) ?: image?.let { aspectOrNull(it.width, it.height) } ?: (4f / 3f)
    Box(
        Modifier
            .widthIn(max = 280.dp)
            .heightIn(max = 320.dp)
            .aspectRatio(ratio)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable {
                when {
                    !revealed -> revealed = true
                    blocked -> gate.request()
                    else -> onOpen()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        when {
            !revealed -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(12.dp)) {
                Icon(Icons.Filled.VisibilityOff, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(Res.string.chat_sensitive),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            image != null -> Image(image.rememberedPainter(), attachment.displayName, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            blocked -> AutoDownloadPlaceholder(attachment.sizeBytes)
            // Conferindo se o original já está no aparelho: o quadro fica vazio por um instante.
            wanted && !fetches && cached == null -> Unit
            // Só gira o que está vindo da rede; a imagem grande que só abre no toque fica com o ícone.
            fetches && load == OriginalLoad.Loading -> LoadingImage()
            else -> Icon(Icons.Filled.Image, contentDescription = attachment.displayName, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** O indicador de uma imagem da conversa que ainda está chegando, no centro do quadro dela. */
@Composable
private fun LoadingImage() {
    CircularProgressIndicator(
        strokeWidth = 2.5.dp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(28.dp),
    )
}

/** O selo **GIF** no canto da miniatura: um disco escuro com texto branco, legível sobre qualquer imagem nos dois temas. */
@Composable
private fun GifBadge(modifier: Modifier = Modifier) {
    Text(
        stringResource(Res.string.attachment_gif_badge),
        style = MaterialTheme.typography.labelSmall,
        color = Color.White,
        modifier = modifier.clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
internal fun FileAttachment(session: AccountSession, attachment: AttachmentDto) {
    // Na conversa, o progresso e o cancelar ficam no popup dela; o cartão só mostra que baixa.
    val download = rememberAttachmentDownload(session, attachment, LocalChatTransfers.current)
    Row(
        Modifier
            .widthIn(max = 320.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(enabled = !download.downloading, onClickLabel = stringResource(Res.string.msg_download), onClick = download::start)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.AutoMirrored.Filled.InsertDriveFile, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f, fill = false)) {
            Text(attachment.displayName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text(
                formatBytes(attachment.sizeBytes),
                style = MaterialTheme.typography.labelSmall,
                color = if (download.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        if (download.downloading) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        } else {
            Icon(Icons.Filled.Download, contentDescription = stringResource(Res.string.msg_download), modifier = Modifier.size(20.dp))
        }
    }
}

/**
 * Um vídeo anexado que o menu da mensagem oferece para baixar e compartilhar: de tipo `video/` que não é uma gravação de voz (o servidor
 * as fareja como vídeo, ver [isAudioAttachment]) e que a moderação não bloqueou.
 */
internal fun isSavableVideo(attachment: AttachmentDto): Boolean =
    attachment.isVideo &&
        !isAudioAttachment(attachment.mimeType, attachment.displayName) &&
        moderationView(attachment.moderationStatus) != ModerationView.Blocked

/**
 * [image] preenchendo a caixa, girada (e espelhada) por [turn]: com os lados trocados ela é medida com a largura e a altura da
 * caixa invertidas e então girada para dentro dela. Sem [turn], como sempre.
 */
@Composable
private fun TurnedImage(image: PlatformImage, turn: ImageTurn?, description: String) {
    if (turn == null) {
        Image(image.rememberedPainter(), description, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val size = if (turn.swapsSides) Modifier.requiredSize(maxHeight, maxWidth) else Modifier.fillMaxSize()
        Image(
            image.rememberedPainter(),
            description,
            size.graphicsLayer {
                rotationZ = turn.degrees.toFloat()
                if (turn.mirror) scaleX = -1f
            },
            contentScale = ContentScale.Crop,
        )
    }
}

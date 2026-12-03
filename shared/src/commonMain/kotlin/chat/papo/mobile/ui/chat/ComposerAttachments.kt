package chat.papo.mobile.ui.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import chat.papo.mobile.ui.components.PapoAnchoredCard
import chat.papo.mobile.chat.AttachmentProblem
import chat.papo.mobile.chat.MAX_ATTACHMENTS
import chat.papo.mobile.chat.MAX_ATTACHMENTS_TOTAL_MB
import chat.papo.mobile.chat.MAX_ATTACHMENT_MB
import chat.papo.mobile.chat.isGif
import chat.papo.mobile.chat.isImage
import chat.papo.mobile.chat.isVisualMedia
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.media.CameraItem
import chat.papo.mobile.media.CameraProblem
import chat.papo.mobile.media.CompressionState
import chat.papo.mobile.media.cameraItem
import chat.papo.mobile.media.carriesLocation
import chat.papo.mobile.media.compressible
import chat.papo.mobile.media.source
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.attach_badge_gif
import chat.papo.mobile.resources.attach_file
import chat.papo.mobile.resources.attach_camera
import chat.papo.mobile.resources.attach_camera_in_call
import chat.papo.mobile.resources.attach_embed
import chat.papo.mobile.resources.attach_location_removed
import chat.papo.mobile.resources.attach_photo_video
import chat.papo.mobile.resources.attach_preview_open
import chat.papo.mobile.resources.attach_problem_file_too_large
import chat.papo.mobile.resources.attach_problem_too_many
import chat.papo.mobile.resources.attach_problem_total_too_large
import chat.papo.mobile.resources.attach_spoiler_badge
import chat.papo.mobile.resources.attach_spoiler_mark
import chat.papo.mobile.resources.attach_spoiler_unmark
import chat.papo.mobile.resources.attach_unavailable
import chat.papo.mobile.resources.attach_video
import chat.papo.mobile.resources.attach_video_in_call
import chat.papo.mobile.resources.attach_voice
import chat.papo.mobile.resources.attach_voice_in_call
import chat.papo.mobile.resources.camera_problem_blocked
import chat.papo.mobile.resources.camera_problem_denied
import chat.papo.mobile.resources.camera_problem_failed
import chat.papo.mobile.resources.camera_problem_too_large
import chat.papo.mobile.resources.camera_problem_video_denied
import chat.papo.mobile.resources.camera_problem_video_failed
import chat.papo.mobile.resources.chat_attach
import chat.papo.mobile.resources.chat_remove_attachment
import chat.papo.mobile.ui.components.LocalPlatformUi
import chat.papo.mobile.ui.components.PlatformImage
import chat.papo.mobile.ui.components.formatBytes
import chat.papo.mobile.ui.components.rememberedPainter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

private val PREVIEW_SIZE = 72.dp

/** A chamada em curso está com a câmera do aparelho ligada: nesse caso o aplicativo de câmera não abre, e o item "Câmera" do clipe fica desligado. */
val LocalCameraInCall = staticCompositionLocalOf<StateFlow<Boolean>> { NO_CAMERA_IN_CALL }

private val NO_CAMERA_IN_CALL: StateFlow<Boolean> = MutableStateFlow(false)

/**
 * O clipe do compositor: abre um menu, em três grupos (o que já existe: galeria e arquivo; o que se cria na hora: câmera, vídeo e
 * áudio; e o embed), com a câmera (que tira uma foto no aplicativo de câmera do sistema e pede a câmera
 * na primeira vez; só aparece onde há câmera), o vídeo (o mesmo, gravando um vídeo que fica na galeria e é anexado de lá), a galeria de fotos e vídeos (que o sistema entrega sem pedir permissão
 * de armazenamento), o seletor de arquivos e, com [onRecordVoice], a gravação de um áudio (que pede o microfone). [freeSlots]
 * são as vagas que restam na mensagem, o teto do seletor de fotos; o que passar disso é recusado com aviso por quem recebe
 * os arquivos. Sem [voiceAvailable] (o microfone é de uma chamada) o item de gravar aparece desligado, e com [cameraInCall]
 * (a câmera é da chamada) o da câmera e o do vídeo também. [onCameraProblem] recebe o que impediu a foto ou o vídeo de chegar. Com [onEmbed] o menu
 * leva também ao editor de embed.
 */
@Composable
internal fun AttachButton(
    enabled: Boolean,
    freeSlots: Int,
    onFiles: (List<OutgoingFile>) -> Unit,
    onCameraProblem: (CameraProblem) -> Unit,
    onRecordVoice: (() -> Unit)? = null,
    voiceAvailable: Boolean = true,
    cameraInCall: Boolean = false,
    onEmbed: (() -> Unit)? = null,
) {
    val platform = LocalPlatformUi.current
    val pickMedia = platform.rememberMediaPicker(freeSlots, onFiles)
    val pickFile = platform.rememberFilePicker(onFiles)
    val takePhoto = platform.rememberCameraCapture(onPhoto = { onFiles(listOf(it)) }, onProblem = onCameraProblem)
    val camera = cameraItem(available = takePhoto != null, cameraInCall = cameraInCall)
    val recordVideo = platform.rememberVideoCapture(onVideo = { onFiles(listOf(it)) }, onProblem = onCameraProblem)
    val video = cameraItem(available = recordVideo != null, cameraInCall = cameraInCall)
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, enabled = enabled) {
            Icon(Icons.Filled.AttachFile, contentDescription = stringResource(Res.string.chat_attach))
        }
        PapoAnchoredCard(expanded = open, onDismissRequest = { open = false }) {
            // Do que já existe para o que se cria na hora, e por último o que se monta: galeria e arquivo; câmera, vídeo e áudio; embed.
            val cameraFree = camera == CameraItem.Enabled
            val videoFree = video == CameraItem.Enabled
            val actions = buildList {
                add(AttachAction(Icons.Filled.PhotoLibrary, stringResource(Res.string.attach_photo_video), AttachGroup.Existing, onClick = pickMedia))
                add(AttachAction(Icons.AutoMirrored.Filled.InsertDriveFile, stringResource(Res.string.attach_file), AttachGroup.Existing, onClick = pickFile))
                if (camera != CameraItem.Hidden) {
                    add(
                        AttachAction(
                            Icons.Filled.PhotoCamera, stringResource(Res.string.attach_camera), AttachGroup.Capture, cameraFree,
                            note = if (cameraFree) null else stringResource(Res.string.attach_camera_in_call),
                        ) { takePhoto?.invoke() },
                    )
                }
                if (video != CameraItem.Hidden) {
                    add(
                        AttachAction(
                            Icons.Filled.Videocam, stringResource(Res.string.attach_video), AttachGroup.Capture, videoFree,
                            note = if (videoFree) null else stringResource(Res.string.attach_video_in_call),
                        ) { recordVideo?.invoke() },
                    )
                }
                if (onRecordVoice != null) {
                    add(
                        AttachAction(
                            Icons.Filled.Mic, stringResource(Res.string.attach_voice), AttachGroup.Capture, voiceAvailable,
                            note = if (voiceAvailable) null else stringResource(Res.string.attach_voice_in_call),
                        ) { onRecordVoice() },
                    )
                }
                if (onEmbed != null) add(AttachAction(Icons.Filled.ViewAgenda, stringResource(Res.string.attach_embed), AttachGroup.Compose, onClick = onEmbed))
            }
            Column(Modifier.width(AttachMenuWidth).padding(horizontal = 8.dp, vertical = 8.dp)) {
                actions.forEachIndexed { index, action ->
                    // Um respiro a mais entre os grupos.
                    if (index > 0 && actions[index - 1].group != action.group) Spacer(Modifier.height(6.dp))
                    AttachTile(action, onPick = {
                        open = false
                        action.onClick()
                    })
                }
                // Por que um item está desligado: a câmera é da chamada (a da foto e a do vídeo dizem o mesmo, então só uma aparece) ou o microfone é.
                val notes = listOfNotNull(
                    actions.firstOrNull { it.group == AttachGroup.Capture && it.icon != Icons.Filled.Mic && it.note != null }?.note,
                    actions.firstOrNull { it.icon == Icons.Filled.Mic }?.note,
                )
                for (note in notes) {
                    Text(
                        note,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 6.dp),
                    )
                }
            }
        }
    }
}

/** A largura do menu do clipe: uma coluna de itens, cada um com o ícone e o nome ao lado. */
private val AttachMenuWidth = 232.dp

/** O que um item do clipe agrupa: o que já existe, o que se cria na hora e o que se monta; cada grupo tem a sua cor. */
private enum class AttachGroup { Existing, Capture, Compose }

/** Um item do clipe: o ícone, o nome, o grupo, se está ligado e, desligado, por quê ([note]). */
private class AttachAction(
    val icon: ImageVector,
    val label: String,
    val group: AttachGroup,
    val enabled: Boolean = true,
    val note: String? = null,
    val onClick: () -> Unit,
)

/** Um item do clipe: o ícone num círculo da cor do grupo e o nome ao lado. Desligado, fica apagado e não responde ao toque. */
@Composable
private fun AttachTile(action: AttachAction, onPick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val (container, content) = when (action.group) {
        AttachGroup.Existing -> scheme.primaryContainer to scheme.onPrimaryContainer
        AttachGroup.Capture -> scheme.secondaryContainer to scheme.onSecondaryContainer
        AttachGroup.Compose -> scheme.tertiaryContainer to scheme.onTertiaryContainer
    }
    val fade = if (action.enabled) 1f else 0.38f
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = action.enabled, role = Role.Button, onClick = onPick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(38.dp).background(container.copy(alpha = fade), CircleShape), contentAlignment = Alignment.Center) {
            Icon(action.icon, contentDescription = null, tint = content.copy(alpha = fade), modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(
            action.label,
            style = MaterialTheme.typography.bodyLarge,
            color = scheme.onSurface.copy(alpha = fade),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Os arquivos escolhidos e ainda não enviados, numa fileira que rola: prévia de 72 dp para foto e vídeo, nome e tamanho
 * para o resto. Tocar na prévia de uma imagem chama [onOpen], que a mostra inteira. A de um vídeo traz um selo com o tamanho e
 * abre o que [compression] faz com ele, e acima da fileira fica o que vale para todos ([CompressionHeader]); [compressions] diz em que
 * ponto está cada um. Cada arquivo leva o olho que o marca como spoiler ([spoilers] são os marcados, [onToggleSpoiler] liga e
 * desliga): marcado, a prévia escurece e o cartão mostra "Spoiler".
 */
@Composable
internal fun AttachmentTray(
    files: List<OutgoingFile>,
    compressions: Map<OutgoingFile, CompressionState>,
    compression: CompressionActions,
    onRemove: (OutgoingFile) -> Unit,
    onOpen: (OutgoingFile) -> Unit,
    spoilers: Set<OutgoingFile>,
    onToggleSpoiler: (OutgoingFile) -> Unit,
) {
    if (files.isEmpty()) return
    CompressionHeader(files, compressions, compression)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        files.forEach { file ->
            // O vídeo comprimido continua no cartão do original, com a mesma prévia.
            key(file.source) {
                if (file.isVisualMedia() && !file.unavailable) {
                    PictureCard(
                        file, compressions[file], compression, file in spoilers,
                        onRemove = { onRemove(file) }, onOpen = { onOpen(file) }, onToggleSpoiler = { onToggleSpoiler(file) },
                    )
                } else {
                    FileCard(file, file in spoilers, onRemove = { onRemove(file) }, onToggleSpoiler = { onToggleSpoiler(file) })
                }
            }
        }
    }
}

/** Por que o último lote de arquivos escolhidos não entrou por inteiro, para o aviso da conversa. */
@Composable
internal fun AttachmentProblem.text(): String = when (this) {
    AttachmentProblem.TooMany -> stringResource(Res.string.attach_problem_too_many, MAX_ATTACHMENTS.toString())
    is AttachmentProblem.FileTooLarge -> stringResource(Res.string.attach_problem_file_too_large, name, MAX_ATTACHMENT_MB.toString())
    AttachmentProblem.TotalTooLarge -> stringResource(Res.string.attach_problem_total_too_large, MAX_ATTACHMENTS_TOTAL_MB.toString())
    is AttachmentProblem.Camera -> stringResource(
        when (problem) {
            CameraProblem.Denied -> Res.string.camera_problem_denied
            CameraProblem.Blocked -> Res.string.camera_problem_blocked
            CameraProblem.TooLarge -> Res.string.camera_problem_too_large
            CameraProblem.Failed -> Res.string.camera_problem_failed
            CameraProblem.VideoDenied -> Res.string.camera_problem_video_denied
            CameraProblem.VideoFailed -> Res.string.camera_problem_video_failed
        },
    )
}

/** Foto ou vídeo: a prévia reduzida, com o selo GIF e o ✕ por cima, e, quando a foto traz a localização, o aviso ao lado. */
@Composable
private fun PictureCard(
    file: OutgoingFile,
    compressionState: CompressionState?,
    compression: CompressionActions,
    spoiler: Boolean,
    onRemove: () -> Unit,
    onOpen: () -> Unit,
    onToggleSpoiler: () -> Unit,
) {
    val previewPx = with(LocalDensity.current) { PREVIEW_SIZE.roundToPx() }
    val image by rememberPreview(file.source, previewPx)
    val hasLocation by produceState(false, file) { value = withContext(Dispatchers.Default) { file.carriesLocation() } }
    Row(Modifier.height(PREVIEW_SIZE).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        // O ✕ está dentro da caixa e recebe o toque antes dela: tocar no resto mostra a imagem inteira ou abre a compressão do vídeo.
        val openLabel = stringResource(Res.string.attach_preview_open)
        val open = if (file.isImage()) Modifier.clickable(role = Role.Button, onClickLabel = openLabel, onClick = onOpen) else Modifier
        Box(Modifier.size(PREVIEW_SIZE).then(open)) {
            val picture = image
            if (picture != null) {
                Image(picture.rememberedPainter(), contentDescription = file.name, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Icon(
                    if (file.mimeType.startsWith("video/", ignoreCase = true)) Icons.Filled.Videocam else Icons.Filled.Image,
                    contentDescription = file.name,
                    modifier = Modifier.align(Alignment.Center),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // Marcada como spoiler, a prévia escurece e diz o porquê; o olho fica sempre à vista para desmarcar.
            if (spoiler) {
                Box(Modifier.matchParentSize().background(PreviewScrim))
                SpoilerBadge(Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp))
            }
            if (file.isGif()) GifBadge(Modifier.align(Alignment.BottomStart).padding(4.dp))
            if (file.compressible) VideoCompressionOverlay(file, compressionState, compression, Modifier.matchParentSize())
            SpoilerButton(spoiler, onToggleSpoiler, Modifier.align(Alignment.TopStart).padding(4.dp))
            RemoveButton(onRemove, Modifier.align(Alignment.TopEnd).padding(4.dp))
        }
        if (hasLocation) {
            Column(Modifier.width(112.dp).fillMaxHeight().padding(horizontal = 8.dp), verticalArrangement = Arrangement.Center) {
                Icon(Icons.Filled.LocationOn, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                Text(stringResource(Res.string.attach_location_removed), style = MaterialTheme.typography.labelSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Qualquer outro arquivo, ou o que o provedor já perdeu: nome e tamanho (ou o aviso de que ficou indisponível) e o ✕. */
@Composable
private fun FileCard(file: OutgoingFile, spoiler: Boolean, onRemove: () -> Unit, onToggleSpoiler: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.clip(RoundedCornerShape(10.dp)).background(if (spoiler) scheme.primaryContainer else scheme.surfaceContainerHigh).padding(start = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(140.dp)) {
            Text(file.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            if (file.unavailable) {
                Text(stringResource(Res.string.attach_unavailable), style = MaterialTheme.typography.labelSmall, color = scheme.error)
            } else if (spoiler) {
                Text(
                    stringResource(Res.string.attach_spoiler_badge),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = scheme.onPrimaryContainer,
                )
            } else {
                file.size?.let {
                    Text(formatBytes(it), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                }
            }
        }
        // Um arquivo que o provedor perdeu não vai: marcá-lo não serve.
        if (!file.unavailable) {
            IconButton(onClick = onToggleSpoiler) {
                Icon(
                    if (spoiler) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = stringResource(if (spoiler) Res.string.attach_spoiler_unmark else Res.string.attach_spoiler_mark),
                    modifier = Modifier.size(18.dp),
                    tint = if (spoiler) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                )
            }
        }
        IconButton(onClick = onRemove) {
            Icon(Icons.Filled.Close, stringResource(Res.string.chat_remove_attachment), Modifier.size(16.dp))
        }
    }
}

@Composable
private fun GifBadge(modifier: Modifier) {
    Text(
        stringResource(Res.string.attach_badge_gif),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = Color.White,
        modifier = modifier.clip(RoundedCornerShape(4.dp)).background(PreviewScrim).padding(horizontal = 4.dp, vertical = 1.dp),
    )
}

/** O ✕ fica sobre a foto, que pode ter qualquer cor: fundo escuro e ícone branco valem nos dois temas. */
@Composable
private fun RemoveButton(onClick: () -> Unit, modifier: Modifier) {
    val label = stringResource(Res.string.chat_remove_attachment)
    Box(
        modifier.size(28.dp).clip(CircleShape).background(PreviewScrim).clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.Close, contentDescription = label, modifier = Modifier.size(16.dp), tint = Color.White)
    }
}

/**
 * O olho de uma prévia: desligado, o de olho aberto sobre o fundo escuro; ligado (o arquivo vai como spoiler), o de olho cortado
 * na cor de destaque do tema, que se vê sobre qualquer foto. O fundo escuro e o ícone branco valem nos dois temas, como em [RemoveButton].
 */
@Composable
private fun SpoilerButton(on: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val label = stringResource(if (on) Res.string.attach_spoiler_unmark else Res.string.attach_spoiler_mark)
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(if (on) scheme.primary else PreviewScrim)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (on) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
            contentDescription = label,
            modifier = Modifier.size(16.dp),
            tint = if (on) scheme.onPrimary else Color.White,
        )
    }
}

/** O selo "Spoiler" na prévia de um arquivo marcado: texto branco sobre o fundo escuro, legível sobre qualquer foto. */
@Composable
private fun SpoilerBadge(modifier: Modifier) {
    Text(
        stringResource(Res.string.attach_spoiler_badge),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = Color.White,
        modifier = modifier.clip(RoundedCornerShape(4.dp)).background(PreviewScrim).padding(horizontal = 4.dp, vertical = 1.dp),
    )
}

/** O fundo do que fica por cima de uma prévia, que pode ter qualquer cor. */
internal val PreviewScrim = Color.Black.copy(alpha = 0.55f)

/** A prévia de [file] em [px]; esta função é a dona da imagem e a fecha ao trocar ou sair da composição. */
@Composable
internal fun rememberPreview(file: OutgoingFile, px: Int): State<PlatformImage?> {
    val image = produceState<PlatformImage?>(null, file, px) {
        value = try {
            file.preview(px)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null // sem prévia: o cartão mostra o ícone do tipo
        }
    }
    val current = image.value
    DisposableEffect(current) { onDispose { current?.close() } }
    return image
}

package chat.papo.mobile.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import chat.papo.mobile.chat.AttachmentProblem
import chat.papo.mobile.chat.MAX_ATTACHMENTS_TOTAL_MB
import chat.papo.mobile.chat.MAX_ATTACHMENT_MB
import chat.papo.mobile.chat.checkLimits
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.media.CompressionFailure
import chat.papo.mobile.media.CompressionState
import chat.papo.mobile.media.CompressionTarget
import chat.papo.mobile.media.VideoInfo
import chat.papo.mobile.media.compressible
import chat.papo.mobile.media.percent
import chat.papo.mobile.media.planCompression
import chat.papo.mobile.media.shrinksTo
import chat.papo.mobile.media.source
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.attach_compress
import chat.papo.mobile.resources.attach_compress_all
import chat.papo.mobile.resources.attach_compress_all_note
import chat.papo.mobile.resources.attach_compress_all_smaller
import chat.papo.mobile.resources.attach_compress_all_title
import chat.papo.mobile.resources.attach_compress_cancel
import chat.papo.mobile.resources.attach_compress_cancel_all
import chat.papo.mobile.resources.attach_compress_failed
import chat.papo.mobile.resources.attach_compress_failed_fit
import chat.papo.mobile.resources.attach_compress_failed_memory
import chat.papo.mobile.resources.attach_compress_in_call
import chat.papo.mobile.resources.attach_compress_needed_file
import chat.papo.mobile.resources.attach_compress_needed_total
import chat.papo.mobile.resources.attach_compress_option
import chat.papo.mobile.resources.attach_compress_restore
import chat.papo.mobile.resources.attach_compress_running
import chat.papo.mobile.resources.attach_compress_sizes
import chat.papo.mobile.resources.attach_compress_smaller
import chat.papo.mobile.resources.attach_compress_title
import chat.papo.mobile.resources.attach_compress_too_long
import chat.papo.mobile.resources.attach_compress_waiting
import chat.papo.mobile.ui.components.PapoAnchoredCard
import chat.papo.mobile.ui.components.formatBytes
import org.jetbrains.compose.resources.stringResource

/** O que a bandeja de anexos pode fazer com os vídeos. Com [inCall] não se começa uma compressão: o codificador é da chamada. */
internal class CompressionActions(
    val inCall: Boolean,
    val compress: (List<OutgoingFile>, CompressionTarget) -> Unit,
    val cancel: (OutgoingFile) -> Unit,
    val cancelAll: () -> Unit,
    val restore: (OutgoingFile) -> Unit,
)

private val CompressionMenuWidth = 248.dp

private const val DISABLED_ALPHA = 0.38f

/**
 * O que fica acima da fileira de anexos: com dois vídeos ou mais, **Comprimir todos** (ou **Cancelar todas**, enquanto algum é
 * comprimido), e, se os arquivos passam dos limites de uma mensagem, por que ela ainda não pode ser enviada.
 */
@Composable
internal fun CompressionHeader(
    files: List<OutgoingFile>,
    compressions: Map<OutgoingFile, CompressionState>,
    actions: CompressionActions,
) {
    val videos = files.filter { it.compressible }
    if (videos.isEmpty()) return
    val problem = remember(files) { checkLimits(files) }
    val running = compressions.values.any { it !is CompressionState.Failed }
    if (videos.size > 1) {
        var open by remember { mutableStateOf(false) }
        Box(Modifier.padding(horizontal = 4.dp)) {
            if (running) {
                HeaderButton(stringResource(Res.string.attach_compress_cancel_all), enabled = true, onClick = actions.cancelAll)
            } else {
                HeaderButton(stringResource(Res.string.attach_compress_all), enabled = !actions.inCall) { open = true }
                PapoAnchoredCard(expanded = open, onDismissRequest = { open = false }) {
                    CompressionMenu(
                        title = stringResource(Res.string.attach_compress_all_title),
                        note = stringResource(Res.string.attach_compress_all_note),
                        refusal = { target ->
                            if (videos.any { it.shrinksTo(target) }) null else stringResource(Res.string.attach_compress_all_smaller)
                        },
                        onPick = { target ->
                            open = false
                            actions.compress(videos, target)
                        },
                    )
                }
            }
        }
    }
    val warning = when (problem) {
        is AttachmentProblem.FileTooLarge ->
            stringResource(Res.string.attach_compress_needed_file, problem.name, MAX_ATTACHMENT_MB.toString())
        AttachmentProblem.TotalTooLarge -> stringResource(Res.string.attach_compress_needed_total, MAX_ATTACHMENTS_TOTAL_MB.toString())
        else -> null
    }
    if (warning != null) {
        Text(
            warning,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp),
        )
    }
}

@Composable
private fun HeaderButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled) {
        Icon(Icons.Filled.Compress, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label)
    }
}

/**
 * O lado direito do cartão de um vídeo: o tamanho (e o de antes, se ele foi comprimido) e **Comprimir**, que abre as opções.
 * Enquanto ele espera ou é comprimido, o progresso; aí o toque cancela.
 */
@Composable
internal fun VideoCompressionPane(file: OutgoingFile, state: CompressionState?, actions: CompressionActions, minHeight: Dp) {
    var open by remember { mutableStateOf(false) }
    val busy = state is CompressionState.Waiting || state is CompressionState.Running
    val enabled = busy || !actions.inCall
    val label = stringResource(if (busy) Res.string.attach_compress_cancel else Res.string.attach_compress)
    Box {
        Column(
            Modifier
                .width(148.dp)
                .heightIn(min = minHeight)
                .clickable(enabled = enabled, role = Role.Button, onClickLabel = label) { if (busy) actions.cancel(file) else open = true }
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        ) {
            when (state) {
                is CompressionState.Waiting -> BusyLine(stringResource(Res.string.attach_compress_waiting), label)
                is CompressionState.Running -> {
                    BusyLine(stringResource(Res.string.attach_compress_running, state.percent()), label)
                    LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
                }
                is CompressionState.Failed -> {
                    PaneText(state.failure.text(), MaterialTheme.colorScheme.error, maxLines = 2)
                    CompressLabel(enabled)
                }
                null -> {
                    PaneText(sizes(file), MaterialTheme.colorScheme.onSurfaceVariant)
                    if (enabled) CompressLabel(true) else PaneText(stringResource(Res.string.attach_compress_in_call), MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        PapoAnchoredCard(expanded = open && !busy, onDismissRequest = { open = false }) {
            val source = file.source
            // Enquanto a duração não é lida, e se ela não puder ser, vale só o tamanho: a compressão diz se não couber.
            val info by produceState<VideoInfo?>(null, source) { value = source.video?.probe() }
            CompressionMenu(
                title = stringResource(Res.string.attach_compress_title),
                note = null,
                refusal = { target ->
                    val known = info
                    when {
                        !file.shrinksTo(target) -> stringResource(Res.string.attach_compress_smaller)
                        known != null && planCompression(known, target) == null -> stringResource(Res.string.attach_compress_too_long)
                        else -> null
                    }
                },
                restore = file.original?.let { original ->
                    {
                        MenuRow(stringResource(Res.string.attach_compress_restore, formatBytes(original.size ?: 0L)), refusal = null) {
                            open = false
                            actions.restore(file)
                        }
                    }
                },
                onPick = { target ->
                    open = false
                    actions.compress(listOf(file), target)
                },
            )
        }
    }
}

@Composable
private fun sizes(file: OutgoingFile): String {
    val size = formatBytes(file.size ?: 0L)
    val before = file.original?.size ?: return size
    return stringResource(Res.string.attach_compress_sizes, formatBytes(before), size)
}

@Composable
private fun CompressionFailure.text(): String = stringResource(
    when (this) {
        CompressionFailure.Unsupported -> Res.string.attach_compress_failed
        CompressionFailure.DoesNotFit -> Res.string.attach_compress_failed_fit
        CompressionFailure.NoMemory -> Res.string.attach_compress_failed_memory
    },
)

@Composable
private fun PaneText(text: String, color: Color, maxLines: Int = 1) =
    Text(text, style = MaterialTheme.typography.labelSmall, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis)

@Composable
private fun CompressLabel(enabled: Boolean) {
    val color = MaterialTheme.colorScheme.primary.copy(alpha = if (enabled) 1f else DISABLED_ALPHA)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Compress, contentDescription = null, modifier = Modifier.size(16.dp), tint = color)
        Spacer(Modifier.width(6.dp))
        Text(stringResource(Res.string.attach_compress), style = MaterialTheme.typography.labelLarge, color = color, maxLines = 1)
    }
}

@Composable
private fun BusyLine(text: String, cancelLabel: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(Icons.Filled.Close, contentDescription = cancelLabel, modifier = Modifier.size(16.dp))
    }
}

/** Os tamanhos, um por linha. [refusal] diz por que um deles não vale, e a linha fica desligada com o motivo ao lado. */
@Composable
private fun CompressionMenu(
    title: String,
    note: String?,
    refusal: @Composable (CompressionTarget) -> String?,
    onPick: (CompressionTarget) -> Unit,
    restore: (@Composable () -> Unit)? = null,
) {
    Column(Modifier.width(CompressionMenuWidth).verticalScroll(rememberScrollState()).padding(8.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 4.dp).semantics { heading() },
        )
        if (note != null) {
            Text(
                note,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 4.dp),
            )
        }
        for (target in CompressionTarget.entries) {
            MenuRow(stringResource(Res.string.attach_compress_option, target.megabytes), refusal(target)) { onPick(target) }
        }
        restore?.invoke()
    }
}

@Composable
private fun MenuRow(label: String, refusal: String?, onClick: () -> Unit) {
    val alpha = if (refusal == null) 1f else DISABLED_ALPHA
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = refusal == null, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
            modifier = Modifier.weight(1f),
        )
        if (refusal != null) {
            Text(
                refusal,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

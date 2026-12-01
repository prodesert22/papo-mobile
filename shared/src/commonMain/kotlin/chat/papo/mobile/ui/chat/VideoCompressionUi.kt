package chat.papo.mobile.ui.chat

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
 * comprimido); por que uma compressão falhou (o selo vermelho diz qual vídeo); e, se os arquivos passam dos limites de uma
 * mensagem, por que ela ainda não pode ser enviada.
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
        Box(Modifier.padding(start = 6.dp, end = 6.dp, top = 4.dp)) {
            if (running) {
                HeaderButton(stringResource(Res.string.attach_compress_cancel_all), Icons.Filled.Stop, enabled = true, onClick = actions.cancelAll)
            } else {
                HeaderButton(stringResource(Res.string.attach_compress_all), Icons.Filled.Compress, enabled = !actions.inCall) { open = true }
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
    val failures = compressions.values.filterIsInstance<CompressionState.Failed>().map { it.failure }.distinct()
    for (text in failures.map { it.text() } + listOfNotNull(warning)) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 4.dp),
        )
    }
}

/** Um botão discreto: letras pequenas e cor neutra. A área de toque é a mínima do sistema, maior que o desenho. */
@Composable
private fun HeaderButton(label: String, icon: ImageVector, enabled: Boolean, onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else DISABLED_ALPHA)
    Row(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = color)
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = color)
    }
}

/**
 * Por cima da prévia de um vídeo: um selo pequeno com o tamanho, e a prévia inteira abre as opções da compressão. Comprimido, o
 * selo leva um ✓ e o tamanho novo (o de antes está no menu); se falhou, fica na cor de erro. Enquanto o vídeo espera ou é
 * comprimido, a prévia escurece com o progresso, e o toque cancela.
 */
@Composable
internal fun VideoCompressionOverlay(file: OutgoingFile, state: CompressionState?, actions: CompressionActions, modifier: Modifier) {
    var open by remember { mutableStateOf(false) }
    val busy = state is CompressionState.Waiting || state is CompressionState.Running
    val label = stringResource(if (busy) Res.string.attach_compress_cancel else Res.string.attach_compress)
    val status = when (state) {
        is CompressionState.Waiting -> stringResource(Res.string.attach_compress_waiting)
        is CompressionState.Running -> stringResource(Res.string.attach_compress_running, state.percent())
        is CompressionState.Failed -> state.failure.text()
        null -> null
    }
    Box(
        modifier
            .clickable(role = Role.Button, onClickLabel = label) { if (busy) actions.cancel(file) else open = true }
            .semantics { if (status != null) stateDescription = status },
    ) {
        if (busy) {
            Box(Modifier.matchParentSize().background(PreviewScrim))
            if (state is CompressionState.Running) {
                CircularProgressIndicator(
                    progress = { state.progress },
                    modifier = Modifier.align(Alignment.Center).size(26.dp),
                    color = Color.White,
                    trackColor = Color.White.copy(alpha = 0.3f),
                    strokeWidth = 2.5.dp,
                )
            }
            Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.align(Alignment.Center).size(14.dp), tint = Color.White)
        }
        val badge = Modifier.align(Alignment.BottomStart).padding(3.dp)
        val size = formatBytes(file.size ?: 0L)
        when (state) {
            is CompressionState.Waiting -> SizeBadge(stringResource(Res.string.attach_compress_waiting), icon = null, badge)
            is CompressionState.Running -> SizeBadge("${state.percent()}%", icon = null, badge)
            is CompressionState.Failed -> SizeBadge(size, Icons.Filled.ErrorOutline, badge, error = true)
            null -> SizeBadge(size, if (file.original != null) Icons.Filled.Check else Icons.Filled.Compress, badge)
        }
        PapoAnchoredCard(expanded = open && !busy, onDismissRequest = { open = false }) {
            VideoCompressionMenu(file, state, actions, close = { open = false })
        }
    }
}

/** O selo sobre a prévia: letras miúdas, para "115.5 MB" caber na largura dela. */
@Composable
private fun SizeBadge(text: String, icon: ImageVector?, modifier: Modifier, error: Boolean = false) {
    val background = if (error) MaterialTheme.colorScheme.error else PreviewScrim
    val color = if (error) MaterialTheme.colorScheme.onError else Color.White
    Row(
        modifier.clip(RoundedCornerShape(6.dp)).background(background).padding(horizontal = 4.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.size(10.dp), tint = color)
        Text(
            text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 14.sp, letterSpacing = 0.sp),
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** As opções de um vídeo. Numa chamada elas ficam desligadas, mas ainda dá para voltar ao original. */
@Composable
private fun VideoCompressionMenu(file: OutgoingFile, state: CompressionState?, actions: CompressionActions, close: () -> Unit) {
    val source = file.source
    // Enquanto a duração não é lida, e se ela não puder ser, vale só o tamanho: a compressão diz se não couber.
    val info by produceState<VideoInfo?>(null, source) { value = source.video?.probe() }
    val failure = (state as? CompressionState.Failed)?.failure
    CompressionMenu(
        title = stringResource(Res.string.attach_compress_title),
        note = when {
            actions.inCall -> stringResource(Res.string.attach_compress_in_call)
            failure != null -> failure.text()
            else -> file.original?.size?.let { before ->
                stringResource(Res.string.attach_compress_sizes, formatBytes(before), formatBytes(file.size ?: 0L))
            }
        },
        refusal = { target ->
            val known = info
            when {
                !file.shrinksTo(target) -> stringResource(Res.string.attach_compress_smaller)
                known != null && planCompression(known, target) == null -> stringResource(Res.string.attach_compress_too_long)
                actions.inCall -> "" // o motivo já está acima das opções
                else -> null
            }
        },
        restore = file.original?.let { original ->
            {
                MenuRow(stringResource(Res.string.attach_compress_restore, formatBytes(original.size ?: 0L)), refusal = null) {
                    close()
                    actions.restore(file)
                }
            }
        },
        onPick = { target ->
            close()
            actions.compress(listOf(file), target)
        },
    )
}

@Composable
private fun CompressionFailure.text(): String = stringResource(
    when (this) {
        CompressionFailure.Unsupported -> Res.string.attach_compress_failed
        CompressionFailure.DoesNotFit -> Res.string.attach_compress_failed_fit
        CompressionFailure.NoMemory -> Res.string.attach_compress_failed_memory
    },
)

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

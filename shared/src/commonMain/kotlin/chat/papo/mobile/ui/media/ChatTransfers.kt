package chat.papo.mobile.ui.media

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.action_cancel
import chat.papo.mobile.resources.transfer_cancelled
import chat.papo.mobile.resources.transfer_downloading
import chat.papo.mobile.resources.viewer_download_progress
import chat.papo.mobile.ui.components.formatBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Um arquivo que a conversa está baixando: [fileName] para o popup e quanto já chegou ([progress]). */
@Stable
internal class ChatTransfer(val key: String, val fileName: String, internal val onCancelled: () -> Unit) {
    /** Quanto do arquivo já chegou, quando o tamanho é conhecido; null antes do primeiro aviso ou sem tamanho. */
    var progress: TransferProgress? by mutableStateOf(null)
        private set

    internal var job: Job? = null

    /** Pode vir de outra thread (a do motor HTTP); só muda o que se vê a cada ponto percentual inteiro, ou no fim. */
    internal fun report(received: Long, total: Long?) {
        if (total == null || total <= 0L) return
        val next = TransferProgress(received.coerceIn(0L, total), total)
        val shown = progress
        if (shown == null || next.received == total || next.percent > shown.percent) progress = next
    }
}

/**
 * Os downloads que a conversa faz a pedido de quem usa (o **Baixar** de um arquivo ou áudio, o **Baixar vídeo** e o
 * **Compartilhar vídeo** do menu da mensagem). Rodam em [scope], o da tela: continuam se o cartão rolar para fora, e acabam
 * se a conversa fechar. O popup ([TransferPopup]) mostra o mais recente em andamento, com a barra e o botão de cancelar; o
 * resultado vira um aviso por [onNotice]. O mesmo arquivo ([ChatTransfer.key]) não começa duas vezes ao mesmo tempo.
 */
@Stable
internal class ChatTransfers(private val scope: CoroutineScope, private val onNotice: (StringResource) -> Unit) {
    private val running = mutableStateListOf<ChatTransfer>()

    /** O que o popup mostra: o download mais recente que ainda não acabou. */
    val shown: ChatTransfer? get() = running.lastOrNull()

    fun isRunning(key: String): Boolean = running.any { it.key == key }

    /**
     * Baixa [fileName] com [run], que recebe por onde avisar quanto chegou e devolve se deu certo. Depois avisa [done] (se não for
     * nulo) ou [failed], e chama [onFinished]; cancelar só avisa que foi cancelado. Qualquer falha de [run] conta como não ter
     * dado certo.
     */
    fun start(
        key: String,
        fileName: String,
        done: StringResource?,
        failed: StringResource,
        onFinished: (ok: Boolean) -> Unit = {},
        run: suspend (onProgress: (received: Long, total: Long?) -> Unit) -> Boolean,
    ) {
        if (isRunning(key)) return
        lateinit var transfer: ChatTransfer
        transfer = ChatTransfer(key, fileName) {
            running.remove(transfer)
            onNotice(Res.string.transfer_cancelled)
        }
        running += transfer
        transfer.job = scope.launch {
            val ok = try {
                run(transfer::report)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                false
            } finally {
                running.remove(transfer)
            }
            onFinished(ok)
            if (ok) done?.let(onNotice) else onNotice(failed)
        }
    }

    /** Interrompe [transfer]: o pedido é cancelado e nada é gravado, porque o arquivo só vai para o destino depois de chegar inteiro. */
    fun cancel(transfer: ChatTransfer) {
        val job = transfer.job ?: return
        if (!job.isActive) return
        job.cancel()
        transfer.onCancelled()
    }
}

/** Os downloads da conversa aberta, para os cartões de arquivo e de áudio; nulo fora de uma conversa. */
internal val LocalChatTransfers = compositionLocalOf<ChatTransfers?> { null }

/**
 * O popup do download em andamento, flutuando sobre o pé da conversa: o nome do arquivo, a barra horizontal (cheia até onde o
 * arquivo chegou, ou correndo enquanto não se sabe o tamanho), "12,3 MB de 33,1 MB" e **Cancelar**.
 */
@Composable
internal fun TransferPopup(transfers: ChatTransfers, modifier: Modifier = Modifier) {
    val transfer = transfers.shown ?: return
    val progress = transfer.progress
    Surface(
        modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 6.dp,
        tonalElevation = 2.dp,
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(Res.string.transfer_downloading, transfer.fileName),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { transfers.cancel(transfer) }) { Text(stringResource(Res.string.action_cancel)) }
            }
            Column(Modifier.padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (progress != null) {
                    LinearProgressIndicator(progress = { progress.fraction }, modifier = Modifier.fillMaxWidth())
                    Text(
                        stringResource(Res.string.viewer_download_progress, formatBytes(progress.received), formatBytes(progress.total)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }
    }
}

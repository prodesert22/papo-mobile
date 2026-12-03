package chat.papo.mobile.ui.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.video_download_failed
import chat.papo.mobile.resources.viewer_saved
import chat.papo.mobile.ui.components.LocalPlatformUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Baixar um anexo para a pasta Downloads: [downloading] enquanto o arquivo vem e é gravado, [failed] se
 * a última tentativa não gravou. [save] devolve se gravou; qualquer outra falha também conta como não gravou.
 * É o caminho do cartão de arquivo, que o cartão e o visualizador de vídeo repetem.
 *
 * Com [transfers] (numa conversa), o download é dela: o popup mostra o progresso com o botão de cancelar, e o resultado vira o
 * aviso da conversa. Sem ele (o visualizador de vídeo, uma janela por cima da conversa), o próprio botão mostra que baixa.
 */
@Stable
class AttachmentDownload internal constructor(
    private val scope: CoroutineScope,
    private val transfers: ChatTransfers?,
    private val key: String,
    private val fileName: String,
    private val save: suspend (onProgress: (received: Long, total: Long?) -> Unit) -> Boolean,
) {
    constructor(scope: CoroutineScope, save: suspend () -> Boolean) : this(scope, null, "", "", { save() })

    private var ownDownloading by mutableStateOf(false)

    val downloading: Boolean get() = transfers?.isRunning(key) ?: ownDownloading

    var failed by mutableStateOf(false)
        private set

    /** Começa a baixar; não faz nada se já está baixando. */
    fun start() {
        if (downloading) return
        failed = false
        if (transfers != null) {
            transfers.start(key, fileName, done = Res.string.viewer_saved, failed = Res.string.video_download_failed, onFinished = { ok -> failed = !ok }, run = save)
            return
        }
        ownDownloading = true
        scope.launch {
            try {
                failed = !saved()
            } finally {
                ownDownloading = false
            }
        }
    }

    private suspend fun saved(): Boolean = try {
        save { _, _ -> }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        // Qualquer falha (rede, destino cheio, memória) aparece como falha, não como queda do app.
        false
    }
}

/**
 * O [AttachmentDownload] de [attachment], da sessão que é dona dele; some quando a tela sai. Com [transfers] o download vai
 * para o popup da conversa ([ChatTransfers]).
 */
@Composable
internal fun rememberAttachmentDownload(session: AccountSession, attachment: AttachmentDto, transfers: ChatTransfers? = null): AttachmentDownload {
    val platform = LocalPlatformUi.current
    val scope = rememberCoroutineScope()
    return remember(session, attachment.id, transfers) {
        AttachmentDownload(scope, transfers, "attachment:${session.accountId}:${attachment.id}", attachment.displayName) { onProgress ->
            streamToDownloads(platform, session, attachment, onProgress)
        }
    }
}

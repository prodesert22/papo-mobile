package chat.papo.mobile.platform

import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.data.api.EmbedDto
import chat.papo.mobile.media.attachmentOriginalKey
import chat.papo.mobile.media.embedImageKey
import chat.papo.mobile.media.fetchEmbedImage
import chat.papo.mobile.media.guardGone
import chat.papo.mobile.ui.media.withKnownSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import platform.Foundation.NSData

/** Um download que a tela pode cancelar. Cancelado, nenhum aviso volta: quem cancelou já sabe. */
class MediaFetch internal constructor(private val job: Job) {
    fun cancel() = job.cancel()
}

/**
 * Os downloads que a conversa faz a pedido de quem usa (um anexo, a imagem de um embed), com o andamento e o cancelamento
 * que as telas mostram. Passam pelo cache cifrado da conta e pelo `PapoClient` dela (regras 4 e 5): o que já está no aparelho
 * volta sem rede e sem andamento. Cada tela de conversa tem o seu e o fecha ao sair ([close]), o que cancela o que ficou
 * em curso (regra 7). Os avisos chegam na thread principal.
 */
class MediaFetcher(private val session: AccountSession) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /**
     * Baixa o anexo [attachment] da mensagem [messageId]. [onProgress] recebe quantos bytes já chegaram e o total (-1 quando o
     * servidor não o diz nem a mensagem o sabe); [onDone] recebe os bytes, ou null se falhou.
     */
    fun attachment(
        messageId: String,
        attachment: AttachmentDto,
        onProgress: (Long, Long) -> Unit,
        onDone: (NSData?) -> Unit,
    ): MediaFetch {
        lateinit var job: Job
        // A thread principal é a única que mexe nisto: todo aviso passa por `scope`.
        var lastStep = -1L
        val report: (Long, Long?) -> Unit = { received, total ->
            // Quem chama é a thread do motor HTTP: o aviso vai para a principal, só quando o ponto percentual muda.
            scope.launch {
                if (job.isActive) {
                    val step = if (total != null && total > 0) received * 100 / total else received / PROGRESS_STEP_BYTES
                    if (step != lastStep) {
                        lastStep = step
                        onProgress(received, total ?: -1L)
                    }
                }
            }
        }
        job = scope.launch {
            val bytes = quietly {
                session.media.get(attachmentOriginalKey(attachment.id)) {
                    session.guardGone(messageId, attachment.id) { session.api.attachment(attachment.id, attachment.withKnownSize(report)) }
                }
            }
            onDone(bytes?.toNSData())
        }
        return MediaFetch(job)
    }

    /** Baixa a imagem do embed [embed] (o servidor serve uma só, a mesma que o cartão mostra). */
    fun embedImage(embed: EmbedDto, onDone: (NSData?) -> Unit): MediaFetch {
        val job = scope.launch {
            val bytes = quietly { session.media.get(embedImageKey(embed.id)) { session.fetchEmbedImage(embed.id) } }
            onDone(bytes?.toNSData())
        }
        return MediaFetch(job)
    }

    fun close() = scope.cancel()

    private suspend fun quietly(block: suspend () -> ByteArray?): ByteArray? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }

    private companion object {
        /** Sem o total, o andamento só é avisado a cada tanto. */
        const val PROGRESS_STEP_BYTES = 64L * 1024
    }
}

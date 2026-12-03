package chat.papo.mobile.ui.media

import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.media.guardGone
import chat.papo.mobile.ui.components.PlatformUi
import kotlinx.coroutines.CancellationException

/**
 * O arquivo de um anexo da mensagem [messageId], inteiro, na memória: vem do servidor pelo `PapoClient` da [session] dona dela
 * (um 410 bloqueia o anexo, como em qualquer outro pedido dele) e nunca é copiado para o disco antes de a pessoa escolher o destino.
 * Hoje o arquivo é lido todo: um muito grande pode estourar a memória, o que quem chama conta como falha.
 */
internal suspend fun attachmentBytes(
    session: AccountSession,
    messageId: String,
    attachment: AttachmentDto,
    onProgress: ((received: Long, total: Long?) -> Unit)? = null,
): ByteArray = session.guardGone(messageId, attachment.id) { session.api.attachment(attachment.id, onProgress?.let(attachment::withKnownSize)) }

/** [onProgress] com o tamanho que a mensagem dá ao anexo no lugar do total que o servidor não anunciou. */
internal fun AttachmentDto.withKnownSize(onProgress: (received: Long, total: Long?) -> Unit): (Long, Long?) -> Unit =
    { received, total -> onProgress(received, total ?: sizeBytes.takeIf { it > 0 }) }

/**
 * Grava o anexo na pasta Downloads em fluxo, sem juntá-lo inteiro na memória ([streamToDownloads]); um 410 bloqueia o anexo.
 * Devolve se gravou; qualquer falha conta como não ter gravado.
 */
internal suspend fun saveAttachment(
    platform: PlatformUi,
    session: AccountSession,
    messageId: String,
    attachment: AttachmentDto,
    onProgress: ((received: Long, total: Long?) -> Unit)? = null,
): Boolean = attempt { session.guardGone(messageId, attachment.id) { streamToDownloads(platform, session, attachment, onProgress) } }

/**
 * O arquivo de [attachment] do servidor direto para a pasta Downloads, em pedaços: um arquivo grande não precisa caber na
 * memória, e [onProgress] anda com o que já foi gravado (o total é o que o servidor anunciou, ou o tamanho que a mensagem dá).
 * Cancelar interrompe o pedido, e o que foi gravado sai.
 */
internal suspend fun streamToDownloads(
    platform: PlatformUi,
    session: AccountSession,
    attachment: AttachmentDto,
    onProgress: ((received: Long, total: Long?) -> Unit)? = null,
): Boolean = session.api.attachmentStream(attachment.id) { body, size ->
    val total = size ?: attachment.sizeBytes.takeIf { it > 0 }
    platform.saveToDownloads(attachment.displayName, attachment.mimeType, body) { copied -> onProgress?.invoke(copied, total) }
}

/** Abre a tela de compartilhar do sistema com o anexo. Devolve se abriu; qualquer falha (inclusive memória) conta como não ter aberto. */
internal suspend fun shareAttachment(
    platform: PlatformUi,
    session: AccountSession,
    messageId: String,
    attachment: AttachmentDto,
    onProgress: ((received: Long, total: Long?) -> Unit)? = null,
): Boolean = attempt { platform.shareMedia(attachment.displayName, attachment.mimeType, attachmentBytes(session, messageId, attachment, onProgress)) }

private suspend fun attempt(block: suspend () -> Boolean): Boolean = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    false
}

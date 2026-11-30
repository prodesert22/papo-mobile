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
internal suspend fun attachmentBytes(session: AccountSession, messageId: String, attachment: AttachmentDto): ByteArray =
    session.guardGone(messageId, attachment.id) { session.api.attachment(attachment.id) }

/** Grava o anexo na pasta Downloads. Devolve se gravou; qualquer falha (inclusive memória) conta como não ter gravado. */
internal suspend fun saveAttachment(platform: PlatformUi, session: AccountSession, messageId: String, attachment: AttachmentDto): Boolean =
    attempt { platform.saveToDownloads(attachment.fileName, attachment.mimeType, attachmentBytes(session, messageId, attachment)) }

/** Abre a tela de compartilhar do sistema com o anexo. Devolve se abriu; qualquer falha (inclusive memória) conta como não ter aberto. */
internal suspend fun shareAttachment(platform: PlatformUi, session: AccountSession, messageId: String, attachment: AttachmentDto): Boolean =
    attempt { platform.shareMedia(attachment.fileName, attachment.mimeType, attachmentBytes(session, messageId, attachment)) }

private suspend fun attempt(block: suspend () -> Boolean): Boolean = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    false
}

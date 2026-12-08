package chat.papo.mobile.platform

import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.Message
import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.media.AudioTrack
import chat.papo.mobile.media.formatClock
import chat.papo.mobile.media.isAudioAttachment
import chat.papo.mobile.media.playableAudio

/** O que as telas de áudio do iOS pedem ao código comum: a faixa de um anexo e o relógio do player. */
object IosAudio {
    /** O anexo é um áudio que o player toca (a mesma regra do web e do Android). */
    fun isAudio(attachment: AttachmentDto): Boolean = isAudioAttachment(attachment.mimeType, attachment.displayName)

    /** A faixa do anexo de [message], com o endereço do servidor da conta dona (regra 4); null se não toca. */
    fun track(session: AccountSession, message: Message, attachment: AttachmentDto): AudioTrack? =
        playableAudio(session.client.server, attachment)?.let {
            AudioTrack(session.accountId, it, message.channelId, message.id, message.createdAtIso)
        }

    /** `m:ss` (ou `h:mm:ss`), como o player do Android mostra. */
    fun clock(milliseconds: Long): String = formatClock(milliseconds)
}

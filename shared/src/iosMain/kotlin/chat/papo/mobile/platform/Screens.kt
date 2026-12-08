package chat.papo.mobile.platform

import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModelStore
import chat.papo.mobile.account.AccountManager
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.ChannelGroup
import chat.papo.mobile.chat.Message
import chat.papo.mobile.core.dayKey
import chat.papo.mobile.core.formatDateTime
import chat.papo.mobile.core.formatTime
import kotlin.time.Clock
import chat.papo.mobile.chat.groupChannels
import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.media.attachmentOriginalKey
import chat.papo.mobile.media.attachmentThumbKey
import chat.papo.mobile.media.VoiceRecording
import chat.papo.mobile.media.guardGone
import chat.papo.mobile.chat.avatarMediaName
import chat.papo.mobile.ui.addserver.AddServerViewModel
import chat.papo.mobile.ui.chat.ChatViewModel
import chat.papo.mobile.ui.chat.MessageTarget
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import platform.Foundation.NSData

/** As telas do app iOS: cada uma recebe o ViewModel num [ScreenHandle] e o fecha ao sair. */
object Screens {
    fun addServer(accounts: AccountManager, address: String?, username: String?): AddServerHandle {
        val (viewModel, store) = storedViewModel { AddServerViewModel(accounts, address, username) }
        return AddServerHandle(viewModel, store)
    }

    /** A conversa [channelId] da conta de [session], com a gravação de voz do app ([voice], uma por vez). */
    fun chat(session: AccountSession, channelId: String, voice: VoiceRecording?, target: MessageTarget?): ChatHandle {
        val (viewModel, store) = storedViewModel { ChatViewModel(session, channelId, target = target, voice = voice) }
        return ChatHandle(viewModel, store)
    }

    /** A árvore de canais, a mesma regra da lista do Compose. */
    fun channelGroups(channels: List<Channel>): List<ChannelGroup> = groupChannels(channels)

    /** [newer] continua o grupo de [older] (mesmo autor, pouco depois, mesmo dia): a linha sai sem nome nem foto. */
    fun continuesGroup(older: Message, newer: Message): Boolean = chat.papo.mobile.chat.continuesGroup(older, newer)

    /** A hora de [message] no cabeçalho dela (pelo `core/Time.kt`): só a hora se foi hoje, senão a data e a hora. */
    fun messageTime(message: Message): String {
        val at = message.createdAt ?: return ""
        val today = Clock.System.now().dayKey()
        return if (at.dayKey() == today) at.formatTime() else at.formatDateTime()
    }
}

class AddServerHandle internal constructor(val viewModel: AddServerViewModel, store: ViewModelStore) : ScreenHandle(store)

class ChatHandle internal constructor(val viewModel: ChatViewModel, store: ViewModelStore) : ScreenHandle(store)

/**
 * O compositor do chat. No Compose o texto mora num `TextFieldState` do [ChatViewModel]; o SwiftUI tem o próprio campo, e
 * esta ponte leva o que se digita para o ViewModel (rascunho guardado, aviso de "digitando") e traz o que ele põe lá
 * (rascunho restaurado, texto da edição, campo limpo depois de enviar).
 */
object ChatDraft {
    fun text(viewModel: ChatViewModel): String = viewModel.draftState.text.toString()

    /** A pessoa digitou [text]: o cursor fica no fim, como o campo do SwiftUI não informa a seleção. */
    fun set(viewModel: ChatViewModel, text: String) {
        if (text == text(viewModel)) return
        viewModel.onDraftChange(TextFieldValue(text, TextRange(text.length)))
    }

    /** Cada texto novo que o ViewModel põe no compositor. */
    fun watch(viewModel: ChatViewModel, onEach: (String) -> Unit): FlowSubscription =
        Flows.watch(snapshotFlow { viewModel.draftState.text.toString() }.distinctUntilChanged()) { onEach(it as String) }
}

/**
 * A mídia das conversas para o Swift, pelo cache cifrado da conta (regra 8): o que já está no aparelho não vai à rede. Nada
 * aqui lança: uma falha vira null e a tela mostra o quadro de erro.
 */
object IosMedia {
    /** A miniatura de uma imagem anexada; sem miniatura no servidor, o original. */
    @Throws(CancellationException::class)
    suspend fun attachmentPreview(session: AccountSession, messageId: String, attachment: AttachmentDto): NSData? = quietly {
        if (attachment.thumbnailId != null) {
            session.media.get(attachmentThumbKey(attachment.id)) {
                session.guardGone(messageId, attachment.id) { session.api.attachmentThumbnail(attachment.id) }
            }
        } else {
            original(session, messageId, attachment)
        }
    }

    /** O arquivo anexado inteiro (visualizador, salvar e compartilhar). */
    @Throws(CancellationException::class)
    suspend fun attachmentOriginal(session: AccountSession, messageId: String, attachment: AttachmentDto): NSData? =
        quietly { original(session, messageId, attachment) }

    /** A foto de perfil de [userId] na versão [version]. */
    @Throws(CancellationException::class)
    suspend fun avatar(session: AccountSession, userId: String, version: Long): NSData? = quietly {
        session.media.get(avatarMediaName(userId, version), holdFailures = true) { session.fetchAvatar(userId) }
    }

    /** A imagem do emoji do servidor [id], da carga do catálogo da conta; null se o servidor não o tem. */
    @Throws(CancellationException::class)
    suspend fun emoji(session: AccountSession, id: String): NSData? = quietly { session.emojis.imageBytes(id) }

    private suspend fun original(session: AccountSession, messageId: String, attachment: AttachmentDto): ByteArray? =
        session.media.get(attachmentOriginalKey(attachment.id)) {
            session.guardGone(messageId, attachment.id) { session.api.attachment(attachment.id) }
        }

    private suspend fun quietly(block: suspend () -> ByteArray?): NSData? = try {
        block()?.toNSData()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }
}

/** Os arquivos que a pessoa escolheu para enviar, já lidos para a memória (nada vai para o disco em claro, regra 8). */
object OutgoingFiles {
    fun fromData(data: NSData, name: String, mimeType: String): OutgoingFile {
        val bytes = data.toByteArray()
        return OutgoingFile(name = name, mimeType = mimeType, size = bytes.size.toLong(), open = { ByteReadChannel(bytes) })
    }
}

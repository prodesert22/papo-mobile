package chat.papo.mobile.platform

import chat.papo.mobile.AppGraph
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.EmojiText
import chat.papo.mobile.chat.UnicodeEmojiCatalog
import chat.papo.mobile.chat.UnicodeEmojis
import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.media.AutoMedia
import chat.papo.mobile.media.LIST_GIF_MAX_BYTES
import chat.papo.mobile.media.attachmentOriginalKey
import chat.papo.mobile.media.attachmentThumbKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** As regras de mídia do Android que as telas do iOS seguem, sem reescrevê-las em Swift. */
object IosMediaRules {
    /** O download automático de fotos vale na rede de agora (a escolha da pessoa em "Download automático de mídia"). */
    fun photosAllowed(graph: AppGraph): Boolean {
        val settings = graph.autoDownload
        return AutoMedia.Photos in settings.choice.value.on(settings.network.kind.value)
    }

    /** A imagem já está no cache cifrado da conta (miniatura ou original): aparece em qualquer rede. */
    @Throws(CancellationException::class)
    suspend fun isCached(session: AccountSession, attachment: AttachmentDto): Boolean = try {
        session.media.has(attachmentThumbKey(attachment.id)) || session.media.has(attachmentOriginalKey(attachment.id))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        false
    }

    /** Um GIF que a lista toca pelo original, como no Android (até [LIST_GIF_MAX_BYTES]); maior, fica a miniatura parada. */
    fun animatesInList(attachment: AttachmentDto): Boolean =
        attachment.mimeType.equals("image/gif", ignoreCase = true) && attachment.sizeBytes in 1..LIST_GIF_MAX_BYTES
}

/** O catálogo de emojis Unicode já carregado, para as decisões que não esperam (a mensagem só de emoji). */
object IosEmojiCatalog {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @kotlin.concurrent.Volatile
    var loaded: UnicodeEmojiCatalog? = null
        private set

    /** Carrega o catálogo uma vez, fora da thread principal; quem pede antes de ele chegar trata como não carregado. */
    fun preload() {
        if (loaded != null) return
        scope.launch { loaded = runCatching { UnicodeEmojis.get() }.getOrNull() }
    }

    /** A mensagem é só de emojis (até o limite do Android) e sai em tamanho grande. */
    fun isEmojiOnly(content: String, idByName: Map<String, String>): Boolean =
        EmojiText.isEmojiOnly(content, idByName, loaded)
}

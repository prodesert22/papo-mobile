package chat.papo.mobile.platform

import chat.papo.mobile.AppGraph
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.AvatarSource
import chat.papo.mobile.chat.EmojiText
import chat.papo.mobile.chat.ExternalAvatars
import chat.papo.mobile.chat.Markdown
import chat.papo.mobile.chat.UnicodeEmojiCatalog
import chat.papo.mobile.chat.UnicodeEmojis
import chat.papo.mobile.chat.avatarSourceOf
import chat.papo.mobile.chat.embedImageFile
import chat.papo.mobile.chat.embedMediaAspect
import chat.papo.mobile.chat.isGifEmbed
import chat.papo.mobile.chat.previewsHiddenLink
import chat.papo.mobile.chat.youTubeId
import chat.papo.mobile.chat.youTubeWatchUrl
import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.data.api.EmbedDto
import chat.papo.mobile.data.api.EmbedFieldDto
import chat.papo.mobile.media.AutoMedia
import chat.papo.mobile.media.LIST_GIF_MAX_BYTES
import chat.papo.mobile.media.attachmentOriginalKey
import chat.papo.mobile.media.attachmentThumbKey
import chat.papo.mobile.media.carriesLocation
import chat.papo.mobile.media.embedAuthorKey
import chat.papo.mobile.media.embedImageKey
import chat.papo.mobile.media.fetchEmbedAuthorIcon
import chat.papo.mobile.media.fetchEmbedImage
import chat.papo.mobile.media.hasAuthorIcon
import chat.papo.mobile.media.hasImage
import platform.Foundation.NSData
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

    /** O download automático de vídeos vale na rede de agora: sem ele, o cartão do vídeo só mostra a capa que já está no aparelho. */
    fun videosAllowed(graph: AppGraph): Boolean {
        val settings = graph.autoDownload
        return AutoMedia.Videos in settings.choice.value.on(settings.network.kind.value)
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

    /** A foto escolhida traz localização no EXIF, que o envio comum tira: o compositor avisa, como no Android. */
    @Throws(CancellationException::class)
    suspend fun carriesLocation(file: chat.papo.mobile.data.api.OutgoingFile): Boolean = try {
        file.carriesLocation()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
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
        scope.launch {
            loaded = try {
                UnicodeEmojis.get()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }

    /** A mensagem é só de emojis (até o limite do Android) e sai em tamanho grande. */
    fun isEmojiOnly(content: String, idByName: Map<String, String>): Boolean =
        EmojiText.isEmojiOnly(content, idByName, loaded)
}

/** Os cartões de link (embeds) para o Swift, com as regras do `EmbedCard` do Android. */
object IosEmbeds {
    fun hasImage(embed: EmbedDto): Boolean = embed.hasImage()

    fun hasAuthorIcon(embed: EmbedDto): Boolean = embed.hasAuthorIcon()

    /** A imagem do embed, que o servidor serve (o app não baixa de outros sites), pelo cache cifrado da conta. */
    @Throws(CancellationException::class)
    suspend fun image(session: AccountSession, embed: EmbedDto): NSData? = quietly {
        session.media.get(embedImageKey(embed.id)) { session.fetchEmbedImage(embed.id) }
    }

    /** O ícone do autor, que vem no mesmo pedido da imagem. */
    @Throws(CancellationException::class)
    suspend fun authorIcon(session: AccountSession, embed: EmbedDto): NSData? = quietly {
        session.media.get(embedAuthorKey(embed.id)) { session.fetchEmbedAuthorIcon(embed) }
    }

    /** O download automático de links vale na rede de agora, ou a imagem já está no aparelho. */
    @Throws(CancellationException::class)
    suspend fun mayLoad(graph: AppGraph, session: AccountSession, embed: EmbedDto): Boolean {
        val settings = graph.autoDownload
        if (AutoMedia.Links in settings.choice.value.on(settings.network.kind.value)) return true
        return try {
            session.media.has(embedImageKey(embed.id))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
    }

    /** Só endereços `http` e `https` viram link (regra 6). */
    fun safeLink(url: String?): String? = chat.papo.mobile.chat.safeLink(url)

    /**
     * Os embeds de [content] que a mensagem mostra agora: a prévia de um link que só aparece dentro de um spoiler ainda
     * escondido ([revealed] são os já mostrados) espera até ele ser mostrado, como no Android.
     */
    fun visible(embeds: List<EmbedDto>, content: String, revealed: Set<Int>): List<EmbedDto> {
        if (embeds.isEmpty()) return embeds
        val hidden = Markdown.hiddenLinks(content, revealed)
        val shown = Markdown.linksIn(content, revealed)
        return embeds.filterNot { it.previewsHiddenLink(hidden, shown) }
    }

    /** A imagem do embed abre no visualizador ao toque (a de um embed com vídeo segue o gesto do vídeo). */
    fun hasViewableImage(session: AccountSession, embed: EmbedDto): Boolean =
        chat.papo.mobile.chat.hasViewableImage(session.client.server, embed)

    /** O nome com que a imagem do embed [embed], de bytes [bytes], sai de Salvar e Compartilhar. */
    fun imageFileName(embed: EmbedDto, bytes: NSData): String = embedImageFile(embed, bytes.toByteArray()).fileName

    fun fieldRows(fields: List<EmbedFieldDto>): List<List<EmbedFieldDto>> = chat.papo.mobile.chat.fieldRows(fields)

    /** A proporção da imagem (largura/altura), ou 0 quando o servidor não informa. */
    fun aspect(embed: EmbedDto): Float = embedMediaAspect(embed) ?: 0f

    fun isGif(embed: EmbedDto): Boolean = isGifEmbed(embed)

    /** A mensagem é só o link do GIF: o texto some e fica o GIF, como no Android. */
    fun isOnlyGifLink(content: String, embeds: List<EmbedDto>): Boolean = chat.papo.mobile.chat.isOnlyGifLink(content, embeds)

    /** O vídeo do YouTube do embed, para abrir no YouTube. */
    fun youTubeWatchUrl(embed: EmbedDto): String? = youTubeId(embed)?.let(::youTubeWatchUrl)

    /** A cor do embed (`#RRGGBB`) como número, ou -1 sem cor válida. */
    fun color(embed: EmbedDto): Int {
        val hex = embed.color?.removePrefix("#") ?: return -1
        return if (hex.length == 6) hex.toIntOrNull(16) ?: -1 else -1
    }

    private suspend fun quietly(block: suspend () -> ByteArray?): NSData? = try {
        block()?.toNSData()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }
}

/**
 * A imagem de quem escreve por um webhook, pelas mesmas regras do Android: o avatar do próprio webhook (pedido ao servidor da
 * conta uma vez por sessão) ou o de uma CDN da lista fixa, pelo cache cifrado da conta. Nada aqui lança: sem imagem, a tela
 * fica com as iniciais.
 */
object IosAuthorAvatars {
    /** O que o cache já tem, sem falar com o servidor: mostra algo enquanto [load] busca. */
    @Throws(CancellationException::class)
    suspend fun cached(session: AccountSession, webhookId: String, avatarUrl: String?): NSData? = quietBytes {
        when (val source = avatarSourceOf(null, webhookId, avatarUrl)) {
            is AvatarSource.Webhook -> session.webhookAvatars.cached(source.webhookId)
            is AvatarSource.External -> ExternalAvatars.cacheName(source.url)?.let { session.media.peek(it) }
            else -> null
        }
    }

    /** A imagem atual: a do webhook vem do servidor (a guardada vale se ele não responde); a externa, do cache ou da CDN. */
    @Throws(CancellationException::class)
    suspend fun load(session: AccountSession, webhookId: String, avatarUrl: String?): NSData? = quietBytes {
        when (val source = avatarSourceOf(null, webhookId, avatarUrl)) {
            is AvatarSource.Webhook -> session.webhookAvatars.get(source.webhookId)
            is AvatarSource.External -> session.externalAvatars?.get(source.url)
            else -> null
        }
    }
}

/** Os bytes de [block] como `NSData`; uma falha vira null e o cancelamento segue (regra 7). */
private suspend fun quietBytes(block: suspend () -> ByteArray?): NSData? = try {
    block()?.toNSData()
} catch (e: CancellationException) {
    throw e
} catch (_: Throwable) {
    null
}

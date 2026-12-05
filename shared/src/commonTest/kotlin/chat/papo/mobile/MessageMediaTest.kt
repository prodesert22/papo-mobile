package chat.papo.mobile

import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.data.api.EmbedDto
import chat.papo.mobile.media.ImagePreview
import chat.papo.mobile.media.LIST_GIF_MAX_BYTES
import chat.papo.mobile.media.LIST_ORIGINAL_MAX_BYTES
import chat.papo.mobile.media.MESSAGE_MEDIA_PREFIX
import chat.papo.mobile.media.attachmentOriginalKey
import chat.papo.mobile.media.attachmentThumbKey
import chat.papo.mobile.media.embedAuthorKey
import chat.papo.mobile.media.embedImageKey
import chat.papo.mobile.media.imagePreview
import chat.papo.mobile.media.listUsesOriginalGif
import chat.papo.mobile.media.messageMediaKeys
import chat.papo.mobile.media.attachmentLocalThumbKey
import chat.papo.mobile.media.attachmentTurnKey
import chat.papo.mobile.media.posterKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Os nomes da mídia de mensagem no cache: a área delas e a lista do que uma mensagem pode ter guardado. */
class MessageMediaTest {
    @Test
    fun todoNomeDeMidiaDeMensagemComecaPeloPrefixoDaArea() {
        val names = listOf(
            attachmentThumbKey("a"), attachmentOriginalKey("a"), posterKey("a"), embedImageKey("e"), embedAuthorKey("e"),
        )

        assertTrue(names.all { it.startsWith(MESSAGE_MEDIA_PREFIX) })
        assertEquals(names.size, names.toSet().size) // nenhum se confunde com outro
    }

    @Test
    fun osNomesDeAvataresEmojisEBannersFicamForaDaArea() {
        assertTrue(listOf("avatar/u/1", "emoji/e", "media/sha", "webhook-avatar/w").none { it.startsWith(MESSAGE_MEDIA_PREFIX) })
    }

    @Test
    fun cadaAnexoTemMiniaturaOriginalCapaEMiniaturaLocalECadaEmbedImagemEIconeDoAutor() {
        val keys = messageMediaKeys(
            attachments = listOf(AttachmentDto("a1"), AttachmentDto("a2")),
            embeds = listOf(EmbedDto("e1")),
        )

        assertEquals(
            setOf(
                attachmentThumbKey("a1"), attachmentOriginalKey("a1"), posterKey("a1"), attachmentLocalThumbKey("a1"), attachmentTurnKey("a1"),
                attachmentThumbKey("a2"), attachmentOriginalKey("a2"), posterKey("a2"), attachmentLocalThumbKey("a2"), attachmentTurnKey("a2"),
                embedImageKey("e1"), embedAuthorKey("e1"),
            ),
            keys,
        )
    }

    @Test
    fun mensagemSemAnexoNemEmbedNaoTemMidia() {
        assertTrue(messageMediaKeys(emptyList(), emptyList()).isEmpty())
    }

    // GIF com miniatura parada: a lista anima o original

    private fun gif(size: Long, mime: String = "image/gif") = AttachmentDto("a1", mimeType = mime, fileName = "x.gif", sizeBytes = size)

    @Test
    fun gifComMiniaturaParadaUsaOOriginalNaLista() {
        assertTrue(listUsesOriginalGif(gif(3_000_000), thumbnailMayAnimate = false))
    }

    @Test
    fun miniaturaQueAnimaBastaSemBaixarOOriginal() {
        assertFalse(listUsesOriginalGif(gif(3_000_000), thumbnailMayAnimate = true))
    }

    @Test
    fun soGifUsaOOriginalOTipoNaoDiferenciaMaiuscula() {
        assertTrue(listUsesOriginalGif(gif(3_000_000, mime = "IMAGE/GIF"), thumbnailMayAnimate = false))
        assertFalse(listUsesOriginalGif(gif(3_000_000, mime = "image/webp"), thumbnailMayAnimate = false))
        assertFalse(listUsesOriginalGif(gif(3_000_000, mime = "image/png"), thumbnailMayAnimate = false))
    }

    @Test
    fun originalGrandeDemaisOuDeTamanhoDesconhecidoFicaNaMiniatura() {
        assertTrue(listUsesOriginalGif(gif(LIST_GIF_MAX_BYTES), thumbnailMayAnimate = false))
        assertFalse(listUsesOriginalGif(gif(LIST_GIF_MAX_BYTES + 1), thumbnailMayAnimate = false))
        assertFalse(listUsesOriginalGif(gif(0), thumbnailMayAnimate = false))
        assertTrue(listUsesOriginalGif(gif(1), thumbnailMayAnimate = false))
    }

    private fun picture(mime: String, size: Long = 280_000, thumbnail: String? = null) =
        AttachmentDto("p1", mimeType = mime, fileName = "foto", sizeBytes = size, thumbnailId = thumbnail)

    @Test
    fun comMiniaturaAConversaUsaAMiniatura() {
        assertEquals(ImagePreview.Thumbnail, imagePreview(picture("image/webp", thumbnail = "t1")))
        // Mesmo num formato que o aparelho não decodifica: quem desenha é a miniatura do servidor.
        assertEquals(ImagePreview.Thumbnail, imagePreview(picture("image/svg+xml", thumbnail = "t1")))
    }

    /** O caso relatado: uma foto WebP que chegou sem miniatura aparecia só para baixar. */
    @Test
    fun semMiniaturaOOriginalPequenoApareceReduzido() {
        assertEquals(ImagePreview.Original, imagePreview(picture("image/webp")))
        assertEquals(ImagePreview.Original, imagePreview(picture("image/jpeg")))
        assertEquals(ImagePreview.Original, imagePreview(picture("IMAGE/PNG; charset=binary")))
        assertEquals(ImagePreview.Original, imagePreview(picture("image/heic")))
        assertEquals(ImagePreview.Original, imagePreview(picture("image/gif", size = 1)))
        assertEquals(ImagePreview.Original, imagePreview(picture("image/avif", size = LIST_ORIGINAL_MAX_BYTES)))
    }

    @Test
    fun semMiniaturaOOriginalGrandeOuDeTamanhoDesconhecidoEsperaOToque() {
        assertEquals(ImagePreview.OnTap, imagePreview(picture("image/jpeg", size = LIST_ORIGINAL_MAX_BYTES + 1)))
        assertEquals(ImagePreview.OnTap, imagePreview(picture("image/jpeg", size = 0)))
    }

    @Test
    fun semMiniaturaOQueOAparelhoNaoMostraViraArquivo() {
        assertEquals(ImagePreview.None, imagePreview(picture("image/svg+xml")))
        assertEquals(ImagePreview.None, imagePreview(picture("image/tiff")))
        assertEquals(ImagePreview.None, imagePreview(picture("image/x-icon")))
    }

    @Test
    fun oQueNaoEImagemNaoTemPrevia() {
        assertEquals(ImagePreview.None, imagePreview(picture("application/pdf", thumbnail = "t1")))
        assertEquals(ImagePreview.None, imagePreview(picture("video/mp4", thumbnail = "t1")))
        assertEquals(ImagePreview.None, imagePreview(picture("")))
    }
}

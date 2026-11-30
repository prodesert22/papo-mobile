package chat.papo.mobile

import chat.papo.mobile.chat.AttachmentKind
import chat.papo.mobile.chat.MAX_NOTIFICATION_IMAGE_BYTES
import chat.papo.mobile.chat.attachmentKindOf
import chat.papo.mobile.chat.attachmentLabel
import chat.papo.mobile.chat.notificationImageOf
import chat.papo.mobile.chat.previewAttachment
import chat.papo.mobile.data.api.AttachmentDto
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** O tipo de cada anexo, qual deles mostra a miniatura e o que vira imagem de notificação. */
class NotificationAttachmentsTest {
    private fun file(mime: String, name: String = "x", status: String? = null, thumbnail: String? = null, id: String = "a-$name") =
        AttachmentDto(id = id, mimeType = mime, fileName = name, thumbnailId = thumbnail, moderationStatus = status)

    private fun kind(mime: String, name: String = "x", status: String? = null) = attachmentKindOf(file(mime, name, status, thumbnail = "t"))

    @Test
    fun tipoVemDoMimeEDoNomeDaGravacao() {
        assertEquals(AttachmentKind.Photo, kind("image/jpeg"))
        assertEquals(AttachmentKind.Photo, kind("image/PNG; q=1"))
        assertEquals(AttachmentKind.Gif, kind("image/gif"))
        assertEquals(AttachmentKind.Video, kind("video/mp4"))
        assertEquals(AttachmentKind.Voice, kind("audio/webm", "audio_1.webm"))
        assertEquals(AttachmentKind.Voice, kind("video/webm", "audio_1.webm"))
        assertEquals(AttachmentKind.Audio, kind("audio/mpeg", "musica.mp3"))
        assertEquals(AttachmentKind.Audio, kind("application/octet-stream", "velha.m4a"))
        assertEquals(AttachmentKind.File, kind("application/pdf", "x.pdf"))
    }

    @Test
    fun imagemSemMiniaturaQueOAparelhoNaoDecodificaEArquivo() {
        assertEquals(AttachmentKind.File, attachmentKindOf(file("image/svg+xml", "x.svg")))
        assertEquals(AttachmentKind.Photo, attachmentKindOf(file("image/png", "x.png")))
    }

    @Test
    fun sensivelEBloqueadoSaoGenericosMesmoSendoFotoOuVideo() {
        assertEquals(AttachmentKind.Generic, kind("image/jpeg", status = "sensitive"))
        assertEquals(AttachmentKind.Generic, kind("video/mp4", status = "blocked"))
        assertEquals(AttachmentKind.Photo, kind("image/jpeg", status = "failed"))
    }

    @Test
    fun listaVaziaDeAnexosDizAnexo() {
        assertEquals("Anexo", attachmentLabel(emptyList(), testTexts()))
    }

    @Test
    fun miniaturaVemDoPrimeiroAnexoQueSePodeMostrarComMiniaturaDoServidor() {
        val semMiniatura = file("image/jpeg", "a.jpg", id = "a")
        val sensivel = file("image/jpeg", "b.jpg", status = "sensitive", thumbnail = "tb", id = "b")
        val voz = file("audio/webm", "audio_1.webm", thumbnail = "tv", id = "v")
        val video = file("video/mp4", "c.mp4", thumbnail = "tc", id = "c")
        val foto = file("image/jpeg", "d.jpg", thumbnail = "td", id = "d")

        assertEquals("c", previewAttachment(listOf(semMiniatura, sensivel, voz, video, foto))?.id)
        assertEquals("d", previewAttachment(listOf(video.copy(thumbnailId = null), foto))?.id)
    }

    @Test
    fun semAnexoQueSirvaNaoHaMiniatura() {
        assertNull(previewAttachment(emptyList()))
        assertNull(previewAttachment(listOf(file("application/pdf", "x.pdf", thumbnail = "t"))))
        assertNull(previewAttachment(listOf(file("image/jpeg", "x.jpg", status = "blocked", thumbnail = "t"))))
    }

    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1)

    @Test
    fun imagemDeNotificacaoTemOTipoLidoDosBytes() {
        assertEquals("image/jpeg", notificationImageOf(jpeg)?.mimeType)
        assertEquals("image/gif", notificationImageOf("GIF89a".encodeToByteArray() + byteArrayOf(1))?.mimeType)
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
        assertEquals("image/png", notificationImageOf(png)?.mimeType)
        val webp = "RIFF".encodeToByteArray() + byteArrayOf(0, 0, 0, 0) + "WEBPVP8 ".encodeToByteArray() + byteArrayOf(0, 0, 0, 0, 0, 0)
        assertEquals("image/webp", notificationImageOf(webp)?.mimeType)
    }

    @Test
    fun imagemDeNotificacaoRecusaVazioDesconhecidoEGrandeDemais() {
        assertNull(notificationImageOf(ByteArray(0)))
        assertNull(notificationImageOf(byteArrayOf(1, 2, 3, 4)))
        assertNull(notificationImageOf(jpeg + ByteArray(MAX_NOTIFICATION_IMAGE_BYTES)))
        assertNotNull(notificationImageOf(jpeg + ByteArray(MAX_NOTIFICATION_IMAGE_BYTES - jpeg.size)))
    }

    @Test
    fun imagemDeNotificacaoComparaPeloConteudo() {
        val a = assertNotNull(notificationImageOf(jpeg))
        val b = assertNotNull(notificationImageOf(jpeg.copyOf()))
        val c = assertNotNull(notificationImageOf(jpeg + byteArrayOf(9)))

        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertNotEquals(a, c)
        assertContentEquals(jpeg, a.bytes)
    }
}

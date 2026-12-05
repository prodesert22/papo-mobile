package chat.papo.mobile

import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.media.ImagePreview
import chat.papo.mobile.media.SVG_MAX_BYTES
import chat.papo.mobile.media.imagePreview
import chat.papo.mobile.media.isSvg
import chat.papo.mobile.media.looksLikeSvg
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Anexos SVG: o servidor os guarda como texto ou XML, sem miniatura; o app os reconhece pelo nome e confere pelos bytes. */
class SvgAttachmentTest {
    private fun file(name: String, mime: String, size: Long = 2_000) = AttachmentDto("a1", mimeType = mime, fileName = name, sizeBytes = size)

    @Test
    fun reconhecePeloNomeComOsTiposQueOServidorDa() {
        assertTrue(isSvg(file("logo.svg", "text/xml; charset=utf-8")))
        assertTrue(isSvg(file("logo.SVG", "text/plain; charset=utf-8")))
        assertTrue(isSvg(file("logo.svg", "image/svg+xml")))
        assertTrue(isSvg(file("SPOILER_logo.svg", "application/xml")))
        assertFalse(isSvg(file("logo.png", "text/xml")))
        assertFalse(isSvg(file("logo.svg", "application/zip")))
    }

    @Test
    fun svgPequenoApareceComoImagemEGrandeViraArquivo() {
        assertEquals(ImagePreview.Original, imagePreview(file("logo.svg", "text/xml")))
        assertEquals(ImagePreview.Original, imagePreview(file("logo.svg", "text/plain", size = SVG_MAX_BYTES)))
        assertEquals(ImagePreview.None, imagePreview(file("logo.svg", "text/xml", size = SVG_MAX_BYTES + 1)))
        assertEquals(ImagePreview.None, imagePreview(file("logo.svg", "text/xml", size = 0)))
        // Um texto qualquer continua arquivo.
        assertEquals(ImagePreview.None, imagePreview(file("notas.txt", "text/plain")))
    }

    @Test
    fun conferePelosBytes() {
        assertTrue(looksLikeSvg("<svg xmlns=\"http://www.w3.org/2000/svg\"/>".encodeToByteArray()))
        assertTrue(looksLikeSvg("﻿  <?xml version=\"1.0\"?>\n<!-- logo -->\n<!DOCTYPE svg>\n<SVG width=\"1\">".encodeToByteArray()))
        assertFalse(looksLikeSvg("<html><svg/></html>".encodeToByteArray()))
        assertFalse(looksLikeSvg("<svgfoo/>".encodeToByteArray()))
        assertFalse(looksLikeSvg("PNG".encodeToByteArray()))
        assertFalse(looksLikeSvg(ByteArray(0)))
        assertFalse(looksLikeSvg("<?xml version=\"1.0\"".encodeToByteArray())) // declaração sem fim
    }
}

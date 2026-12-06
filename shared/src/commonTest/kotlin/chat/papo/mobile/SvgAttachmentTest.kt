package chat.papo.mobile

import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.media.ImagePreview
import chat.papo.mobile.media.SVG_MAX_BYTES
import chat.papo.mobile.media.imagePreview
import chat.papo.mobile.media.isSvg
import chat.papo.mobile.media.looksLikeSvg
import chat.papo.mobile.media.svgWithinLimits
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

    @Test
    fun svgQueMultiplicaODesenhoOuTrazImagemNaoEDesenhado() {
        val simple = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 10 10"><circle cx="5" cy="5" r="4"/></svg>"""
        assertTrue(svgWithinLimits(simple))
        // Cada nível repete o anterior dez vezes: 10^n desenhos.
        val bomb = buildString {
            append("""<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink"><defs><g id="g0"><rect width="1" height="1"/></g>""")
            for (level in 1..3) {
                append("<g id=\"g$level\">")
                repeat(10) { append("<use xlink:href=\"#g${level - 1}\"/>") }
                append("</g>")
            }
            append("</defs><use xlink:href=\"#g3\"/></svg>")
        }
        assertFalse(svgWithinLimits(bomb))
        assertFalse(svgWithinLimits("""<svg><image href="data:image/png;base64,AAAA"/></svg>"""))
        // Uma imagem de fora fica de fora (a biblioteca não busca endereços), e o resto aparece.
        assertTrue(svgWithinLimits("""<svg><rect/><image href="https://example.com/x.png" width="1" height="1"/></svg>"""))
        assertFalse(svgWithinLimits("""<svg><filter id="f"><feImage href="#x"/></filter></svg>"""))
        assertFalse(svgWithinLimits("<svg>" + "<rect/>".repeat(20_001) + "</svg>"))
        // "<imagem" não é "<image": só a marca exata conta.
        assertTrue(svgWithinLimits("""<svg><text>&lt;imagemx</text><use href="#a"/></svg>"""))
    }
}

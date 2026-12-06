package chat.papo.mobile

import chat.papo.mobile.data.api.isVideoAttachment
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Vídeos que o servidor não reconheceu pelo conteúdo (tipo genérico) ainda são vídeos pelo nome. */
class VideoAttachmentTest {
    @Test
    fun tipoDeVideoDoServidor() {
        assertTrue(isVideoAttachment("video/mp4", "a.bin"))
        assertTrue(isVideoAttachment("VIDEO/WEBM; codecs=vp9", "a"))
    }

    @Test
    fun tipoGenericoComNomeDeVideo() {
        // O caso relatado: um MP4 do Twitter gravado como application/octet-stream.
        assertTrue(isVideoAttachment("application/octet-stream", "ssstwitter.com_1790693626826.mp4"))
        assertTrue(isVideoAttachment("", "clip.MOV"))
        assertTrue(isVideoAttachment("binary/octet-stream", "x.mkv"))
    }

    @Test
    fun oQueNaoEVideoContinuaArquivo() {
        assertFalse(isVideoAttachment("application/octet-stream", "programa.exe"))
        assertFalse(isVideoAttachment("application/zip", "arquivo.mp4")) // o servidor reconheceu outra coisa
        assertFalse(isVideoAttachment("text/plain", "notas.mp4"))
        assertFalse(isVideoAttachment("application/octet-stream", "sem-extensao"))
    }
}

package chat.papo.mobile

import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.ui.chat.isSavableVideo
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Quais anexos o menu da mensagem oferece para baixar e compartilhar como vídeo. */
class SavableVideoTest {
    private fun file(mime: String, name: String = "x.mp4", status: String? = null) =
        AttachmentDto(id = "a", mimeType = mime, fileName = name, moderationStatus = status)

    @Test
    fun videoComumEOferecido() {
        assertTrue(isSavableVideo(file("video/mp4")))
        assertTrue(isSavableVideo(file("VIDEO/MP4; codecs=avc1")))
    }

    @Test
    fun videoSensivelAindaEOferecidoPoisAPessoaPedeEleDeProposito() {
        assertTrue(isSavableVideo(file("video/mp4", status = "sensitive")))
    }

    @Test
    fun videoBloqueadoNaoE() {
        assertFalse(isSavableVideo(file("video/mp4", status = "blocked")))
    }

    @Test
    fun gravacaoDeVozQueOServidorFarejouComoVideoNaoE() {
        assertFalse(isSavableVideo(file("video/webm", "audio_1700000000000.webm")))
    }

    @Test
    fun imagemAudioEArquivoNaoSao() {
        assertFalse(isSavableVideo(file("image/png", "x.png")))
        assertFalse(isSavableVideo(file("audio/mpeg", "x.mp3")))
        assertFalse(isSavableVideo(file("application/pdf", "x.pdf")))
    }
}

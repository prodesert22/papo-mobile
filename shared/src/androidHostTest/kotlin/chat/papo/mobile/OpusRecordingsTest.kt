package chat.papo.mobile

import chat.papo.mobile.media.OpusContainers
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * O leitor de contêineres Opus com gravações de verdade: um segundo de tom em WebM e em Ogg, gravados pelo ffmpeg com o
 * libopus (os mesmos arquivos que o teste do decodificador do app iOS usa, em `iosApp/PapoTests/Fixtures`).
 */
class OpusRecordingsTest {
    private fun fixture(name: String): ByteArray = File("../iosApp/PapoTests/Fixtures/$name").readBytes()

    private fun assertOneSecondOfMono(name: String) {
        val stream = assertNotNull(OpusContainers.parse(fixture(name)), name)
        assertEquals(1, stream.channels)
        assertTrue(stream.preSkip > 0, "pre-skip de $name")
        // Quadros de 20 ms: cerca de 50 pacotes num segundo, nenhum vazio.
        assertTrue(stream.packets.size in 45..60, "${stream.packets.size} pacotes em $name")
        assertTrue(stream.packets.all { it.isNotEmpty() })
    }

    @Test
    fun readsAWebmRecording() = assertOneSecondOfMono("audio_teste.webm")

    @Test
    fun readsAnOggRecording() = assertOneSecondOfMono("audio_teste.ogg")
}

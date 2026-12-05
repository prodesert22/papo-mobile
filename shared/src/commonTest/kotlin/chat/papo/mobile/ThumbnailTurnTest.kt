package chat.papo.mobile

import chat.papo.mobile.media.ImageTurn
import chat.papo.mobile.media.PixelSize
import chat.papo.mobile.media.decodeTurn
import chat.papo.mobile.media.encodeTurn
import chat.papo.mobile.media.jpegSize
import chat.papo.mobile.media.thumbnailTurn
import chat.papo.mobile.media.thumbnailTurnFromHead
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A miniatura de uma foto de retrato que o servidor não endireitou: quando girar, e quando não. */
class ThumbnailTurnTest {
    /** O quadro SOF0 de um JPEG de [width] por [height]. */
    private fun sof(width: Int, height: Int) = Jpeg.segment(
        0xC0,
        byteArrayOf(8, (height shr 8).toByte(), height.toByte(), (width shr 8).toByte(), width.toByte(), 3) + ByteArray(9),
    )

    private fun photo(orientation: Int, width: Int, height: Int) =
        Jpeg.file(Jpeg.jfif(), Jpeg.exif(Jpeg.orientationTiff(little = true, value = orientation)), sof(width, height))

    @Test
    fun leAsMedidasBrutasDoJpeg() {
        assertEquals(PixelSize(4000, 3000), jpegSize(photo(6, 4000, 3000)))
        assertNull(jpegSize(byteArrayOf(1, 2, 3, 4)))
        assertNull(jpegSize(photo(6, 4000, 3000).copyOf(30))) // cortado antes do quadro
    }

    @Test
    fun retratoComMiniaturaDeitadaGira() {
        // Celular: grava 4000x3000 com orientação 6; a miniatura antiga saiu 512x384, deitada.
        assertEquals(ImageTurn(90, mirror = false), thumbnailTurnFromHead(photo(6, 4000, 3000), 512, 384))
        assertEquals(ImageTurn(270, mirror = false), thumbnailTurnFromHead(photo(8, 4000, 3000), 512, 384))
    }

    @Test
    fun miniaturaJaEndireitadaNaoGiraDeNovo() {
        // Servidor com papo-backend#55: a miniatura já saiu 384x512, em pé.
        assertNull(thumbnailTurnFromHead(photo(6, 4000, 3000), 384, 512))
    }

    @Test
    fun semOrientacaoQueTroqueOsLadosNaoGira() {
        assertNull(thumbnailTurnFromHead(photo(1, 4000, 3000), 512, 384))
        assertNull(thumbnailTurnFromHead(photo(3, 4000, 3000), 512, 384))
        assertNull(thumbnailTurn(6, null, 512, 384)) // sem as medidas brutas não dá para saber
        assertNull(thumbnailTurn(6, PixelSize(3000, 3000), 512, 384)) // quadrada
        assertNull(thumbnailTurn(6, PixelSize(4000, 3000), null, null))
    }

    @Test
    fun espelhadasSeguemAEspecificacao() {
        assertEquals(ImageTurn(270, mirror = true), thumbnailTurn(5, PixelSize(4000, 3000), 512, 384))
        assertEquals(ImageTurn(90, mirror = true), thumbnailTurn(7, PixelSize(4000, 3000), 512, 384))
    }

    @Test
    fun oByteGuardadoVoltaAoMesmoGiro() {
        for (turn in listOf(null, ImageTurn(90, false), ImageTurn(270, false), ImageTurn(90, true), ImageTurn(270, true))) {
            assertEquals(turn, decodeTurn(encodeTurn(turn)))
        }
    }
}

package chat.papo.mobile

import chat.papo.mobile.media.UPRIGHT_MAX_BYTES
import chat.papo.mobile.media.exifOrientation
import chat.papo.mobile.media.needsUpright
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExifOrientationTest {
    private fun jpeg(tiff: ByteArray) = Jpeg.file(Jpeg.exif(tiff))

    @Test
    fun leAOrientacaoDeUmAOitoNosDoisSentidosDeByte() {
        for (little in listOf(true, false)) {
            for (value in 1..8) {
                assertEquals(value, exifOrientation(jpeg(Jpeg.orientationTiff(little, value))), "little=$little value=$value")
                assertEquals(value, exifOrientation(jpeg(Jpeg.orientationTiff(little, value, first = true))), "só a orientação, little=$little value=$value")
            }
        }
    }

    @Test
    fun oExifPodeVirDepoisDeOutrosSegmentos() {
        val exif = Jpeg.exif(Jpeg.orientationTiff(little = false, value = 6))
        assertEquals(6, exifOrientation(Jpeg.file(Jpeg.jfif(), Jpeg.xmp(), exif)))
    }

    @Test
    fun semOrientacaoSemExifOuSemSerJpegDa1() {
        for (little in listOf(true, false)) assertEquals(1, exifOrientation(jpeg(Jpeg.tiff(little, null))), "EXIF sem a etiqueta, little=$little")
        assertEquals(1, exifOrientation(Jpeg.file(Jpeg.jfif())))
        assertEquals(1, exifOrientation(Jpeg.file(Jpeg.xmp())))
        assertEquals(1, exifOrientation(ByteArray(0)))
        assertEquals(1, exifOrientation("GIF89a".encodeToByteArray() + ByteArray(40)))
        assertEquals(1, exifOrientation(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(40)))
    }

    @Test
    fun oExifDepoisDosDadosDaImagemNaoVale() {
        val exif = Jpeg.exif(Jpeg.orientationTiff(little = true, value = 6))
        assertEquals(1, exifOrientation(Jpeg.soi + Jpeg.scan + exif))
    }

    @Test
    fun valorForaDeUmAOitoDa1() {
        for (value in listOf(0, 9, 255, 256, 0xFFFF)) {
            for (little in listOf(true, false)) assertEquals(1, exifOrientation(jpeg(Jpeg.orientationTiff(little, value))), "little=$little value=$value")
        }
    }

    @Test
    fun etiquetaDeTipoOuContagemInesperadosDa1() {
        assertEquals(1, exifOrientation(jpeg(Jpeg.orientationTiff(true, 6, type = 4)))) // longo, não curto
        assertEquals(1, exifOrientation(jpeg(Jpeg.orientationTiff(true, 6, type = 1)))) // byte
        assertEquals(1, exifOrientation(jpeg(Jpeg.orientationTiff(false, 6, count = 2))))
        assertEquals(1, exifOrientation(jpeg(Jpeg.orientationTiff(false, 6, count = 0))))
    }

    @Test
    fun blocoTiffMalformadoDa1() {
        assertEquals(1, exifOrientation(jpeg(Jpeg.orientationTiff(true, 6, magic = 43)))) // número mágico errado
        val badOrder = Jpeg.orientationTiff(true, 6).also { it[0] = 'X'.code.toByte() }
        assertEquals(1, exifOrientation(jpeg(badOrder)))
        // O endereço do diretório aponta para fora do segmento.
        val far = Jpeg.orientationTiff(true, 6).also { it[4] = 0xFF.toByte(); it[5] = 0xFF.toByte(); it[6] = 0xFF.toByte(); it[7] = 0x7F }
        assertEquals(1, exifOrientation(jpeg(far)))
        val farBig = Jpeg.orientationTiff(false, 6).also { for (i in 4..7) it[i] = 0xFF.toByte() }
        assertEquals(1, exifOrientation(jpeg(farBig)))
        // A contagem de entradas passa do que o segmento guarda, e a etiqueta não está entre as que cabem.
        val count = Jpeg.tiff(true, null).also { it[8] = 0xFF.toByte(); it[9] = 0xFF.toByte() }
        assertEquals(1, exifOrientation(jpeg(count)))
    }

    @Test
    fun segmentoComTamanhoImpossivelDa1() {
        assertEquals(1, exifOrientation(Jpeg.soi + byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0, 1) + ByteArray(30)))
    }

    @Test
    fun dadoCortadoEmQualquerPontoNuncaLancaESoDaOValorComOBlocoInteiro() {
        for (little in listOf(true, false)) {
            val whole = jpeg(Jpeg.orientationTiff(little, 8))
            assertEquals(8, exifOrientation(whole))
            for (size in 0 until whole.size) {
                val value = exifOrientation(whole.copyOf(size))
                assertTrue(value == 1 || value == 8, "size=$size value=$value")
            }
            // Cortado dentro do valor da etiqueta (depois dela só há os 4 bytes do próximo diretório e a imagem): não há o que ler.
            assertEquals(1, exifOrientation(whole.copyOf(whole.size - Jpeg.scan.size - 4 - 1)), "little=$little")
        }
    }
}

class NeedsUprightTest {
    private val jpeg = "image/jpeg"

    @Test
    fun jpegComOrientacaoDeDoisAOitoPrecisa() {
        for (orientation in 2..8) assertTrue(needsUpright(jpeg, orientation, 1_000L), "orientation=$orientation")
    }

    @Test
    fun orientacaoUmOuForaDaFaixaNaoPrecisa() {
        for (orientation in listOf(1, 0, 9, -1)) assertFalse(needsUpright(jpeg, orientation, 1_000L), "orientation=$orientation")
    }

    @Test
    fun quemNaoEJpegNaoPrecisaMesmoComOrientacao() {
        for (type in listOf("image/png", "image/heic", "image/webp", "image/gif", "application/octet-stream", "")) {
            assertFalse(needsUpright(type, 6, 1_000L), type)
        }
    }

    @Test
    fun otipoNaoDependeDeMaiusculas() {
        assertTrue(needsUpright("IMAGE/JPEG", 6, 1_000L))
    }

    @Test
    fun otetoDeTamanhoEOLimiteEIncluso() {
        assertTrue(needsUpright(jpeg, 6, UPRIGHT_MAX_BYTES.toLong()))
        assertFalse(needsUpright(jpeg, 6, UPRIGHT_MAX_BYTES + 1L))
        assertTrue(needsUpright(jpeg, 6, 0L))
    }

    @Test
    fun tamanhoDesconhecidoDeixaADecisaoParaALeitura() {
        assertTrue(needsUpright(jpeg, 6, null))
        assertFalse(needsUpright(jpeg, 1, null))
        assertFalse(needsUpright("image/png", 6, null))
    }
}

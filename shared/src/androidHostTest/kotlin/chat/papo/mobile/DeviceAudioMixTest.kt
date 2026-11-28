package chat.papo.mobile

import chat.papo.mobile.platform.PcmRing
import chat.papo.mobile.platform.mixPcm16
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** A soma do som do aparelho à voz, amostra a amostra, e a fila que limita o atraso dele. */
class DeviceAudioMixTest {
    private fun pcm(vararg samples: Int): ByteBuffer =
        ByteBuffer.allocate(samples.size * 2).order(ByteOrder.nativeOrder()).apply { samples.forEachIndexed { i, s -> putShort(i * 2, s.toShort()) } }

    private fun ByteBuffer.samples(): List<Int> = List(capacity() / 2) { getShort(it * 2).toInt() }

    @Test
    fun oSomDoAparelhoEntraComOitentaPorCentoPorCimaDaVoz() {
        val buffer = pcm(100, -200, 0)
        mixPcm16(buffer, 3, voice = true, device = shortArrayOf(1000, 1000, -500), deviceCount = 3)
        assertEquals(listOf(900, 600, -400), buffer.samples())
    }

    @Test
    fun aSomaSaturaEmVezDeDarAVolta() {
        val buffer = pcm(30_000, -30_000)
        mixPcm16(buffer, 2, voice = true, device = shortArrayOf(10_000, -10_000), deviceCount = 2)
        assertEquals(listOf(Short.MAX_VALUE.toInt(), Short.MIN_VALUE.toInt()), buffer.samples())
    }

    @Test
    fun semAVozSoOSomDoAparelhoSai() {
        val buffer = pcm(5_000, 5_000, 5_000)
        mixPcm16(buffer, 3, voice = false, device = shortArrayOf(1000, 1000), deviceCount = 2)
        // A terceira amostra não tem som do aparelho a tempo: fica em silêncio, sem a voz.
        assertEquals(listOf(800, 800, 0), buffer.samples())
    }

    @Test
    fun comMenosSomDoAparelhoQueOBlocoORestoFicaSoComAVoz() {
        val buffer = pcm(10, 20, 30)
        mixPcm16(buffer, 3, voice = true, device = shortArrayOf(100, 100, 100), deviceCount = 1)
        assertEquals(listOf(90, 20, 30), buffer.samples())
    }

    @Test
    fun aFilaDevolveNaOrdemEmQueRecebeu() {
        val ring = PcmRing(8)
        ring.write(shortArrayOf(1, 2, 3), 3)
        ring.write(shortArrayOf(4, 5), 2)
        val out = ShortArray(4)
        assertEquals(4, ring.read(out, 4))
        assertContentEquals(shortArrayOf(1, 2, 3, 4), out)
        assertEquals(1, ring.available)
    }

    @Test
    fun aFilaCheiaDescartaAsAmostrasMaisAntigas() {
        val ring = PcmRing(4)
        ring.write(shortArrayOf(1, 2, 3), 3)
        ring.write(shortArrayOf(4, 5, 6), 3)
        val out = ShortArray(4)
        assertEquals(4, ring.read(out, 4))
        assertContentEquals(shortArrayOf(3, 4, 5, 6), out)
    }

    @Test
    fun umBlocoMaiorQueAFilaGuardaSoOFim() {
        val ring = PcmRing(3)
        ring.write(shortArrayOf(1, 2, 3, 4, 5), 5)
        val out = ShortArray(3)
        assertEquals(3, ring.read(out, 3))
        assertContentEquals(shortArrayOf(3, 4, 5), out)
    }

    @Test
    fun lerMaisDoQueHaDevolveSoOQueHavia() {
        val ring = PcmRing(8)
        ring.write(shortArrayOf(7, 8), 2)
        val out = ShortArray(5)
        assertEquals(2, ring.read(out, 5))
        assertEquals(0, ring.read(out, 5))
        ring.write(shortArrayOf(9), 1)
        ring.clear()
        assertEquals(0, ring.available)
    }
}

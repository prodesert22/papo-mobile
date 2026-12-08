package chat.papo.mobile

import chat.papo.mobile.media.OpusContainers
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class OpusContainersTest {
    private val packetA = byteArrayOf(1, 2, 3)
    private val packetB = ByteArray(300) { (it % 7).toByte() }

    private fun opusHead(channels: Int = 1, preSkip: Int = 312, mapping: Int = 0): ByteArray =
        "OpusHead".encodeToByteArray() + byteArrayOf(
            1, channels.toByte(), (preSkip and 0xFF).toByte(), (preSkip shr 8).toByte(),
            0x80.toByte(), 0xBB.toByte(), 0, 0, 0, 0, mapping.toByte(),
        )

    // EBML: id já com o marcador de largura, tamanho em vint de 8 bytes (ou "desconhecido").
    private fun element(id: Long, data: ByteArray, unknownSize: Boolean = false): ByteArray {
        val idBytes = when {
            id > 0xFFFFFF -> byteArrayOf((id shr 24).toByte(), (id shr 16).toByte(), (id shr 8).toByte(), id.toByte())
            id > 0xFFFF -> byteArrayOf((id shr 16).toByte(), (id shr 8).toByte(), id.toByte())
            id > 0xFF -> byteArrayOf((id shr 8).toByte(), id.toByte())
            else -> byteArrayOf(id.toByte())
        }
        val size = if (unknownSize) {
            byteArrayOf(0x01, -1, -1, -1, -1, -1, -1, -1)
        } else {
            val n = data.size.toLong()
            byteArrayOf(0x01, (n shr 48).toByte(), (n shr 40).toByte(), (n shr 32).toByte(), (n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
        }
        return idBytes + size + data
    }

    private fun simpleBlock(track: Int, frame: ByteArray): ByteArray =
        element(0xA3, byteArrayOf((0x80 or track).toByte(), 0, 0, 0x80.toByte()) + frame)

    private fun webm(unknownSizes: Boolean, head: ByteArray = opusHead(), codec: String = "A_OPUS"): ByteArray {
        val header = element(0x1A45DFA3, element(0x4282, "webm".encodeToByteArray()))
        val entry = element(
            0xAE,
            element(0xD7, byteArrayOf(1)) + element(0x86, codec.encodeToByteArray()) + element(0x63A2, head),
        )
        val tracks = element(0x1654AE6B, entry)
        val cluster = element(0x1F43B675, element(0xE7, byteArrayOf(0)) + simpleBlock(1, packetA) + simpleBlock(2, byteArrayOf(9)) + simpleBlock(1, packetB), unknownSizes)
        val segment = element(0x18538067, tracks + cluster, unknownSizes)
        return header + segment
    }

    private fun oggPage(segments: List<Int>, payload: ByteArray): ByteArray {
        val header = "OggS".encodeToByteArray() + ByteArray(22) + byteArrayOf(segments.size.toByte())
        return header + ByteArray(segments.size) { segments[it].toByte() } + payload
    }

    /** Os segmentos (lacing) de um pacote: 255, 255, ..., resto (um 0 no fim quando o tamanho é múltiplo de 255). */
    private fun lacing(size: Int): List<Int> = List(size / 255) { 255 } + (size % 255)

    @Test
    fun readsOpusFromWebmWithKnownSizes() {
        val stream = assertNotNull(OpusContainers.parse(webm(unknownSizes = false)))
        assertEquals(1, stream.channels)
        assertEquals(312, stream.preSkip)
        assertEquals(2, stream.packets.size)
        assertContentEquals(packetA, stream.packets[0])
        assertContentEquals(packetB, stream.packets[1])
    }

    @Test
    fun readsOpusFromWebmWithUnknownSizesAsTheBrowserRecords() {
        val stream = assertNotNull(OpusContainers.parse(webm(unknownSizes = true)))
        assertEquals(listOf(3, 300), stream.packets.map { it.size })
    }

    @Test
    fun refusesWebmWithoutOpusOrWithMoreThanTwoChannels() {
        assertNull(OpusContainers.parse(webm(unknownSizes = false, codec = "A_VORBIS")))
        assertNull(OpusContainers.parse(webm(unknownSizes = false, head = opusHead(channels = 6, mapping = 1))))
    }

    @Test
    fun readsOpusFromOggWithAPacketAcrossPages() {
        val head = opusHead(channels = 2, preSkip = 3840)
        val tags = "OpusTags".encodeToByteArray() + ByteArray(8)
        val first = oggPage(listOf(head.size), head)
        val second = oggPage(listOf(tags.size), tags)
        // O pacote B começa numa página (255 + 45 = 300 bytes) e o A vem na seguinte.
        val third = oggPage(lacing(packetB.size), packetB)
        val fourth = oggPage(lacing(packetA.size), packetA)
        val stream = assertNotNull(OpusContainers.parse(first + second + third + fourth))
        assertEquals(2, stream.channels)
        assertEquals(3840, stream.preSkip)
        assertEquals(2, stream.packets.size)
        assertContentEquals(packetB, stream.packets[0])
        assertContentEquals(packetA, stream.packets[1])
    }

    @Test
    fun refusesWhatIsNotAnOpusRecording() {
        assertNull(OpusContainers.parse(ByteArray(0)))
        assertNull(OpusContainers.parse("ID3 not a container".encodeToByteArray()))
        assertNull(OpusContainers.parse(webm(unknownSizes = false).copyOf(20)))
    }
}

package chat.papo.mobile

import chat.papo.mobile.chat.EmojiPiece
import chat.papo.mobile.chat.Message
import chat.papo.mobile.chat.User
import chat.papo.mobile.data.api.ApiException
import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.data.api.DisplayConfig
import chat.papo.mobile.data.api.EmbedDto
import chat.papo.mobile.media.PlaybackFailure
import chat.papo.mobile.media.RangeReadFailed
import chat.papo.mobile.media.retryDelay
import chat.papo.mobile.platform.IosEmbeds
import chat.papo.mobile.platform.IosMessageDisplay
import chat.papo.mobile.platform.IosPreview
import chat.papo.mobile.platform.IosVideo
import chat.papo.mobile.platform.RangeOpen
import chat.papo.mobile.platform.VideoSource
import chat.papo.mobile.platform.VideoStream
import chat.papo.mobile.platform.failureKey
import chat.papo.mobile.platform.parseContentRangeTotal
import chat.papo.mobile.platform.toByteArray
import chat.papo.mobile.platform.toNSData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * As pontes da conversa do iOS: a prévia de uma linha, o que a lista mostra dos embeds, as medidas de exibição, e a leitura do
 * vídeo em trechos (repetição no ponto em que parou, orçamento, falhas), sem rede: o pedido é um falso que a leitura chama.
 */
class ChatBridgesTest {
    private val ana = User("00000000-0000-0000-0000-000000000001", "ana", "Ana", null, null, false, null, 0L)
    private val users = mapOf(ana.id to ana)

    private fun pieces(content: String, prefix: String = "", fallback: String = "", names: Map<String, String> = emptyMap()) =
        IosPreview.pieces(content, names, users, "?", prefix, fallback)

    // A prévia de uma linha

    @Test
    fun aClosedSpoilerNeverShowsWhatItHides() {
        val text = pieces("oi ||segredo|| fim").joinToString("") { (it as EmojiPiece.Plain).text }
        assertEquals("oi ▇▇▇ fim", text)
    }

    @Test
    fun aMentionBecomesTheNameAndAnUnknownOneTheFallbackName() {
        val known = pieces("oi @mention(<@${ana.id}>)").single() as EmojiPiece.Plain
        assertEquals("oi @Ana", known.text)
        val unknown = pieces("oi @mention(<@11111111-1111-1111-1111-111111111111>)").single() as EmojiPiece.Plain
        assertEquals("oi @?", unknown.text)
    }

    @Test
    fun aServerEmojiIsItsOwnPieceAndTheRestStaysText() {
        val parts = pieces("a :festa: b", names = mapOf("festa" to "id-1"))
        assertEquals(listOf(EmojiPiece.Plain("a "), EmojiPiece.Custom("festa", "id-1"), EmojiPiece.Plain(" b")), parts)
        // Um nome que o servidor não tem fica como foi escrito.
        assertEquals(listOf(EmojiPiece.Plain("a :outro: b")), pieces("a :outro: b", names = mapOf("festa" to "id-1")))
    }

    @Test
    fun prefixComesFirstAndABlankMessageShowsTheFallback() {
        assertEquals(listOf(EmojiPiece.Plain("Ana: foto.png")), pieces("   ", prefix = "Ana: ", fallback = "foto.png"))
        assertEquals(listOf(EmojiPiece.Plain("Ana: oi")), pieces("oi", prefix = "Ana: ", fallback = "foto.png"))
    }

    private fun message(vararg files: AttachmentDto) = Message(
        id = "m", channelId = "c", authorId = ana.id, content = "", createdAt = null, createdAtIso = "", edited = false,
        replyTo = null, webhookId = null, externalAuthor = null, attachments = files.toList(), embeds = emptyList(),
        reactions = emptyList(), userReactions = emptyList(),
    )

    @Test
    fun aMessageWithOnlyAFileShowsItsNameAndASpoilerFileOnlyTheMask() {
        assertEquals("foto.png", IosPreview.fallback(message(AttachmentDto(id = "a", fileName = "foto.png"))))
        assertEquals("▇▇▇", IosPreview.fallback(message(AttachmentDto(id = "a", fileName = "SPOILER_foto.png"))))
        assertEquals("", IosPreview.fallback(message()))
    }

    // Embeds com o link num spoiler

    @Test
    fun anEmbedOfALinkInsideAClosedSpoilerWaitsUntilItIsShown() {
        val embed = EmbedDto(id = "e", url = "https://exemplo.test/a")
        val content = "veja ||https://exemplo.test/a||"
        assertTrue(IosEmbeds.visible(listOf(embed), content, emptySet()).isEmpty())
        assertEquals(listOf(embed), IosEmbeds.visible(listOf(embed), content, setOf(0)))
        assertEquals(listOf(embed), IosEmbeds.visible(listOf(embed), "veja https://exemplo.test/a", emptySet()))
    }

    // As medidas de exibição

    @Test
    fun displayValuesFollowTheAndroidRule() {
        val normal = IosMessageDisplay.of(DisplayConfig())
        assertEquals(1f, normal.textScale)
        assertEquals(8f, normal.groupTop)
        assertEquals(1f, normal.followTop)
        assertTrue(normal.showTimestamps && normal.showAvatars)

        val compact = IosMessageDisplay.of(DisplayConfig("small", "compact", showTimestamps = false, showAvatars = false))
        assertEquals(0.875f, compact.textScale)
        assertEquals(4f, compact.groupTop)
        assertEquals(0f, compact.followTop)
        assertFalse(compact.showTimestamps || compact.showAvatars)

        val roomy = IosMessageDisplay.of(DisplayConfig("huge", "comfortable"))
        assertEquals(1.25f, roomy.textScale)
        assertEquals(14f, roomy.groupTop)
        assertEquals(3f, roomy.followTop)
    }

    // A capa do vídeo

    @Test
    fun posterComesFromTheServerThumbnailOrTheVideoItself() {
        val video = AttachmentDto(id = "v", mimeType = "video/mp4", fileName = "v.mp4", sizeBytes = 1000)
        assertEquals(2, IosVideo.posterKind(video, revealed = true))
        assertEquals(1, IosVideo.posterKind(video.copy(thumbnailId = "t"), revealed = true))
        assertEquals(0, IosVideo.posterKind(video, revealed = false))
        assertEquals(0, IosVideo.posterKind(video.copy(sizeBytes = 0), revealed = true))
    }

    @Test
    fun aBlackFrameIsRecognisedAndABrightOneIsNot() {
        fun pixels(vararg rgb: Int) = ByteArray(rgb.size / 3 * 4) { i ->
            val point = i / 4
            when (i % 4) {
                3 -> 0xFF.toByte()
                else -> rgb[point * 3 + i % 4].toByte()
            }
        }.toNSData()
        assertTrue(IosVideo.looksBlack(pixels(0, 0, 0, 5, 5, 5)))
        assertFalse(IosVideo.looksBlack(pixels(0, 0, 0, 200, 200, 200)))
        assertFalse(IosVideo.looksBlack(ByteArray(0).toNSData()))
    }

    @Test
    fun theSecondFrameIsOneSecondInOrHalfAShortVideo() {
        assertEquals(1.0, IosVideo.retryTimeSeconds(10.0))
        assertEquals(0.5, IosVideo.retryTimeSeconds(1.0))
        assertEquals(0.0, IosVideo.retryTimeSeconds(0.0))
    }

    // A leitura em trechos

    private fun source(embed: Boolean = false, size: Long = 5) =
        VideoSource("k", "https://exemplo.test/v", "video/mp4", "v.mp4", size, 0, 0, embed)

    /** Uma leitura que roda toda na mesma pilha: o escopo é o `Unconfined`, e a espera entre as repetições é zero. */
    private fun stream(
        opener: RangeOpen,
        budget: Long = 0,
        embed: Boolean = false,
        measure: suspend () -> Long = { 5L },
    ) = VideoStream(
        source = source(embed),
        budget = budget,
        opener = opener,
        measure = measure,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        delayFor = { failure, attempt -> retryDelay(failure, attempt)?.let { 0L } },
    )

    private class Result {
        val bytes = ArrayList<Byte>()
        var done = false
        var problem: String? = null
    }

    private fun read(stream: VideoStream, start: Long = 0, end: Long = -1): Result {
        val result = Result()
        stream.read(start, end, { result.bytes += it.toByteArray().toList() }, { result.done = true; result.problem = it })
        return result
    }

    @Test
    fun aReadDeliversTheBodyInChunksAndEndsWithoutAProblem() {
        val result = read(stream({ _, _, sink -> sink(byteArrayOf(1, 2)); sink(byteArrayOf(3)) }))
        assertContentEquals(byteArrayOf(1, 2, 3), result.bytes.toByteArray())
        assertTrue(result.done)
        assertNull(result.problem)
    }

    @Test
    fun aDroppedConnectionResumesWhereTheBytesStopped() {
        val starts = ArrayList<Long>()
        val opener: RangeOpen = { from, _, sink ->
            starts += from
            if (starts.size == 1) {
                sink(byteArrayOf(1, 2, 3))
                throw RangeReadFailed("caiu")
            }
            sink(byteArrayOf(4, 5))
        }
        val result = read(stream(opener))
        assertEquals(listOf(0L, 3L), starts)
        assertContentEquals(byteArrayOf(1, 2, 3, 4, 5), result.bytes.toByteArray())
        assertNull(result.problem)
    }

    @Test
    fun theNetworkIsRetriedTwiceAndThenGivesUp() {
        var calls = 0
        val result = read(stream({ _, _, _ -> calls++; throw RuntimeException("sem rede") }))
        assertEquals(3, calls)
        assertEquals("video_failed_network", result.problem)
    }

    @Test
    fun aClientErrorIsNeverRetriedAndAnEmbedHasItsOwnText() {
        var calls = 0
        val notFound: RangeOpen = { _, _, _ -> calls++; throw ApiException(404, null, null, null) }
        assertEquals("video_failed_not_found", read(stream(notFound)).problem)
        assertEquals("video_embed_failed_not_found", read(stream(notFound, embed = true)).problem)
        assertEquals(2, calls)

        var limited = 0
        val result = read(stream({ _, _, _ -> limited++; throw ApiException(429, null, null, null) }))
        assertEquals(1, limited)
        assertEquals("video_failed_rate_limited", result.problem)
    }

    @Test
    fun theBudgetStopsTheReadBeforeTheChunkThatPassesIt() {
        val result = read(stream({ _, _, sink -> sink(byteArrayOf(1, 2, 3)); sink(byteArrayOf(4, 5, 6)) }, budget = 4))
        assertContentEquals(byteArrayOf(1, 2, 3), result.bytes.toByteArray())
        assertEquals(VideoStream.BUDGET, result.problem)
        assertTrue(IosVideo.isBudget(result.problem.orEmpty()))
        assertFalse(IosVideo.isBudget("video_failed_network"))
    }

    @Test
    fun theLengthOfAnUnsizedVideoComesFromTheProbeAndItsFailureIsClassified() {
        var length = 0L
        var problem: String? = "x"
        stream({ _, _, _ -> }, measure = { 1234L }).probe { size, key -> length = size; problem = key }
        assertEquals(1234L, length)
        assertNull(problem)

        stream({ _, _, _ -> }, embed = true, measure = { throw ApiException(502, null, null, null) })
            .probe { size, key -> length = size; problem = key }
        assertEquals(-1L, length)
        assertEquals("video_embed_failed_unavailable", problem)
    }

    @Test
    fun contentRangeGivesTheTotalOnlyWhenTheServerSaysIt() {
        assertEquals(1234L, parseContentRangeTotal("bytes 0-0/1234"))
        assertEquals(500L, parseContentRangeTotal("bytes */500"))
        assertNull(parseContentRangeTotal("bytes 0-0/*"))
        assertNull(parseContentRangeTotal("bytes 0-0/0"))
        assertNull(parseContentRangeTotal("sem barra"))
        assertNull(parseContentRangeTotal(null))
    }

    @Test
    fun everyFailureHasATextKeyAndTheEmbedOnesDiffer() {
        val keys = PlaybackFailure.entries.map { failureKey(it, embed = false) }
        assertEquals(PlaybackFailure.entries.size, keys.toSet().size)
        assertTrue(keys.all { it.startsWith("video_") })
        assertEquals("video_embed_failed_unavailable", failureKey(PlaybackFailure.Unavailable, embed = true))
        assertEquals("video_failed_unavailable", failureKey(PlaybackFailure.Unavailable, embed = false))
        assertEquals("video_failed_unsupported", failureKey(PlaybackFailure.Unsupported, embed = true))
    }
}

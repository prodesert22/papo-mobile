package chat.papo.mobile

import chat.papo.mobile.chat.User
import chat.papo.mobile.data.api.FileUnavailableException
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.platform.ComposerMentions
import chat.papo.mobile.platform.ComposerPreviews
import chat.papo.mobile.platform.DraftRange
import chat.papo.mobile.platform.Bytes
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** O destaque de menções do campo do compositor e a leitura das prévias dos anexos pendentes. */
class ComposerBridgesTest {
    private fun user(id: String, username: String) = User(id, username, null, null, null, false, null, 0L)

    private val ana = user("id-ana", "ana")
    private val bob = user("id-bob", "bob")

    private fun spans(ranges: List<DraftRange>) = ranges.map { it.start to it.end }

    private fun ranges(text: String, everyone: Boolean = false, picked: Map<String, String> = emptyMap(), users: List<User> = listOf(ana, bob)) =
        spans(ComposerMentions.ranges(text, picked, users, everyone))

    // Menções

    @Test
    fun textWithoutAtSignHasNoRanges() {
        assertEquals(emptyList(), ranges("sem menção aqui"))
    }

    @Test
    fun typedNameOfASingleUserIsHighlightedFromAtToTheEndOfTheName() {
        assertEquals(listOf(3 to 7, 10 to 14), ranges("oi @ana e @bob"))
    }

    @Test
    fun unknownNameIsNotHighlighted() {
        assertEquals(emptyList(), ranges("oi @zed"))
    }

    @Test
    fun pickedNameIsHighlightedEvenWhenNoUserListHasIt() {
        assertEquals(listOf(0 to 4), ranges("@bea oi", picked = mapOf("bea" to "id-bea"), users = emptyList()))
    }

    @Test
    fun everyoneIsHighlightedOnlyWhenTheAuthorMayUseIt() {
        assertEquals(emptyList(), ranges("@everyone oi", everyone = false))
        assertEquals(listOf(0 to 9), ranges("@everyone oi", everyone = true))
    }

    @Test
    fun peopleAndEveryoneComeInTheOrderOfTheText() {
        assertEquals(listOf(0 to 9, 10 to 14), ranges("@everyone @ana", everyone = true))
        assertEquals(listOf(0 to 4, 5 to 14), ranges("@ana @everyone", everyone = true))
    }

    @Test
    fun mentionInsideCodeIsNotHighlighted() {
        assertEquals(emptyList(), ranges("`@ana`", everyone = true))
    }

    // Prévias

    private fun file(bytes: ByteArray, size: Long? = bytes.size.toLong(), unavailable: Boolean = false) =
        OutgoingFile("foto.png", "image/png", size, { ByteReadChannel(bytes) }, unavailable = unavailable)

    @Test
    fun previewBytesAreTheContentOfTheFile() = runTest {
        val data = assertNotNull(ComposerPreviews.bytes(file(byteArrayOf(1, 2, 3)), 16))
        assertEquals(3, data.length.toInt())
    }

    @Test
    fun fileOverTheLimitHasNoPreviewBytes() = runTest {
        assertNull(ComposerPreviews.bytes(file(ByteArray(8)), 4))
        // Sem tamanho declarado, quem decide é o que o fluxo entrega.
        assertNull(ComposerPreviews.bytes(file(ByteArray(8), size = null), 4))
    }

    @Test
    fun fileAtTheLimitStillHasPreviewBytes() = runTest {
        assertEquals(4, assertNotNull(ComposerPreviews.bytes(file(ByteArray(4)), 4)).length.toInt())
    }

    @Test
    fun unavailableFileHasNoPreviewBytes() = runTest {
        assertNull(ComposerPreviews.bytes(file(ByteArray(2), unavailable = true), 16))
    }

    @Test
    fun fileThatDoesNotOpenHasNoPreviewBytes() = runTest {
        val broken = OutgoingFile("foto.png", "image/png", 2L, { throw FileUnavailableException("foto.png") })
        assertNull(ComposerPreviews.bytes(broken, 16))
    }

    @Test
    fun cancellationIsNotSwallowed() = runTest {
        val cancelling = OutgoingFile("foto.png", "image/png", 2L, { throw CancellationException("parou") })
        assertFailsWith<CancellationException> { ComposerPreviews.bytes(cancelling, 16) }
    }

    @Test
    fun bytesOfTheFileAreCopiedIntact() = runTest {
        val source = byteArrayOf(9, 8, 7, 6)
        val data = assertNotNull(ComposerPreviews.bytes(file(source), 16))
        assertEquals(source.toList(), Bytes.fromData(data).toList())
    }
}

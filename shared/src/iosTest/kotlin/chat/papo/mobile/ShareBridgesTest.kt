package chat.papo.mobile

import chat.papo.mobile.chat.MAX_SHARED_TEXT
import chat.papo.mobile.chat.ShareGroup
import chat.papo.mobile.chat.ShareRequests
import chat.papo.mobile.chat.ShareTarget
import chat.papo.mobile.chat.SwitchKind
import chat.papo.mobile.data.api.FileUnavailableException
import chat.papo.mobile.platform.ShareScreens
import chat.papo.mobile.platform.toNSData
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** O que o iOS entrega ao `ShareRequests` e à escolha de destino do Android: a montagem do compartilhamento e a filtragem. */
class ShareBridgesTest {
    private fun file(name: String = "foto.png") = ShareScreens.file(byteArrayOf(1, 2, 3).toNSData(), name, "image/png")

    // Montagem do compartilhamento

    @Test
    fun nothingSharedIsNoShare() {
        assertNull(ShareScreens.incoming(null, emptyList(), 0))
        assertNull(ShareScreens.incoming("  \n ", emptyList(), 0))
        assertNull(ShareScreens.incoming(null, emptyList(), -4))
    }

    @Test
    fun textIsTrimmedAndFilesAreCounted() = runTest {
        val a = file("a.png")
        val b = file("b.png")
        val share = assertNotNull(ShareScreens.incoming("  https://example.test/x \n", listOf(a, b), 3))
        assertEquals("https://example.test/x", share.text)
        assertEquals(5, share.fileCount)
        assertTrue(share.hasFiles)
        assertEquals(listOf(a, b), share.files())
    }

    @Test
    fun onlyFilesWithoutTextMakeAShare() = runTest {
        val only = file()
        val share = assertNotNull(ShareScreens.incoming(null, listOf(only), 0))
        assertNull(share.text)
        assertEquals(1, share.fileCount)
        assertEquals(listOf(only), share.files())
    }

    @Test
    fun onlyFilesTheExtensionSkippedStillMakeAShare() = runTest {
        val share = assertNotNull(ShareScreens.incoming(null, emptyList(), 2))
        assertNull(share.text)
        assertEquals(2, share.fileCount)
        assertTrue(share.files().isEmpty())
    }

    @Test
    fun onlyTextHasNoFiles() {
        val share = assertNotNull(ShareScreens.incoming("oi", emptyList(), 0))
        assertEquals("oi", share.text)
        assertFalse(share.hasFiles)
    }

    @Test
    fun aSharedTextIsCutAtTheLimitOfTheApp() {
        val share = assertNotNull(ShareScreens.incoming("a".repeat(MAX_SHARED_TEXT + 10), emptyList(), 0))
        assertEquals(MAX_SHARED_TEXT, share.text?.length)
    }

    // Arquivos

    @Test
    fun aFileKeepsItsBytesAndLosesTheFolderAndTheControlsOfItsName() {
        val file = file("../fotos/a\u0000b.png")
        assertEquals("ab.png", file.name)
        assertEquals("image/png", file.mimeType)
        assertEquals(3L, file.size)
        assertFalse(file.unavailable)
    }

    @Test
    fun aFileWithoutNameGetsAGenericOne() {
        assertEquals("arquivo", ShareScreens.file(byteArrayOf(1).toNSData(), "  ", "application/octet-stream").name)
    }

    @Test
    fun aPlaceholderKeepsTheRealSizeAndCannotBeSent() = runTest {
        val placeholder = ShareScreens.placeholder("filme.mov", "video/quicktime", 300L * 1024 * 1024)
        assertEquals("filme.mov", placeholder.name)
        assertEquals(300L * 1024 * 1024, placeholder.size)
        assertTrue(placeholder.unavailable)
        val failure = assertFailsWith<FileUnavailableException> { placeholder.open() }
        assertEquals("filme.mov", failure.fileName)
    }

    @Test
    fun aPlaceholderNeverHasANegativeSize() {
        assertEquals(0L, ShareScreens.placeholder("x", "image/png", -1).size)
    }

    // Esquecer o que espera

    @Test
    fun discardingEverythingEmptiesWhatWaitsForADestinationAndWhatWaitsForTheConversation() {
        val requests = ShareRequests()
        val delivered = assertNotNull(ShareScreens.incoming("a", emptyList(), 0))
        requests.submit(delivered)
        requests.deliver(delivered, "conta", "canal")
        val waiting = assertNotNull(ShareScreens.incoming("b", emptyList(), 0))
        requests.submit(waiting)

        ShareScreens.discardAll(requests)

        assertNull(requests.pending.value)
        assertNull(requests.delivered.value)
        assertNull(requests.take("conta", "canal"))
    }

    @Test
    fun discardingWhenNothingWaitsDoesNothing() {
        val requests = ShareRequests()
        ShareScreens.discardAll(requests)
        assertNull(requests.pending.value)
        assertNull(requests.delivered.value)
    }

    // Filtro dos destinos

    @Test
    fun theFilterFollowsTheSearchAndTheAccount() {
        val general = ShareTarget("a", "c1", SwitchKind.Text, "Geral", username = null)
        val music = ShareTarget("a", "c2", SwitchKind.Text, "Musicas", username = null)
        val other = ShareTarget("b", "c3", SwitchKind.Text, "Geral", username = null)
        val groups = listOf(
            ShareGroup("a", "Servidor A", "ana @ a", listOf(general, music), emptyList()),
            ShareGroup("b", "Servidor B", "ana @ b", listOf(other), emptyList()),
        )

        assertEquals(groups, ShareScreens.filter(groups, "", null))
        assertEquals(listOf("b"), ShareScreens.filter(groups, "", "b").map { it.accountId })
        assertEquals(listOf(listOf(general)), ShareScreens.filter(groups, "geral", "a").map { it.channels })
        assertTrue(ShareScreens.filter(groups, "zzzzzz", null).isEmpty())
    }
}

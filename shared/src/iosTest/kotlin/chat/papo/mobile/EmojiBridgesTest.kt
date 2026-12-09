package chat.papo.mobile

import chat.papo.mobile.chat.EmojiMarks
import chat.papo.mobile.chat.EmojiRef
import chat.papo.mobile.chat.EmojiSuggestion
import chat.papo.mobile.chat.PickerCell
import chat.papo.mobile.chat.PickerSection
import chat.papo.mobile.chat.ServerEmoji
import chat.papo.mobile.chat.ServerEmojis
import chat.papo.mobile.chat.UnicodeEmoji
import chat.papo.mobile.chat.UnicodeEmojiCatalog
import chat.papo.mobile.platform.EmojiFieldAssist
import chat.papo.mobile.platform.EmojiPickerActions
import chat.papo.mobile.platform.EmojiPickerSource
import chat.papo.mobile.platform.EmojiPickers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** O seletor de emoji do iOS: as listas da conta (favoritos, ocultos, recentes) montadas pelo mesmo modelo do Android. */
@OptIn(ExperimentalCoroutinesApi::class)
class EmojiBridgesTest {
    private val HEART = "\u2764\uFE0F"
    private val smile = UnicodeEmoji("😀", 0, "sorriso", "grinning face", listOf("feliz"), listOf("grinning"))
    private val heart = UnicodeEmoji(HEART, 0, "coração", "red heart", emptyList(), listOf("heart"))
    private val bare = UnicodeEmoji("🪁", 5, "pipa", "kite", emptyList(), emptyList())
    private val catalog = UnicodeEmojiCatalog(listOf(smile, heart, bare))
    private val party = ServerEmoji("id-party", "festa")

    private class Recorder(override val canMark: Boolean = true) : EmojiPickerActions {
        val used = mutableListOf<EmojiRef>()
        val favorites = mutableListOf<Pair<EmojiRef, Boolean>>()
        val hidden = mutableListOf<Pair<EmojiRef, Boolean>>()
        var reloads = 0

        override fun used(ref: EmojiRef) {
            used += ref
        }

        override fun setFavorite(ref: EmojiRef, on: Boolean) {
            favorites += ref to on
        }

        override fun setHidden(ref: EmojiRef, on: Boolean) {
            hidden += ref to on
        }

        override fun reloadServer() {
            reloads++
        }
    }

    private class Inputs(
        val server: MutableStateFlow<ServerEmojis> = MutableStateFlow(ServerEmojis(complete = true)),
        val recents: MutableStateFlow<List<EmojiRef>> = MutableStateFlow(emptyList()),
        val marks: MutableStateFlow<EmojiMarks> = MutableStateFlow(EmojiMarks.None),
        val actions: Recorder = Recorder(),
    )

    private fun TestScope.source(inputs: Inputs) = EmojiPickerSource(
        scope = backgroundScope,
        worker = UnconfinedTestDispatcher(testScheduler),
        server = inputs.server,
        recents = inputs.recents,
        marks = inputs.marks,
        catalog = { catalog },
        actions = inputs.actions,
    )

    private suspend fun EmojiPickerSource.ready(): List<PickerCell> = cells.first { it != null }!!

    private fun List<PickerCell>.sections() = filterIsInstance<PickerCell.Header>().map { it.section }

    // Montagem

    @Test
    fun browsingListsTheCatalogGroupsThatHaveEmojis() = runTest {
        val cells = source(Inputs()).ready()
        assertEquals(listOf(PickerSection.Smileys, PickerSection.Activities), cells.sections())
        assertEquals(listOf("😀", HEART), cells.filterIsInstance<PickerCell.Unicode>().filter { it.section == PickerSection.Smileys }.map { it.emoji.char })
    }

    @Test
    fun serverEmojisComeBeforeTheUnicodeGroups() = runTest {
        val inputs = Inputs(server = MutableStateFlow(ServerEmojis(listOf(party), complete = true)))
        val cells = source(inputs).ready()
        assertEquals(PickerSection.Server, cells.sections().first())
        assertIs<PickerCell.Server>(cells[1])
    }

    @Test
    fun firstServerReadShowsPlaceholdersInsteadOfAGrowingList() = runTest {
        val inputs = Inputs(server = MutableStateFlow(ServerEmojis(listOf(party), complete = false)))
        val cells = source(inputs).ready()
        assertTrue(cells.filterIsInstance<PickerCell.Placeholder>().isNotEmpty())
        assertTrue(cells.none { it is PickerCell.Server })
    }

    @Test
    fun favoritesAndRecentsHaveTheirOwnRowsOnTop() = runTest {
        val inputs = Inputs(
            recents = MutableStateFlow(listOf(EmojiRef.Unicode(HEART))),
            marks = MutableStateFlow(EmojiMarks(favorites = listOf(EmojiRef.Unicode("😀")))),
        )
        val cells = source(inputs).ready()
        assertEquals(listOf(PickerSection.Favorites, PickerSection.Recent), cells.sections().take(2))
        val favorite = cells.filterIsInstance<PickerCell.Unicode>().first { it.section == PickerSection.Favorites }
        assertEquals("😀", favorite.emoji.char)
        assertTrue(favorite.favorite)
        val recent = cells.filterIsInstance<PickerCell.Unicode>().first { it.section == PickerSection.Recent }
        assertEquals(HEART, recent.emoji.char)
    }

    @Test
    fun listsFollowTheAccountWhenTheyChange() = runTest {
        val inputs = Inputs()
        val source = source(inputs)
        assertFalse(source.ready().sections().contains(PickerSection.Recent))
        inputs.recents.value = listOf(EmojiRef.Unicode("😀"))
        val cells = source.cells.first { list -> list?.sections()?.contains(PickerSection.Recent) == true }
        assertNotNull(cells)
    }

    @Test
    fun hiddenEmojiLeaveTheGroupsAndGatherAtTheEnd() = runTest {
        val inputs = Inputs(marks = MutableStateFlow(EmojiMarks(hidden = listOf(EmojiRef.Unicode("😀")))))
        val cells = source(inputs).ready()
        assertEquals(PickerSection.Hidden, cells.sections().last())
        val inGroup = cells.filterIsInstance<PickerCell.Unicode>().filter { it.section == PickerSection.Smileys }
        assertEquals(listOf(HEART), inGroup.map { it.emoji.char })
        val hidden = cells.filterIsInstance<PickerCell.Unicode>().single { it.section == PickerSection.Hidden }
        assertTrue(hidden.hidden)
    }

    @Test
    fun searchFindsHiddenEmojiSoTheyCanBeShownAgain() = runTest {
        val inputs = Inputs(marks = MutableStateFlow(EmojiMarks(hidden = listOf(EmojiRef.Unicode("😀")))))
        val source = source(inputs)
        source.ready()
        source.search("grinning")
        val cells = source.cells.first { list -> list?.sections() == listOf(PickerSection.UnicodeResults) }!!
        val found = cells.filterIsInstance<PickerCell.Unicode>().single()
        assertEquals("😀", found.emoji.char)
        assertTrue(found.hidden)
    }

    @Test
    fun searchWithoutMatchGivesNoCells() = runTest {
        val source = source(Inputs())
        source.ready()
        source.search("zzzz")
        assertEquals(emptyList<PickerCell>(), source.cells.first { it?.isEmpty() == true })
    }

    @Test
    fun clearingTheSearchBringsTheGroupsBack() = runTest {
        val source = source(Inputs())
        source.ready()
        source.search("grinning")
        source.cells.first { it?.sections() == listOf(PickerSection.UnicodeResults) }
        source.search("")
        assertEquals(listOf(PickerSection.Smileys, PickerSection.Activities), source.cells.first { it?.sections()?.firstOrNull() == PickerSection.Smileys }!!.sections())
    }

    // Ações

    @Test
    fun pickingAnEmojiPutsItInTheRecentsOfTheAccount() = runTest {
        val inputs = Inputs(server = MutableStateFlow(ServerEmojis(listOf(party), complete = true)))
        val source = source(inputs)
        val cells = source.ready()
        source.used(cells.filterIsInstance<PickerCell.Unicode>().first())
        source.used(cells.filterIsInstance<PickerCell.Server>().first())
        assertEquals(listOf<EmojiRef>(EmojiRef.Unicode("😀"), EmojiRef.Custom("id-party")), inputs.actions.used)
    }

    @Test
    fun headersAndPlaceholdersAreNeverMarkedNorUsed() = runTest {
        val inputs = Inputs(server = MutableStateFlow(ServerEmojis(complete = false)))
        val source = source(inputs)
        val cells = source.ready()
        for (cell in cells.filter { it is PickerCell.Header || it is PickerCell.Placeholder }) {
            source.used(cell)
            source.favorite(cell, true)
            source.hidden(cell, true)
        }
        assertTrue(inputs.actions.used.isEmpty())
        assertTrue(inputs.actions.favorites.isEmpty())
        assertTrue(inputs.actions.hidden.isEmpty())
    }

    @Test
    fun favoritingAndHidingAreHandedToTheAccountStores() = runTest {
        val inputs = Inputs(server = MutableStateFlow(ServerEmojis(listOf(party), complete = true)))
        val source = source(inputs)
        val cells = source.ready()
        source.favorite(cells.filterIsInstance<PickerCell.Unicode>().first(), true)
        source.hidden(cells.filterIsInstance<PickerCell.Server>().first(), true)
        source.favorite(cells.filterIsInstance<PickerCell.Server>().first(), false)
        assertEquals(listOf<Pair<EmojiRef, Boolean>>(EmojiRef.Unicode("😀") to true, EmojiRef.Custom("id-party") to false), inputs.actions.favorites)
        assertEquals(listOf<Pair<EmojiRef, Boolean>>(EmojiRef.Custom("id-party") to true), inputs.actions.hidden)
    }

    @Test
    fun retryAsksTheAccountToReloadTheServerList() = runTest {
        val inputs = Inputs()
        source(inputs).retryServer()
        assertEquals(1, inputs.actions.reloads)
    }

    @Test
    fun marksAreOfferedOnlyWithAnAccount() = runTest {
        assertTrue(source(Inputs(actions = Recorder(canMark = true))).canMark)
        assertFalse(source(Inputs(actions = Recorder(canMark = false))).canMark)
    }

    @Test
    fun serverFailureIsReported() = runTest {
        val inputs = Inputs()
        val source = source(inputs)
        assertFalse(source.serverFailed.value)
        inputs.server.value = ServerEmojis(complete = false, failed = true)
        source.serverFailed.first { it }
    }

    // Títulos e lista do servidor

    @Test
    fun titleIsWhatIsTypedInTheField() {
        val unicode = PickerCell.Unicode(PickerSection.Smileys, smile)
        val unnamed = PickerCell.Unicode(PickerSection.Activities, bare)
        assertEquals(":grinning:", EmojiPickers.title(unicode))
        assertEquals("pipa", EmojiPickers.title(unnamed))
        assertEquals(":festa:", EmojiPickers.title(PickerCell.Server(PickerSection.Server, party)))
        assertEquals("", EmojiPickers.title(PickerCell.Header(PickerSection.Server)))
        assertEquals("", EmojiPickers.title(PickerCell.Placeholder(PickerSection.Server, 0)))
    }

    @Test
    fun namesOfTheScreenBecomeASortedCompleteServerList() {
        val server = EmojiPickers.serverEmojisOf(mapOf("zeta" to "id-z", "alfa" to "id-a"))
        assertEquals(listOf("alfa", "zeta"), server.list.map { it.name })
        assertEquals("id-a", server.idByName["alfa"])
        assertTrue(server.complete)
        assertFalse(server.failed)
    }

    // O `:nome` de um campo comum

    private val partySuggestion = EmojiSuggestion(label = "festa", insert = ":festa:", ref = EmojiRef.Custom("id-party"), server = party)

    @Test
    fun pickedSuggestionReplacesTheNameBeforeTheCursor() {
        val edit = assertNotNull(EmojiFieldAssist.pick("oi :fes", 7, partySuggestion))
        assertEquals("oi :festa:", edit.text)
        assertEquals(10, edit.selectionStart)
        assertEquals(10, edit.selectionEnd)
    }

    @Test
    fun pickedSuggestionKeepsTheTextAfterTheCursor() {
        val edit = assertNotNull(EmojiFieldAssist.pick(":fes e mais", 4, partySuggestion))
        assertEquals(":festa: e mais", edit.text)
        assertEquals(7, edit.selectionStart)
    }

    @Test
    fun noSuggestionIsPickedWhereNoShortcodeIsBeingTyped() {
        assertNull(EmojiFieldAssist.pick("oi fes", 6, partySuggestion))
        assertNull(EmojiFieldAssist.pick("oi :fes", 99, partySuggestion))
        assertNull(EmojiFieldAssist.pick("10:30", 5, partySuggestion))
    }
}

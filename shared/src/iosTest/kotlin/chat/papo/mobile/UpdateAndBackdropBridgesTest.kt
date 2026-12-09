package chat.papo.mobile

import chat.papo.mobile.account.ChatBackground
import chat.papo.mobile.account.ChatBackgroundStore
import chat.papo.mobile.platform.IosBackdrop
import chat.papo.mobile.platform.IosServerInfo
import chat.papo.mobile.platform.IosUpdates
import chat.papo.mobile.platform.SettingsScreens
import chat.papo.mobile.platform.backdropOf
import chat.papo.mobile.platform.updatePromptVersion
import chat.papo.mobile.data.api.ServerDto
import chat.papo.mobile.ui.settings.ServerEntry
import chat.papo.mobile.update.AvailableUpdate
import chat.papo.mobile.update.UpdateOutcome
import chat.papo.mobile.update.UpdateReminder
import chat.papo.mobile.update.UpdateState
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** O popup de versão nova, o fundo das conversas e as informações do servidor, como o iOS os entrega às telas. */
class UpdateAndBackdropBridgesTest {
    private val newer = AvailableUpdate("9.9.9")

    // O popup da versão nova

    @Test
    fun popupOpensForAVersionToRemindAboutWhenUnlockedAndOutOfCall() {
        assertEquals("9.9.9", updatePromptVersion(UpdateState(enabled = true, update = newer), unlocked = true, inCall = false))
    }

    @Test
    fun popupNeverOpensLockedOrDuringACall() {
        val state = UpdateState(enabled = true, update = newer)
        assertNull(updatePromptVersion(state, unlocked = false, inCall = false))
        assertNull(updatePromptVersion(state, unlocked = true, inCall = true))
        assertNull(updatePromptVersion(state, unlocked = false, inCall = true))
    }

    @Test
    fun popupWaitsForTheReminderOnceItWasShown() {
        val prompted = UpdateState(enabled = true, update = newer, prompted = true)
        assertNull(updatePromptVersion(prompted, unlocked = true, inCall = false))
    }

    @Test
    fun popupIsOffWithTheNoticesOffOrWithoutANewVersion() {
        assertNull(updatePromptVersion(UpdateState(enabled = false, update = newer), unlocked = true, inCall = false))
        assertNull(updatePromptVersion(UpdateState(enabled = true, update = null), unlocked = true, inCall = false))
    }

    @Test
    fun outcomesAreNumberedForSwift() {
        assertEquals(-1, IosUpdates.outcome(UpdateState(enabled = true, update = null)))
        assertEquals(0, IosUpdates.outcome(UpdateState(enabled = true, update = newer, outcome = UpdateOutcome.Newer)))
        assertEquals(1, IosUpdates.outcome(UpdateState(enabled = true, update = null, outcome = UpdateOutcome.UpToDate)))
        assertEquals(2, IosUpdates.outcome(UpdateState(enabled = true, update = null, outcome = UpdateOutcome.Failed)))
    }

    @Test
    fun remindersFollowTheAndroidOrderAndReleasePageIsTheTag() {
        assertEquals(
            listOf(UpdateReminder.EveryOpen, UpdateReminder.Daily, UpdateReminder.Weekly, UpdateReminder.OncePerVersion),
            IosUpdates.reminders(),
        )
        assertTrue(IosUpdates.releasePage("1.2.3").endsWith("/tag/v1.2.3"))
    }

    @Test
    fun dotFollowsTheNoticesAndWhatWasSeen() {
        assertTrue(UpdateState(enabled = true, update = newer).showDot)
        assertFalse(UpdateState(enabled = true, update = newer, seen = true).showDot)
        assertFalse(UpdateState(enabled = false, update = newer).showDot)
    }

    @Test
    fun installedNotesComeInTheAskedLanguageOrInPortuguese() {
        val json = """{"pt":["a"],"en":["b"],"es":["c"]}"""
        assertEquals(listOf("b"), IosUpdates.installedNotes(json, "en"))
        assertEquals(listOf("c"), IosUpdates.installedNotes(json, "es"))
        assertEquals(listOf("a"), IosUpdates.installedNotes(json, "fr"))
    }

    @Test
    fun unreadableOrPortugueseLessNotesAreNoNotes() {
        assertEquals(emptyList(), IosUpdates.installedNotes("isto não é json", "pt"))
        assertEquals(emptyList(), IosUpdates.installedNotes("", "pt"))
        assertEquals(emptyList(), IosUpdates.installedNotes("""{"en":["b"]}""", "en"))
    }

    // O fundo das conversas

    @Test
    fun backdropKeyTellsTheStoreAndTheVersion() {
        val image = byteArrayOf(1, 2, 3)
        val own = assertNotNull(backdropOf("account", ChatBackground(image, 0.4f, 1)))
        val app = assertNotNull(backdropOf("app", ChatBackground(image, 0.4f, 1)))
        // As versões do fundo do app e as de uma conta se repetem: a chave não pode ser só a versão.
        assertNotEquals(own.key, app.key)
        assertEquals("account/1", own.key)
        assertEquals(0.4f, own.dim)
        assertContentEquals(image, own.image)
    }

    @Test
    fun backdropKeyStaysWhenOnlyTheDimChanges() {
        val image = byteArrayOf(9)
        assertEquals(
            backdropOf("app", ChatBackground(image, 0.2f, 3))?.key,
            backdropOf("app", ChatBackground(image, 0.7f, 3))?.key,
        )
        assertNotEquals(
            backdropOf("app", ChatBackground(image, 0.2f, 3))?.key,
            backdropOf("app", ChatBackground(image, 0.2f, 4))?.key,
        )
    }

    @Test
    fun noBackgroundIsNoBackdrop() {
        assertNull(backdropOf("app", null))
    }

    @Test
    fun backdropLimitsAreTheStoreOnes() {
        assertEquals(ChatBackgroundStore.MAX_PX, IosBackdrop.maxPx())
        assertEquals(ChatBackgroundStore.MAX_DIM, IosBackdrop.maxDim())
        assertEquals(32L * 1024 * 1024, IosBackdrop.maxSourceBytes())
    }

    // Informações do servidor e itens da conta

    @Test
    fun serverCreationDateIsFormattedOnlyWhenReadable() {
        assertNotNull(IosServerInfo.createdAt(ServerDto(createdAt = "2024-05-06T10:00:00Z")))
        assertNull(IosServerInfo.createdAt(ServerDto(createdAt = "ontem")))
        assertNull(IosServerInfo.createdAt(ServerDto(createdAt = null)))
    }

    @Test
    fun blankOwnerIsNoOwner() {
        assertEquals("ana", IosServerInfo.owner(ServerDto(ownerUsername = "ana")))
        assertNull(IosServerInfo.owner(ServerDto(ownerUsername = "  ")))
        assertNull(IosServerInfo.owner(ServerDto(ownerUsername = null)))
    }

    @Test
    fun accountEntriesFollowSessionAndExpiry() {
        val full = SettingsScreens.serverEntries(hasSession = true, expired = false, administers = false, signedOut = false)
        assertTrue(ServerEntry.AccountPrefs in full)
        assertTrue(ServerEntry.ServerInfo in full)
        assertTrue(ServerEntry.SignOut in full)
        assertTrue(ServerEntry.Delete in full)
        assertFalse(ServerEntry.Administration in full)

        val expired = SettingsScreens.serverEntries(hasSession = false, expired = true, administers = true, signedOut = false)
        // Sem sessão não há o que pedir ao servidor, mas as informações do que está guardado e o "Apagar" seguem.
        assertFalse(ServerEntry.AccountPrefs in expired)
        assertFalse(ServerEntry.Blocked in expired)
        assertFalse(ServerEntry.Administration in expired)
        assertTrue(ServerEntry.ServerInfo in expired)
        assertTrue(ServerEntry.Delete in expired)
    }

    @Test
    fun accountSignedOutCanOnlyBeDeleted() {
        val entries = SettingsScreens.serverEntries(hasSession = false, expired = true, administers = false, signedOut = true)
        assertFalse(ServerEntry.SignOut in entries)
        assertTrue(ServerEntry.Delete in entries)
    }

    @Test
    fun administrationNeedsAnAreaAndAValidSession() {
        assertTrue(
            ServerEntry.Administration in SettingsScreens.serverEntries(hasSession = true, expired = false, administers = true, signedOut = false),
        )
    }
}

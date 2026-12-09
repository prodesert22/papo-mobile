package chat.papo.mobile

import chat.papo.mobile.chat.ActiveMute
import chat.papo.mobile.chat.ChannelNotificationSettings
import chat.papo.mobile.chat.LevelFailure
import chat.papo.mobile.chat.LevelFailureReason
import chat.papo.mobile.chat.LevelSave
import chat.papo.mobile.chat.Mute
import chat.papo.mobile.chat.MuteSource
import chat.papo.mobile.chat.NotificationLevel
import chat.papo.mobile.chat.ServerNotificationSettings
import chat.papo.mobile.platform.MuteKind
import chat.papo.mobile.platform.TriChoice
import chat.papo.mobile.platform.channelNotifState
import chat.papo.mobile.platform.notifMute
import chat.papo.mobile.platform.serverNotifState
import chat.papo.mobile.platform.triChoice
import chat.papo.mobile.platform.value
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** O que as telas de notificação do iOS leem das configurações de uma conta, com as regras da folha do Android. */
class NotificationBridgesTest {
    private val now = Instant.fromEpochSeconds(1_800_000_000)
    private val later = Instant.fromEpochSeconds(1_800_003_600)

    // O silêncio

    @Test
    fun noMuteIsAbsent() {
        val mute = notifMute(null, inheritedFromServer = true, canUnmute = false, now = now)
        assertEquals(MuteKind.Absent, mute.kind)
        assertNull(mute.until)
        assertFalse(mute.canUnmute)
    }

    @Test
    fun aServerMuteSeenFromAChannelOnlySaysTheServerMuted() {
        val mute = notifMute(ActiveMute(MuteSource.Server, later), inheritedFromServer = true, canUnmute = false, now = now)
        assertEquals(MuteKind.ByServer, mute.kind)
        assertNull(mute.until)
        assertFalse(mute.canUnmute)
    }

    @Test
    fun aServerMuteSeenFromTheServerHasItsEnd() {
        val mute = notifMute(ActiveMute(MuteSource.Server, later), inheritedFromServer = false, canUnmute = true, now = now)
        assertEquals(MuteKind.Until, mute.kind)
        assertTrue(assertNotNull(mute.until).isNotEmpty())
        assertTrue(mute.canUnmute)
    }

    @Test
    fun aMuteWithoutEndLastsUntilTheUserUnmutes() {
        val mute = notifMute(ActiveMute(MuteSource.Channel, null), inheritedFromServer = true, canUnmute = true, now = now)
        assertEquals(MuteKind.Forever, mute.kind)
        assertNull(mute.until)
        assertTrue(mute.canUnmute)
    }

    // Escolhas que seguem o servidor

    @Test
    fun aChoiceThatFollowsTheServerRoundTrips() {
        assertEquals(TriChoice.Inherit, triChoice(null))
        assertEquals(TriChoice.On, triChoice(true))
        assertEquals(TriChoice.Off, triChoice(false))
        assertNull(TriChoice.Inherit.value())
        assertEquals(true, TriChoice.On.value())
        assertEquals(false, TriChoice.Off.value())
    }

    // O servidor

    @Test
    fun theServerStateCarriesWhatTheAccountScreenShows() {
        val state = serverNotifState(
            ServerNotificationSettings(
                level = NotificationLevel.All,
                suppressEveryone = true,
                suppressMentions = false,
                mute = Mute(until = later),
                sync = false,
            ),
            now,
        )
        assertEquals(NotificationLevel.All, state.level)
        assertTrue(state.suppressEveryone)
        assertFalse(state.suppressMentions)
        assertFalse(state.sync)
        assertEquals(MuteKind.Until, state.mute.kind)
        assertTrue(state.mute.canUnmute)
    }

    @Test
    fun anExpiredServerMuteIsGone() {
        val state = serverNotifState(ServerNotificationSettings(mute = Mute(until = Instant.fromEpochSeconds(1_799_999_000))), now)
        assertEquals(MuteKind.Absent, state.mute.kind)
        assertFalse(state.mute.canUnmute)
    }

    // Um canal

    private fun channelState(
        channel: ChannelNotificationSettings = ChannelNotificationSettings(),
        server: ServerNotificationSettings = ServerNotificationSettings(),
        serverLevel: NotificationLevel = NotificationLevel.OnlyMentions,
        save: LevelSave = LevelSave(),
    ) = channelNotifState("c1", server, channel, serverLevel, save, now)

    @Test
    fun aChannelWithoutChoicesFollowsTheServer() {
        val state = channelState(server = ServerNotificationSettings(suppressEveryone = true, sync = true))
        assertTrue(state.synced)
        assertNull(state.level)
        assertEquals(TriChoice.Inherit, state.suppressEveryone)
        assertTrue(state.serverSuppressEveryone)
        assertEquals(TriChoice.Inherit, state.suppressMentions)
        assertEquals(TriChoice.Inherit, state.sync)
        assertTrue(state.serverSync)
        assertEquals(MuteKind.Absent, state.mute.kind)
    }

    @Test
    fun aSyncedChannelShowsTheLevelTheServerKeeps() {
        val state = channelState(serverLevel = NotificationLevel.Nothing)
        assertTrue(state.synced)
        assertEquals(NotificationLevel.Nothing, state.serverLevel)
    }

    @Test
    fun aChannelWithSyncOffKeepsItsOwnLevelOnThisDevice() {
        val state = channelState(
            channel = ChannelNotificationSettings(level = NotificationLevel.All, sync = false),
            server = ServerNotificationSettings(level = NotificationLevel.Nothing),
        )
        assertFalse(state.synced)
        assertEquals(NotificationLevel.All, state.level)
        assertEquals(NotificationLevel.Nothing, state.defaultLevel)
        assertEquals(TriChoice.Off, state.sync)
    }

    @Test
    fun theChannelsOwnChoicesAreReadBack() {
        val state = channelState(channel = ChannelNotificationSettings(suppressEveryone = false, suppressMentions = true))
        assertEquals(TriChoice.Off, state.suppressEveryone)
        assertEquals(TriChoice.On, state.suppressMentions)
    }

    @Test
    fun theChannelsOwnMuteCanBeUndoneButTheServersCannot() {
        val own = channelState(channel = ChannelNotificationSettings(mute = Mute(until = later)))
        assertEquals(MuteKind.Until, own.mute.kind)
        assertTrue(own.mute.canUnmute)

        val inherited = channelState(server = ServerNotificationSettings(mute = Mute(until = later)))
        assertEquals(MuteKind.ByServer, inherited.mute.kind)
        assertFalse(inherited.mute.canUnmute)
    }

    @Test
    fun theSaveInProgressAndItsFailureBelongToTheirOwnChannel() {
        val saving = channelState(save = LevelSave(savingChannelId = "c1"))
        assertTrue(saving.saving)
        assertNull(saving.failure)

        val failed = channelState(save = LevelSave(failure = LevelFailure("c1", LevelFailureReason.RateLimited)))
        assertFalse(failed.saving)
        assertEquals(LevelFailureReason.RateLimited, failed.failure)

        val other = channelState(save = LevelSave(savingChannelId = "c2", failure = LevelFailure("c2", LevelFailureReason.Forbidden)))
        assertFalse(other.saving)
        assertNull(other.failure)
    }
}

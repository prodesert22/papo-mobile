package chat.papo.mobile

import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.ChannelGrant
import chat.papo.mobile.chat.ChannelNotificationSettings
import chat.papo.mobile.chat.ChannelType
import chat.papo.mobile.chat.Dm
import chat.papo.mobile.chat.DmNotificationSettings
import chat.papo.mobile.chat.MentionCounts
import chat.papo.mobile.chat.Mute
import chat.papo.mobile.chat.PermissionSnapshot
import chat.papo.mobile.chat.ServerNotificationSettings
import chat.papo.mobile.chat.User
import chat.papo.mobile.platform.HomeRows
import chat.papo.mobile.platform.homeRows
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** As linhas da lista de canais do iOS: o que o `ChannelListPane` do Android decide por linha, calculado em Kotlin. */
class HomeBridgesTest {
    private val now = Instant.fromEpochSeconds(1_800_000_000)

    private fun channel(id: String, type: ChannelType = ChannelType.Text, unread: Boolean = false, parentId: String? = null) = Channel(
        id = id,
        name = id,
        type = type,
        position = 0,
        topic = null,
        parentId = parentId,
        lastMessageId = if (unread) "m2" else "m1",
        lastMessageAt = null,
        lastMessageText = null,
        lastMessageAuthor = null,
        lastReadMessage = "m1",
        notification = null,
    )

    private fun dm(id: String, unread: Int = 0) = Dm(id = id, userId = "u-$id", lastMessageId = null, lastMessageText = null, lastMessageAt = null, unreadCount = unread)

    private fun user(id: String, name: String) = User(
        id = id,
        username = name,
        nickname = null,
        statusMessage = null,
        typingPhrase = null,
        banned = false,
        roleColor = null,
        avatarVersion = 0,
    )

    /** Quem fala: a conta "me" tem o cargo "r1", e cada canal de voz dá o que o teste precisa. */
    private fun permissions(vararg grants: Pair<String, List<ChannelGrant>>) = PermissionSnapshot(
        ownerId = "owner",
        ownerKnown = true,
        roles = emptyMap(),
        userRoles = mapOf("me" to setOf("r1")),
        usersComplete = true,
        grants = grants.toMap(),
    )

    private fun grant(read: Boolean, voice: Boolean) = listOf(ChannelGrant("r1", read = read, send = true, delete = false, voice = voice))

    private fun rows(
        channels: List<Channel> = emptyList(),
        dms: List<Dm> = emptyList(),
        permissions: PermissionSnapshot = PermissionSnapshot.EMPTY,
        users: Map<String, User> = emptyMap(),
        voice: Map<String, Set<String>> = emptyMap(),
        server: ServerNotificationSettings = ServerNotificationSettings(),
        channelSettings: Map<String, ChannelNotificationSettings> = emptyMap(),
        dmSettings: Map<String, DmNotificationSettings> = emptyMap(),
        mentions: MentionCounts = MentionCounts(emptyMap(), emptyMap(), 0, false),
    ): HomeRows = homeRows(channels, dms, permissions, "me", users, voice, server, channelSettings, dmSettings, mentions, now)

    // Estilo da linha de um canal

    @Test
    fun aReadChannelIsPlain() {
        val row = assertNotNull(rows(channels = listOf(channel("a"))).channels["a"])
        assertFalse(row.emphasized)
        assertFalse(row.dimmed)
        assertFalse(row.showDot)
        assertNull(row.badge)
    }

    @Test
    fun anUnreadChannelIsEmphasizedWithTheDot() {
        val row = assertNotNull(rows(channels = listOf(channel("a", unread = true))).channels["a"])
        assertTrue(row.emphasized)
        assertTrue(row.showDot)
        assertNull(row.badge)
    }

    @Test
    fun mentionsTakeTheDotsPlaceWithTheNumber() {
        val counts = MentionCounts(mapOf("a" to 3), emptyMap(), 3, false)
        val row = assertNotNull(rows(channels = listOf(channel("a", unread = true)), mentions = counts).channels["a"])
        assertTrue(row.emphasized)
        assertFalse(row.showDot)
        assertEquals("3", row.badge)
    }

    @Test
    fun aPartialMentionCountCarriesThePlus() {
        val counts = MentionCounts(mapOf("a" to 2), emptyMap(), 2, true)
        assertEquals("2+", rows(channels = listOf(channel("a")), mentions = counts).channels["a"]?.badge)
    }

    @Test
    fun aMutedChannelIsDimmedLosesTheDotAndKeepsTheMentionNumber() {
        val muted = mapOf("a" to ChannelNotificationSettings(mute = Mute()))
        val counts = MentionCounts(mapOf("a" to 1), emptyMap(), 1, false)
        val row = assertNotNull(rows(channels = listOf(channel("a", unread = true)), channelSettings = muted, mentions = counts).channels["a"])
        assertTrue(row.dimmed)
        assertFalse(row.emphasized)
        assertFalse(row.showDot)
        assertEquals("1", row.badge)
    }

    @Test
    fun aMutedServerDimsItsChannelsAndANotYetExpiredMuteStillCounts() {
        val server = ServerNotificationSettings(mute = Mute(until = Instant.fromEpochSeconds(1_800_000_100)))
        assertTrue(assertNotNull(rows(channels = listOf(channel("a")), server = server).channels["a"]).dimmed)
    }

    @Test
    fun anExpiredMuteDoesNotDim() {
        val server = ServerNotificationSettings(mute = Mute(until = Instant.fromEpochSeconds(1_799_999_999)))
        assertFalse(assertNotNull(rows(channels = listOf(channel("a")), server = server).channels["a"]).dimmed)
    }

    @Test
    fun categoriesHaveNoRow() {
        val result = rows(channels = listOf(channel("cat", ChannelType.Category), channel("a", parentId = "cat")))
        assertNull(result.channels["cat"])
        assertNotNull(result.channels["a"])
    }

    // Canal de voz

    @Test
    fun aVoiceChannelTheAccountCanJoinAndReadHasTheChatButton() {
        val row = assertNotNull(
            rows(channels = listOf(channel("v", ChannelType.Voice)), permissions = permissions("v" to grant(read = true, voice = true))).channels["v"],
        )
        assertTrue(row.joinsCall)
        assertTrue(row.chatButton)
    }

    @Test
    fun aVoiceChannelWithoutReadingJoinsTheCallButHasNoChatButton() {
        val row = assertNotNull(
            rows(channels = listOf(channel("v", ChannelType.Voice)), permissions = permissions("v" to grant(read = false, voice = true))).channels["v"],
        )
        assertTrue(row.joinsCall)
        assertFalse(row.chatButton)
    }

    @Test
    fun aVoiceChannelWithoutVoicePermissionOpensTheChatInstead() {
        val row = assertNotNull(
            rows(channels = listOf(channel("v", ChannelType.Voice)), permissions = permissions("v" to grant(read = true, voice = false))).channels["v"],
        )
        assertFalse(row.joinsCall)
        assertFalse(row.chatButton)
    }

    @Test
    fun aTextChannelNeverJoinsACall() {
        val row = assertNotNull(rows(channels = listOf(channel("a")), permissions = permissions("a" to grant(read = true, voice = true))).channels["a"])
        assertFalse(row.joinsCall)
        assertFalse(row.chatButton)
        assertTrue(row.voiceShown.isEmpty())
    }

    @Test
    fun theVoiceRosterIsSortedByNameAndCutAtTheLimit() {
        val people = ('a'..'g').associate { "u$it" to user("u$it", "pessoa-$it") }
        val row = assertNotNull(
            rows(channels = listOf(channel("v", ChannelType.Voice)), users = people, voice = mapOf("v" to people.keys.reversed().toSet())).channels["v"],
        )
        assertEquals(listOf("ua", "ub", "uc", "ud", "ue"), row.voiceShown)
        assertEquals(2, row.voiceMore)
    }

    @Test
    fun anEmptyVoiceChannelListsNobody() {
        val row = assertNotNull(rows(channels = listOf(channel("v", ChannelType.Voice))).channels["v"])
        assertTrue(row.voiceShown.isEmpty())
        assertEquals(0, row.voiceMore)
    }

    // Conversas diretas

    @Test
    fun anUnreadDirectConversationShowsItsCountAsTheBadge() {
        val counts = MentionCounts(emptyMap(), mapOf("d" to 4), 4, false)
        val row = assertNotNull(rows(dms = listOf(dm("d", unread = 4)), mentions = counts).dms["d"])
        assertTrue(row.emphasized)
        assertFalse(row.showDot)
        assertEquals("4", row.badge)
    }

    @Test
    fun aReadDirectConversationIsPlain() {
        val row = assertNotNull(rows(dms = listOf(dm("d"))).dms["d"])
        assertFalse(row.emphasized)
        assertNull(row.badge)
    }

    @Test
    fun aMutedDirectConversationIsDimmedButKeepsItsNumber() {
        val counts = MentionCounts(emptyMap(), mapOf("d" to 2), 2, false)
        val settings = mapOf("d" to DmNotificationSettings(mute = Mute()))
        val row = assertNotNull(rows(dms = listOf(dm("d", unread = 2)), dmSettings = settings, mentions = counts).dms["d"])
        assertTrue(row.dimmed)
        assertFalse(row.emphasized)
        assertEquals("2", row.badge)
    }

    @Test
    fun aMutedServerDoesNotDimDirectConversations() {
        val server = ServerNotificationSettings(mute = Mute())
        assertFalse(assertNotNull(rows(dms = listOf(dm("d")), server = server).dms["d"]).dimmed)
    }

    // Selos das abas

    @Test
    fun theTabsCountMentionsNotUnreadConversations() {
        val counts = MentionCounts(mapOf("a" to 2, "b" to 1), mapOf("d" to 5), 8, false)
        val result = rows(channels = listOf(channel("a", unread = true), channel("b"), channel("c", unread = true)), dms = listOf(dm("d", unread = 5)), mentions = counts)
        assertEquals("3", result.channelsTabBadge)
        assertEquals("5", result.directTabBadge)
    }

    @Test
    fun withoutMentionsTheTabsHaveNoBadge() {
        val result = rows(channels = listOf(channel("a", unread = true)), dms = listOf(dm("d")))
        assertNull(result.channelsTabBadge)
        assertNull(result.directTabBadge)
    }
}

package chat.papo.mobile

import chat.papo.mobile.chat.EmojiRef
import chat.papo.mobile.chat.ServerEmoji
import chat.papo.mobile.chat.ServerEmojis
import chat.papo.mobile.data.api.DisplayConfig
import chat.papo.mobile.data.api.NotificationsConfig
import chat.papo.mobile.data.api.UserConfig
import chat.papo.mobile.platform.IosAccountPreferences
import chat.papo.mobile.platform.resolveDoubleTapEmoji
import chat.papo.mobile.platform.withDensity
import chat.papo.mobile.platform.withFontSize
import chat.papo.mobile.platform.withNotifications
import chat.papo.mobile.platform.withTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** As preferências da conta e o emoji do toque duplo por conta, como o iOS os entrega às telas. */
class PreferencesBridgesTest {
    private val base = UserConfig()

    // Mudanças das preferências

    @Test
    fun knownThemeIsApplied() {
        assertEquals("dark", base.withTheme("dark").theme)
        assertEquals("light", base.withTheme("dark").withTheme("light").theme)
    }

    @Test
    fun unknownThemeIsIgnored() {
        assertEquals(base, base.withTheme("oled"))
        assertEquals(base, base.withTheme(""))
    }

    @Test
    fun fontSizeAndDensityAcceptOnlyWhatTheServerKnows() {
        assertEquals("huge", base.withFontSize("huge").display.fontSize)
        assertEquals(base, base.withFontSize("giant"))
        assertEquals("comfortable", base.withDensity("comfortable").display.messageDensity)
        assertEquals(base, base.withDensity("tight"))
    }

    @Test
    fun notificationChangeTouchesOnlyItsField() {
        val changed = base.withNotifications { it.copy(sound = false) }
        assertEquals(NotificationsConfig(enabled = true, messagePreview = true, sound = false, mentions = true), changed.notifications)
        assertEquals(base.display, changed.display)
        assertEquals(base.theme, changed.theme)
    }

    @Test
    fun choicesAreTheOnesTheAndroidScreenOffers() {
        assertEquals(listOf("system", "light", "dark"), IosAccountPreferences.themes())
        assertEquals(listOf("small", "medium", "huge"), IosAccountPreferences.fontSizes())
        assertEquals(listOf("compact", "normal", "comfortable"), IosAccountPreferences.densities())
    }

    // A exibição que as telas aplicam

    @Test
    fun defaultDisplayIsTheNormalOne() {
        val display = IosAccountPreferences.display(base)
        assertEquals(1f, display.textScale)
        assertEquals(8f, display.groupTop)
        assertEquals(1f, display.followTop)
        assertTrue(display.showTimestamps)
        assertTrue(display.showAvatars)
    }

    @Test
    fun textSizeScalesTheText() {
        assertEquals(0.875f, IosAccountPreferences.display(config(fontSize = "small")).textScale)
        assertEquals(1f, IosAccountPreferences.display(config(fontSize = "medium")).textScale)
        assertEquals(1.25f, IosAccountPreferences.display(config(fontSize = "huge")).textScale)
    }

    @Test
    fun densityMovesTheSpacing() {
        val compact = IosAccountPreferences.display(config(density = "compact"))
        assertEquals(4f, compact.groupTop)
        assertEquals(0f, compact.followTop)
        val comfortable = IosAccountPreferences.display(config(density = "comfortable"))
        assertEquals(14f, comfortable.groupTop)
        assertEquals(3f, comfortable.followTop)
    }

    @Test
    fun unknownDisplayValuesFallBackToTheDefault() {
        val display = IosAccountPreferences.display(config(fontSize = "enormous", density = "airy"))
        assertEquals(1f, display.textScale)
        assertEquals(8f, display.groupTop)
        assertEquals(1f, display.followTop)
    }

    @Test
    fun timeAndPicturesFollowTheirSwitches() {
        val display = IosAccountPreferences.display(
            UserConfig(display = DisplayConfig(showTimestamps = false, showAvatars = false)),
        )
        assertFalse(display.showTimestamps)
        assertFalse(display.showAvatars)
    }

    private fun config(fontSize: String = "medium", density: String = "normal") =
        UserConfig(display = DisplayConfig(fontSize = fontSize, messageDensity = density))

    // O emoji do toque duplo de uma conta

    private val serverEmojis = ServerEmojis(list = listOf(ServerEmoji("e1", "party")), complete = true)

    @Test
    fun accountWithoutItsOwnEmojiUsesTheAppOne() {
        val value = resolveDoubleTapEmoji(null, "👍", serverEmojis)
        assertFalse(value.own)
        assertEquals("👍", value.unicode)
        assertNull(value.serverId)
    }

    @Test
    fun accountUnicodeEmojiWins() {
        val value = resolveDoubleTapEmoji(EmojiRef.Unicode("🔥"), "👍", serverEmojis)
        assertTrue(value.own)
        assertEquals("🔥", value.unicode)
    }

    @Test
    fun accountServerEmojiCarriesItsName() {
        val value = resolveDoubleTapEmoji(EmojiRef.Custom("e1"), "👍", serverEmojis)
        assertTrue(value.own)
        assertNull(value.unicode)
        assertEquals("e1", value.serverId)
        assertEquals("party", value.serverName)
    }

    @Test
    fun serverEmojiThatWasDeletedFallsBackToTheAppOne() {
        val value = resolveDoubleTapEmoji(EmojiRef.Custom("gone"), "👍", serverEmojis)
        assertEquals("👍", value.unicode)
        assertNull(value.serverId)
    }

    @Test
    fun serverEmojiIsKeptWhileTheListIsStillLoading() {
        val loading = ServerEmojis(complete = false)
        val value = resolveDoubleTapEmoji(EmojiRef.Custom("e9"), "👍", loading)
        assertEquals("e9", value.serverId)
        // Sem o nome na lista, a tela mostra o id.
        assertEquals("e9", value.serverName)
    }
}

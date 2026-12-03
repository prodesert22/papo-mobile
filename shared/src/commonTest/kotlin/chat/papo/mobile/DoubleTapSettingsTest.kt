package chat.papo.mobile

import chat.papo.mobile.chat.DoubleTapAction
import chat.papo.mobile.chat.DoubleTapChoice
import chat.papo.mobile.chat.DoubleTapSettings
import chat.papo.mobile.chat.EmojiRef
import chat.papo.mobile.chat.ServerEmoji
import chat.papo.mobile.chat.ServerEmojis
import chat.papo.mobile.chat.doubleTapEmoji
import chat.papo.mobile.security.AppPrefs
import kotlin.test.Test
import kotlin.test.assertEquals

/** A escolha do toque duplo numa mensagem, nas preferências do app. */
class DoubleTapSettingsTest {
    private class Prefs : AppPrefs {
        val values = HashMap<String, String>()
        override fun getString(key: String): String? = values[key]
        override fun putString(key: String, value: String?) {
            if (value == null) values.remove(key) else values[key] = value
        }
    }

    @Test
    fun semEscolhaReageComOPolegarComoAntes() {
        assertEquals(DoubleTapChoice(DoubleTapAction.React, "👍"), DoubleTapSettings(Prefs()).choice.value)
    }

    @Test
    fun aAcaoEscolhidaFicaGuardadaEOEmojiTambem() {
        val prefs = Prefs()
        val settings = DoubleTapSettings(prefs)
        settings.setEmoji("🔥")
        settings.setAction(DoubleTapAction.Copy)

        assertEquals(DoubleTapChoice(DoubleTapAction.Copy, "🔥"), settings.choice.value)
        // Abrir o app de novo lê o mesmo; voltar a reagir usa o emoji escolhido antes.
        val again = DoubleTapSettings(prefs)
        assertEquals(DoubleTapChoice(DoubleTapAction.Copy, "🔥"), again.choice.value)
        again.setAction(DoubleTapAction.React)
        assertEquals(DoubleTapChoice(DoubleTapAction.React, "🔥"), DoubleTapSettings(prefs).choice.value)
    }

    @Test
    fun escolherUmEmojiPassaAReagirComEle() {
        val settings = DoubleTapSettings(Prefs())
        settings.setAction(DoubleTapAction.Off)
        settings.setEmoji("👨‍👩‍👧‍👦")
        assertEquals(DoubleTapChoice(DoubleTapAction.React, "👨‍👩‍👧‍👦"), settings.choice.value)
    }

    @Test
    fun todasAsAcoesVoltamComoForamGravadas() {
        for (action in DoubleTapAction.entries) {
            val prefs = Prefs()
            DoubleTapSettings(prefs).setAction(action)
            assertEquals(action, DoubleTapSettings(prefs).choice.value.action)
        }
    }

    @Test
    fun oQueNaoSeReconheceVoltaAoPadrao() {
        val prefs = Prefs().apply {
            values["messages.doubleTap"] = "explodir"
            values["messages.doubleTap.emoji"] = "dois emojis"
        }
        assertEquals(DoubleTapChoice.Default, DoubleTapSettings(prefs).choice.value)
        prefs.values["messages.doubleTap.emoji"] = "x".repeat(33)
        assertEquals("👍", DoubleTapSettings(prefs).choice.value.emoji)
    }

    // --- o emoji com que a conta reage

    private val custom = EmojiRef.Custom("0b5f6a48-0000-4000-8000-000000000001")
    private val listed = ServerEmojis(list = listOf(ServerEmoji(custom.id, "teste")), complete = true)

    @Test
    fun aContaSemEmojiProprioUsaODoApp() {
        assertEquals(EmojiRef.Unicode("🔥"), doubleTapEmoji(null, "🔥", listed))
    }

    @Test
    fun oEmojiDaContaValeNoLugarDoDoApp() {
        assertEquals(EmojiRef.Unicode("😂"), doubleTapEmoji(EmojiRef.Unicode("😂"), "🔥", listed))
        assertEquals(custom, doubleTapEmoji(custom, "🔥", listed))
        // Com a lista do servidor ainda por ler, o emoji dele vale: não se sabe que sumiu.
        assertEquals(custom, doubleTapEmoji(custom, "🔥", ServerEmojis()))
    }

    @Test
    fun umEmojiDoServidorQueSumiuVoltaAoDoApp() {
        assertEquals(EmojiRef.Unicode("🔥"), doubleTapEmoji(custom, "🔥", ServerEmojis(complete = true)))
    }

    @Test
    fun emojiQueNaoServeNaoMudaAEscolha() {
        val settings = DoubleTapSettings(Prefs())
        settings.setAction(DoubleTapAction.Reply)
        settings.setEmoji("")
        settings.setEmoji("a b")
        assertEquals(DoubleTapChoice(DoubleTapAction.Reply, "👍"), settings.choice.value)
    }
}

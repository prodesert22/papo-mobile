package chat.papo.mobile

import chat.papo.mobile.chat.DoubleTapAction
import chat.papo.mobile.chat.DoubleTapChoice
import chat.papo.mobile.chat.DoubleTapSettings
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

    @Test
    fun emojiQueNaoServeNaoMudaAEscolha() {
        val settings = DoubleTapSettings(Prefs())
        settings.setAction(DoubleTapAction.Reply)
        settings.setEmoji("")
        settings.setEmoji("a b")
        assertEquals(DoubleTapChoice(DoubleTapAction.Reply, "👍"), settings.choice.value)
    }
}

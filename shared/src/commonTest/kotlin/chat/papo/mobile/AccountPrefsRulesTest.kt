package chat.papo.mobile

import androidx.compose.ui.unit.dp
import chat.papo.mobile.account.ServerTheme
import chat.papo.mobile.chat.MessageKind
import chat.papo.mobile.chat.accountKind
import chat.papo.mobile.data.api.DisplayConfig
import chat.papo.mobile.data.api.NotificationsConfig
import chat.papo.mobile.ui.chat.MessageDisplay
import chat.papo.mobile.ui.chat.messageDisplayOf
import chat.papo.mobile.ui.theme.ThemeMode
import chat.papo.mobile.ui.theme.ThemeSpec
import chat.papo.mobile.ui.theme.accountThemeSpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** O que cada preferência que o servidor guarda da conta muda no app: exibição das mensagens, tema e menções. */
class AccountPrefsRulesTest {
    @Test
    fun padraoDoServidorEOPadraoDoApp() {
        assertEquals(MessageDisplay(), messageDisplayOf(DisplayConfig()))
    }

    @Test
    fun tamanhoEspacamentoHorarioEFotos() {
        val small = messageDisplayOf(DisplayConfig(fontSize = "small", messageDensity = "compact", showTimestamps = false, showAvatars = false))
        assertEquals(MessageDisplay(0.875f, 4.dp, 0.dp, showTimestamps = false, showAvatars = false), small)
        val big = messageDisplayOf(DisplayConfig(fontSize = "huge", messageDensity = "comfortable"))
        assertEquals(1.25f, big.textScale)
        assertEquals(14.dp, big.groupTop)
        assertEquals(3.dp, big.followTop)
    }

    @Test
    fun valorDesconhecidoValeComoPadrao() {
        assertEquals(MessageDisplay(), messageDisplayOf(DisplayConfig(fontSize = "giant", messageDensity = "airy")))
    }

    private val global = ThemeSpec(mode = ThemeMode.Oled)

    @Test
    fun temaProprioDoServidorManda() {
        val own = ThemeSpec(mode = ThemeMode.Light)
        assertSame(own, accountThemeSpec(global, ServerTheme.Own(own), "dark"))
    }

    @Test
    fun systemDoServidorNaoMexeNoModoDoApp() {
        assertSame(global, accountThemeSpec(global, ServerTheme.UseApp, "system"))
        assertSame(global, accountThemeSpec(global, null, "algo-novo"))
    }

    @Test
    fun claroEEscuroDoServidorTrocamOModoMasEscuroMantemOOled() {
        assertEquals(ThemeMode.Light, accountThemeSpec(global, ServerTheme.UseApp, "light").mode)
        assertSame(global, accountThemeSpec(global, ServerTheme.UseApp, "dark"))
        assertEquals(ThemeMode.Dark, accountThemeSpec(ThemeSpec(mode = ThemeMode.System), null, "dark").mode)
    }

    @Test
    fun semMencoesAMencaoValeComoMensagemComum() {
        val off = NotificationsConfig(mentions = false)
        assertEquals(MessageKind.Plain, accountKind(MessageKind.Mention, off))
        assertEquals(MessageKind.Everyone, accountKind(MessageKind.Everyone, off))
        assertEquals(MessageKind.Mention, accountKind(MessageKind.Mention, NotificationsConfig()))
    }
}

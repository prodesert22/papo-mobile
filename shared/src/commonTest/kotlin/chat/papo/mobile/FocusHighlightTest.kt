package chat.papo.mobile

import chat.papo.mobile.ui.chat.FocusHighlight
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class FocusHighlightTest {
    @Test
    fun oDestaqueDuraDoisSegundosEMeio() {
        assertEquals(2500.milliseconds, FocusHighlight.DURATION)
    }

    @Test
    fun comAnimacoesAcenderEApagarCabemNaDuracao() {
        val hold = FocusHighlight.hold(animationsOff = false)

        assertEquals(FocusHighlight.DURATION, hold + FocusHighlight.FADE * 2)
        assertTrue(hold > FocusHighlight.FADE, "tempo aceso curto: $hold")
    }

    @Test
    fun semAnimacoesFicaAcesoADuracaoToda() {
        assertEquals(FocusHighlight.DURATION, FocusHighlight.hold(animationsOff = true))
    }
}

package chat.papo.mobile

import chat.papo.mobile.ui.chat.FocusPulse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class FocusPulseTest {
    @Test
    fun comAnimacoesPiscaTresVezesAcendendoEApagando() {
        val steps = FocusPulse.schedule(animationsOff = false)

        assertEquals(FocusPulse.PULSES * 2, steps.size)
        assertEquals(List(FocusPulse.PULSES * 2) { it % 2 == 0 }, steps.map { it.lit })
    }

    @Test
    fun comecaAcesoETerminaApagadoParaAMensagemFicarComoAsOutras() {
        val steps = FocusPulse.schedule(animationsOff = false)

        assertTrue(steps.first().lit)
        assertFalse(steps.last().lit)
    }

    @Test
    fun duraCercaDeDoisSegundosEMeio() {
        val total = FocusPulse.schedule(animationsOff = false).fold(0.milliseconds) { sum, step -> sum + step.duration }

        assertTrue((total - 2500.milliseconds).absoluteValue < 2.milliseconds, "duração: $total")
    }

    @Test
    fun cadaPassoComportaATransicaoEmAcendeEApaga() {
        FocusPulse.schedule(animationsOff = false).forEach { assertTrue(it.duration > FocusPulse.FADE, "passo curto: $it") }
    }

    @Test
    fun semAnimacoesFicaAcesoSemPiscarPeloTempoDeSempre() {
        val steps = FocusPulse.schedule(animationsOff = true)

        assertEquals(1, steps.size)
        assertTrue(steps.single().lit)
        assertEquals(4.seconds, steps.single().duration)
    }
}

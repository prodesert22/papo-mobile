package chat.papo.mobile.ui.chat

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Um trecho do destaque: a mensagem fica acesa ([lit]) ou apagada por [duration]. */
data class FocusStep(val lit: Boolean, val duration: Duration)

/**
 * O destaque da mensagem aberta por um salto (notificação, "ir à original", busca, fixadas, caixa de notificações): ela
 * pisca [PULSES] vezes em [TOTAL] e volta a ser como as outras. Com as animações do sistema desligadas, fica acesa por
 * [FIXED], sem piscar. Só as regras de tempo, sem tela: quem desenha segue [schedule] passo a passo.
 */
object FocusPulse {
    const val PULSES = 3
    val TOTAL: Duration = 2500.milliseconds

    /** Quanto o destaque fixo dura (o que valia antes de piscar). */
    val FIXED: Duration = 4.seconds

    /** Quanto leva a mudança de um passo para o seguinte; cabe em qualquer passo de [schedule] com animação. */
    val FADE: Duration = 150.milliseconds

    private val PERIOD = TOTAL / PULSES

    // Acesa um pouco mais que apagada: o olho lê o piscar pelo que acende.
    private val LIT = PERIOD * 0.6

    /** Os passos do destaque, na ordem; o último termina o efeito. [animationsOff]: as animações do sistema estão desligadas. */
    fun schedule(animationsOff: Boolean): List<FocusStep> {
        if (animationsOff) return listOf(FocusStep(lit = true, duration = FIXED))
        return List(PULSES) { listOf(FocusStep(lit = true, duration = LIT), FocusStep(lit = false, duration = PERIOD - LIT)) }.flatten()
    }
}

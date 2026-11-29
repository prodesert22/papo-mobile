package chat.papo.mobile.ui.chat

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * O destaque da mensagem aberta por um salto (notificação, "ir à original", busca, fixadas, caixa de notificações): ela
 * fica acesa por [DURATION], sem piscar, e volta a ser como as outras. Só as regras de tempo, sem tela.
 */
object FocusHighlight {
    /** Quanto a mensagem fica destacada, contando o acender e o apagar. */
    val DURATION: Duration = 2500.milliseconds

    /** Quanto leva para acender e para apagar; com as animações do sistema desligadas a troca é seca. */
    val FADE: Duration = 150.milliseconds

    /** O tempo que a mensagem passa toda acesa, entre o acender e o apagar. [animationsOff]: sem transição, é o tempo todo. */
    fun hold(animationsOff: Boolean): Duration = if (animationsOff) DURATION else DURATION - FADE * 2
}

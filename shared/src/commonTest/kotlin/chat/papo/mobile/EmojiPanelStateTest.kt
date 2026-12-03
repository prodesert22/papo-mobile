package chat.papo.mobile

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import chat.papo.mobile.ui.chat.EmojiPanelState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A grade de emojis dentro da gaveta. As animações da gaveta vão para um despachante que o teste nunca anda: só o que o
 * arraste faz na hora conta.
 */
class EmojiPanelStateTest {
    private fun openPanel(): EmojiPanelState = EmojiPanelState(CoroutineScope(StandardTestDispatcher())).apply {
        collapsed = 1000f
        expandedExtra = 500f
        flingThreshold = 100f
        open(keyboardVisible = true)
    }

    private fun EmojiPanelState.scroll(y: Float): Offset = nestedScroll.onPreScroll(Offset(0f, y), NestedScrollSource.UserInput)

    @Test
    fun oArrasteQueAbreAGavetaNaoRolaAGradeNemDepoisDoTopo() = runTest {
        val panel = openPanel()

        // Dedo para cima: a gaveta sobe e fica com tudo, também o que passa do topo dela.
        assertEquals(Offset(0f, -300f), panel.scroll(-300f))
        assertEquals(300f, panel.extra)
        assertEquals(Offset(0f, -400f), panel.scroll(-400f))
        assertEquals(500f, panel.extra)
        assertEquals(Offset(0f, -200f), panel.scroll(-200f))
        // O arremesso no fim também é da gaveta, não da grade.
        assertEquals(Velocity(0f, -3000f), panel.nestedScroll.onPreFling(Velocity(0f, -3000f)))
    }

    @Test
    fun comAGavetaAbertaOArrasteSeguinteRolaAGrade() = runTest {
        val panel = openPanel()
        panel.scroll(-600f)
        panel.nestedScroll.onPreFling(Velocity.Zero)

        // Aberta por inteiro, um arraste novo para cima é da grade.
        assertEquals(Offset.Zero, panel.scroll(-200f))
        assertEquals(Velocity.Zero, panel.nestedScroll.onPreFling(Velocity(0f, -3000f)))
    }

    @Test
    fun noMesmoArrasteADescidaAcompanhaAGaveta() = runTest {
        val panel = openPanel()
        panel.scroll(-300f)

        // O dedo volta a descer sem soltar: a gaveta desce junto e a grade continua parada.
        assertEquals(Offset(0f, 100f), panel.scroll(100f))
        assertEquals(200f, panel.extra)
    }

    @Test
    fun comABuscaAbertaAGradeRolaSemMexerNaGaveta() = runTest {
        val panel = openPanel()
        panel.searchFocused = true

        assertEquals(Offset.Zero, panel.scroll(-300f))
        assertEquals(0f, panel.extra)
    }
}

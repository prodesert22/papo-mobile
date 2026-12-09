package chat.papo.mobile

import chat.papo.mobile.platform.CallBridges
import chat.papo.mobile.platform.CallGridFit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** A ponte da grade da chamada para o Swift: só entrega o `fitGrid` do código comum (que tem os testes da regra) no tipo público. */
class CallBridgesTest {
    @Test
    fun oneTileInLandscapeTakesTheWholeHeight() {
        val fit = CallBridges.gridFit(1, 800f, 360f, 4f / 3f, 8f)
        assertEquals(1, fit.columns)
        assertEquals(480f, fit.tileWidth, 0.01f)
    }

    @Test
    fun fiveTilesInLandscapeUseThreeColumnsAndFitTheArea() {
        val fit = CallBridges.gridFit(5, 800f, 360f, 4f / 3f, 8f)
        assertEquals(3, fit.columns)
        val rows = (5 + fit.columns - 1) / fit.columns
        assertTrue(fit.columns * fit.tileWidth + 8f * (fit.columns - 1) <= 800.01f)
        assertTrue(rows * fit.tileWidth / (4f / 3f) + 8f * (rows - 1) <= 360.01f)
    }

    @Test
    fun noTilesOrNoAreaIsOneColumnOfZeroWidth() {
        assertEquals(CallGridFit(1, 0f), CallBridges.gridFit(0, 800f, 360f, 4f / 3f, 8f))
        assertEquals(CallGridFit(1, 0f), CallBridges.gridFit(3, 0f, 360f, 4f / 3f, 8f))
    }

    @Test
    fun fitsAreComparedByTheirValues() {
        assertEquals(CallGridFit(2, 100f), CallGridFit(2, 100f))
        assertEquals(CallGridFit(2, 100f).hashCode(), CallGridFit(2, 100f).hashCode())
        assertNotEquals(CallGridFit(2, 100f), CallGridFit(3, 100f))
        assertNotEquals(CallGridFit(2, 100f), CallGridFit(2, 101f))
        assertNotEquals<Any>(CallGridFit(2, 100f), "2")
    }
}

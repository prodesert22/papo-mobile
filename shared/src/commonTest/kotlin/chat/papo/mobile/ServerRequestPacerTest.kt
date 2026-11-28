package chat.papo.mobile

import chat.papo.mobile.data.api.ServerRequestPacer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** O ritmo dos pedidos a um servidor: uma rajada de 25 e depois 10 por segundo, na ordem de chegada. */
@OptIn(ExperimentalCoroutinesApi::class)
class ServerRequestPacerTest {
    private fun TestScope.pacer(burst: Int = ServerRequestPacer.BURST, perSecond: Int = ServerRequestPacer.PER_SECOND) =
        ServerRequestPacer(burst, perSecond, testScheduler.timeSource)

    /** Pede [count] vezes de uma vez e devolve a lista em que cada pedido anota o próprio número e quando saiu. */
    private fun TestScope.ask(pacer: ServerRequestPacer, count: Int, into: MutableList<Pair<Int, Long>> = ArrayList()): List<Pair<Int, Long>> {
        repeat(count) { index ->
            launch {
                pacer.acquire()
                into += index to currentTime
            }
        }
        return into
    }

    @Test
    fun oPadraoEARajadaDe25EDezPorSegundo() {
        assertEquals(25, ServerRequestPacer.BURST)
        assertEquals(10, ServerRequestPacer.PER_SECOND)
    }

    @Test
    fun aRajadaSaiDeUmaVezEORestoNoRitmo() = runTest {
        val released = ask(pacer(), 45)
        advanceUntilIdle()

        assertEquals(45, released.size)
        assertEquals(25, released.count { it.second == 0L })
        // Os 20 que não couberam saem um a cada 100 ms: o último, 2 s depois.
        assertEquals((1..20).map { it * 100L }, released.drop(25).map { it.second })
        // Na ordem em que pediram.
        assertEquals((0 until 45).toList(), released.map { it.first })
    }

    @Test
    fun emNenhumSegundoSaemMaisQueARajadaMaisORitmo() = runTest {
        val released = ask(pacer(), 200)
        advanceUntilIdle()

        val times = released.map { it.second }
        // Em qualquer janela de 1 s: no máximo a rajada (25) mais o que o ritmo repõe nela (10).
        for (start in times.distinct()) {
            val inWindow = times.count { it >= start && it < start + 1000 }
            assertEquals(true, inWindow <= 35, "janela de $start: $inWindow pedidos")
        }
        // Passada a rajada, exatamente 10 por segundo.
        assertEquals(10, times.count { it in 5001..6000 })
    }

    @Test
    fun paradoARajadaVoltaMasNaoPassaDoTeto() = runTest {
        val pacer = pacer()
        ask(pacer, 25)
        runCurrent()

        // Uma hora parado não acumula mais que uma rajada.
        advanceTimeBy(3_600_000)
        val start = currentTime
        val released = ask(pacer, 26)
        advanceUntilIdle()

        assertEquals(25, released.count { it.second == start })
        assertEquals(start + 100, released.last().second)
    }

    @Test
    fun aRajadaVoltaAosPoucos() = runTest {
        val pacer = pacer()
        ask(pacer, 25)
        runCurrent()

        // Meio segundo repõe cinco.
        advanceTimeBy(500)
        val start = currentTime
        val released = ask(pacer, 6)
        advanceUntilIdle()

        assertEquals(5, released.count { it.second == start })
        assertEquals(start + 100, released.last().second)
    }

    @Test
    fun cancelarQuemEsperaNaoGastaAVez() = runTest {
        val pacer = pacer(burst = 1, perSecond = 1)
        pacer.acquire()
        val waiting = launch { pacer.acquire() }
        runCurrent()
        advanceTimeBy(400)

        waiting.cancel()
        runCurrent()
        val released = ask(pacer, 1)
        advanceUntilIdle()

        // O que desistiu não levou a vez: o seguinte sai quando a ficha fica pronta, 1 s depois do primeiro.
        assertEquals(1000L, released.single().second)
    }

    @Test
    fun ritmoERajadaPrecisamSerPositivos() {
        assertFailsWith<IllegalArgumentException> { ServerRequestPacer(burst = 0) }
        assertFailsWith<IllegalArgumentException> { ServerRequestPacer(perSecond = 0) }
    }
}

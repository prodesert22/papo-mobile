package chat.papo.mobile

import chat.papo.mobile.admin.AdminBusy
import chat.papo.mobile.admin.AdminFailure
import chat.papo.mobile.admin.AdminResult
import chat.papo.mobile.data.api.ApiException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Uma mudança de administração por vez em cada tela, e o que cada falha deixa para a tela. */
class AdminBusyTest {
    private fun api(status: Int) = ApiException(status, "Título", "motivo", null)

    @Test
    fun devolveOValorEFicaLivreDepois() = runTest {
        val busy = AdminBusy()

        assertEquals(AdminResult.Done("ok"), busy.run { "ok" })
        assertFalse(busy.busy.value)
        assertNull(busy.failure.value)
    }

    @Test
    fun segundaMudancaEnquantoAPrimeiraEstaNoArEIgnoradaSemRodar() = runTest {
        val busy = AdminBusy()
        val release = CompletableDeferred<Unit>()
        val first = async { busy.run { release.await(); "primeira" } }
        runCurrent()
        var secondRan = false

        val second = busy.run { secondRan = true }

        assertTrue(busy.busy.value)
        assertNull(second)
        assertFalse(secondRan)
        release.complete(Unit)
        assertEquals(AdminResult.Done("primeira"), first.await())
        assertFalse(busy.busy.value)
    }

    @Test
    fun depoisDeTerminarAProximaMudancaRoda() = runTest {
        val busy = AdminBusy()
        busy.run { }

        assertEquals(AdminResult.Done(2), busy.run { 2 })
    }

    @Test
    fun falhaFicaNaTelaEAvisaOGanchoUmaVez() = runTest {
        val seen = mutableListOf<AdminFailure>()
        val busy = AdminBusy { seen += it }

        val result = busy.run<Unit> { throw api(403) }

        assertEquals(AdminResult.Failed(AdminFailure.Forbidden), result)
        assertEquals(AdminFailure.Forbidden, busy.failure.value)
        assertEquals(listOf<AdminFailure>(AdminFailure.Forbidden), seen)
        assertFalse(busy.busy.value)
    }

    @Test
    fun aFalhaSaiQuandoAProximaMudancaComecaEOGanchoNaoRodaNoSucesso() = runTest {
        val seen = mutableListOf<AdminFailure>()
        val busy = AdminBusy { seen += it }
        busy.run<Unit> { throw api(404) }
        val release = CompletableDeferred<Unit>()

        val next = async { busy.run { release.await() } }
        runCurrent()

        assertNull(busy.failure.value)
        release.complete(Unit)
        next.await()
        assertEquals(1, seen.size)
    }

    @Test
    fun clearFailureTiraAFalhaSemMexerNaVez() = runTest {
        val busy = AdminBusy()
        busy.run<Unit> { throw api(409) }

        busy.clearFailure()

        assertNull(busy.failure.value)
    }

    @Test
    fun limiteDeTaxaTentaUmaVezSoENaoRepete() = runTest {
        val busy = AdminBusy()
        var calls = 0

        val result = busy.run<Unit> { calls++; throw api(429) }

        assertEquals(AdminResult.Failed(AdminFailure.RateLimited), result)
        assertEquals(1, calls)
    }

    @Test
    fun badRequestDaOperacaoPassaParaATraducao() = runTest {
        val busy = AdminBusy()

        val result = busy.run<Unit>(badRequest = AdminFailure.InvalidMove) { throw api(400) }

        assertEquals(AdminResult.Failed(AdminFailure.InvalidMove), result)
    }

    @Test
    fun cancelarLiberaAVezESobeOCancelamento() = runTest {
        val seen = mutableListOf<AdminFailure>()
        val busy = AdminBusy { seen += it }
        val job = launch { busy.run { CompletableDeferred<Unit>().await() } }
        runCurrent()
        assertTrue(busy.busy.value)

        job.cancel()
        advanceUntilIdle()

        assertTrue(job.isCancelled)
        assertFalse(busy.busy.value)
        assertNull(busy.failure.value)
        assertTrue(seen.isEmpty())
        assertEquals(AdminResult.Done(1), busy.run { 1 })
    }
}

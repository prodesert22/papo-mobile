package chat.papo.mobile

import app.cash.sqldelight.db.QueryResult
import chat.papo.mobile.chat.LastConversation
import chat.papo.mobile.chat.LastRead
import chat.papo.mobile.data.db.account.AccountDb
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A última conversa do painel, guardada na tabela `meta` do banco da conta. */
@OptIn(ExperimentalCoroutinesApi::class)
class LastConversationTest {
    private val geral = "0b0e7c1e-1111-2222-3333-444455556666"
    private val avisos = "0b0e7c1e-aaaa-bbbb-cccc-ddddeeeeffff"

    private val driver = TestResources.driver()
    private val meta = AccountDb(driver).metaQueries

    private fun TestScope.last() = LastConversation(meta, backgroundScope, StandardTestDispatcher(testScheduler))

    private fun stored(): String? = meta.get(LastConversation.KEY).executeAsOneOrNull()

    /** Conta cada INSERT na tabela `meta` (o `put` é um INSERT OR REPLACE), para provar que não se grava o que não mudou. */
    private fun countWrites() {
        driver.execute(null, "CREATE TABLE writes (n INTEGER)", 0)
        driver.execute(null, "CREATE TRIGGER count_writes AFTER INSERT ON meta BEGIN INSERT INTO writes VALUES (1); END", 0)
    }

    private fun writes(): Long = driver.executeQuery(
        null,
        "SELECT COUNT(*) FROM writes",
        { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0) else null) },
        0,
    ).value ?: 0L

    // A leitura

    @Test
    fun comoBancoVazioNaoHaConversaGravada() = runTest {
        val last = last()
        assertEquals(LastRead.Loading, last.state.value) // até a leitura terminar

        runCurrent()

        assertEquals(LastRead.Known(null), last.state.value)
    }

    @Test
    fun leAConversaGravadaNaChaveDoPainel() = runTest {
        meta.put("panel.last", geral)
        val last = last()
        runCurrent()

        assertEquals(LastRead.Known(geral), last.state.value)
    }

    @Test
    fun valorGuardadoVazioOuGrandeDemaisNaoServe() = runTest {
        listOf("", "x".repeat(65)).forEach { garbage ->
            meta.put("panel.last", garbage)
            val last = last()
            runCurrent()

            assertEquals(LastRead.Known(null), last.state.value, "valor de ${garbage.length} caracteres")
        }
    }

    @Test
    fun falhaAoLerValeNadaGravadoENaoQuebra() = runTest {
        driver.execute(null, "DROP TABLE meta", 0)
        val last = last()
        runCurrent()

        assertEquals(LastRead.Known(null), last.state.value)
    }

    // A gravação

    @Test
    fun saveMudaOEstadoNaHoraEGravaDepois() = runTest {
        val last = last()
        runCurrent()

        last.save(geral)

        assertEquals(LastRead.Known(geral), last.state.value)
        assertNull(stored()) // ainda não foi ao banco
        runCurrent()
        assertEquals(geral, stored())
    }

    @Test
    fun sobreviveAoReinicioDaConta() = runTest {
        val first = last()
        runCurrent()
        first.save(avisos)
        runCurrent()

        val second = last()
        runCurrent()

        assertEquals(LastRead.Known(avisos), second.state.value)
    }

    @Test
    fun outraConversaSubstituiAAnterior() = runTest {
        val last = last()
        runCurrent()
        last.save(geral)
        runCurrent()

        last.save(avisos)
        runCurrent()

        assertEquals(avisos, stored())
        assertEquals(LastRead.Known(avisos), last.state.value)
    }

    @Test
    fun duasAbertasSeguidasGravamSoAUltima() = runTest {
        countWrites()
        val last = last()
        runCurrent()

        last.save(geral)
        last.save(avisos)
        runCurrent()

        assertEquals(avisos, stored())
        assertEquals(1L, writes())
    }

    @Test
    fun abrirDeNovoAMesmaConversaNaoGravaOutraVez() = runTest {
        countWrites()
        val last = last()
        runCurrent()
        last.save(geral)
        runCurrent()

        last.save(geral)
        runCurrent()

        assertEquals(1L, writes())
    }

    @Test
    fun abrirAConversaQueOBancoJaTemNaoGrava() = runTest {
        meta.put("panel.last", geral)
        countWrites()
        val last = last()
        runCurrent()

        last.save(geral)
        runCurrent()

        assertEquals(0L, writes())
        assertEquals(LastRead.Known(geral), last.state.value)
    }

    @Test
    fun abrirAConversaQueOBancoJaTemAntesDaLeituraAcabarNaoGrava() = runTest {
        meta.put("panel.last", geral)
        countWrites()
        val last = last() // a leitura ainda espera a vez

        last.save(geral)
        runCurrent()

        assertEquals(0L, writes())
    }

    @Test
    fun abrirOutraAntesDaLeituraAcabarVenceOQueOBancoTinha() = runTest {
        meta.put("panel.last", geral)
        val last = last()

        last.save(avisos)
        runCurrent()

        assertEquals(LastRead.Known(avisos), last.state.value)
        assertEquals(avisos, stored())
    }

    @Test
    fun idVazioOuGrandeDemaisNaoSeGrava() = runTest {
        countWrites()
        val last = last()
        runCurrent()

        last.save("")
        last.save("x".repeat(65))
        runCurrent()

        assertEquals(LastRead.Known(null), last.state.value)
        assertEquals(0L, writes())
    }

    @Test
    fun idNoLimiteDeTamanhoSeGrava() = runTest {
        val limit = "x".repeat(64)
        val last = last()
        runCurrent()

        last.save(limit)
        runCurrent()

        assertEquals(limit, stored())
    }

    @Test
    fun gravacaoQueFalhaNaoQuebraENovaConversaVaiParaOBanco() = runTest {
        val last = last()
        runCurrent()
        driver.execute(null, "CREATE TRIGGER no_writes BEFORE INSERT ON meta BEGIN SELECT RAISE(ABORT, 'falha'); END", 0)

        last.save(geral)
        runCurrent()
        assertNull(stored())
        assertEquals(LastRead.Known(geral), last.state.value) // a tela segue com o que abriu

        driver.execute(null, "DROP TRIGGER no_writes", 0)
        last.save(avisos)
        runCurrent()

        assertEquals(avisos, stored())
    }

    @Test
    fun cadaContaTemOSeuValor() = runTest {
        val outro = AccountDb(TestResources.driver()).metaQueries
        val ana = last()
        val bia = LastConversation(outro, backgroundScope, StandardTestDispatcher(testScheduler))
        runCurrent()

        ana.save(geral)
        runCurrent()

        assertEquals(geral, stored())
        assertNull(outro.get(LastConversation.KEY).executeAsOneOrNull())
        assertEquals(LastRead.Known(null), bia.state.value)
    }
}

package chat.papo.mobile

import chat.papo.mobile.admin.AUDIT_ACTIONS
import chat.papo.mobile.admin.AUDIT_ENTITY_TYPES
import chat.papo.mobile.admin.AdminFailure
import chat.papo.mobile.admin.AuditError
import chat.papo.mobile.admin.AuditFilter
import chat.papo.mobile.admin.AuditList
import chat.papo.mobile.admin.AuditPhase
import chat.papo.mobile.admin.auditError
import chat.papo.mobile.admin.auditFirstPage
import chat.papo.mobile.admin.pickedDate
import chat.papo.mobile.admin.toPickerMillis
import chat.papo.mobile.admin.toQuery
import chat.papo.mobile.admin.withNextPage
import chat.papo.mobile.data.api.AuditLogEntryDto
import chat.papo.mobile.data.api.AuditLogPage
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Os filtros da auditoria viram o pedido; as páginas se somam sem repetir linha nem fazer laço. */
class AuditLogTest {
    private val utc = TimeZone.UTC
    private val saoPaulo = TimeZone.of("America/Sao_Paulo")

    private fun entry(id: String) = AuditLogEntryDto(id = id, action = "user.ban")

    private fun page(vararg ids: String, hasMore: Boolean) = AuditLogPage(ids.map(::entry), hasMore)

    // Do filtro ao pedido

    @Test
    fun semFiltroNaoMandaNada() {
        val query = AuditFilter().toQuery(utc)

        assertNull(query.action)
        assertNull(query.actorId)
        assertNull(query.entityType)
        assertNull(query.since)
        assertNull(query.until)
        assertNull(query.lastId)
        assertFalse(query.ascending)
    }

    @Test
    fun acaoEmBrancoNaoFiltraEComTextoVaiSemOsEspacos() {
        assertNull(AuditFilter(action = "   ").toQuery(utc).action)
        assertEquals("user.ban", AuditFilter(action = " user.ban ").toQuery(utc).action)
    }

    @Test
    fun quemFezETipoVaoComoEstao() {
        val query = AuditFilter(actorId = "u2", entityType = "webhook").toQuery(utc)

        assertEquals("u2", query.actorId)
        assertEquals("webhook", query.entityType)
    }

    @Test
    fun oCursorVaiSozinhoSemOsFiltrosDeData() {
        val query = AuditFilter().toQuery(utc, lastId = "a2")

        assertEquals("a2", query.lastId)
        assertNull(query.since)
    }

    @Test
    fun oDiaInicialComecaNaMeiaNoiteDoFusoEmUtc() {
        val filter = AuditFilter(since = LocalDate(2026, 3, 1))

        assertEquals("2026-03-01T00:00:00Z", filter.toQuery(utc).since)
        assertEquals("2026-03-01T03:00:00Z", filter.toQuery(saoPaulo).since)
    }

    @Test
    fun oDiaFinalTerminaUmMicrossegundoAntesDaMeiaNoiteSeguinte() {
        val filter = AuditFilter(until = LocalDate(2026, 3, 1))

        assertEquals("2026-03-01T23:59:59.999999Z", filter.toQuery(utc).until)
        assertEquals("2026-03-02T02:59:59.999999Z", filter.toQuery(saoPaulo).until)
    }

    @Test
    fun oDiaFinalDeUmFimDeMesOuDeAnoTerminaNoProprioDia() {
        assertEquals("2026-02-28T23:59:59.999999Z", AuditFilter(until = LocalDate(2026, 2, 28)).toQuery(utc).until)
        assertEquals("2025-12-31T23:59:59.999999Z", AuditFilter(until = LocalDate(2025, 12, 31)).toQuery(utc).until)
    }

    @Test
    fun contaOsFiltrosLigados() {
        assertEquals(0, AuditFilter().activeCount)
        assertEquals(0, AuditFilter(action = "  ").activeCount)
        assertEquals(
            5,
            AuditFilter("user.ban", "u2", "user", LocalDate(2026, 3, 1), LocalDate(2026, 3, 2)).activeCount,
        )
        assertEquals(1, AuditFilter(entityType = "role").activeCount)
    }

    @Test
    fun oPrimeiroDiaDepoisDoUltimoEInvertidoMasOMesmoDiaNao() {
        assertTrue(AuditFilter(since = LocalDate(2026, 3, 2), until = LocalDate(2026, 3, 1)).rangeInverted)
        assertFalse(AuditFilter(since = LocalDate(2026, 3, 1), until = LocalDate(2026, 3, 1)).rangeInverted)
        assertFalse(AuditFilter(since = LocalDate(2026, 3, 1)).rangeInverted)
        assertFalse(AuditFilter(until = LocalDate(2026, 3, 1)).rangeInverted)
    }

    // O seletor de datas

    @Test
    fun oSeletorDeDatasEOInversoDoDia() {
        val day = LocalDate(2026, 3, 1)

        assertEquals(1_772_323_200_000L, day.toPickerMillis())
        assertEquals(day, pickedDate(day.toPickerMillis()))
        // A meia-noite UTC é o dia, qualquer que seja o fuso do aparelho.
        assertEquals(day, pickedDate(1_772_323_200_000L + 86_399_000L))
    }

    // As ações e os tipos

    @Test
    fun asAcoesConhecidasNaoSeRepetem() {
        assertEquals(AUDIT_ACTIONS.size, AUDIT_ACTIONS.toSet().size)
        assertEquals(AUDIT_ENTITY_TYPES.size, AUDIT_ENTITY_TYPES.toSet().size)
        assertTrue("webhook" in AUDIT_ENTITY_TYPES)
    }

    // Páginas

    @Test
    fun aPrimeiraPaginaSubstituiTudoEFicaParada() {
        val list = auditFirstPage(page("a1", "a2", hasMore = true))

        assertEquals(listOf("a1", "a2"), list.entries.map { it.id })
        assertTrue(list.hasMore)
        assertEquals(AuditPhase.Idle, list.phase)
        assertEquals("a2", list.cursor)
        assertTrue(list.canLoadMore)
    }

    @Test
    fun aPrimeiraPaginaSemMaisNaoTemCursor() {
        val list = auditFirstPage(page("a1", hasMore = false))

        assertNull(list.cursor)
        assertFalse(list.canLoadMore)
    }

    @Test
    fun paginaVaziaNaoTemProximaMesmoSeOServidorDisserQueTem() {
        val list = auditFirstPage(page(hasMore = true))

        assertTrue(list.entries.isEmpty())
        assertFalse(list.hasMore)
        assertNull(list.cursor)
    }

    @Test
    fun linhaRepetidaNaMesmaPaginaEntraUmaVezSo() {
        assertEquals(listOf("a1", "a2"), auditFirstPage(page("a1", "a1", "a2", hasMore = false)).entries.map { it.id })
    }

    @Test
    fun aPaginaSeguinteVaiAoFimNaMesmaOrdem() {
        val list = auditFirstPage(page("a1", "a2", hasMore = true)).withNextPage(page("a3", "a4", hasMore = true))

        assertEquals(listOf("a1", "a2", "a3", "a4"), list.entries.map { it.id })
        assertEquals("a4", list.cursor)
    }

    @Test
    fun aUltimaPaginaFechaALista() {
        val list = auditFirstPage(page("a1", hasMore = true)).withNextPage(page("a2", hasMore = false))

        assertEquals(listOf("a1", "a2"), list.entries.map { it.id })
        assertFalse(list.hasMore)
        assertNull(list.cursor)
    }

    @Test
    fun cursorQueOServidorNaoConheceDaListaVaziaEFechaALista() {
        val list = auditFirstPage(page("a1", hasMore = true)).withNextPage(AuditLogPage(emptyList(), hasMore = false))

        assertEquals(listOf("a1"), list.entries.map { it.id })
        assertFalse(list.hasMore)
        assertFalse(list.canLoadMore)
    }

    @Test
    fun paginaSoComLinhasQueAListaJaTemFechaAListaEmVezDeFazerLaco() {
        val list = auditFirstPage(page("a1", "a2", hasMore = true)).withNextPage(page("a1", "a2", hasMore = true))

        assertEquals(listOf("a1", "a2"), list.entries.map { it.id })
        assertFalse(list.hasMore)
    }

    @Test
    fun linhaRepetidaEntrePaginasEntraUmaVezSo() {
        val list = auditFirstPage(page("a1", "a2", hasMore = true)).withNextPage(page("a2", "a3", hasMore = false))

        assertEquals(listOf("a1", "a2", "a3"), list.entries.map { it.id })
    }

    @Test
    fun soSePedeAProximaComALeituraParadaOuQueFalhou() {
        val base = auditFirstPage(page("a1", hasMore = true))

        assertTrue(base.copy(phase = AuditPhase.Idle).canLoadMore)
        assertTrue(base.copy(phase = AuditPhase.MoreFailed).canLoadMore)
        assertFalse(base.copy(phase = AuditPhase.LoadingMore).canLoadMore)
        assertFalse(base.copy(phase = AuditPhase.Loading).canLoadMore)
        assertFalse(base.copy(phase = AuditPhase.Failed).canLoadMore)
        assertFalse(AuditList().canLoadMore)
    }

    // Falhas

    @Test
    fun cadaFalhaDeLeituraTemOSeuTexto() {
        assertEquals(AuditError.RateLimited, auditError(AdminFailure.RateLimited))
        assertEquals(AuditError.Forbidden, auditError(AdminFailure.Forbidden))
        assertEquals(AuditError.SessionEnded, auditError(AdminFailure.SessionEnded))
        // Leitura não muda nada: o que seria "incerto" numa mudança é só uma falha.
        assertEquals(AuditError.Other, auditError(AdminFailure.Uncertain))
        assertEquals(AuditError.Other, auditError(AdminFailure.NotSent))
        assertEquals(AuditError.Other, auditError(AdminFailure.Rejected(418, null)))
    }
}

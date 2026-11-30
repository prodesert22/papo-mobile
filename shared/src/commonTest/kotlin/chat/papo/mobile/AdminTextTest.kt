package chat.papo.mobile

import chat.papo.mobile.admin.AdminArea
import chat.papo.mobile.admin.AdminConflict
import chat.papo.mobile.admin.AdminFailure
import chat.papo.mobile.ui.admin.summaryRes
import chat.papo.mobile.ui.admin.textRes
import chat.papo.mobile.ui.admin.titleRes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Que texto cada falha de administração e cada área mostram: a escolha da string, sem renderizar nada. */
class AdminTextTest {
    private fun key(failure: AdminFailure) = failure.textRes().key

    @Test
    fun falhasComUmaFraseDoAplicativoReusamAsDasOutrasMudancas() {
        assertEquals("mutation_unauthorized", key(AdminFailure.SessionEnded))
        assertEquals("mutation_not_sent", key(AdminFailure.NotSent))
        assertEquals("mutation_rejected", key(AdminFailure.Rejected(418, "diagnóstico")))
    }

    @Test
    fun limiteDeTaxaDizMuitasRequisicoes() {
        assertEquals("admin_error_rate_limited", key(AdminFailure.RateLimited))
    }

    @Test
    fun incertoPedeConferirAntesDeRepetir() {
        assertEquals("admin_error_uncertain", key(AdminFailure.Uncertain))
    }

    @Test
    fun cadaFalhaSemConflitoTemSuaFrase() {
        val keys = listOf(
            AdminFailure.Forbidden,
            AdminFailure.NotFound,
            AdminFailure.BadRequest("detalhe"),
            AdminFailure.InvalidMove,
            AdminFailure.TooLarge,
        ).map(::key)

        assertEquals(
            listOf("admin_error_forbidden", "admin_error_not_found", "admin_error_bad_request", "admin_error_invalid_move", "admin_error_too_large"),
            keys,
        )
    }

    @Test
    fun cadaConflitoTemSuaFraseEOsDesconhecidosCaemNaGenerica() {
        val byConflict = AdminConflict.entries.associateWith { key(AdminFailure.Conflict(it)) }

        assertEquals(AdminConflict.entries.size, byConflict.size)
        assertEquals(AdminConflict.entries.size, byConflict.values.toSet().size)
        assertEquals("admin_error_conflict", byConflict.getValue(AdminConflict.Other))
        assertEquals("admin_error_owner_protected", byConflict.getValue(AdminConflict.OwnerProtected))
    }

    @Test
    fun oDetalheDoServidorNuncaVaiParaOTexto() {
        assertEquals(key(AdminFailure.BadRequest("a")), key(AdminFailure.BadRequest("b")))
        assertEquals(key(AdminFailure.Rejected(400, "a")), key(AdminFailure.Rejected(451, null)))
    }

    @Test
    fun cadaAreaTemNomeEResumoProprios() {
        val titles = AdminArea.entries.map { it.titleRes().key }
        val summaries = AdminArea.entries.map { it.summaryRes().key }

        assertEquals(AdminArea.entries.size, titles.toSet().size)
        assertEquals(AdminArea.entries.size, summaries.toSet().size)
        assertTrue(titles.all { it.startsWith("admin_area_") })
        assertTrue(summaries.all { it.endsWith("_summary") })
    }
}

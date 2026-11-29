package chat.papo.mobile

import chat.papo.mobile.admin.AdminConflict
import chat.papo.mobile.admin.AdminFailure
import chat.papo.mobile.admin.AdminResult
import chat.papo.mobile.admin.adminConflict
import chat.papo.mobile.admin.adminFailure
import chat.papo.mobile.admin.refreshPermissions
import chat.papo.mobile.admin.reloadList
import chat.papo.mobile.admin.runAdmin
import chat.papo.mobile.data.api.ApiException
import io.ktor.client.network.sockets.ConnectTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** O que cada falha de uma mudança de administração vira para a tela. */
class AdminFailureTest {
    private fun api(status: Int, slug: String? = null, detail: String? = "motivo") =
        ApiException(status, "Título", detail, slug?.let { "https://papo.test/errors/$it" })

    @Test
    fun sessaoEncerradaE401() {
        assertEquals(AdminFailure.SessionEnded, adminFailure(api(401)))
    }

    @Test
    fun semPermissaoE403EPedeReleituraDasPermissoes() {
        val failure = adminFailure(api(403, "forbidden"))

        assertEquals(AdminFailure.Forbidden, failure)
        assertTrue(failure.refreshPermissions)
        assertFalse(AdminFailure.NotFound.refreshPermissions)
    }

    @Test
    fun jaNaoExisteE404EPedeRecarga() {
        val failure = adminFailure(api(404, "not-found"))

        assertEquals(AdminFailure.NotFound, failure)
        assertTrue(failure.reloadList)
    }

    @Test
    fun cada409VemDoSlugDoProblema() {
        val expected = mapOf(
            "emoji-name-taken" to AdminConflict.EmojiNameTaken,
            "emoji-limit-reached" to AdminConflict.EmojiLimitReached,
            "channel-name-taken" to AdminConflict.ChannelNameTaken,
            "channel-limit-reached" to AdminConflict.ChannelLimitReached,
            "channel-position-conflict" to AdminConflict.ChannelPositionConflict,
            "role-name-taken" to AdminConflict.RoleNameTaken,
            "conflict" to AdminConflict.OwnerProtected,
            "outra-coisa" to AdminConflict.Other,
        )
        for ((slug, kind) in expected) {
            assertEquals(AdminFailure.Conflict(kind), adminFailure(api(409, slug)), slug)
        }
    }

    @Test
    fun conflitoSemTipoNemSlugConhecidoEOutro() {
        assertEquals(AdminConflict.Other, adminConflict(null))
        assertEquals(AdminConflict.Other, adminConflict(""))
        assertEquals(AdminFailure.Conflict(AdminConflict.Other), adminFailure(api(409)))
    }

    @Test
    fun soOConflitoDePosicaoPedeRecargaEntreOs409() {
        assertTrue(AdminFailure.Conflict(AdminConflict.ChannelPositionConflict).reloadList)
        assertFalse(AdminFailure.Conflict(AdminConflict.EmojiNameTaken).reloadList)
        assertFalse(AdminFailure.Conflict(AdminConflict.OwnerProtected).reloadList)
    }

    @Test
    fun umPedidoRuimSemSentidoProprioEBadRequestComOTextoDoServidor() {
        assertEquals(AdminFailure.BadRequest("motivo"), adminFailure(api(400, "invalid-param")))
    }

    @Test
    fun a400DeUmaMudancaDePosicaoViraMovimentoInvalidoEPedeRecarga() {
        val failure = adminFailure(api(400, "invalid-param"), badRequest = AdminFailure.InvalidMove)

        assertEquals(AdminFailure.InvalidMove, failure)
        assertTrue(failure.reloadList)
    }

    @Test
    fun oSentidoDoPedidoRuimNaoMudaOutrosStatus() {
        assertEquals(AdminFailure.NotFound, adminFailure(api(404), badRequest = AdminFailure.InvalidMove))
    }

    @Test
    fun corpoGrandeDemaisE413() {
        assertEquals(AdminFailure.TooLarge, adminFailure(api(413)))
    }

    @Test
    fun limiteDeTaxaE429() {
        assertEquals(AdminFailure.RateLimited, adminFailure(api(429)))
        assertFalse(AdminFailure.RateLimited.reloadList)
    }

    @Test
    fun outro4xxFicaComOStatusEOTexto() {
        assertEquals(AdminFailure.Rejected(422, "motivo"), adminFailure(api(422)))
        // Sem `detail` vale o título, como no envio de mensagem.
        assertEquals(AdminFailure.Rejected(410, "Título"), adminFailure(api(410, detail = null)))
    }

    @Test
    fun erroDoServidorEFalhaDeRedeDepoisDoEnvioSaoIncertosEPedemConferir() {
        assertEquals(AdminFailure.Uncertain, adminFailure(api(500)))
        assertEquals(AdminFailure.Uncertain, adminFailure(api(503)))
        assertEquals(AdminFailure.Uncertain, adminFailure(IOException("conexão caiu")))
        assertTrue(AdminFailure.Uncertain.reloadList)
    }

    @Test
    fun semConexaoParaSaberQueNaoChegouE_NotSent() {
        assertEquals(AdminFailure.NotSent, adminFailure(ConnectTimeoutException("sem rota", null)))
    }

    @Test
    fun cancelamentoSobe() {
        assertFailsWith<CancellationException> { adminFailure(CancellationException("cancelado")) }
    }

    @Test
    fun runAdminDevolveOValorQuandoDaCerto() = runTest {
        assertEquals(AdminResult.Done("e1"), runAdmin { "e1" })
    }

    @Test
    fun runAdminTraduzAFalha() = runTest {
        val result = runAdmin<Unit> { throw api(409, "emoji-name-taken") }

        assertEquals(AdminResult.Failed(AdminFailure.Conflict(AdminConflict.EmojiNameTaken)), result)
    }

    @Test
    fun runAdminPassaOSentidoDoPedidoRuim() = runTest {
        val result = runAdmin<Unit>(badRequest = AdminFailure.InvalidMove) { throw api(400, "invalid-param") }

        assertEquals(AdminResult.Failed(AdminFailure.InvalidMove), result)
    }

    @Test
    fun runAdminRelancaOCancelamento() = runTest {
        assertFailsWith<CancellationException> { runAdmin<Unit> { throw CancellationException("cancelado") } }
    }
}

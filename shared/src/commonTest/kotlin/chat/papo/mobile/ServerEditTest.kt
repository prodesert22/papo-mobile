package chat.papo.mobile

import chat.papo.mobile.admin.IconEdit
import chat.papo.mobile.admin.SERVER_NAME_MAX
import chat.papo.mobile.admin.SERVER_PASSWORD_MAX_BYTES
import chat.papo.mobile.admin.ServerDraft
import chat.papo.mobile.admin.ServerNameProblem
import chat.papo.mobile.admin.ServerPasswordProblem
import chat.papo.mobile.admin.serverDraftProblems
import chat.papo.mobile.admin.serverNameProblem
import chat.papo.mobile.admin.serverPatch
import chat.papo.mobile.admin.toImageChange
import chat.papo.mobile.chat.PasswordProblem
import chat.papo.mobile.data.api.ImageChange
import chat.papo.mobile.data.api.ServerDto
import chat.papo.mobile.media.ReducedImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** O que o formulário do servidor deixa enviar e o que vai no `PATCH /server`: só o que mudou. */
class ServerEditTest {
    private val strong = "Segredo#1"
    private val publicServer = ServerDto(id = "s", name = "Papo", public = true)
    private val closedServer = ServerDto(id = "s", name = "Papo", public = false, iconBlob = "AQID", iconFormat = "PNG")
    private val image = IconEdit.Replace(ReducedImage(byteArrayOf(1, 2, 3), "image/png", 512, 512, animated = false), "PNG")

    // Nome

    @Test
    fun nomeDeUmATrintaEDoisCaracteresServe() {
        assertNull(serverNameProblem("a"))
        assertNull(serverNameProblem("a".repeat(SERVER_NAME_MAX)))
    }

    @Test
    fun nomeVazioOuSoDeEspacosNaoServe() {
        assertEquals(ServerNameProblem.Empty, serverNameProblem(""))
        assertEquals(ServerNameProblem.Empty, serverNameProblem("   "))
    }

    @Test
    fun trintaETresCaracteresNaoServem() {
        assertEquals(ServerNameProblem.TooLong, serverNameProblem("a".repeat(SERVER_NAME_MAX + 1)))
    }

    @Test
    fun osEspacosDasPontasNaoContam() {
        assertNull(serverNameProblem("  " + "a".repeat(SERVER_NAME_MAX) + "  "))
    }

    @Test
    fun oTamanhoSaoPontosDeCodigoNaoUnidadesUtf16() {
        // Um emoji fora do plano básico ocupa duas unidades e vale um caractere, como o servidor conta.
        assertNull(serverNameProblem("😀".repeat(SERVER_NAME_MAX)))
        assertEquals(ServerNameProblem.TooLong, serverNameProblem("😀".repeat(SERVER_NAME_MAX + 1)))
    }

    // Senha

    @Test
    fun servidorPublicoIgnoraQualquerSenhaDigitada() {
        val draft = ServerDraft.of(publicServer).copy(password = "fraca")

        assertTrue(serverDraftProblems(publicServer, draft).none)
    }

    @Test
    fun fecharUmServidorPublicoSemSenhaExigeUma() {
        val draft = ServerDraft.of(publicServer).copy(public = false)

        assertEquals(ServerPasswordProblem.Required, serverDraftProblems(publicServer, draft).password)
    }

    @Test
    fun servidorJaFechadoComSenhaVaziaMantemAAtual() {
        val draft = ServerDraft.of(closedServer)

        assertTrue(serverDraftProblems(closedServer, draft).none)
    }

    @Test
    fun senhaFracaDizOQueFalta() {
        val draft = ServerDraft.of(closedServer).copy(password = "abc")

        val problem = assertIs<ServerPasswordProblem.Weak>(serverDraftProblems(closedServer, draft).password)
        assertEquals(listOf(PasswordProblem.TooShort, PasswordProblem.NoUppercase, PasswordProblem.NoSymbol), problem.problems)
    }

    @Test
    fun senhaForteServeNosDoisCaminhos() {
        assertTrue(serverDraftProblems(publicServer, ServerDraft.of(publicServer).copy(public = false, password = strong)).none)
        assertTrue(serverDraftProblems(closedServer, ServerDraft.of(closedServer).copy(password = strong)).none)
    }

    @Test
    fun oLimiteDaSenhaSaoBytesEmUtf8() {
        val padding = "a".repeat(SERVER_PASSWORD_MAX_BYTES - "Aa#".length)
        val atLimit = ServerDraft.of(closedServer).copy(password = "Aa#$padding")
        val over = ServerDraft.of(closedServer).copy(password = "Aa#${padding}a")
        // 37 letras de dois bytes passam do limite em bytes, mas não em caracteres.
        val accents = ServerDraft.of(closedServer).copy(password = "Aa#" + "é".repeat(37))

        assertTrue(serverDraftProblems(closedServer, atLimit).none)
        assertEquals(ServerPasswordProblem.TooLong, serverDraftProblems(closedServer, over).password)
        assertEquals(ServerPasswordProblem.TooLong, serverDraftProblems(closedServer, accents).password)
    }

    @Test
    fun nomeESenhaSaoConferidosJuntos() {
        val draft = ServerDraft.of(publicServer).copy(name = "", public = false)

        val problems = serverDraftProblems(publicServer, draft)

        assertEquals(ServerNameProblem.Empty, problems.name)
        assertEquals(ServerPasswordProblem.Required, problems.password)
        assertFalse(problems.none)
    }

    // O que vai no pedido

    @Test
    fun semMudancaNaoHaNadaParaEnviar() {
        assertTrue(serverPatch(publicServer, ServerDraft.of(publicServer)).isEmpty)
        assertTrue(serverPatch(closedServer, ServerDraft.of(closedServer)).isEmpty)
    }

    @Test
    fun soONomeMudadoVaiNoPedidoSemEncerrarSessoes() {
        val patch = serverPatch(closedServer, ServerDraft.of(closedServer).copy(name = "Novo"))

        assertEquals("Novo", patch.name)
        assertEquals(IconEdit.Keep, patch.icon)
        assertNull(patch.public)
        assertNull(patch.password)
        assertFalse(patch.isEmpty)
        assertFalse(patch.endsSessions)
    }

    @Test
    fun oNomeVaiSemOsEspacosDasPontas() {
        assertEquals("Novo", serverPatch(publicServer, ServerDraft.of(publicServer).copy(name = "  Novo ")).name)
    }

    @Test
    fun nomeQueSoMudouNosEspacosNaoEMudanca() {
        assertTrue(serverPatch(publicServer, ServerDraft.of(publicServer).copy(name = " Papo ")).isEmpty)
        // Um nome do servidor com espaço nas pontas, intocado, também não vira mudança.
        val spaced = publicServer.copy(name = "Papo ")
        assertTrue(serverPatch(spaced, ServerDraft.of(spaced)).isEmpty)
    }

    @Test
    fun iconeNovoVaiEmBase64ComOFormato() {
        val patch = serverPatch(publicServer, ServerDraft.of(publicServer).copy(icon = image))

        assertEquals(image, patch.icon)
        val change = assertIs<ImageChange.Replace>(patch.icon.toImageChange())
        assertEquals("AQID", change.base64)
        assertEquals("PNG", change.format)
        assertFalse(patch.endsSessions)
    }

    @Test
    fun removerOIconeSoVaiSeOServidorTemUm() {
        val withIcon = serverPatch(closedServer, ServerDraft.of(closedServer).copy(icon = IconEdit.Remove))
        val without = serverPatch(publicServer, ServerDraft.of(publicServer).copy(icon = IconEdit.Remove))

        assertEquals(IconEdit.Remove, withIcon.icon)
        assertEquals(ImageChange.Remove, withIcon.icon.toImageChange())
        assertTrue(without.isEmpty)
        assertEquals(ImageChange.Keep, without.icon.toImageChange())
    }

    @Test
    fun fecharOServidorMandaAVisibilidadeEASenhaEEncerraAsSessoes() {
        val patch = serverPatch(publicServer, ServerDraft.of(publicServer).copy(public = false, password = strong))

        assertEquals(false, patch.public)
        assertEquals(strong, patch.password)
        assertTrue(patch.endsSessions)
    }

    @Test
    fun abrirOServidorMandaSoAVisibilidadeEEncerraAsSessoes() {
        val patch = serverPatch(closedServer, ServerDraft.of(closedServer).copy(public = true, password = strong))

        assertEquals(true, patch.public)
        assertNull(patch.password)
        assertTrue(patch.endsSessions)
    }

    @Test
    fun trocarASenhaDeUmServidorFechadoNaoMandaAVisibilidadeMasEncerraAsSessoes() {
        val patch = serverPatch(closedServer, ServerDraft.of(closedServer).copy(password = strong))

        assertNull(patch.public)
        assertEquals(strong, patch.password)
        assertTrue(patch.endsSessions)
    }

    @Test
    fun senhaDigitadaNumServidorQueContinuaPublicoNaoVai() {
        assertTrue(serverPatch(publicServer, ServerDraft.of(publicServer).copy(password = strong)).isEmpty)
    }

    @Test
    fun umaMudancaDeCadaVezVaiJuntaNoMesmoPedido() {
        val patch = serverPatch(closedServer, ServerDraft.of(closedServer).copy(name = "Novo", icon = IconEdit.Remove, password = strong))

        assertEquals("Novo", patch.name)
        assertEquals(IconEdit.Remove, patch.icon)
        assertNull(patch.public)
        assertEquals(strong, patch.password)
    }

    // Segredos

    @Test
    fun aSenhaNaoApareceEmToStringNenhum() {
        val draft = ServerDraft.of(closedServer).copy(password = strong)
        val patch = serverPatch(closedServer, draft)

        assertFalse(strong in draft.toString())
        assertFalse(strong in patch.toString())
        assertTrue("***" in draft.toString() && "***" in patch.toString())
        assertFalse("***" in ServerDraft.of(closedServer).toString())
    }
}

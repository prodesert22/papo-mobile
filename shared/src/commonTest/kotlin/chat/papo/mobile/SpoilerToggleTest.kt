package chat.papo.mobile

import chat.papo.mobile.chat.Markdown
import chat.papo.mobile.chat.SpoilerEdit
import chat.papo.mobile.chat.isSpoilered
import chat.papo.mobile.chat.toggleSpoiler
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** O botão do olho do compositor: cerca a seleção com `||`, ou tira os `||` que já a cercam. */
class SpoilerToggleTest {
    private fun toggle(text: String, start: Int, end: Int) = toggleSpoiler(text, start, end)

    @Test
    fun cercaASelecaoComBarrasEMantemOMesmoTextoSelecionado() {
        assertEquals(SpoilerEdit("||hello|| world", 2, 7), toggle("hello world", 0, 5))
        assertEquals(SpoilerEdit("hello ||world||", 8, 13), toggle("hello world", 6, 11))
        assertEquals(SpoilerEdit("a ||b c|| d", 4, 7), toggle("a b c d", 2, 5))
    }

    @Test
    fun tiraAsBarrasQueEstaoDentroDaSelecao() {
        assertEquals(SpoilerEdit("hello world", 0, 5), toggle("||hello|| world", 0, 9))
        assertEquals(SpoilerEdit("a hello b", 2, 7), toggle("a ||hello|| b", 2, 11))
    }

    @Test
    fun tiraAsBarrasQueEstaoColadasForaDaSelecao() {
        assertEquals(SpoilerEdit("hello world", 0, 5), toggle("||hello|| world", 2, 7))
        assertEquals(SpoilerEdit("a hello b", 2, 7), toggle("a ||hello|| b", 4, 9))
    }

    @Test
    fun cadaLadoPodeSerDeUmJeito() {
        // Abre dentro da seleção e fecha fora.
        assertEquals(SpoilerEdit("hello world", 0, 5), toggle("||hello|| world", 0, 7))
        // Abre fora e fecha dentro.
        assertEquals(SpoilerEdit("hello world", 0, 5), toggle("||hello|| world", 2, 9))
    }

    @Test
    fun soUmLadoComBarrasNaoVaiEmbora() {
        // Só a abertura: cerca de novo, sem desfazer o que já havia.
        assertEquals(SpoilerEdit("||||hello|| world", 4, 9), toggle("||hello world", 2, 7))
        assertEquals(SpoilerEdit("||hello||||", 2, 7), toggle("hello||", 0, 5))
    }

    @Test
    fun selecaoSoDeBarrasNaoTemDoisPares() {
        assertEquals(SpoilerEdit("|||||||", 2, 5), toggle("|||", 0, 3))
    }

    @Test
    fun barrasVaziasSelecionadasSaem() {
        assertEquals(SpoilerEdit("", 0, 0), toggle("||||", 0, 4))
    }

    @Test
    fun entreDoisSpoilersTiraSoOsDaSelecao() {
        assertEquals(SpoilerEdit("||a|| b", 6, 7), toggle("||a|| ||b||", 8, 9))
    }

    @Test
    fun selecaoVaziaOuForaDoTextoNaoMudaNada() {
        assertNull(toggle("hello", 2, 2))
        assertNull(toggle("hello", 4, 2))
        assertNull(toggle("hello", -1, 3))
        assertNull(toggle("hello", 2, 99))
        assertNull(toggle("", 0, 0))
    }

    @Test
    fun saberSeASelecaoJaEhSpoiler() {
        assertTrue(isSpoilered("||hello|| world", 0, 9))
        assertTrue(isSpoilered("||hello|| world", 2, 7))
        assertFalse(isSpoilered("hello world", 0, 5))
        assertFalse(isSpoilered("||hello world", 2, 7))
        assertFalse(isSpoilered("hello", 2, 2))
    }

    @Test
    fun ligarEDesligarVoltaAoTextoDeAntes() {
        val text = "um segredo aqui"
        val on = assertNotNull(toggle(text, 3, 10))
        val off = assertNotNull(toggle(on.text, on.selectionStart, on.selectionEnd))
        assertEquals(SpoilerEdit(text, 3, 10), off)
    }

    @Test
    fun oTextoCercadoViraSpoilerNaMensagem() {
        val on = assertNotNull(toggle("um segredo aqui", 3, 10))
        assertEquals("um ||segredo|| aqui", on.text)
        assertEquals(0, Markdown.parse(on.text).single { it.text == "segredo" }.spoiler)
    }
}

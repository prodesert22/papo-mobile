package chat.papo.mobile

import chat.papo.mobile.chat.FormatEdit
import chat.papo.mobile.chat.Markdown
import chat.papo.mobile.chat.MarkdownBlock
import chat.papo.mobile.chat.MarkdownFormat
import chat.papo.mobile.chat.TextSpan
import chat.papo.mobile.chat.isFormatted
import chat.papo.mobile.chat.toggleFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A barra de formatação do compositor. Os casos escrevem o texto com a seleção entre `⟦` e `⟧`, antes e depois: assim cada um
 * confere o texto novo e a seleção, que tem de ficar sobre o mesmo texto de dentro.
 */
class MarkdownFormatTest {
    private class Selected(val text: String, val start: Int, val end: Int)

    private fun select(marked: String): Selected {
        val start = marked.indexOf('⟦')
        val end = marked.indexOf('⟧')
        require(start in 0 until end) { "seleção mal escrita: $marked" }
        return Selected(marked.removeRange(end, end + 1).removeRange(start, start + 1), start, end - 1)
    }

    private fun show(edit: FormatEdit): String =
        StringBuilder(edit.text).insert(edit.selectionEnd, '⟧').insert(edit.selectionStart, '⟦').toString()

    private fun toggle(format: MarkdownFormat, before: String): String {
        val s = select(before)
        return show(assertNotNull(toggleFormat(format, s.text, s.start, s.end), "sem mudança em $before"))
    }

    private fun check(format: MarkdownFormat, before: String, after: String) = assertEquals(after, toggle(format, before), "$format em $before")

    private fun formatted(format: MarkdownFormat, marked: String): Boolean = select(marked).let { isFormatted(format, it.text, it.start, it.end) }

    // --- spoiler, riscado e código em linha: o mesmo marcador dos dois lados

    @Test
    fun spoilerCercaASelecaoEMantemOMesmoTextoSelecionado() {
        check(MarkdownFormat.Spoiler, "hello ⟦world⟧", "hello ||⟦world⟧||")
        check(MarkdownFormat.Spoiler, "⟦hello⟧ world", "||⟦hello⟧|| world")
        check(MarkdownFormat.Spoiler, "a ⟦b c⟧ d", "a ||⟦b c⟧|| d")
    }

    @Test
    fun spoilerTiraAsBarrasDentroDaSelecao() {
        check(MarkdownFormat.Spoiler, "⟦||hello||⟧ world", "⟦hello⟧ world")
        check(MarkdownFormat.Spoiler, "a ⟦||hello||⟧ b", "a ⟦hello⟧ b")
    }

    @Test
    fun marcadorDeForaPassaPorOutrosFormatosColadosNaSelecao() {
        // O spoiler posto antes do negrito sai com um segundo toque, sem cercar o texto de novo por dentro.
        assertTrue(formatted(MarkdownFormat.Spoiler, "O final foi ||**⟦surpresa⟧**||"))
        check(MarkdownFormat.Spoiler, "O final foi ||**⟦surpresa⟧**||", "O final foi **⟦surpresa⟧**")
        check(MarkdownFormat.Strike, "a ~~`⟦b⟧`~~ c", "a `⟦b⟧` c")
        check(MarkdownFormat.Bold, "**||⟦x⟧||**", "||⟦x⟧||")
        check(MarkdownFormat.Italic, "*~~⟦x⟧~~*", "~~⟦x⟧~~")
        assertTrue(formatted(MarkdownFormat.Bold, "**||⟦x⟧||**"))
        // Ida e volta: o spoiler e o negrito ligam e desligam em qualquer ordem.
        check(MarkdownFormat.Bold, "||⟦x⟧||", "||**⟦x⟧**||")
        check(MarkdownFormat.Spoiler, "**||⟦x⟧||**", "**⟦x⟧**")
    }

    @Test
    fun marcadorSoltoLongeDaSelecaoNaoConta() {
        assertFalse(formatted(MarkdownFormat.Spoiler, "|| a ⟦b⟧ ||"))
        assertFalse(formatted(MarkdownFormat.Spoiler, "||a|| ⟦b⟧"))
        assertFalse(formatted(MarkdownFormat.Bold, "** a ⟦b⟧ **"))
    }

    @Test
    fun spoilerTiraAsBarrasColadasForaDaSelecao() {
        check(MarkdownFormat.Spoiler, "||⟦hello⟧|| world", "⟦hello⟧ world")
        check(MarkdownFormat.Spoiler, "a ||⟦hello⟧|| b", "a ⟦hello⟧ b")
    }

    @Test
    fun spoilerComCadaLadoDeUmJeito() {
        check(MarkdownFormat.Spoiler, "⟦||hello⟧|| world", "⟦hello⟧ world")
        check(MarkdownFormat.Spoiler, "||⟦hello||⟧ world", "⟦hello⟧ world")
    }

    @Test
    fun spoilerComBarrasSoDeUmLadoCercaDeNovo() {
        check(MarkdownFormat.Spoiler, "||⟦hello⟧ world", "||||⟦hello⟧|| world")
        check(MarkdownFormat.Spoiler, "⟦hello⟧||", "||⟦hello⟧||||")
    }

    @Test
    fun spoilerSelecaoSoDeBarrasNaoTemDoisPares() {
        check(MarkdownFormat.Spoiler, "⟦|||⟧", "||⟦|||⟧||")
        check(MarkdownFormat.Spoiler, "⟦||||⟧", "⟦⟧")
    }

    @Test
    fun spoilerEntreDoisSpoilersTiraSoOsDaSelecao() {
        check(MarkdownFormat.Spoiler, "||a|| ||⟦b⟧||", "||a|| ⟦b⟧")
    }

    @Test
    fun riscadoECodigoEmLinhaCercamETiram() {
        check(MarkdownFormat.Strike, "a ⟦b⟧ c", "a ~~⟦b⟧~~ c")
        check(MarkdownFormat.Strike, "a ~~⟦b⟧~~ c", "a ⟦b⟧ c")
        check(MarkdownFormat.Strike, "⟦~~b~~⟧", "⟦b⟧")
        check(MarkdownFormat.Code, "a ⟦b⟧ c", "a `⟦b⟧` c")
        check(MarkdownFormat.Code, "a `⟦b⟧` c", "a ⟦b⟧ c")
        check(MarkdownFormat.Code, "⟦`b`⟧", "⟦b⟧")
    }

    @Test
    fun codigoEmLinhaNaoConfundeComAsTresCrasesDeUmBloco() {
        assertFalse(formatted(MarkdownFormat.Code, "```⟦x⟧```"))
        assertFalse(formatted(MarkdownFormat.Code, "``⟦x⟧``"))
        assertTrue(formatted(MarkdownFormat.Code, "`⟦x⟧`"))
    }

    // --- negrito e itálico

    @Test
    fun negritoCercaETira() {
        check(MarkdownFormat.Bold, "a ⟦b⟧ c", "a **⟦b⟧** c")
        check(MarkdownFormat.Bold, "⟦abc⟧", "**⟦abc⟧**")
        check(MarkdownFormat.Bold, "a **⟦b⟧** c", "a ⟦b⟧ c")
        check(MarkdownFormat.Bold, "a ⟦**b**⟧ c", "a ⟦b⟧ c")
        check(MarkdownFormat.Bold, "**⟦abc⟧**", "⟦abc⟧")
    }

    @Test
    fun negritoComCadaLadoDeUmJeito() {
        check(MarkdownFormat.Bold, "a **⟦b**⟧ c", "a ⟦b⟧ c")
        check(MarkdownFormat.Bold, "a ⟦**b⟧** c", "a ⟦b⟧ c")
    }

    @Test
    fun italicoCercaETira() {
        check(MarkdownFormat.Italic, "a ⟦b⟧ c", "a *⟦b⟧* c")
        check(MarkdownFormat.Italic, "⟦abc⟧", "*⟦abc⟧*")
        check(MarkdownFormat.Italic, "a *⟦b⟧* c", "a ⟦b⟧ c")
        check(MarkdownFormat.Italic, "a ⟦*b*⟧ c", "a ⟦b⟧ c")
    }

    @Test
    fun italicoEmTextoEmNegritoSomaUmAsteriscoEONegritoDoTextoEmItalicoSomaDois() {
        check(MarkdownFormat.Italic, "**⟦x⟧**", "***⟦x⟧***")
        check(MarkdownFormat.Bold, "*⟦x⟧*", "***⟦x⟧***")
    }

    @Test
    fun tirarONegritoDeTextoEmNegritoEItalicoDeixaOItalico() {
        check(MarkdownFormat.Bold, "***⟦x⟧***", "*⟦x⟧*")
        check(MarkdownFormat.Italic, "***⟦x⟧***", "**⟦x⟧**")
    }

    @Test
    fun selecaoComOsAsteriscosDentroAindaSelecionaSoOTextoDeDentro() {
        check(MarkdownFormat.Bold, "⟦***x***⟧", "*⟦x⟧*")
        check(MarkdownFormat.Italic, "⟦**x**⟧", "***⟦x⟧***")
    }

    @Test
    fun oEstadoDeNegritoEItalicoNaoSeConfundem() {
        assertTrue(formatted(MarkdownFormat.Bold, "**⟦x⟧**"))
        assertFalse(formatted(MarkdownFormat.Italic, "**⟦x⟧**"))
        assertTrue(formatted(MarkdownFormat.Italic, "*⟦x⟧*"))
        assertFalse(formatted(MarkdownFormat.Bold, "*⟦x⟧*"))
        assertTrue(formatted(MarkdownFormat.Bold, "***⟦x⟧***"))
        assertTrue(formatted(MarkdownFormat.Italic, "***⟦x⟧***"))
        assertFalse(formatted(MarkdownFormat.Bold, "⟦x⟧"))
        assertFalse(formatted(MarkdownFormat.Italic, "⟦x⟧"))
    }

    // --- bloco de código

    @Test
    fun blocoDeCodigoCercaAPartirDeUmaLinhaInteira() {
        check(MarkdownFormat.CodeBlock, "⟦código⟧", "```\n⟦código⟧\n```")
        check(MarkdownFormat.CodeBlock, "a\n⟦b⟧\nc", "a\n```\n⟦b⟧\n```\nc")
        check(MarkdownFormat.CodeBlock, "⟦a\nb⟧", "```\n⟦a\nb⟧\n```")
    }

    @Test
    fun blocoDeCodigoNoMeioDaLinhaAbreELinhasProprias() {
        check(MarkdownFormat.CodeBlock, "veja ⟦isto⟧ aqui", "veja \n```\n⟦isto⟧\n```\n aqui")
        check(MarkdownFormat.CodeBlock, "veja ⟦isto⟧", "veja \n```\n⟦isto⟧\n```")
    }

    @Test
    fun blocoDeCodigoTiraAsLinhasDasCrases() {
        check(MarkdownFormat.CodeBlock, "```\n⟦código⟧\n```", "⟦código⟧")
        check(MarkdownFormat.CodeBlock, "```kotlin\n⟦val x = 1⟧\n```", "⟦val x = 1⟧")
        check(MarkdownFormat.CodeBlock, "antes\n```\n⟦a\nb⟧\n```\ndepois", "antes\n⟦a\nb⟧\ndepois")
        check(MarkdownFormat.CodeBlock, "⟦```\ncódigo\n```⟧", "⟦código⟧")
    }

    @Test
    fun blocoDeCodigoSoValeComAsCrasesEmLinhaPropria() {
        assertFalse(formatted(MarkdownFormat.CodeBlock, "```\n⟦a⟧\n```x"))
        assertFalse(formatted(MarkdownFormat.CodeBlock, "```⟦a⟧```"))
        assertFalse(formatted(MarkdownFormat.CodeBlock, "⟦a⟧"))
        assertTrue(formatted(MarkdownFormat.CodeBlock, "```\n⟦a⟧\n```"))
    }

    // --- citação e listas: um prefixo em cada linha

    @Test
    fun citacaoPoeOPrefixoEmCadaLinhaDaSelecao() {
        check(MarkdownFormat.Quote, "⟦olá⟧", "> ⟦olá⟧")
        check(MarkdownFormat.Quote, "um ⟦dois⟧ três", "> um ⟦dois⟧ três")
        check(MarkdownFormat.Quote, "⟦a\nb⟧", "> ⟦a\n> b⟧")
        check(MarkdownFormat.Quote, "a\n⟦b\nc⟧\nd", "a\n> ⟦b\n> c⟧\nd")
    }

    @Test
    fun citacaoPegaAsLinhasInteirasQueASelecaoToca() {
        check(MarkdownFormat.Quote, "primeira\nse⟦gunda\nter⟧ceira\nquarta", "primeira\n> se⟦gunda\n> ter⟧ceira\nquarta")
    }

    @Test
    fun citacaoTiraQuandoTodasAsLinhasTem() {
        check(MarkdownFormat.Quote, "> ⟦a\n> b⟧", "⟦a\nb⟧")
        check(MarkdownFormat.Quote, "> um ⟦dois⟧", "um ⟦dois⟧")
        // Uma linha de citação vazia (`>`) também conta.
        check(MarkdownFormat.Quote, "⟦>⟧", "⟦⟧")
    }

    @Test
    fun citacaoComAlgumasLinhasSoCompletaAsQueFaltam() {
        check(MarkdownFormat.Quote, "⟦> a\nb⟧", "⟦> a\n> b⟧")
    }

    @Test
    fun linhasEmBrancoFicamSemPrefixo() {
        check(MarkdownFormat.Quote, "⟦a\n\nb⟧", "> ⟦a\n\n> b⟧")
        check(MarkdownFormat.Bullets, "⟦a\n\nb⟧", "- ⟦a\n\n- b⟧")
        check(MarkdownFormat.Quote, "> ⟦a\n\n> b⟧", "⟦a\n\nb⟧")
    }

    @Test
    fun selecaoQueTerminaLogoDepoisDeUmaQuebraNaoTocaALinhaDeBaixo() {
        check(MarkdownFormat.Quote, "⟦a\n⟧b", "> ⟦a\n⟧b")
    }

    @Test
    fun soLinhasEmBrancoNaoMudaNada() {
        val s = select("a\n⟦\n⟧b")
        assertNull(toggleFormat(MarkdownFormat.Quote, s.text, s.start, s.end))
        assertNull(toggleFormat(MarkdownFormat.Bullets, s.text, s.start, s.end))
        assertNull(toggleFormat(MarkdownFormat.Numbers, s.text, s.start, s.end))
        assertFalse(isFormatted(MarkdownFormat.Quote, s.text, s.start, s.end))
    }

    @Test
    fun listaComMarcadoresPoeETira() {
        check(MarkdownFormat.Bullets, "⟦a\nb⟧", "- ⟦a\n- b⟧")
        check(MarkdownFormat.Bullets, "x\n⟦a⟧", "x\n- ⟦a⟧")
        check(MarkdownFormat.Bullets, "- ⟦a\n- b⟧", "⟦a\nb⟧")
        check(MarkdownFormat.Bullets, "* ⟦a⟧", "⟦a⟧")
        check(MarkdownFormat.Bullets, "+ ⟦a⟧", "⟦a⟧")
    }

    @Test
    fun listaComMarcadoresTrocaOsNumeros() {
        check(MarkdownFormat.Bullets, "⟦1. a\n2. b⟧", "- ⟦a\n- b⟧")
        check(MarkdownFormat.Bullets, "⟦1) a\nb⟧", "- ⟦a\n- b⟧")
    }

    @Test
    fun listaNumeradaContaSoAsLinhasComTexto() {
        check(MarkdownFormat.Numbers, "⟦a\nb\nc⟧", "1. ⟦a\n2. b\n3. c⟧")
        check(MarkdownFormat.Numbers, "⟦a\n\nb⟧", "1. ⟦a\n\n2. b⟧")
        check(MarkdownFormat.Numbers, "a ⟦b⟧", "1. a ⟦b⟧")
    }

    @Test
    fun listaNumeradaTiraQuandoTodasAsLinhasTem() {
        check(MarkdownFormat.Numbers, "1. ⟦a\n2. b⟧", "⟦a\nb⟧")
        check(MarkdownFormat.Numbers, "1) ⟦a⟧", "⟦a⟧")
        check(MarkdownFormat.Numbers, "10. ⟦a⟧", "⟦a⟧")
    }

    @Test
    fun listaNumeradaComAlgumasLinhasRefazOsNumerosEmOrdem() {
        check(MarkdownFormat.Numbers, "⟦1. a\nb\n7. c⟧", "1. ⟦a\n2. b\n3. c⟧")
    }

    @Test
    fun listaNumeradaTrocaOsMarcadores() {
        check(MarkdownFormat.Numbers, "⟦- a\n- b⟧", "1. ⟦a\n2. b⟧")
    }

    @Test
    fun linhasNoComecoENoFimDoTexto() {
        check(MarkdownFormat.Quote, "⟦a⟧", "> ⟦a⟧")
        check(MarkdownFormat.Bullets, "x\ny⟦z⟧", "x\n- y⟦z⟧")
        check(MarkdownFormat.Numbers, "⟦a⟧\nb", "1. ⟦a⟧\nb")
    }

    // --- link

    @Test
    fun linkCercaOTextoESelecionaOEnderecoParaDigitar() {
        check(MarkdownFormat.Link, "veja ⟦isto⟧ aqui", "veja [isto](⟦https://⟧) aqui")
        check(MarkdownFormat.Link, "⟦isto⟧", "[isto](⟦https://⟧)")
    }

    @Test
    fun linkDeUmaSelecaoQueJaEhUmEnderecoPoeOCursorNosColchetes() {
        check(MarkdownFormat.Link, "veja ⟦https://x.test/a⟧ aqui", "veja [⟦⟧](https://x.test/a) aqui")
        check(MarkdownFormat.Link, "⟦http://x.test⟧", "[⟦⟧](http://x.test)")
    }

    @Test
    fun linkSoComTextoNaoEEnderecoQuandoTemEspaco() {
        check(MarkdownFormat.Link, "⟦https://x.test e mais⟧", "[https://x.test e mais](⟦https://⟧)")
    }

    @Test
    fun linkTiraOLinkEDeixaOTexto() {
        check(MarkdownFormat.Link, "veja [⟦isto⟧](https://x.test) aqui", "veja ⟦isto⟧ aqui")
        check(MarkdownFormat.Link, "veja ⟦[isto](https://x.test)⟧ aqui", "veja ⟦isto⟧ aqui")
        check(MarkdownFormat.Link, "[⟦isto⟧](https://)", "⟦isto⟧")
    }

    @Test
    fun linkSoValeComColchetesEEnderecoFechados() {
        assertTrue(formatted(MarkdownFormat.Link, "[⟦a⟧](https://x.test)"))
        assertFalse(formatted(MarkdownFormat.Link, "[⟦a⟧ b"))
        assertFalse(formatted(MarkdownFormat.Link, "[⟦a⟧](sem fechar"))
        assertFalse(formatted(MarkdownFormat.Link, "⟦a⟧](https://x.test)"))
    }

    // --- todos

    @Test
    fun selecaoVaziaOuForaDoTextoNaoMudaNada() {
        for (format in MarkdownFormat.entries) {
            assertNull(toggleFormat(format, "hello", 2, 2), "$format vazia")
            assertNull(toggleFormat(format, "hello", 4, 2), "$format invertida")
            assertNull(toggleFormat(format, "hello", -1, 3), "$format antes do texto")
            assertNull(toggleFormat(format, "hello", 2, 99), "$format depois do texto")
            assertNull(toggleFormat(format, "", 0, 0), "$format texto vazio")
            assertFalse(isFormatted(format, "hello", 2, 2), "$format vazia")
        }
    }

    @Test
    fun ligarEDesligarVoltaAoTextoEASelecaoDeAntes() {
        val formats = MarkdownFormat.entries - MarkdownFormat.Link
        for (format in formats) {
            val s = select("um ⟦segredo⟧ aqui")
            val on = assertNotNull(toggleFormat(format, s.text, s.start, s.end), "$format ligar")
            val off = assertNotNull(toggleFormat(format, on.text, on.selectionStart, on.selectionEnd), "$format desligar")
            if (format == MarkdownFormat.CodeBlock) {
                // No meio da linha o bloco precisa de linhas próprias: as quebras que ele abriu ficam.
                assertEquals("um \n⟦segredo⟧\n aqui", show(off))
            } else {
                assertEquals(FormatEdit(s.text, s.start, s.end), off, "$format")
            }
        }
    }

    private fun String.plain() = replace("⟦", "").replace("⟧", "")

    @Test
    fun oQueAFormatacaoEscreveEoQueOMarkdownMostra() {
        fun spans(format: MarkdownFormat, before: String) = Markdown.parse(toggle(format, before).plain())

        assertEquals(listOf(TextSpan("a "), TextSpan("b", bold = true), TextSpan(" c")), spans(MarkdownFormat.Bold, "a ⟦b⟧ c"))
        assertEquals(listOf(TextSpan("a "), TextSpan("b", italic = true), TextSpan(" c")), spans(MarkdownFormat.Italic, "a ⟦b⟧ c"))
        assertEquals(listOf(TextSpan("b", bold = true, italic = true)), spans(MarkdownFormat.Italic, "**⟦b⟧**"))
        assertEquals(listOf(TextSpan("a "), TextSpan("b", strike = true), TextSpan(" c")), spans(MarkdownFormat.Strike, "a ⟦b⟧ c"))
        assertEquals(listOf(TextSpan("a "), TextSpan("b", code = true), TextSpan(" c")), spans(MarkdownFormat.Code, "a ⟦b⟧ c"))
        assertEquals(listOf(TextSpan("a "), TextSpan("b", spoiler = 0), TextSpan(" c")), spans(MarkdownFormat.Spoiler, "a ⟦b⟧ c"))
        assertEquals(listOf(TextSpan("x", code = true)), spans(MarkdownFormat.CodeBlock, "⟦x⟧"))
        assertEquals(listOf(TextSpan("b", italic = true, quote = true)), spans(MarkdownFormat.Quote, "⟦b⟧"))
        assertEquals(listOf(TextSpan("veja "), TextSpan("isto", link = "https://x.test")), Markdown.parse("veja [isto](https://x.test)"))
    }

    @Test
    fun asListasEscritasSaoItensParaOMarkdown() {
        val bullets = Markdown.blocks(toggle(MarkdownFormat.Bullets, "⟦a\nb⟧").plain())
        assertEquals(listOf(MarkdownBlock.ListItem(0, "•", listOf(TextSpan("a"))), MarkdownBlock.ListItem(0, "•", listOf(TextSpan("b")))), bullets)
        val numbers = Markdown.blocks(toggle(MarkdownFormat.Numbers, "⟦a\nb⟧").plain())
        assertEquals(listOf(MarkdownBlock.ListItem(0, "1.", listOf(TextSpan("a"))), MarkdownBlock.ListItem(0, "2.", listOf(TextSpan("b")))), numbers)
    }
}

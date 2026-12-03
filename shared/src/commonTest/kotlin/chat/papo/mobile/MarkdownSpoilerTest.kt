package chat.papo.mobile

import chat.papo.mobile.chat.Markdown
import chat.papo.mobile.chat.MarkdownBlock
import chat.papo.mobile.chat.TextSpan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** Os spoilers do Markdown: `||texto||` e o rótulo `spoiler:`, e o que as prévias mostram no lugar deles. */
class MarkdownSpoilerTest {
    private fun p(text: String) = Markdown.parse(text)

    private fun mask(text: String) = Markdown.maskSpoilers(text)

    // --- `||texto||`

    @Test
    fun spoilerNoMeioDoTextoVira() {
        assertEquals(listOf(TextSpan("a "), TextSpan("b", spoiler = 0), TextSpan(" c")), p("a ||b|| c"))
    }

    @Test
    fun spoilerPodeTerOutroMarkdownDentro() {
        assertEquals(
            listOf(
                TextSpan("veja ", spoiler = null),
                TextSpan("isto", bold = true, spoiler = 0),
                TextSpan(" e ", spoiler = 0),
                TextSpan("aquilo", link = "https://x.test", spoiler = 0),
                TextSpan(" já"),
            ),
            p("veja ||**isto** e [aquilo](https://x.test)|| já"),
        )
    }

    @Test
    fun spoilerGuardaMencaoEEveryoneDentro() {
        val id = "0b0e7c1e-1111-2222-3333-444455556666"
        assertEquals(
            listOf(TextSpan("@mention(<@$id>)", mentionUserId = id, spoiler = 0), TextSpan(" "), TextSpan("@everyone", everyone = true, spoiler = 1)),
            p("||@mention(<@$id>)|| ||@everyone||"),
        )
    }

    @Test
    fun spoilerPassaDeUmaLinhaParaOutra() {
        assertEquals(listOf(TextSpan("antes "), TextSpan("um\ndois", spoiler = 0), TextSpan(" depois")), p("antes ||um\ndois|| depois"))
    }

    @Test
    fun spoilerAbertoNumaLinhaEFechadoDepoisDeUmaListaCobreOsBlocos() {
        val blocks = Markdown.blocks("||a\n\n- b||")
        assertEquals(
            listOf(
                MarkdownBlock.Paragraph(listOf(TextSpan("a\n", spoiler = 0))),
                MarkdownBlock.ListItem(0, "•", listOf(TextSpan("b", spoiler = 0))),
            ),
            blocks,
        )
    }

    @Test
    fun cadaSpoilerTemSeuNumeroNaOrdemDoTexto() {
        assertEquals(
            listOf(TextSpan("a", spoiler = 0), TextSpan(" "), TextSpan("b", spoiler = 1), TextSpan(" "), TextSpan("c", spoiler = 2)),
            p("||a|| ||b|| ||c||"),
        )
    }

    @Test
    fun spoilerAbertoDentroDoNegritoEFechadoForaCobreOsDoisTrechos() {
        assertEquals(
            listOf(TextSpan("a ", bold = true), TextSpan("b", bold = true, spoiler = 0), TextSpan(" c", spoiler = 0)),
            p("**a ||b** c||"),
        )
    }

    @Test
    fun spoilerSemFecharFicaLiteral() {
        assertEquals(listOf(TextSpan("a ||b c")), p("a ||b c"))
        assertEquals(listOf(TextSpan("||")), p("||"))
    }

    @Test
    fun spoilerVazioOuSoDeEspacoFicaLiteral() {
        assertEquals(listOf(TextSpan("a |||| b")), p("a |||| b"))
        assertEquals(listOf(TextSpan("a ||  || b")), p("a ||  || b"))
    }

    @Test
    fun trechoVazioNaFrenteNaoImpedeOSpoilerSeguinte() {
        assertEquals(listOf(TextSpan("||"), TextSpan("x", spoiler = 0)), p("||||x||"))
    }

    @Test
    fun barrasEmCodigoEmLinhaEEmBlocoSaoTexto() {
        assertEquals(listOf(TextSpan("a "), TextSpan("||b||", code = true), TextSpan(" c")), p("a `||b||` c"))
        assertEquals(listOf(TextSpan("||b||", code = true)), p("```\n||b||\n```"))
    }

    @Test
    fun parComUmaBarraEmCodigoNaoFecha() {
        // O segundo `||` está dentro do código: o primeiro fica sem par.
        assertEquals(listOf(TextSpan("||a "), TextSpan("b||", code = true)), p("||a `b||`"))
    }

    @Test
    fun barraComBarraInvertidaEhLiteral() {
        assertEquals(listOf(TextSpan("||x||")), p("""\|\|x\|\|"""))
        assertEquals(listOf(TextSpan("||x||")), p("""\||x||"""))
    }

    @Test
    fun barrasDentroDeUmEnderecoSaoDele() {
        assertEquals(
            listOf(TextSpan("https://x.test/a||b||c", link = "https://x.test/a||b||c")),
            p("https://x.test/a||b||c"),
        )
    }

    @Test
    fun enderecoCercadoPorBarrasEhSpoilerSemAsBarrasNoEndereco() {
        assertEquals(
            listOf(TextSpan("https://x.test", link = "https://x.test", spoiler = 0)),
            p("||https://x.test||"),
        )
        assertEquals(
            listOf(TextSpan("www.x.test", link = "https://www.x.test", spoiler = 0)),
            p("||www.x.test||"),
        )
    }

    @Test
    fun marcadorInternoQueVenhaNoTextoNaoViraSpoiler() {
        assertEquals(listOf(TextSpan("a�b�c")), p("a﷐b﷑c"))
    }

    @Test
    fun textoSemBarrasNaoMudaEDevolveOMesmoTexto() {
        assertEquals(listOf(TextSpan("nada de mais | aqui")), p("nada de mais | aqui"))
        val same = "sem " + "barras"
        assertSame(same, mask(same))
    }

    // --- rótulo `spoiler:`

    @Test
    fun rotuloNoComecoEscondeOResto() {
        assertEquals(listOf(TextSpan("spoiler: "), TextSpan("o assassino é o mordomo", spoiler = 0)), p("spoiler: o assassino é o mordomo"))
    }

    @Test
    fun rotuloNaoDiferenciaMaiusculas() {
        assertEquals(listOf(TextSpan("SPOILER: "), TextSpan("fim", spoiler = 0)), p("SPOILER: fim"))
        assertEquals(listOf(TextSpan("Spoiler:\t"), TextSpan("fim", spoiler = 0)), p("Spoiler:\tfim"))
    }

    @Test
    fun rotuloDaPonteDoDiscordNoMeioDaMensagem() {
        assertEquals(
            listOf(TextSpan("segredo "), TextSpan("spoiler:", bold = true), TextSpan(" "), TextSpan("escondido fim", spoiler = 0)),
            p("segredo **spoiler:** escondido fim"),
        )
    }

    @Test
    fun rotuloComOutrasEnfasesFicaComAEnfase() {
        assertEquals(
            listOf(TextSpan("spoiler:", italic = true), TextSpan(" "), TextSpan("x", spoiler = 0)),
            p("*spoiler:* x"),
        )
        assertEquals(
            listOf(TextSpan("a "), TextSpan("spoiler:", bold = true), TextSpan(" "), TextSpan("x", spoiler = 0)),
            p("a __spoiler:__ x"),
        )
    }

    @Test
    fun rotuloEscondeAteOFimDaMensagemIncluindoOutrasLinhas() {
        assertEquals(
            listOf(TextSpan("antes "), TextSpan("spoiler:", bold = true), TextSpan(" "), TextSpan("um\ndois", spoiler = 0)),
            p("antes **spoiler:** um\ndois"),
        )
    }

    @Test
    fun rotuloEEscondeSoOQueVemDepoisDeleNoMarkdownDeBlocos() {
        val blocks = Markdown.blocks("**spoiler:** a\n- b")
        assertEquals(
            listOf(
                MarkdownBlock.Paragraph(listOf(TextSpan("spoiler:", bold = true), TextSpan(" "), TextSpan("a", spoiler = 0))),
                MarkdownBlock.ListItem(0, "•", listOf(TextSpan("b", spoiler = 0))),
            ),
            blocks,
        )
    }

    @Test
    fun rotuloComQuebraDeLinhaNoEspacoNaoDesfazAListaDeBaixo() {
        val blocks = Markdown.blocks("spoiler:\n- a\n- b")
        assertEquals(
            listOf(
                MarkdownBlock.Paragraph(listOf(TextSpan("spoiler:"))),
                MarkdownBlock.ListItem(0, "•", listOf(TextSpan("a", spoiler = 0))),
                MarkdownBlock.ListItem(0, "•", listOf(TextSpan("b", spoiler = 0))),
            ),
            blocks,
        )
    }

    @Test
    fun rotuloSemEspacoDepoisOuSemNadaDepoisNaoValeNada() {
        assertEquals(listOf(TextSpan("spoiler:x")), p("spoiler:x"))
        assertEquals(listOf(TextSpan("spoiler:")), p("spoiler:"))
        assertEquals(listOf(TextSpan("spoiler:   ")), p("spoiler:   "))
    }

    @Test
    fun rotuloNoMeioDeUmaPalavraNaoValeNada() {
        assertEquals(listOf(TextSpan("xspoiler: y")), p("xspoiler: y"))
        assertEquals(listOf(TextSpan("a/spoiler: y")), p("a/spoiler: y"))
    }

    @Test
    fun rotuloComEnfaseQueNaoFechaIgualNaoValeNada() {
        assertEquals(listOf(TextSpan("**spoiler: y")), p("**spoiler: y"))
    }

    @Test
    fun rotuloEmCodigoNaoValeNada() {
        assertEquals(listOf(TextSpan("a "), TextSpan("spoiler:", code = true), TextSpan(" b")), p("a `spoiler:` b"))
        assertEquals(listOf(TextSpan("a "), TextSpan("x spoiler: y", code = true), TextSpan(" z")), p("a `x spoiler: y` z"))
        assertEquals(listOf(TextSpan("spoiler: b", code = true)), p("```\nspoiler: b\n```"))
    }

    @Test
    fun rotuloDentroDeUmSpoilerDeBarrasEhTextoDele() {
        assertEquals(
            listOf(TextSpan("a "), TextSpan(" spoiler: b ", spoiler = 0), TextSpan(" c")),
            p("a || spoiler: b || c"),
        )
    }

    @Test
    fun rotuloDepoisDeUmSpoilerDeBarrasEscondeOResto() {
        assertEquals(
            listOf(TextSpan("a", spoiler = 0), TextSpan(" spoiler: "), TextSpan("b", spoiler = 1)),
            p("||a|| spoiler: b"),
        )
    }

    @Test
    fun barrasDepoisDoRotuloFicamNoMesmoSpoiler() {
        assertEquals(
            listOf(TextSpan("spoiler: "), TextSpan("a b c", spoiler = 0)),
            p("spoiler: a ||b|| c"),
        )
    }

    @Test
    fun soOPrimeiroRotuloEscondeEOsOutrosSaoTextoDentroDele() {
        assertEquals(
            listOf(TextSpan("spoiler: "), TextSpan("a spoiler: b", spoiler = 0)),
            p("spoiler: a spoiler: b"),
        )
    }

    @Test
    fun rotuloEmCodigoNaoImpedeOSeguinte() {
        assertEquals(
            listOf(TextSpan("spoiler:", code = true), TextSpan(" a "), TextSpan("spoiler:", bold = true), TextSpan(" "), TextSpan("b", spoiler = 0)),
            p("`spoiler:` a **spoiler:** b"),
        )
    }

    // --- links

    @Test
    fun linksEmSpoilerEscondidoNaoEntramNaLista() {
        val text = "veja ||https://a.test|| e https://b.test e ||[x](https://c.test)||"
        assertEquals(listOf("https://b.test"), Markdown.linksIn(text))
        assertEquals(listOf("https://a.test", "https://b.test"), Markdown.linksIn(text, revealed = setOf(0)))
        assertEquals(listOf("https://a.test", "https://b.test", "https://c.test"), Markdown.linksIn(text, revealed = setOf(0, 1)))
    }

    @Test
    fun linkQueTambemApareceForaDeSpoilerNaoFicaEscondido() {
        val text = "||https://a.test|| https://a.test ||https://b.test||"
        assertEquals(setOf("https://b.test"), Markdown.hiddenLinks(text, emptySet()))
        assertEquals(emptySet(), Markdown.hiddenLinks(text, setOf(1)))
        assertEquals(emptySet(), Markdown.hiddenLinks("sem spoiler https://a.test", emptySet()))
    }

    // --- o que as prévias mostram

    @Test
    fun mascaraTrocaCadaSpoilerPeloMesmoTexto() {
        assertEquals("a ▇▇▇ b ▇▇▇", mask("a ||um segredo muito longo|| b ||x||"))
        assertEquals("a ▇▇▇ b", mask("a ||x\ny|| b"))
    }

    @Test
    fun mascaraDeixaOResto() {
        assertEquals("**oi** `||x||` ||sem fechar", mask("**oi** `||x||` ||sem fechar"))
    }

    @Test
    fun mascaraDoRotulo() {
        assertEquals("spoiler: ▇▇▇", mask("spoiler: o final"))
        assertEquals("segredo **spoiler:** ▇▇▇", mask("segredo **spoiler:** escondido fim"))
        assertEquals("spoiler: ▇▇▇", mask("spoiler: a ||b|| c"))
    }

    @Test
    fun mascaraPodeSerOutra() {
        assertEquals("a [spoiler] b", Markdown.maskSpoilers("a ||x|| b", "[spoiler]"))
    }
}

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
    fun rotuloNoComecoEscondeORestoESomeComoNoDiscord() {
        assertEquals(listOf(TextSpan("o assassino é o mordomo", spoiler = 0)), p("spoiler: o assassino é o mordomo"))
    }

    @Test
    fun rotuloNaoDiferenciaMaiusculas() {
        assertEquals(listOf(TextSpan("fim", spoiler = 0)), p("SPOILER: fim"))
        assertEquals(listOf(TextSpan("fim", spoiler = 0)), p("Spoiler:\tfim"))
    }

    @Test
    fun rotuloDaPonteDoDiscordNoMeioDaMensagem() {
        assertEquals(
            listOf(TextSpan("segredo "), TextSpan("escondido fim", spoiler = 0)),
            p("segredo **spoiler:** escondido fim"),
        )
    }

    @Test
    fun rotuloComOutrasEnfasesTambemSome() {
        assertEquals(
            listOf(TextSpan("x", spoiler = 0)),
            p("*spoiler:* x"),
        )
        assertEquals(
            listOf(TextSpan("a "), TextSpan("x", spoiler = 0)),
            p("a __spoiler:__ x"),
        )
    }

    @Test
    fun rotuloEscondeAteOFimDaMensagemIncluindoOutrasLinhas() {
        assertEquals(
            listOf(TextSpan("antes "), TextSpan("um\ndois", spoiler = 0)),
            p("antes **spoiler:** um\ndois"),
        )
    }

    @Test
    fun rotuloEEscondeSoOQueVemDepoisDeleNoMarkdownDeBlocos() {
        val blocks = Markdown.blocks("**spoiler:** a\n- b")
        assertEquals(
            listOf(
                MarkdownBlock.Paragraph(listOf(TextSpan("a", spoiler = 0))),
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
                // O spoiler abre na linha do rótulo, que some sem deixar uma linha vazia, e o primeiro item continua item.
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
    fun rotuloComEnfaseDepoisDeUmSpoilerDeBarrasEscondeOResto() {
        assertEquals(
            listOf(TextSpan("a", spoiler = 0), TextSpan(" "), TextSpan("b", spoiler = 1)),
            p("||a|| **spoiler:** b"),
        )
    }

    @Test
    fun rotuloSemEnfaseSoValeNoComecoDaMensagem() {
        // "sem spoiler:" no meio de uma frase é só texto.
        assertEquals(listOf(TextSpan("Sem spoiler: o filme é ótimo")), p("Sem spoiler: o filme é ótimo"))
        assertEquals(listOf(TextSpan("a", spoiler = 0), TextSpan(" spoiler: b")), p("||a|| spoiler: b"))
        assertEquals("Sem spoiler: o filme", mask("Sem spoiler: o filme"))
        // Espaço antes do rótulo ainda é o começo da mensagem.
        assertEquals(listOf(TextSpan("  "), TextSpan("fim", spoiler = 0)), p("  spoiler: fim"))
    }

    @Test
    fun rotuloSeguidoDeQuebraNaoDeixaLinhaVazia() {
        assertEquals(listOf(TextSpan("texto\nmais", spoiler = 0)), p("spoiler:\ntexto\nmais"))
        assertEquals(
            listOf(MarkdownBlock.Paragraph(listOf(TextSpan("texto", spoiler = 0)))),
            Markdown.blocks("**spoiler:**\ntexto"),
        )
        // No meio de uma linha, a quebra depois do rótulo fica: o spoiler começa na linha de baixo.
        assertEquals(listOf(TextSpan("antes "), TextSpan("\nfim", spoiler = 0)), p("antes **spoiler:**\nfim"))
    }

    @Test
    fun linhaEmBrancoDeVerdadeContinua() {
        // Com o spoiler, as linhas são as mesmas da mensagem sem ele: só a linha em que o spoiler abre sozinho some.
        fun shape(blocks: List<MarkdownBlock>) = blocks.map { block ->
            if (block is MarkdownBlock.Paragraph) block.spans.joinToString("") { it.text } else block.toString()
        }
        assertEquals(shape(Markdown.blocks("a\n\nb")), shape(Markdown.blocks("||a||\n\nb")))
        assertEquals(shape(Markdown.blocks("a\n\n- b")), shape(Markdown.blocks("||a||\n\n- b")))
    }

    // --- texto que o servidor corta (caixa de notificações, `new_notification`, push)

    @Test
    fun textoCortadoEscondeDoBarrasSemParAteOFim() {
        val cut = "olha: ||o assassino é o mord"
        assertEquals("olha: ▇▇▇", Markdown.maskSpoilers(cut, cut = true))
        assertEquals(listOf(TextSpan("olha: "), TextSpan("o assassino é o mord", spoiler = 0)), Markdown.parse(cut, cut = true))
        // Sem o corte, um `||` sem par é texto, como no Discord.
        assertEquals(cut, Markdown.maskSpoilers(cut))
    }

    @Test
    fun textoCortadoComParesFechadosEUmAberto() {
        assertEquals("a ▇▇▇ b ▇▇▇", Markdown.maskSpoilers("a ||x|| b ||y", cut = true))
        // `||` no fim, sem nada depois, continua texto.
        assertEquals("a ||", Markdown.maskSpoilers("a ||", cut = true))
        assertEquals("a ||  ", Markdown.maskSpoilers("a ||  ", cut = true))
        // Em código continua texto.
        assertEquals("`||x`", Markdown.maskSpoilers("`||x`", cut = true))
    }

    @Test
    fun barrasDepoisDoRotuloFicamNoMesmoSpoiler() {
        assertEquals(
            listOf(TextSpan("a b c", spoiler = 0)),
            p("spoiler: a ||b|| c"),
        )
    }

    @Test
    fun soOPrimeiroRotuloEscondeEOsOutrosSaoTextoDentroDele() {
        assertEquals(
            listOf(TextSpan("a spoiler: b", spoiler = 0)),
            p("spoiler: a spoiler: b"),
        )
    }

    @Test
    fun rotuloEmCodigoNaoImpedeOSeguinte() {
        assertEquals(
            listOf(TextSpan("spoiler:", code = true), TextSpan(" a "), TextSpan("b", spoiler = 0)),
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
        assertEquals("▇▇▇", mask("spoiler: o final"))
        assertEquals("segredo ▇▇▇", mask("segredo **spoiler:** escondido fim"))
        assertEquals("▇▇▇", mask("spoiler: a ||b|| c"))
    }

    @Test
    fun mascaraPodeSerOutra() {
        assertEquals("a [spoiler] b", Markdown.maskSpoilers("a ||x|| b", "[spoiler]"))
    }
}

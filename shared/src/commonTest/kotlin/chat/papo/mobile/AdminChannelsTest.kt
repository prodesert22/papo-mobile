package chat.papo.mobile

import chat.papo.mobile.admin.ChannelMove
import chat.papo.mobile.admin.MoveDirection
import chat.papo.mobile.admin.NewChannelForm
import chat.papo.mobile.admin.adminChannelListing
import chat.papo.mobile.admin.channelStep
import chat.papo.mobile.admin.channelToParent
import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.ChannelNameProblem
import chat.papo.mobile.chat.ChannelType
import chat.papo.mobile.chat.groupChannels
import chat.papo.mobile.data.api.ChannelParent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A lista de canais da administração e os pedidos de mudança de posição. As posições são globais, a partir de 1, incluem as
 * categorias e têm buracos depois de uma exclusão: o servidor recusa uma posição além do número de canais.
 */
class AdminChannelsTest {
    private fun channel(id: String, position: Int, type: ChannelType = ChannelType.Text, parent: String? = null, name: String = id) = Channel(
        id = id,
        name = name,
        type = type,
        position = position,
        topic = null,
        parentId = parent,
        lastMessageId = null,
        lastMessageAt = null,
        lastMessageText = null,
        lastMessageAuthor = null,
        lastReadMessage = null,
        notification = null,
    )

    private fun category(id: String, position: Int) = channel(id, position, ChannelType.Category)

    private fun ids(channels: List<Channel>) = channels.map { it.id }

    // Lista

    @Test
    fun listaSemCanaisEstaVazia() {
        val listing = adminChannelListing(emptyList())

        assertTrue(listing.isEmpty)
        assertEquals(emptyList(), listing.sections)
    }

    @Test
    fun canaisAntesDaPrimeiraCategoriaFicamSemCategoriaNoComecoEOsDepoisVaoParaAAnterior() {
        val listing = adminChannelListing(listOf(channel("b", 3), channel("a", 1), category("cat", 2)))

        assertEquals(listOf(null, "cat"), listing.sections.map { it.category?.id })
        assertEquals(listOf("a"), ids(listing.sections[0].channels))
        assertEquals(listOf("b"), ids(listing.sections[1].channels))
        assertEquals(3, listing.total)
    }

    @Test
    fun servidorAntigoSoComCanaisSemPaiAgrupaPelaOrdemComoAListaDeConversas() {
        // Nenhum canal tem `parent_id`: cada um pertence à categoria que vem antes dele na ordem.
        val channels = listOf(
            channel("a", 1), category("c1", 2), channel("b", 3), channel("v", 4, ChannelType.Voice), category("c2", 5), channel("z", 6),
        )

        val listing = adminChannelListing(channels)

        assertEquals(listOf(null, "c1", "c2"), listing.sections.map { it.category?.id })
        assertEquals(listOf("a"), ids(listing.sections[0].channels))
        assertEquals(listOf("b", "v"), ids(listing.sections[1].channels))
        assertEquals(listOf("z"), ids(listing.sections[2].channels))
    }

    @Test
    fun semCanalAntesDaPrimeiraCategoriaNaoHaSecaoSemCategoria() {
        val listing = adminChannelListing(listOf(category("c1", 1), channel("a", 2)))

        assertEquals(listOf("c1"), listing.sections.map { it.category?.id })
        assertEquals(listOf("a"), ids(listing.sections[0].channels))
    }

    @Test
    fun listaMistaOPaiGravadoVenceAOrdem() {
        // "x" vem depois de "c2" mas está gravado em "c1"; "y" não tem pai e vem depois de "c2".
        val listing = adminChannelListing(listOf(category("c1", 1), channel("a", 2), category("c2", 3), channel("x", 4, parent = "c1"), channel("y", 5)))

        assertEquals(listOf("a", "x"), ids(listing.sections.first { it.category?.id == "c1" }.channels))
        assertEquals(listOf("y"), ids(listing.sections.first { it.category?.id == "c2" }.channels))
    }

    @Test
    fun aListaDaAbaEAdaListaDeConversasParaAsMesmasEntradas() {
        val cases = listOf(
            emptyList(),
            listOf(channel("a", 1), channel("b", 2)),
            listOf(channel("a", 1), category("c1", 2), channel("b", 3), category("c2", 4), channel("c", 5)),
            listOf(category("c1", 1), channel("x", 2, parent = "c2"), category("c2", 3), channel("y", 4, parent = "c1"), channel("z", 5)),
            listOf(channel("a", 1, parent = "sumiu"), category("c1", 2), channel("b", 3, parent = "a")),
            listOf(channel("m", 3, name = "b"), channel("n", 3, name = "a"), category("c", 1)),
        )

        cases.forEach { channels -> assertEquals(groupChannels(channels), adminChannelListing(channels).sections) }
    }

    @Test
    fun canalComPaiVaiParaACategoriaEmOrdemDePosicao() {
        val listing = adminChannelListing(
            listOf(category("c1", 1), channel("x", 5, parent = "c1"), channel("y", 2, parent = "c1"), category("c2", 3), channel("z", 4, parent = "c2")),
        )

        assertEquals(listOf("c1", "c2"), listing.sections.map { it.category?.id })
        assertEquals(listOf("y", "x"), ids(listing.sections[0].channels))
        assertEquals(listOf("z"), ids(listing.sections[1].channels))
    }

    @Test
    fun categoriaSemCanaisAindaApareceComListaVazia() {
        val listing = adminChannelListing(listOf(category("c1", 1)))

        assertEquals(1, listing.sections.size)
        assertEquals(emptyList(), listing.sections[0].channels)
    }

    @Test
    fun paiQueNaoEUmaCategoriaDaListaContaComoSemCategoria() {
        val listing = adminChannelListing(listOf(channel("a", 1, parent = "sumiu"), channel("b", 2, parent = "outro-canal"), channel("outro-canal", 3)))

        assertEquals(listOf(null), listing.sections.map { it.category?.id })
        assertEquals(3, listing.sections[0].channels.size)
    }

    @Test
    fun empateDePosicaoDesempataPeloNome() {
        val listing = adminChannelListing(listOf(channel("2", 1, name = "b"), channel("3", 1, name = "a")))

        assertEquals(listOf("3", "2"), ids(listing.sections[0].channels))
    }

    // Subir e descer

    @Test
    fun descerTrocaComOVizinhoDeBaixoSubindoOLaDeBaixoParaAPosicaoDoDeCima() {
        val channels = listOf(channel("a", 1), channel("b", 2), channel("c", 3))

        assertEquals(listOf(ChannelMove("b", oldPosition = 2, newPosition = 1)), channelStep(channels, "a", MoveDirection.Down))
    }

    @Test
    fun subirMandaOPropriCanalParaAPosicaoDoVizinhoDeCima() {
        val channels = listOf(channel("a", 1), channel("b", 2), channel("c", 3))

        assertEquals(listOf(ChannelMove("c", oldPosition = 3, newPosition = 2)), channelStep(channels, "c", MoveDirection.Up))
    }

    @Test
    fun oPrimeiroNaoSobeEOUltimoNaoDesce() {
        val channels = listOf(channel("a", 1), channel("b", 2))

        assertEquals(emptyList(), channelStep(channels, "a", MoveDirection.Up))
        assertEquals(emptyList(), channelStep(channels, "b", MoveDirection.Down))
    }

    @Test
    fun canalDesconhecidoNaoTemPedido() {
        assertEquals(emptyList(), channelStep(listOf(channel("a", 1)), "x", MoveDirection.Up))
    }

    @Test
    fun comBuracosONovoLugarUsaAPosicaoMaisBaixaDaDuplaQueAindaCabeNoTotal() {
        // Havia 5 canais e o 3 foi excluído: posições 1, 2, 4, 5 e total 4. Descer o de 4 por cima do de 5 iria para a
        // posição 5, que o servidor recusa; subir o de 5 para a 4 vale e dá a mesma troca.
        val channels = listOf(channel("a", 1), channel("b", 2), channel("d", 4), channel("e", 5))

        assertEquals(listOf(ChannelMove("e", oldPosition = 5, newPosition = 4)), channelStep(channels, "d", MoveDirection.Down))
        assertEquals(listOf(ChannelMove("e", oldPosition = 5, newPosition = 4)), channelStep(channels, "e", MoveDirection.Up))
        assertEquals(listOf(ChannelMove("d", oldPosition = 4, newPosition = 2)), channelStep(channels, "d", MoveDirection.Up))
    }

    @Test
    fun oVizinhoEODaMesmaCategoriaEOsCanaisDeOutrasCategoriasNaoContam() {
        val channels = listOf(
            category("c1", 1), channel("a", 2, parent = "c1"), channel("x", 3, parent = "c2"), channel("b", 4, parent = "c1"),
            category("c2", 5),
        )

        // Entre "a" e "b" há "x", de outra categoria: eles são vizinhos mesmo assim, e o servidor desloca "x" junto.
        assertEquals(listOf(ChannelMove("b", oldPosition = 4, newPosition = 2)), channelStep(channels, "a", MoveDirection.Down))
        assertEquals(emptyList(), channelStep(channels, "x", MoveDirection.Up))
    }

    @Test
    fun osCanaisSemCategoriaAndamSoEntreSiEOsDeDepoisDaCategoriaEntreOsDela() {
        val channels = listOf(channel("r1", 1), channel("r2", 2), category("c1", 3), channel("x", 4), channel("y", 5))

        assertEquals(listOf(ChannelMove("r2", oldPosition = 2, newPosition = 1)), channelStep(channels, "r1", MoveDirection.Down))
        assertEquals(emptyList(), channelStep(channels, "r2", MoveDirection.Down))
        // "x" e "y" não têm pai e aparecem em "c1": são irmãos, e subir/descer não os mistura com os de cima.
        assertEquals(listOf(ChannelMove("y", oldPosition = 5, newPosition = 4)), channelStep(channels, "x", MoveDirection.Down))
        assertEquals(emptyList(), channelStep(channels, "x", MoveDirection.Up))
    }

    @Test
    fun canalQueAparecePelaOrdemEIriaParaAntesDaCategoriaGravaOPaiNoMesmoPedido() {
        // "b" está gravado em "c" mas fica antes dela; "a" aparece em "c" só pela ordem. Subir "a" por cima de "b" o poria antes de "c".
        val channels = listOf(channel("b", 1, parent = "c"), category("c", 2), channel("a", 3))

        assertEquals(
            listOf(ChannelMove("a", oldPosition = 3, newPosition = 1, parent = ChannelParent.Category("c"))),
            channelStep(channels, "a", MoveDirection.Up),
        )
    }

    @Test
    fun canalJaGravadoNaCategoriaNaoPrecisaGravarDeNovo() {
        val channels = listOf(channel("b", 1, parent = "c"), category("c", 2), channel("a", 3, parent = "c"))

        assertEquals(listOf(ChannelMove("a", oldPosition = 3, newPosition = 1)), channelStep(channels, "a", MoveDirection.Up))
    }

    @Test
    fun categoriasAndamSoEntreCategoriasEOsFilhosGravadosFicamComEla() {
        val channels = listOf(category("c1", 1), channel("a", 2, parent = "c1"), category("c2", 3), channel("b", 4, parent = "c2"))

        // Os filhos de "c2" já estão gravados: um pedido só.
        assertEquals(listOf(ChannelMove("c2", oldPosition = 3, newPosition = 1)), channelStep(channels, "c1", MoveDirection.Down))
        assertEquals(listOf(ChannelMove("c2", oldPosition = 3, newPosition = 1)), channelStep(channels, "c2", MoveDirection.Up))
        assertEquals(emptyList(), channelStep(channels, "c1", MoveDirection.Up))
        assertEquals(emptyList(), channelStep(channels, "c2", MoveDirection.Down))
    }

    @Test
    fun trocarCategoriasGravaOPaiNosCanaisQueSoApareceremPelaOrdemAntesDeMoverOCabecalho() {
        // "x" e "y" estão em "c2" só pela ordem; "w" está gravado. "u" está em "c1" só pela ordem e não é tocado.
        val channels = listOf(category("c1", 1), channel("u", 2), category("c2", 3), channel("x", 4), channel("w", 5, parent = "c2"), channel("y", 6))
        val expected = listOf(
            ChannelMove("x", 4, 4, ChannelParent.Category("c2")),
            ChannelMove("y", 6, 6, ChannelParent.Category("c2")),
            ChannelMove("c2", 3, 1),
        )

        assertEquals(expected, channelStep(channels, "c2", MoveDirection.Up))
        assertEquals(expected, channelStep(channels, "c1", MoveDirection.Down))
    }

    @Test
    fun trocarAPrimeiraCategoriaComCanaisSoltosAntesDelaNaoMexeNosSoltos() {
        val channels = listOf(channel("r", 1), category("c1", 2), category("c2", 3), channel("x", 4))

        assertEquals(
            listOf(ChannelMove("x", 4, 4, ChannelParent.Category("c2")), ChannelMove("c2", 3, 2)),
            channelStep(channels, "c2", MoveDirection.Up),
        )
    }

    @Test
    fun duasPosicoesIguaisNaoTemOrdemParaTrocar() {
        val channels = listOf(channel("a", 1, name = "a"), channel("b", 1, name = "b"))

        assertEquals(emptyList(), channelStep(channels, "a", MoveDirection.Down))
    }

    // Mudar de categoria

    @Test
    fun levarUmCanalParaUmaCategoriaComCanaisMandaOPeloFimDelaEMantemAPosicaoSeEleJaEstaAntes() {
        val channels = listOf(channel("a", 1), category("c1", 2), channel("x", 3, parent = "c1"), channel("y", 4, parent = "c1"))

        // "a" (posição 1) vai depois de "y" (4): ocupa a 4 e os de 2 a 4 sobem um lugar para trás.
        assertEquals(ChannelMove("a", 1, 4, ChannelParent.Category("c1")), channelToParent(channels, "a", ChannelParent.Category("c1")))
    }

    @Test
    fun levarUmCanalDeDepoisParaUmaCategoriaMaisAoTopoUsaAPosicaoLogoAposOUltimoDela() {
        val channels = listOf(category("c1", 1), channel("x", 2, parent = "c1"), category("c2", 3), channel("y", 4, parent = "c2"))

        assertEquals(ChannelMove("y", 4, 3, ChannelParent.Category("c1")), channelToParent(channels, "y", ChannelParent.Category("c1")))
    }

    @Test
    fun levarParaUmaCategoriaVaziaNaoMudaAPosicao() {
        val channels = listOf(category("c1", 1), channel("a", 2), category("c2", 3))

        assertEquals(ChannelMove("a", 2, 2, ChannelParent.Category("c2")), channelToParent(channels, "a", ChannelParent.Category("c2")))
    }

    @Test
    fun tirarDaCategoriaPoeOCanalDepoisDoUltimoSoltoEAntesDaPrimeiraCategoria() {
        val channels = listOf(channel("a", 1), category("c1", 2), channel("x", 3, parent = "c1"), channel("b", 4))

        // "x" vai para a posição 2: "c1" desce para a 3 e "x" fica logo depois de "a", antes da categoria.
        assertEquals(ChannelMove("x", 3, 2, ChannelParent.Root), channelToParent(channels, "x", ChannelParent.Root))
    }

    @Test
    fun semCanaisSoltosOCanalVaiParaAPosicaoDaPrimeiraCategoria() {
        val channels = listOf(category("c1", 1), channel("a", 2, parent = "c1"), category("c2", 3), channel("b", 4, parent = "c2"))

        // Senão ele continuaria aparecendo dentro de uma categoria, que é a que vem antes dele na ordem.
        assertEquals(ChannelMove("b", 4, 1, ChannelParent.Root), channelToParent(channels, "b", ChannelParent.Root))
    }

    @Test
    fun semCanaisSoltosEComOCanalJaAntesDaPrimeiraCategoriaElePermaneceOndeEsta() {
        // "a" está gravado em "c1" mas fica antes dela: sem o `parent_id` ele já aparece sem categoria.
        val channels = listOf(channel("a", 1, parent = "c1"), category("c1", 2))

        assertEquals(ChannelMove("a", 1, 1, ChannelParent.Root), channelToParent(channels, "a", ChannelParent.Root))
    }

    @Test
    fun comCanaisSoltosPosteriorAoUltimoOCanalSobeParaLogoDepoisDele() {
        val channels = listOf(channel("r", 1), category("c1", 2), channel("x", 3), channel("y", 4, parent = "c1"), channel("b", 5, parent = "c1"))

        assertEquals(ChannelMove("b", 5, 2, ChannelParent.Root), channelToParent(channels, "b", ChannelParent.Root))
    }

    @Test
    fun aPosicaoDeDestinoNuncaPassaDoTotalDeCanais() {
        // Posições 1, 2, 9 (havia canais excluídos) e total 3: depois de "z" (9) seria a 10, que o servidor recusa.
        val channels = listOf(channel("a", 1), category("c1", 2), channel("z", 9, parent = "c1"))

        assertEquals(ChannelMove("a", 1, 3, ChannelParent.Category("c1")), channelToParent(channels, "a", ChannelParent.Category("c1")))
    }

    @Test
    fun naoHaPedidoQuandoODestinoJaEACategoriaEmQueOCanalAparece() {
        val channels = listOf(category("c1", 1), channel("a", 2, parent = "c1"), channel("b", 3), channel("r", 0))

        assertNull(channelToParent(channels, "a", ChannelParent.Category("c1")))
        // "b" não tem pai, mas aparece em "c1" pela ordem: levar para "c1" não muda nada do que se vê.
        assertNull(channelToParent(channels, "b", ChannelParent.Category("c1")))
        assertNull(channelToParent(channels, "r", ChannelParent.Root))
    }

    @Test
    fun umPaiQueNaoExisteContaComoSemCategoria() {
        val channels = listOf(channel("a", 1, parent = "sumiu"), category("c1", 2))

        assertNull(channelToParent(channels, "a", ChannelParent.Root))
        assertEquals(ChannelMove("a", 1, 1, ChannelParent.Category("c1")), channelToParent(channels, "a", ChannelParent.Category("c1")))
    }

    @Test
    fun categoriaNaoMudaDeCategoriaNemVaiParaCategoriaQueNaoExisteNemMantem() {
        val channels = listOf(category("c1", 1), category("c2", 2), channel("a", 3))

        assertNull(channelToParent(channels, "c1", ChannelParent.Category("c2")))
        assertNull(channelToParent(channels, "a", ChannelParent.Category("nao-existe")))
        assertNull(channelToParent(channels, "a", ChannelParent.Keep))
        assertNull(channelToParent(channels, "nao-existe", ChannelParent.Root))
        // Um canal de texto como destino não é categoria.
        assertNull(channelToParent(listOf(channel("a", 1), channel("b", 2)), "a", ChannelParent.Category("b")))
    }

    // Novo canal

    @Test
    fun novoCanalComNomeEmBrancoOuGrandeDemaisNaoPodeSerCriado() {
        assertEquals(ChannelNameProblem.Empty, NewChannelForm(name = "  ").nameProblem)
        assertFalse(NewChannelForm(name = "  ").canCreate)
        assertEquals(ChannelNameProblem.TooLong, NewChannelForm(name = "a".repeat(33)).nameProblem)
        assertFalse(NewChannelForm(name = "a".repeat(33)).canCreate)
        assertTrue(NewChannelForm(name = "a".repeat(32)).canCreate)
    }

    @Test
    fun descricaoDeAte512PodeEMaiorQueIssoNao() {
        assertTrue(NewChannelForm(name = "geral", topic = "a".repeat(512)).canCreate)
        assertFalse(NewChannelForm(name = "geral", topic = "a".repeat(513)).canCreate)
    }

    @Test
    fun novoCanalSoLevaOQueOServidorAceitaDoNomeEDaDescricao() {
        val form = NewChannelForm(name = "  geral  ", topic = "  oi  ", parentId = "c1", accessRoles = linkedSetOf("r2", "r1"))

        assertEquals("geral", form.nameToSend)
        assertEquals("oi", form.topicToSend)
        assertEquals("c1", form.parentToSend)
        assertEquals(listOf("r2", "r1"), form.accessRolesToSend)
    }

    @Test
    fun descricaoEmBrancoESemCargosNaoVao() {
        val form = NewChannelForm(name = "geral", topic = "   ")

        assertNull(form.topicToSend)
        assertNull(form.parentToSend)
        assertNull(form.accessRolesToSend)
    }

    @Test
    fun categoriaNaoLevaDescricaoNemCategoriaNemCargos() {
        val form = NewChannelForm(name = "Geral", topic = "oi", parentId = "c1", accessRoles = setOf("r1")).withType(ChannelType.Category)

        assertEquals(ChannelType.Category, form.type)
        assertEquals("", form.topic)
        assertNull(form.topicToSend)
        assertNull(form.parentToSend)
        assertNull(form.accessRolesToSend)
        // Uma descrição longa não impede criar uma categoria, porque ela não vai.
        assertTrue(form.copy(topic = "a".repeat(600)).canCreate)
    }

    @Test
    fun trocarEntreVozETextoMantemOQueJaEstavaNoFormulario() {
        val form = NewChannelForm(name = "Voz", type = ChannelType.Voice, parentId = "c1").withType(ChannelType.Text)

        assertEquals("c1", form.parentId)
        assertEquals(ChannelType.Text, form.type)
    }

    @Test
    fun marcarUmCargoDuasVezesDesmarca() {
        val marked = NewChannelForm().withAccessRole("r1").withAccessRole("r2")
        assertEquals(setOf("r1", "r2"), marked.accessRoles)
        assertEquals(setOf("r2"), marked.withAccessRole("r1").accessRoles)
    }
}

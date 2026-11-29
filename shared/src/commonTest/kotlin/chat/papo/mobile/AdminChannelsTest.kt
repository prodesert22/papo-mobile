package chat.papo.mobile

import chat.papo.mobile.admin.NewChannelForm
import chat.papo.mobile.admin.adminChannelListing
import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.ChannelNameProblem
import chat.papo.mobile.chat.ChannelType
import chat.papo.mobile.chat.groupChannels
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A lista de canais da administração (a mesma regra da lista de conversas) e o formulário de novo canal.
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

    // O planejador de pedidos está em `ChannelOrderTest`.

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
        assertEquals("c1", form.parentId)
        assertEquals(listOf("r2", "r1"), form.accessRolesToSend)
    }

    @Test
    fun descricaoEmBrancoESemCargosNaoVao() {
        val form = NewChannelForm(name = "geral", topic = "   ")

        assertNull(form.topicToSend)
        assertNull(form.parentId)
        assertNull(form.accessRolesToSend)
    }

    @Test
    fun categoriaNaoLevaDescricaoNemCategoriaNemCargos() {
        val form = NewChannelForm(name = "Geral", topic = "oi", parentId = "c1", accessRoles = setOf("r1")).withType(ChannelType.Category)

        assertEquals(ChannelType.Category, form.type)
        assertEquals("", form.topic)
        assertNull(form.topicToSend)
        assertNull(form.parentId)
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

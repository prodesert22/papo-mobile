package chat.papo.mobile

import chat.papo.mobile.admin.ChannelMove
import chat.papo.mobile.admin.ChannelPositions
import chat.papo.mobile.admin.MoveDirection
import chat.papo.mobile.admin.channelPlan
import chat.papo.mobile.admin.displayedOrder
import chat.papo.mobile.admin.draftChangedIds
import chat.papo.mobile.admin.draftDiffers
import chat.papo.mobile.admin.groupsOfOrder
import chat.papo.mobile.admin.misplacedChannels
import chat.papo.mobile.admin.moveInOrder
import chat.papo.mobile.admin.parentToWrite
import chat.papo.mobile.admin.physicalOrder
import chat.papo.mobile.admin.placeNewChannel
import chat.papo.mobile.admin.reconcileDraft
import chat.papo.mobile.admin.savePlan
import chat.papo.mobile.admin.stepInOrder
import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.ChannelType
import chat.papo.mobile.chat.groupChannels
import chat.papo.mobile.data.api.ChannelParent
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A ordem das posições é o que vale: cada ação deixa o servidor com as posições na ordem que a aba mostra, para um cliente que
 * só lê a posição (a TUI) ver o mesmo. Aqui, o planejador e a simulação do `change_position` do servidor, sem rede.
 */
class ChannelOrderTest {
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

    /** O servidor depois de [plan]: as posições simuladas e o `parent_id` que cada pedido grava ou limpa. */
    private fun apply(channels: List<Channel>, plan: List<ChannelMove>): List<Channel> {
        val sim = ChannelPositions(channels)
        val parents = channels.associate { it.id to it.parentId }.toMutableMap()
        plan.forEach { move ->
            assertTrue(sim.apply(move), "o servidor recusaria $move")
            when (val parent = move.parent) {
                ChannelParent.Keep -> Unit
                ChannelParent.Root -> parents[move.channelId] = null
                is ChannelParent.Category -> parents[move.channelId] = parent.id
            }
        }
        return channels.map { it.copy(position = sim.position(it.id), parentId = parents[it.id]) }
    }

    /** Como a TUI lê: só as posições, a categoria é um separador. */
    private fun tuiGroups(channels: List<Channel>) =
        groupsOfOrder(channels, physicalOrder(channels)).map { it.category?.id to it.channels.map { c -> c.id } }

    /** Como o app mostra: o `parent_id` gravado vale. */
    private fun shownGroups(channels: List<Channel>) = groupChannels(channels).map { it.category?.id to it.channels.map { c -> c.id } }

    /** A edição [order] de [channels] salva: o servidor fica com as posições na ordem do rascunho e a TUI lê o mesmo que o app. */
    private fun saved(channels: List<Channel>, order: List<String>): List<Channel> = apply(channels, savePlan(channels, order))

    // A simulação do servidor

    @Test
    fun descerParaAPosicaoDeBaixoFazQuemEstaNoMeioSubir() {
        val sim = ChannelPositions(listOf(channel("a", 1), channel("b", 2), channel("c", 3), channel("d", 4)))

        assertTrue(sim.apply(ChannelMove("a", 1, 3)))

        assertEquals(listOf("b", "c", "a", "d"), sim.order())
        assertEquals(3, sim.position("a"))
        assertEquals(1, sim.position("b"))
    }

    @Test
    fun subirParaAPosicaoDeCimaDesceQuemEstaNoMeio() {
        val sim = ChannelPositions(listOf(channel("a", 1), channel("b", 2), channel("c", 3), channel("d", 4)))

        assertTrue(sim.apply(ChannelMove("d", 4, 2)))

        assertEquals(listOf("a", "d", "b", "c"), sim.order())
    }

    @Test
    fun comOldIgualANewNadaSeDesloca() {
        val sim = ChannelPositions(listOf(channel("a", 1), channel("b", 2)))

        assertTrue(sim.apply(ChannelMove("a", 1, 1)))

        assertEquals(listOf("a", "b"), sim.order())
    }

    @Test
    fun oServidorRecusaOldPositionQueNaoBateEPosicaoForaDoTetoSemMudarNada() {
        val sim = ChannelPositions(listOf(channel("a", 1), channel("b", 2), channel("c", 4)))

        assertFalse(sim.apply(ChannelMove("a", 2, 3)))
        // O teto é o número de canais (3): a posição 4, que um buraco deixou, não serve nem para ficar onde está.
        assertFalse(sim.apply(ChannelMove("c", 4, 4)))
        assertFalse(sim.apply(ChannelMove("a", 1, 0)))
        assertEquals(listOf("a", "b", "c"), sim.order())
        assertEquals(1, sim.position("a"))
    }

    @Test
    fun comBuracosSoSeDeslocaOQueEstaNoIntervalo() {
        // Posições 1, 2, 5, 6 (os 3 e 4 foram excluídos): "d" (6) vai para a 2; quem está em [2, 6) sobe um valor, o 5 inclusive.
        val sim = ChannelPositions(listOf(channel("a", 1), channel("b", 2), channel("c", 5), channel("d", 6)))

        assertTrue(sim.apply(ChannelMove("d", 6, 2)))

        assertEquals(listOf("a", "d", "b", "c"), sim.order())
        assertEquals(3, sim.position("b"))
        assertEquals(6, sim.position("c"))
    }

    // Os dois casos reais: a TUI tinha de ler o mesmo que o app

    private val realServer = listOf(
        channel("canal1a", 1), channel("canal2", 2), category("Audio", 3), channel("voz1", 4, ChannelType.Voice), channel("papo-tui", 5), category("cat-teste", 6),
    )

    @Test
    fun levarOCanal2ParaACategoriaVaziaMandaUmPedidoParaOFim() {
        val order = moveInOrder(realServer, displayedOrder(realServer), "canal2", ChannelParent.Category("cat-teste"))!!

        assertEquals(listOf(ChannelMove("canal2", 2, 6)), savePlan(realServer, order))
        val after = saved(realServer, order)
        assertEquals(listOf(null to listOf("canal1a"), "Audio" to listOf("voz1", "papo-tui"), "cat-teste" to listOf("canal2")), tuiGroups(after))
        assertEquals(tuiGroups(after), shownGroups(after))
    }

    @Test
    fun levarOPapoTuiParaACategoriaComUmCanalPoeOCanalDepoisDele() {
        val first = saved(realServer, moveInOrder(realServer, displayedOrder(realServer), "canal2", ChannelParent.Category("cat-teste"))!!)

        val order = moveInOrder(first, displayedOrder(first), "papo-tui", ChannelParent.Category("cat-teste"))!!

        assertEquals(listOf(ChannelMove("papo-tui", 4, 6)), savePlan(first, order))
        val after = saved(first, order)
        assertEquals(listOf(null to listOf("canal1a"), "Audio" to listOf("voz1"), "cat-teste" to listOf("canal2", "papo-tui")), tuiGroups(after))
        assertEquals(tuiGroups(after), shownGroups(after))
    }

    @Test
    fun oEstadoDefeituosoComPaiGravadoForaDeOrdemERealinhadoELimpo() {
        // O que o app antigo deixou: "canal2" e "papo-tui" gravados em "cat-teste", mas fisicamente antes de "Audio".
        val broken = listOf(
            channel("canal1a", 1), channel("canal2", 2, parent = "cat-teste"), channel("papo-tui", 3, parent = "cat-teste"),
            category("Audio", 4), channel("voz1", 5, ChannelType.Voice), category("cat-teste", 6),
        )
        assertEquals(2, misplacedChannels(broken))
        assertEquals(listOf(null to listOf("canal1a"), "Audio" to listOf("voz1"), "cat-teste" to listOf("canal2", "papo-tui")), shownGroups(broken))

        val plan = savePlan(broken, displayedOrder(broken))

        assertEquals(listOf(ChannelMove("canal2", 2, 6, ChannelParent.Root), ChannelMove("papo-tui", 2, 6, ChannelParent.Root)), plan)
        val after = apply(broken, plan)
        assertEquals(tuiGroups(after), shownGroups(after))
        assertEquals(shownGroups(broken), shownGroups(after))
        assertEquals(0, misplacedChannels(after))
        assertNull(after.first { it.id == "canal2" }.parentId)
    }

    @Test
    fun semCanalDesalinhadoNaoHaPedidoNemAviso() {
        assertEquals(0, misplacedChannels(realServer))
        assertEquals(emptyList(), savePlan(realServer, displayedOrder(realServer)))
        assertFalse(draftDiffers(realServer, displayedOrder(realServer)))
    }

    // Custo de cada ação num servidor alinhado

    @Test
    fun descerUmCanalUmLugarEUmPedidoSo() {
        val channels = listOf(channel("a", 1), channel("b", 2), channel("c", 3))
        val order = stepInOrder(channels, displayedOrder(channels), "a", MoveDirection.Down)!!

        assertEquals(listOf("b", "a", "c"), order)
        // Descer "a" é o mesmo que subir "b": nos empates o plano move o que sobe, que sempre cabe no teto das posições.
        assertEquals(listOf(ChannelMove("b", 2, 1)), savePlan(channels, order))
    }

    @Test
    fun subirUmCanalUmLugarEUmPedidoSo() {
        val channels = listOf(channel("a", 1), channel("b", 2), channel("c", 3))
        val order = stepInOrder(channels, displayedOrder(channels), "c", MoveDirection.Up)!!

        assertEquals(listOf("a", "c", "b"), order)
        assertEquals(listOf(ChannelMove("c", 3, 2)), savePlan(channels, order))
    }

    @Test
    fun trocarCategoriasVizinhasMoveOBlocoMenor() {
        // O bloco de baixo ("c2") tem 3 itens e o de cima, 2: a troca move os 2 de cima.
        val channels = listOf(category("c1", 1), channel("a", 2), category("c2", 3), channel("x", 4), channel("y", 5))
        val order = stepInOrder(channels, displayedOrder(channels), "c2", MoveDirection.Up)!!

        assertEquals(listOf("c2", "x", "y", "c1", "a"), order)
        assertEquals(listOf(ChannelMove("c1", 1, 5), ChannelMove("a", 1, 5)), savePlan(channels, order))
        assertEquals(tuiGroups(saved(channels, order)), shownGroupsOf(order, channels))
    }

    @Test
    fun trocarCategoriasVizinhasMoveSoOCabecalhoDeBaixoQuandoEleELadoMenor() {
        val channels = listOf(category("c1", 1), channel("a", 2), channel("a2", 3), channel("a3", 4), category("c2", 5))
        val order = stepInOrder(channels, displayedOrder(channels), "c1", MoveDirection.Down)!!

        assertEquals(listOf("c2", "c1", "a", "a2", "a3"), order)
        assertEquals(listOf(ChannelMove("c2", 5, 1)), savePlan(channels, order))
    }

    private fun shownGroupsOf(order: List<String>, channels: List<Channel>) = groupsOfOrder(channels, order).map { it.category?.id to it.channels.map { c -> c.id } }

    @Test
    fun levarUmCanalParaSemCategoriaPoeDepoisDoUltimoSoltoEAntesDaPrimeiraCategoria() {
        val channels = listOf(channel("r", 1), category("c1", 2), channel("x", 3), channel("y", 4))
        val order = moveInOrder(channels, displayedOrder(channels), "y", ChannelParent.Root)!!

        assertEquals(listOf("r", "y", "c1", "x"), order)
        assertEquals(listOf(ChannelMove("y", 4, 2)), savePlan(channels, order))
    }

    @Test
    fun levarParaSemCategoriaSemCanaisSoltosPoeNaFrente() {
        val channels = listOf(category("c1", 1), channel("x", 2), channel("y", 3))
        val order = moveInOrder(channels, displayedOrder(channels), "y", ChannelParent.Root)!!

        assertEquals(listOf("y", "c1", "x"), order)
        assertEquals(listOf(ChannelMove("y", 3, 1)), savePlan(channels, order))
    }

    @Test
    fun editarVariasVezesSeguidasGeraUmPlanoSoParaOResultado() {
        val channels = listOf(category("c1", 1), channel("a", 2), channel("b", 3), category("c2", 4), channel("x", 5))
        var order = displayedOrder(channels)
        order = stepInOrder(channels, order, "b", MoveDirection.Up)!!
        order = moveInOrder(channels, order, "a", ChannelParent.Category("c2"))!!
        order = stepInOrder(channels, order, "c2", MoveDirection.Up)!!

        val after = saved(channels, order)

        assertEquals(order, physicalOrder(after))
        assertEquals(tuiGroups(after), shownGroups(after))
    }

    // Mover não deixa a ordem torta, qualquer que seja o servidor

    @Test
    fun moverCanalDeCategoriaDeServidorAntigoSemPaiDeixaATuiIgualAoApp() {
        val channels = listOf(
            channel("a", 1), category("c1", 2), channel("b", 3), channel("v", 4, ChannelType.Voice), category("c2", 5), channel("z", 6), channel("z2", 7),
        )
        listOf("b", "v", "z", "z2", "a").forEach { id ->
            listOf(ChannelParent.Root, ChannelParent.Category("c1"), ChannelParent.Category("c2")).forEach { target ->
                val order = moveInOrder(channels, displayedOrder(channels), id, target) ?: return@forEach
                val after = saved(channels, order)
                assertEquals(shownGroupsOf(order, channels), tuiGroups(after), "$id -> $target")
                assertEquals(tuiGroups(after), shownGroups(after), "$id -> $target")
            }
        }
    }

    @Test
    fun moverCanalGravadoLimpaOPaiENaoDeixaNenhumCanalNoLugarErrado() {
        val channels = listOf(
            channel("a", 1), category("c1", 2), channel("b", 3, parent = "c1"), category("c2", 4), channel("z", 5, parent = "c2"),
        )

        val order = moveInOrder(channels, displayedOrder(channels), "b", ChannelParent.Category("c2"))!!
        val plan = savePlan(channels, order)
        val after = apply(channels, plan)

        assertTrue(plan.all { it.parent == ChannelParent.Root })
        assertNull(after.first { it.id == "b" }.parentId)
        assertEquals(listOf(null to listOf("a"), "c1" to emptyList<String>(), "c2" to listOf("z", "b")), tuiGroups(after))
        assertEquals(tuiGroups(after), shownGroups(after))
    }

    @Test
    fun oCanalEmQueAPessoaAgiuGanhaUmPedidoSoParaLimparOPaiQuandoNaoPrecisaSeMover() {
        // "x" está gravado em "c" e fica antes dela: levá-lo para "sem categoria" não muda a ordem, só o `parent_id`.
        val channels = listOf(channel("x", 1, parent = "c"), category("c", 2))
        val order = moveInOrder(channels, displayedOrder(channels), "x", ChannelParent.Root)!!

        assertTrue(draftDiffers(channels, order))
        assertEquals(listOf(ChannelMove("x", 1, 1, ChannelParent.Root)), savePlan(channels, order))
    }

    // Posições fora do comum

    @Test
    fun comBuracosTrocarDoisVizinhosMoveOQueSobeEOPlanoCabeNoTeto() {
        // Havia 6 canais e dois foram excluídos: posições 1, 2, 4, 6 e total 4. Descer "c" por cima de "d" iria para a 6 (acima do
        // total); subir "d" para a 3 dá a mesma ordem e cabe.
        val channels = listOf(channel("a", 1), channel("b", 2), channel("c", 4), channel("d", 6))
        val order = stepInOrder(channels, displayedOrder(channels), "c", MoveDirection.Down)!!

        val plan = savePlan(channels, order)

        assertEquals(listOf(ChannelMove("d", 6, 3)), plan)
        assertEquals(order, physicalOrder(apply(channels, plan)))
    }

    @Test
    fun quandoSoDescerResolveEPassaDoTetoOPlanoTerminaNoPassoQueOServidorRecusa() {
        // Levar "a" para o fim pede a posição de "c" (9), acima do total (3): não há outro jeito, e o servidor vai recusar (400).
        val channels = listOf(channel("a", 1), channel("b", 2), channel("c", 9))

        val plan = channelPlan(channels, listOf("b", "c", "a"))

        assertEquals(listOf(ChannelMove("a", 1, 9)), plan)
        assertFalse(ChannelPositions(channels).apply(plan.single()))
    }

    @Test
    fun comBuracosQueAindaCabemOPlanoChegaALaOrdemAlvo() {
        // Posições 1, 2, 4 e total 3: trocar "a" e "b" sobe "b" para a posição 1.
        val channels = listOf(channel("a", 1), channel("b", 2), channel("c", 4))
        val order = stepInOrder(channels, displayedOrder(channels), "a", MoveDirection.Down)!!

        val plan = savePlan(channels, order)

        assertEquals(listOf(ChannelMove("b", 2, 1)), plan)
        assertEquals(order, physicalOrder(apply(channels, plan)))
    }

    @Test
    fun paraQualquerOrdemEmbaralhadaOPlanoChegaExatamenteLaComNoMaximoNMenosUmMovimentos() {
        val random = Random(42)
        repeat(60) { round ->
            val n = 3 + round % 9
            val channels = (1..n).map { channel("c$it", it, if (it % 4 == 0) ChannelType.Category else ChannelType.Text) }
            val target = channels.map { it.id }.shuffled(random)

            val plan = channelPlan(channels, target)

            assertEquals(target, physicalOrder(apply(channels, plan)), "rodada $round")
            assertTrue(plan.size <= n - 1, "rodada $round: ${plan.size} pedidos para $n canais")
        }
    }

    @Test
    fun comBuracosOPlanoOuChegaALaOuTerminaNoPassoQueOServidorRecusa() {
        val random = Random(7)
        repeat(60) { round ->
            val n = 3 + round % 7
            // Posições com buracos (de 1 a 3 canais excluídos antes e entre os de hoje).
            var position = random.nextInt(1, 3)
            val channels = (1..n).map { channel("c$it", position.also { position += random.nextInt(1, 3) }) }
            val target = channels.map { it.id }.shuffled(random)

            val plan = channelPlan(channels, target)

            val sim = ChannelPositions(channels)
            val applied = plan.takeWhile { sim.apply(it) }
            if (applied.size == plan.size) {
                assertEquals(target, sim.order(), "rodada $round")
            } else {
                // O passo recusado é o último do plano: nada vai depois dele.
                assertEquals(plan.lastIndex, applied.size, "rodada $round")
            }
        }
    }

    @Test
    fun planoParaAOrdemQueJaEAAtualNaoTemPedidos() {
        val channels = listOf(channel("a", 1), channel("b", 3), channel("c", 9))

        assertEquals(emptyList(), channelPlan(channels, listOf("a", "b", "c")))
    }

    @Test
    fun alvoQueNaoECadaCanalUmaVezNaoGeraPlano() {
        val channels = listOf(channel("a", 1), channel("b", 2))

        assertEquals(emptyList(), channelPlan(channels, listOf("a")))
        assertEquals(emptyList(), channelPlan(channels, listOf("a", "x")))
    }

    // A política do `parent_id`, num ponto só

    @Test
    fun canalComPaiGravadoLevaRootEOutrosLevamKeep() {
        assertEquals(ChannelParent.Root, parentToWrite(channel("x", 1, parent = "c"), category("c", 2)))
        assertEquals(ChannelParent.Keep, parentToWrite(channel("x", 1), category("c", 2)))
        assertEquals(ChannelParent.Keep, parentToWrite(channel("x", 1), null))
    }

    @Test
    fun categoriaNuncaLevaPai() {
        assertEquals(ChannelParent.Keep, parentToWrite(category("c", 1).copy(parentId = "lixo"), null))
    }

    // Rascunho

    @Test
    fun stepInOrderNaoTemVizinhoNasPontasNemParaCanalDesconhecido() {
        val channels = listOf(channel("a", 1), channel("b", 2), category("c", 3), channel("x", 4))
        val order = displayedOrder(channels)

        assertNull(stepInOrder(channels, order, "a", MoveDirection.Up))
        assertNull(stepInOrder(channels, order, "b", MoveDirection.Down))
        assertNull(stepInOrder(channels, order, "x", MoveDirection.Down))
        assertNull(stepInOrder(channels, order, "c", MoveDirection.Up))
        assertNull(stepInOrder(channels, order, "c", MoveDirection.Down))
        assertNull(stepInOrder(channels, order, "nao-existe", MoveDirection.Up))
    }

    @Test
    fun moveInOrderNaoMoveCategoriaNemParaOndeJaEstaNemParaCategoriaQueNaoExiste() {
        val channels = listOf(channel("a", 1), category("c1", 2), channel("x", 3), category("c2", 4))
        val order = displayedOrder(channels)

        assertNull(moveInOrder(channels, order, "c1", ChannelParent.Category("c2")))
        assertNull(moveInOrder(channels, order, "x", ChannelParent.Category("c1")))
        assertNull(moveInOrder(channels, order, "a", ChannelParent.Root))
        assertNull(moveInOrder(channels, order, "x", ChannelParent.Category("nao-existe")))
        assertNull(moveInOrder(channels, order, "x", ChannelParent.Keep))
        assertNull(moveInOrder(channels, order, "nao-existe", ChannelParent.Root))
    }

    @Test
    fun voltarAoQueOServidorTemFazORascunhoDeixarDeDiferir() {
        val channels = listOf(channel("a", 1), channel("b", 2))
        val order = displayedOrder(channels)
        val changed = stepInOrder(channels, order, "a", MoveDirection.Down)!!

        assertTrue(draftDiffers(channels, changed))
        assertFalse(draftDiffers(channels, stepInOrder(channels, changed, "a", MoveDirection.Up)!!))
    }

    @Test
    fun aLinhaQueMudouDeLugarFicaMarcadaESoEla() {
        val channels = listOf(channel("a", 1), channel("b", 2), channel("c", 3))
        val order = stepInOrder(channels, displayedOrder(channels), "a", MoveDirection.Down)!!

        assertEquals(setOf("a"), draftChangedIds(channels, order))
        assertEquals(emptySet(), draftChangedIds(channels, displayedOrder(channels)))
    }

    @Test
    fun reconciliarTiraOCanalQueSumiuEMantemAOrdemDaPessoa() {
        val before = listOf(channel("a", 1), channel("b", 2), channel("c", 3))
        val draft = stepInOrder(before, displayedOrder(before), "a", MoveDirection.Down)!!
        val after = before.filterNot { it.id == "c" }

        assertEquals(listOf("b", "a"), reconcileDraft(after, draft))
    }

    @Test
    fun reconciliarPoeOCanalNovoOndeOServidorOMostra() {
        val before = listOf(channel("a", 1), channel("b", 2), channel("c", 3))
        val draft = stepInOrder(before, displayedOrder(before), "a", MoveDirection.Down)!!
        // Outra pessoa criou "n" entre "b" e "c" (as posições dos outros deslocam).
        val after = listOf(channel("a", 1), channel("b", 2), channel("n", 3), channel("c", 4))

        // "n" entra logo depois de "b", o canal que o precede na lista do servidor; "a" fica onde a pessoa o pôs.
        assertEquals(listOf("b", "n", "a", "c"), reconcileDraft(after, draft))
    }

    @Test
    fun reconciliarComUmCanalNovoNoComecoOColocaNaFrente() {
        val draft = listOf("b", "a")
        val after = listOf(channel("n", 1), channel("a", 2), channel("b", 3))

        assertEquals(listOf("n", "b", "a"), reconcileDraft(after, draft))
    }

    @Test
    fun reconciliarComOutraPessoaTendoFeitoOMesmoMovimentoDeixaOrascunhoIgualAoServidor() {
        val before = listOf(channel("a", 1), channel("b", 2))
        val draft = stepInOrder(before, displayedOrder(before), "a", MoveDirection.Down)!!
        // O servidor passou a ter "b, a": o rascunho continua o mesmo e agora não difere.
        val after = listOf(channel("b", 1), channel("a", 2))

        assertEquals(draft, reconcileDraft(after, draft))
        assertFalse(draftDiffers(after, reconcileDraft(after, draft)))
    }

    // Canal recém-criado

    @Test
    fun criarNaUltimaCategoriaNaoGastaPedido() {
        val channels = listOf(channel("a", 1), category("c1", 2), channel("x", 3), category("c2", 4))
        val created = channel("n", 5)

        assertEquals(emptyList(), placeNewChannel(channels, created, "c2"))
    }

    @Test
    fun criarNumaCategoriaDoMeioMoveOCanalParaOFimDoBloco() {
        val channels = listOf(channel("a", 1), category("c1", 2), channel("x", 3), category("c2", 4), channel("y", 5))
        val created = channel("n", 6)

        val plan = placeNewChannel(channels, created, "c1")

        assertEquals(listOf(ChannelMove("n", 6, 4)), plan)
        val after = apply(channels + created, plan)
        assertEquals(listOf(null to listOf("a"), "c1" to listOf("x", "n"), "c2" to listOf("y")), tuiGroups(after))
    }

    @Test
    fun criarSemCategoriaComCategoriasLevaOCanalParaAntesDaPrimeira() {
        val channels = listOf(channel("a", 1), category("c1", 2), channel("x", 3))
        val created = channel("n", 4)

        val plan = placeNewChannel(channels, created, null)

        assertEquals(listOf(ChannelMove("n", 4, 2)), plan)
        assertEquals(listOf(null to listOf("a", "n"), "c1" to listOf("x")), tuiGroups(apply(channels + created, plan)))
    }

    @Test
    fun criarComCategoriaQueNaoExisteNaoGeraPedido() {
        assertEquals(emptyList(), placeNewChannel(listOf(channel("a", 1)), channel("n", 2), "sumiu"))
    }
}

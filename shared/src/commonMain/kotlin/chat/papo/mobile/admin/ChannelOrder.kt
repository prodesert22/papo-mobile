package chat.papo.mobile.admin

import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.ChannelGroup
import chat.papo.mobile.chat.ChannelType
import chat.papo.mobile.chat.groupChannels
import chat.papo.mobile.data.api.ChannelDto
import chat.papo.mobile.data.api.ChannelParent

/*
 * A ordem das posições é o que vale. Há clientes, como a TUI, que ignoram o `parent_id` e leem só as posições: a categoria é um
 * separador e os canais depois dela, até a próxima categoria, são dela. O app mostra a lista por `groupChannels` (o `parent_id`
 * gravado vence a ordem), então ao salvar a ordem das posições no servidor fica exatamente igual à ordem mostrada:
 *
 *     [canais sem categoria..., categoria 1, canais dela..., categoria 2, canais dela..., ...]
 *
 * As edições da aba (subir, descer, mudar de categoria) mexem num rascunho que é só essa ordem, uma lista de ids: a categoria de
 * cada canal é a do último separador antes dele ([groupsOfOrder]). Salvar transforma o rascunho em `change_position` com o
 * mínimo de movimentos ([savePlan]).
 */

/**
 * Os valores de posição como o servidor os mantém (`storage.ChangeChannelPositionWithParent`): globais, a partir de 1, com
 * buracos depois de exclusões, e `change_position` que desloca quem está no meio. Serve para o planejador saber, depois de cada
 * passo, as posições que o passo seguinte vai usar.
 */
class ChannelPositions(channels: List<Channel>) {
    private val positions = channels.associate { it.id to it.position }.toMutableMap()
    private val names = channels.associate { it.id to it.name }

    /** O teto de `new_position`: quantos canais e categorias há. */
    val count: Int get() = positions.size

    fun position(id: String): Int = positions.getValue(id)

    /** Os ids na ordem das posições (empate: pelo nome, como a lista). */
    fun order(): List<String> = positions.keys.sortedWith(compareBy({ positions.getValue(it) }, { names.getValue(it) }, { it }))

    /**
     * Aplica [move] como o servidor: confere `old_position` e o teto (1 até o número de canais) e devolve falso, sem mudar nada,
     * se o servidor recusaria (409 ou 400). Para `new > old`, quem está em `(old, new]` desce 1; para `new < old`, quem está em
     * `[new, old)` sobe 1; o canal recebe `new`. Com `old == new` nada se desloca.
     */
    fun apply(move: ChannelMove): Boolean {
        val old = positions[move.channelId] ?: return false
        val new = move.newPosition
        if (old != move.oldPosition || new < 1 || new > count) return false
        if (new > old) {
            for (id in positions.keys.toList()) if (positions.getValue(id) in (old + 1)..new) positions[id] = positions.getValue(id) - 1
        } else if (new < old) {
            for (id in positions.keys.toList()) if (positions.getValue(id) in new until old) positions[id] = positions.getValue(id) + 1
        }
        positions[move.channelId] = new
        return true
    }
}

/**
 * O que gravar em `parent_id` num pedido do plano para [channel], cuja categoria na ordem-alvo é [targetCategory]. É a política
 * da aba, num ponto só: a ordem das posições diz a categoria, então o app não grava `parent_id` novo e limpa o que já estava
 * gravado ([ChannelParent.Root]); sem `parent_id` gravado nada vai ([ChannelParent.Keep]). Uma categoria nunca leva `parent_id`.
 *
 * Para gravar sempre a categoria-alvo, a troca é `ChannelParent.Category(targetCategory.id)` quando [targetCategory] não é nula.
 */
@Suppress("UNUSED_PARAMETER")
fun parentToWrite(channel: Channel, targetCategory: Channel?): ChannelParent =
    if (channel.type != ChannelType.Category && channel.parentId != null) ChannelParent.Root else ChannelParent.Keep

/** A ordem achatada de [groups]: o que o servidor tem de ter, por posição, para um cliente que só lê a ordem mostrar o mesmo. */
fun flattenedOrder(groups: List<ChannelGroup>): List<String> = groups.flatMap { group -> listOfNotNull(group.category?.id) + group.channels.map { it.id } }

/** A ordem que a lista mostra hoje, com o `parent_id` gravado valendo: o ponto de partida de um rascunho. */
fun displayedOrder(channels: List<Channel>): List<String> = flattenedOrder(groupChannels(channels))

/** A ordem das posições que o servidor tem hoje. */
fun physicalOrder(channels: List<Channel>): List<String> = ChannelPositions(channels).order()

/**
 * Os grupos de [order], uma ordem de ids: a categoria de um canal é a do último separador antes dele, e antes do primeiro fica
 * "sem categoria" (só se houver canal nele). É a regra de [groupChannels] sem `parent_id`, que é como um cliente que só lê as
 * posições lê. Ids que não são de [channels] são ignorados.
 */
fun groupsOfOrder(channels: List<Channel>, order: List<String>): List<ChannelGroup> {
    val byId = channels.associateBy { it.id }
    return groupChannels(order.mapNotNull { byId[it] }.mapIndexed { index, channel -> channel.copy(position = index + 1, parentId = null) })
}

/** A categoria de cada canal (nulo: sem categoria) nos [groups]. */
private fun membership(groups: List<ChannelGroup>): Map<String, String?> =
    groups.flatMap { group -> group.channels.map { it.id to group.category?.id } }.toMap()

/**
 * O rascunho [order] difere do servidor: a ordem das posições é outra, ou algum canal ficaria numa categoria diferente da que a
 * lista mostra hoje (por exemplo, um canal mostrado numa categoria só pelo `parent_id` que o rascunho põe em "sem categoria"
 * sem sair do lugar na ordem).
 */
fun draftDiffers(channels: List<Channel>, order: List<String>): Boolean =
    order != physicalOrder(channels) || membership(groupsOfOrder(channels, order)) != membership(groupChannels(channels))

/** Os canais que o rascunho põe numa categoria diferente da mostrada hoje: aqueles em que a pessoa agiu. */
fun draftMovedBetweenCategories(channels: List<Channel>, order: List<String>): Set<String> {
    val shown = membership(groupChannels(channels))
    return membership(groupsOfOrder(channels, order)).filter { (id, category) -> shown[id] != category }.keys
}

/**
 * Os ids que o rascunho moveu em relação à lista mostrada hoje: os que não estão na maior subsequência que manteve a ordem
 * relativa. Marca na tela as linhas que mudaram de lugar.
 */
fun draftChangedIds(channels: List<Channel>, order: List<String>): Set<String> {
    val shown = displayedOrder(channels)
    val index = order.withIndex().associate { it.value to it.index }
    val stay = longestIncreasing(shown.mapNotNull { index[it] })
    return order.filterIndexed { i, _ -> i !in stay }.toSet()
}

/**
 * O rascunho [order] depois de o servidor ou a lista mudarem por baixo: canal que sumiu sai; canal novo entra onde a lista o
 * mostra (logo depois do canal que vem antes dele na lista, ou no começo); o resto fica como a pessoa deixou.
 */
fun reconcileDraft(channels: List<Channel>, order: List<String>): List<String> {
    val shown = displayedOrder(channels)
    val known = shown.toSet()
    val result = order.filter { it in known }.toMutableList()
    shown.forEachIndexed { index, id ->
        if (id in result) return@forEachIndexed
        val predecessor = shown.subList(0, index).lastOrNull { it in result }
        result.add(if (predecessor == null) 0 else result.indexOf(predecessor) + 1, id)
    }
    return result
}

/**
 * Os pedidos que levam a ordem das posições de [channels] à ordem [target], com o mínimo de movimentos, na ordem em que saem.
 * Os canais da maior subsequência crescente (em relação à ordem-alvo) ficam onde estão; cada um dos outros vai, na ordem-alvo,
 * para logo depois do seu antecessor (ou para a frente de todos). Cada passo é simulado ([ChannelPositions]) e o seguinte usa as
 * posições resultantes: para pôr X logo depois de P, `new = pos(P)` se X está antes de P e `pos(P) + 1` se está depois; para
 * pôr X na frente, `new = pos(primeiro)`. Um canal que já ficou colado ao antecessor por causa dos passos anteriores não gasta
 * pedido.
 *
 * Todo pedido leva [parentToWrite]. Os canais de [acted], aqueles em que a pessoa agiu, também têm de ficar sem `parent_id`
 * gravado: os que nenhum passo tocou ganham, no fim, um pedido `old == new`. Se um passo não cabe no número de canais (buracos
 * de posição), o servidor responderia 400: o plano termina nesse passo, que vai no fim da lista para a tela mostrar a falha.
 */
fun channelPlan(channels: List<Channel>, target: List<String>, acted: Set<String> = emptySet()): List<ChannelMove> {
    val byId = channels.associateBy { it.id }
    if (target.size != byId.size || target.toSet() != byId.keys) return emptyList()
    val categoryOf = groupsOfOrder(channels, target).flatMap { group -> group.channels.map { it.id to group.category } }.toMap()
    val sim = ChannelPositions(channels)
    val targetIndex = target.withIndex().associate { it.value to it.index }
    val stay = longestIncreasingKeepingLate(sim.order().map { targetIndex.getValue(it) })
    val moves = mutableListOf<ChannelMove>()
    for ((index, id) in target.withIndex()) {
        if (index in stay) continue
        val predecessor = target.getOrNull(index - 1)
        val order = sim.order()
        val at = order.indexOf(id)
        if (if (predecessor == null) at == 0 else at > 0 && order[at - 1] == predecessor) continue
        val old = sim.position(id)
        val new = when {
            predecessor == null -> sim.position(order.first())
            old < sim.position(predecessor) -> sim.position(predecessor)
            else -> sim.position(predecessor) + 1
        }
        val move = ChannelMove(id, old, new, parentToWrite(byId.getValue(id), categoryOf[id]))
        moves += move
        if (!sim.apply(move)) return moves
    }
    for (id in target) {
        if (id !in acted || moves.any { it.channelId == id }) continue
        val parent = parentToWrite(byId.getValue(id), categoryOf[id])
        if (parent != ChannelParent.Keep) moves += ChannelMove(id, sim.position(id), sim.position(id), parent)
    }
    return moves
}

/** Os pedidos de Salvar: da ordem das posições do servidor até a do rascunho [order], limpando o `parent_id` de quem mudou de categoria. */
fun savePlan(channels: List<Channel>, order: List<String>): List<ChannelMove> =
    channelPlan(channels, order, draftMovedBetweenCategories(channels, order))

/**
 * Como [longestIncreasing], mas nos empates fica o que vem antes na ordem atual e se move o que vem depois. Trocar dois
 * vizinhos pode mover qualquer um dos dois, e o que se move para cima (para uma posição menor) sempre cabe no teto de
 * `new_position` do servidor, ao contrário do que desce, que depois de exclusões pode passar do número de canais.
 */
private fun longestIncreasingKeepingLate(sequence: List<Int>): Set<Int> =
    longestIncreasing(sequence.reversed().map { -it }).mapTo(HashSet()) { -it }

/** Os ids de [sequence] (todos diferentes) da maior subsequência crescente; é o que não precisa se mover. */
internal fun longestIncreasing(sequence: List<Int>): Set<Int> {
    val tails = ArrayList<Int>()
    val previous = IntArray(sequence.size) { -1 }
    for (i in sequence.indices) {
        var low = 0
        var high = tails.size
        while (low < high) {
            val middle = (low + high) / 2
            if (sequence[tails[middle]] < sequence[i]) low = middle + 1 else high = middle
        }
        if (low > 0) previous[i] = tails[low - 1]
        if (low == tails.size) tails.add(i) else tails[low] = i
    }
    val result = HashSet<Int>()
    var at = tails.lastOrNull() ?: -1
    while (at >= 0) {
        result += sequence[at]
        at = previous[at]
    }
    return result
}

/** [this] com o canal [channelId] tirado de onde está e posto no fim de [destination] (id de categoria, ou nulo para "sem categoria"). */
private fun List<ChannelGroup>.withChannelAtEndOf(channelId: String, destination: String?): List<ChannelGroup> {
    val moved = flatMap { it.channels }.first { it.id == channelId }
    val without = map { group -> group.copy(channels = group.channels.filterNot { it.id == channelId }) }
    return when {
        destination != null -> without.map { if (it.category?.id == destination) it.copy(channels = it.channels + moved) else it }
        without.firstOrNull()?.category == null && without.isNotEmpty() -> listOf(without.first().let { it.copy(channels = it.channels + moved) }) + without.drop(1)
        else -> listOf(ChannelGroup(null, listOf(moved))) + without
    }
}

/**
 * O rascunho [order] depois de trocar [channelId] com o vizinho de cima ou de baixo, ou nulo se não há vizinho. Os vizinhos são
 * os irmãos como o rascunho os mostra: categorias andam entre as categorias (levando os canais delas) e um canal entre os da
 * categoria em que está (ou entre os sem categoria).
 */
fun stepInOrder(channels: List<Channel>, order: List<String>, channelId: String, direction: MoveDirection): List<String>? {
    val groups = groupsOfOrder(channels, order)
    val offset = if (direction == MoveDirection.Up) -1 else 1
    val isCategory = groups.any { it.category?.id == channelId }
    val swapped = if (isCategory) {
        val at = groups.indexOfFirst { it.category?.id == channelId }
        val other = at + offset
        if (other !in groups.indices || groups[other].category == null) return null
        groups.toMutableList().also { it[at] = groups[other]; it[other] = groups[at] }
    } else {
        val at = groups.indexOfFirst { group -> group.channels.any { it.id == channelId } }
        if (at < 0) return null
        val siblings = groups[at].channels
        val from = siblings.indexOfFirst { it.id == channelId }
        val to = from + offset
        if (to !in siblings.indices) return null
        groups.toMutableList().also { it[at] = groups[at].copy(channels = siblings.toMutableList().also { list -> list[from] = siblings[to]; list[to] = siblings[from] }) }
    }
    return flattenedOrder(swapped)
}

/**
 * O rascunho [order] depois de levar o canal [channelId] para [target] ([ChannelParent.Root] ou [ChannelParent.Category]), no
 * fim dos canais de lá, ou nulo se não há o que mover: categoria não muda de categoria, a categoria não existe, ou o canal já
 * está no destino.
 */
fun moveInOrder(channels: List<Channel>, order: List<String>, channelId: String, target: ChannelParent): List<String>? {
    val groups = groupsOfOrder(channels, order)
    val current = groups.firstOrNull { group -> group.channels.any { it.id == channelId } } ?: return null
    val destination: String? = when (target) {
        ChannelParent.Keep -> return null
        ChannelParent.Root -> null
        is ChannelParent.Category -> groups.firstOrNull { it.category?.id == target.id }?.category?.id ?: return null
    }
    if (current.category?.id == destination) return null
    return flattenedOrder(groups.withChannelAtEndOf(channelId, destination))
}

/**
 * Os pedidos de um canal recém-criado, que o servidor pôs no fim da lista sem categoria gravada ([created] já com a posição
 * que ele devolveu): levam o canal ao fim de [destination] (categoria ou, nulo, "sem categoria") e alinham o que mais estiver
 * fora de ordem. Se a categoria é a última, nenhum pedido; uma categoria que não existe também não gera pedido.
 */
fun placeNewChannel(channels: List<Channel>, created: Channel, destination: String?): List<ChannelMove> {
    val all = channels.filterNot { it.id == created.id } + created
    val base = displayedOrder(all)
    val moved = when {
        destination == null -> moveInOrder(all, base, created.id, ChannelParent.Root)
        groupsOfOrder(all, base).none { it.category?.id == destination } -> return emptyList()
        else -> moveInOrder(all, base, created.id, ChannelParent.Category(destination))
    }
    return channelPlan(all, moved ?: base, setOf(created.id))
}

/**
 * Quantos canais a lista mostra numa categoria (ou em "sem categoria") diferente da que a ordem das posições dá: canais que
 * têm um `parent_id` gravado e estão fisicamente em outro lugar. Num cliente que só lê as posições eles aparecem noutro lugar.
 */
fun misplacedChannels(channels: List<Channel>): Int {
    val shown = membership(groupChannels(channels))
    val byOrder = membership(groupChannels(channels.map { it.copy(parentId = null) }))
    return shown.count { (id, category) -> byOrder[id] != category }
}

/** O canal que `POST /channels` devolveu, como a ordem o enxerga: sem `parent_id` (o app não manda) e na posição que o servidor deu. */
fun ChannelDto.toOrderItem(): Channel = Channel(
    id = id,
    name = name,
    type = ChannelType.from(type),
    position = position,
    topic = topic,
    parentId = parentId,
    lastMessageId = null,
    lastMessageAt = null,
    lastMessageText = null,
    lastMessageAuthor = null,
    lastReadMessage = null,
    notification = null,
)

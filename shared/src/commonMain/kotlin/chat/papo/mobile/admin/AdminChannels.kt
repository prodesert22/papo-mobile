package chat.papo.mobile.admin

import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.ChannelGroup
import chat.papo.mobile.chat.ChannelNameProblem
import chat.papo.mobile.chat.ChannelType
import chat.papo.mobile.chat.channelNameProblem
import chat.papo.mobile.chat.channelTopicFits
import chat.papo.mobile.chat.groupChannels
import chat.papo.mobile.data.api.ChannelParent

/**
 * Os canais como a aba Canais os mostra: exatamente os grupos de [groupChannels], a mesma regra da lista de conversas, para as
 * duas telas nunca divergirem. Um canal vale na categoria do `parent_id` se ela existe; senão, na categoria que vem antes dele
 * na ordem das posições (é como os servidores antigos, sem o campo, eram lidos); antes da primeira categoria, fica sem
 * categoria. [sections] traz primeiro "sem categoria" (só se houver canal nela, com [ChannelGroup.category] nula) e depois cada
 * categoria, na ordem das posições, com os canais dela na ordem das posições.
 */
data class AdminChannelListing(
    val sections: List<ChannelGroup>,
    /** Quantos canais e categorias há; é o teto de `new_position` no servidor. */
    val total: Int,
) {
    val isEmpty: Boolean get() = total == 0
}

fun adminChannelListing(channels: List<Channel>): AdminChannelListing = AdminChannelListing(groupChannels(channels), channels.size)

/** O `parent_id` gravado de [this] é o de [category]: só então a posição dele não decide em que categoria ele aparece. */
private fun Channel.pinnedTo(category: Channel?): Boolean = category != null && parentId == category.id

enum class MoveDirection { Up, Down }

/**
 * Um `change_position`: o canal [channelId] que está em [oldPosition] vai para [newPosition] (as posições são globais, a
 * partir de 1, e incluem as categorias) e, com [parent], muda de categoria.
 */
data class ChannelMove(
    val channelId: String,
    val oldPosition: Int,
    val newPosition: Int,
    val parent: ChannelParent = ChannelParent.Keep,
)

/**
 * Os pedidos, na ordem em que saem, que trocam [channelId] com o vizinho de cima ou de baixo; vazio se não há vizinho. Os
 * vizinhos são os irmãos como a lista os mostra ([groupChannels]): categorias andam entre as categorias, e um canal entre os da
 * categoria em que aparece (ou entre os sem categoria).
 *
 * Sempre sobe o de baixo da dupla para a posição do de cima, nunca o contrário: o servidor recusa (400) uma posição além do
 * número de canais, e como excluir não compacta as posições a do de baixo pode passar disso quando a do de cima ainda cabe. O
 * resultado é o mesmo: os dois trocam de lugar e os outros canais entre eles seguem na mesma ordem. Se mesmo assim a posição
 * não cabe (muitas exclusões), o servidor responde 400 e a tela relê a lista.
 *
 * Um canal que aparece numa categoria só pela ordem (sem `parent_id` gravado) deixaria de aparecer nela se fosse para antes da
 * categoria; quando isso pode acontecer o mesmo pedido já grava o `parent_id` dela. Uma categoria leva junto os canais dela que
 * estão nela só pela ordem: antes de mover o cabeçalho, [pinChildren] grava o `parent_id` neles (um pedido por canal, que não
 * muda nada do que se vê). Sem esses canais, uma troca de categorias é um pedido só.
 */
fun channelStep(channels: List<Channel>, channelId: String, direction: MoveDirection): List<ChannelMove> {
    val channel = channels.firstOrNull { it.id == channelId } ?: return emptyList()
    val groups = groupChannels(channels)
    val group = if (channel.type == ChannelType.Category) null else groups.firstOrNull { g -> g.channels.any { it.id == channelId } }
    val siblings = if (channel.type == ChannelType.Category) groups.mapNotNull { it.category } else group?.channels ?: return emptyList()
    val index = siblings.indexOfFirst { it.id == channelId }
    val neighbor = siblings.getOrNull(if (direction == MoveDirection.Up) index - 1 else index + 1) ?: return emptyList()
    val (upper, lower) = if (direction == MoveDirection.Up) neighbor to channel else channel to neighbor
    // Duas posições iguais não têm ordem para trocar.
    if (upper.position >= lower.position) return emptyList()
    if (lower.type == ChannelType.Category) {
        val children = groups.first { it.category?.id == lower.id }.channels
        return pinChildren(lower, children) + ChannelMove(lower.id, lower.position, upper.position)
    }
    val category = group?.category
    val parent = if (category != null && !lower.pinnedTo(category) && upper.position < category.position) {
        ChannelParent.Category(category.id)
    } else {
        ChannelParent.Keep
    }
    return listOf(ChannelMove(lower.id, lower.position, upper.position, parent))
}

/**
 * Um pedido por canal de [children] que aparece em [category] só pela ordem: `old == new` com o `parent_id` dela. O servidor
 * só grava a categoria, sem deslocar nada, então a lista fica igual e uma falha no meio não deixa nada pela metade. A posição
 * ainda tem de caber no número de canais (400 se não couber).
 */
fun pinChildren(category: Channel, children: List<Channel>): List<ChannelMove> =
    children.filter { !it.pinnedTo(category) }.map { ChannelMove(it.id, it.position, it.position, ChannelParent.Category(category.id)) }

/**
 * O pedido que leva o canal [channelId] para [target] ([ChannelParent.Root] ou [ChannelParent.Category]), no fim dos canais
 * que a lista mostra lá, ou nulo se não há o que mover: categoria não muda de categoria, o destino já é a categoria em que ele
 * aparece, ou a categoria não existe.
 *
 * Para uma categoria o canal ganha o `parent_id` e vai para logo depois do último canal dela (ou fica onde está, se ela está
 * vazia). Para "sem categoria" o `parent_id` é tirado e a posição tem de ficar antes da primeira categoria, senão o canal sem
 * pai continuaria aparecendo dentro de uma: logo depois do último canal sem categoria ou, se não há nenhum, na posição da
 * primeira categoria. Com posições fora do teto (buracos de canais excluídos) ela é limitada ao número de canais.
 */
fun channelToParent(channels: List<Channel>, channelId: String, target: ChannelParent): ChannelMove? {
    val channel = channels.firstOrNull { it.id == channelId } ?: return null
    if (channel.type == ChannelType.Category) return null
    val groups = groupChannels(channels)
    val current = groups.firstOrNull { g -> g.channels.any { it.id == channelId } } ?: return null
    val categories = groups.mapNotNull { it.category }
    val destination: Channel? = when (target) {
        ChannelParent.Keep -> return null
        ChannelParent.Root -> null
        is ChannelParent.Category -> categories.firstOrNull { it.id == target.id } ?: return null
    }
    if (current.category?.id == destination?.id) return null
    val last = groups.firstOrNull { it.category?.id == destination?.id }?.channels?.lastOrNull { it.id != channelId }
    val position = when {
        last != null -> if (channel.position < last.position) last.position else last.position + 1
        destination != null -> channel.position
        // Sem canais soltos (e então há categoria, de onde o canal sai): a posição da primeira categoria, que passa a ficar logo depois dele.
        else -> minOf(channel.position, categories.first().position)
    }
    return ChannelMove(channelId, channel.position, position.coerceIn(1, channels.size), target)
}

/**
 * O formulário de "Novo canal". [type] categoria não leva descrição, categoria pai nem cargos de acesso: o servidor recusa as
 * duas primeiras, e os cargos de uma categoria não valem para os canais dela (o servidor não herda permissões).
 */
data class NewChannelForm(
    val type: ChannelType = ChannelType.Text,
    val name: String = "",
    val topic: String = "",
    /** A categoria em que o canal nasce; nulo, sem categoria. */
    val parentId: String? = null,
    /** Os cargos que já nascem com ler, enviar e voz; vazio, o canal nasce aberto. */
    val accessRoles: Set<String> = emptySet(),
) {
    val nameProblem: ChannelNameProblem? get() = channelNameProblem(name)

    val topicFits: Boolean get() = type == ChannelType.Category || channelTopicFits(topic)

    val canCreate: Boolean get() = nameProblem == null && topicFits

    /** O que vai em `name`: sem os espaços das pontas. */
    val nameToSend: String get() = name.trim()

    /** O que vai em `topic`: nada para categoria ou descrição em branco. */
    val topicToSend: String? get() = if (type == ChannelType.Category) null else topic.trim().takeIf { it.isNotEmpty() }

    val parentToSend: String? get() = if (type == ChannelType.Category) null else parentId

    val accessRolesToSend: List<String>? get() = if (type == ChannelType.Category) null else accessRoles.takeIf { it.isNotEmpty() }?.toList()

    /** Muda o tipo, tirando do formulário o que o novo tipo não leva. */
    fun withType(next: ChannelType): NewChannelForm =
        if (next == ChannelType.Category) copy(type = next, topic = "", parentId = null, accessRoles = emptySet()) else copy(type = next)

    fun withAccessRole(roleId: String): NewChannelForm =
        copy(accessRoles = if (roleId in accessRoles) accessRoles - roleId else accessRoles + roleId)
}

package chat.papo.mobile.admin

import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.ChannelNameProblem
import chat.papo.mobile.chat.ChannelType
import chat.papo.mobile.chat.channelNameProblem
import chat.papo.mobile.chat.channelTopicFits
import chat.papo.mobile.data.api.ChannelParent

/**
 * Uma seção da lista de canais da administração: [category] com os canais dela, ou, com [category] nula, os canais que o
 * servidor guarda sem categoria.
 */
data class AdminChannelSection(val category: Channel?, val channels: List<Channel>)

/**
 * Os canais como a aba Canais os mostra. [sections] segue a ordem do servidor: primeiro os canais sem categoria (se houver),
 * depois cada categoria, na ordem das posições, com os canais dela na ordem das posições.
 *
 * "Sem categoria" é o que o servidor tem de fato: `parent_id` nulo, ou o de uma categoria que já não existe. A lista de
 * conversas do app não mostra assim: um canal sem `parent_id` fica sob a categoria que vem antes dele na ordem (é como os
 * servidores antigos, sem o campo, eram lidos). A aba nunca copia essa regra, para não afirmar uma categoria que o canal não
 * tem; [rootShownUnderCategoryInApp] diz quando as duas visões diferem, para a tela avisar.
 */
data class AdminChannelListing(
    val sections: List<AdminChannelSection>,
    /** Quantos canais e categorias há; é o teto de `new_position` no servidor. */
    val total: Int,
    /** Algum canal sem categoria vem depois de uma categoria na ordem, então a lista de conversas o mostra dentro dela. */
    val rootShownUnderCategoryInApp: Boolean,
) {
    val isEmpty: Boolean get() = total == 0
}

private val byPosition = compareBy<Channel>({ it.position }, { it.name }, { it.id })

/** O pai que vale de [this]: a categoria de `parent_id` se ela existe, senão nenhum. */
private fun Channel.effectiveParent(categoryIds: Set<String>): String? = parentId?.takeIf { it in categoryIds }

private fun categoryIdsOf(channels: List<Channel>): Set<String> =
    channels.filter { it.type == ChannelType.Category }.mapTo(HashSet()) { it.id }

fun adminChannelListing(channels: List<Channel>): AdminChannelListing {
    val sorted = channels.sortedWith(byPosition)
    val categories = sorted.filter { it.type == ChannelType.Category }
    val categoryIds = categories.mapTo(HashSet()) { it.id }
    val children = sorted.filter { it.type != ChannelType.Category }.groupBy { it.effectiveParent(categoryIds) }
    val root = children[null].orEmpty()
    val sections = buildList {
        if (root.isNotEmpty()) add(AdminChannelSection(null, root))
        categories.forEach { add(AdminChannelSection(it, children[it.id].orEmpty())) }
    }
    val firstCategory = categories.firstOrNull()
    val shownUnder = firstCategory != null && root.any { byPosition.compare(firstCategory, it) < 0 }
    return AdminChannelListing(sections, channels.size, shownUnder)
}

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
 * O pedido que troca [channelId] com o vizinho de cima ou de baixo, ou nulo se não há vizinho: categorias andam entre as
 * categorias, e um canal entre os da mesma categoria (ou entre os sem categoria).
 *
 * Sempre sobe o canal de baixo da dupla para a posição do de cima, nunca o contrário: o servidor recusa (400) uma posição
 * além do número de canais, e como excluir não compacta as posições a do de baixo pode passar disso quando a do de cima ainda
 * cabe. O resultado é o mesmo: os dois trocam de lugar e os canais de outras categorias entre eles seguem na mesma ordem.
 * Se mesmo assim a posição não cabe (muitas exclusões), o servidor responde 400 e a tela relê a lista.
 */
fun channelStep(channels: List<Channel>, channelId: String, direction: MoveDirection): ChannelMove? {
    val channel = channels.firstOrNull { it.id == channelId } ?: return null
    val categoryIds = categoryIdsOf(channels)
    val siblings = channels
        .filter {
            if (channel.type == ChannelType.Category) it.type == ChannelType.Category
            else it.type != ChannelType.Category && it.effectiveParent(categoryIds) == channel.effectiveParent(categoryIds)
        }
        .sortedWith(byPosition)
    val index = siblings.indexOfFirst { it.id == channelId }
    val neighbor = siblings.getOrNull(if (direction == MoveDirection.Up) index - 1 else index + 1) ?: return null
    val (upper, lower) = if (direction == MoveDirection.Up) neighbor to channel else channel to neighbor
    // Duas posições iguais não têm ordem para trocar.
    if (upper.position >= lower.position) return null
    return ChannelMove(lower.id, lower.position, upper.position)
}

/**
 * O pedido que leva o canal [channelId] para [target] ([ChannelParent.Root] ou [ChannelParent.Category]), no fim dos canais
 * de lá, ou nulo se não há o que mover: categoria não muda de categoria, o destino já é o atual, ou a categoria não existe.
 *
 * O fim é a posição logo depois do último canal do destino; com posições fora do teto (buracos de canais excluídos) ela é
 * limitada ao número de canais, e o canal fica o mais ao fim que o servidor aceita.
 */
fun channelToParent(channels: List<Channel>, channelId: String, target: ChannelParent): ChannelMove? {
    val channel = channels.firstOrNull { it.id == channelId } ?: return null
    if (channel.type == ChannelType.Category) return null
    val categoryIds = categoryIdsOf(channels)
    val targetId = when (target) {
        ChannelParent.Keep -> return null
        ChannelParent.Root -> null
        is ChannelParent.Category -> target.id.takeIf { it in categoryIds } ?: return null
    }
    if (channel.effectiveParent(categoryIds) == targetId) return null
    val last = channels
        .filter { it.id != channelId && it.type != ChannelType.Category && it.effectiveParent(categoryIds) == targetId }
        .maxWithOrNull(byPosition)
    val position = when {
        last == null -> channel.position
        channel.position < last.position -> last.position
        else -> last.position + 1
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

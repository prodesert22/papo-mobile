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
 * O formulário de "Novo canal". [type] categoria não leva descrição, categoria pai nem cargos de acesso: o servidor recusa as
 * duas primeiras, e os cargos de uma categoria não valem para os canais dela (o servidor não herda permissões).
 */
data class NewChannelForm(
    val type: ChannelType = ChannelType.Text,
    val name: String = "",
    val topic: String = "",
    /**
     * A categoria em que o canal deve ficar; nulo, sem categoria. O servidor cria o canal no fim da lista, sem `parent_id`, e a
     * aba o leva para o fim do bloco da categoria pela ordem das posições ([placeNewChannel]).
     */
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

    val accessRolesToSend: List<String>? get() = if (type == ChannelType.Category) null else accessRoles.takeIf { it.isNotEmpty() }?.toList()

    /** Muda o tipo, tirando do formulário o que o novo tipo não leva. */
    fun withType(next: ChannelType): NewChannelForm =
        if (next == ChannelType.Category) copy(type = next, topic = "", parentId = null, accessRoles = emptySet()) else copy(type = next)

    fun withAccessRole(roleId: String): NewChannelForm =
        copy(accessRoles = if (roleId in accessRoles) accessRoles - roleId else accessRoles + roleId)
}

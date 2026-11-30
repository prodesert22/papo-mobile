package chat.papo.mobile.admin

import chat.papo.mobile.chat.ChannelFlag
import chat.papo.mobile.chat.ChannelType
import chat.papo.mobile.data.api.AdminChannelEntryDto
import chat.papo.mobile.data.api.AdminRoleDto
import kotlinx.serialization.json.JsonObject

/**
 * A entrada de um cargo nas permissões de um canal, como a tela a edita. As quatro flags mudam só aqui, na memória: o
 * servidor recebe a entrada inteira uma vez, quando a pessoa salva ([requestBody]). Um `PUT` por toque faria o servidor
 * avisar a cada um dos clientes (`channel_update`), e o app relê os canais a cada aviso.
 */
data class ChannelEntryDraft(
    val roleId: String,
    val roleName: String,
    /** A entrada como o servidor a mandou (vazia numa entrada nova): as chaves que o app não conhece voltam como vieram. */
    val base: JsonObject,
    /** As flags que o servidor guarda; nulo é uma entrada nova, que ainda não existe lá. */
    val saved: Set<ChannelFlag>?,
    val flags: Set<ChannelFlag>,
) {
    /** A entrada ainda não foi enviada ao servidor. */
    val isNew: Boolean get() = saved == null

    /** Há o que salvar: a entrada é nova ou alguma flag mudou. */
    val dirty: Boolean get() = saved == null || flags != saved

    /** Liga a flag desligada e desliga a ligada. */
    fun toggled(flag: ChannelFlag): ChannelEntryDraft = copy(flags = if (flag in flags) flags - flag else flags + flag)

    /** O corpo do `PUT`: as quatro flags escritas, desligadas inclusive, e o resto de [base] como veio. */
    fun requestBody(): JsonObject = channelPermissionsJson(flags, base)

    /** A entrada como o servidor a guardou: o que ele devolveu passa a ser a base e as flags salvas. */
    fun savedAs(stored: JsonObject): ChannelEntryDraft {
        val granted = stored.channelFlags()
        return copy(base = stored, saved = granted, flags = granted)
    }
}

/** As entradas que o servidor tem, na ordem em que vieram. */
fun entryDraftsOf(entries: List<AdminChannelEntryDto>): List<ChannelEntryDraft> = entries.map {
    val granted = it.permissions.channelFlags()
    ChannelEntryDraft(it.roleId, it.roleName, it.permissions, saved = granted, flags = granted)
}

/**
 * Uma entrada nova de [role] num canal de [type]: começa só com o que faz sentido para o canal, como a TUI (ler e enviar; num
 * canal de voz, ler e entrar na voz). Excluir mensagens de outras pessoas nunca vem ligado.
 */
fun newEntryDraft(role: AdminRoleDto, type: ChannelType): ChannelEntryDraft = ChannelEntryDraft(
    roleId = role.id,
    roleName = role.name,
    base = JsonObject(emptyMap()),
    saved = null,
    flags = if (type == ChannelType.Voice) setOf(ChannelFlag.Read, ChannelFlag.Voice) else setOf(ChannelFlag.Read, ChannelFlag.Send),
)

/** Os cargos que ainda não têm entrada no canal. */
fun rolesWithoutEntry(roles: List<AdminRoleDto>, drafts: List<ChannelEntryDraft>): List<AdminRoleDto> {
    val used = drafts.mapTo(HashSet()) { it.roleId }
    return roles.filter { it.id !in used }
}

/** O canal só vale como restrito quando o servidor tem alguma entrada para ele: sem nenhuma, qualquer um lê, envia e entra na voz. */
fun isOpenChannel(drafts: List<ChannelEntryDraft>): Boolean = drafts.none { !it.isNew }

/** Os tipos de canal que têm permissões por cargo na tela: a categoria não as herda nos canais dela, então não promete isso. */
val ChannelType.hasRolePermissions: Boolean get() = this != ChannelType.Category

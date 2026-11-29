package chat.papo.mobile.admin

import chat.papo.mobile.chat.ChannelFlag
import chat.papo.mobile.chat.RoleFlag
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/*
 * As permissões de um cargo e de uma entrada de canal são trocadas por inteiro (`PUT /roles/{id}` e
 * `PUT /channels/{id}/permissions/{role_id}`): o que não vai no corpo vira falso. Por isso a edição lê o objeto como o
 * servidor o mandou (`JsonObject`), troca só as chaves que o app conhece e devolve as outras como vieram.
 */

/** O nome da flag no JSON do servidor (`RolePermissions`). */
val RoleFlag.jsonKey: String
    get() = when (this) {
        RoleFlag.ManageServer -> "manage_server"
        RoleFlag.ManageChannels -> "manage_channels"
        RoleFlag.ManageRoles -> "manage_roles"
        RoleFlag.ManageWebhooks -> "manage_webhooks"
        RoleFlag.BanMembers -> "ban_members"
        RoleFlag.PinMessage -> "pin_message"
        RoleFlag.EveryoneMessage -> "everyone_message"
        RoleFlag.SendAttachment -> "send_attachment"
    }

/** O nome da flag no JSON do servidor (`ChannelPermissions`). */
val ChannelFlag.jsonKey: String
    get() = when (this) {
        ChannelFlag.Read -> "read_channel"
        ChannelFlag.Send -> "send_messages"
        ChannelFlag.Delete -> "delete_messages"
        ChannelFlag.Voice -> "connect_voice"
    }

/** As flags de cargo ligadas em [this]; chave ausente ou que não é booleana vale desligada, como no servidor. */
fun JsonObject.roleFlags(): Set<RoleFlag> = RoleFlag.entries.filterTo(mutableSetOf()) { isOn(it.jsonKey) }

/** As flags de canal ligadas em [this]. */
fun JsonObject.channelFlags(): Set<ChannelFlag> = ChannelFlag.entries.filterTo(mutableSetOf()) { isOn(it.jsonKey) }

/** O objeto de permissões de cargo com [granted] ligadas e as outras desligadas, todas escritas; o resto de [base] segue. */
fun rolePermissionsJson(granted: Set<RoleFlag>, base: JsonObject = JsonObject(emptyMap())): JsonObject =
    base.withFlags(RoleFlag.entries.associate { it.jsonKey to (it in granted) })

/** O objeto de uma entrada de canal com [granted] ligadas e as outras desligadas, todas escritas; o resto de [base] segue. */
fun channelPermissionsJson(granted: Set<ChannelFlag>, base: JsonObject = JsonObject(emptyMap())): JsonObject =
    base.withFlags(ChannelFlag.entries.associate { it.jsonKey to (it in granted) })

private fun JsonObject.isOn(key: String): Boolean =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: false

private fun JsonObject.withFlags(flags: Map<String, Boolean>): JsonObject =
    JsonObject(this + flags.mapValues { JsonPrimitive(it.value) })

package chat.papo.mobile.ui.admin

import chat.papo.mobile.data.api.AuditLogEntryDto
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.audit_channel_create
import chat.papo.mobile.resources.audit_channel_create_category
import chat.papo.mobile.resources.audit_channel_create_text
import chat.papo.mobile.resources.audit_channel_create_voice
import chat.papo.mobile.resources.audit_channel_delete
import chat.papo.mobile.resources.audit_channel_move
import chat.papo.mobile.resources.audit_channel_move_plain
import chat.papo.mobile.resources.audit_channel_permissions
import chat.papo.mobile.resources.audit_channel_permissions_removed
import chat.papo.mobile.resources.audit_channel_update
import chat.papo.mobile.resources.audit_connection_drop_all
import chat.papo.mobile.resources.audit_connection_drop_one
import chat.papo.mobile.resources.audit_emoji_create
import chat.papo.mobile.resources.audit_entity_attachment
import chat.papo.mobile.resources.audit_entity_channel
import chat.papo.mobile.resources.audit_entity_emoji
import chat.papo.mobile.resources.audit_entity_message
import chat.papo.mobile.resources.audit_entity_role
import chat.papo.mobile.resources.audit_entity_server
import chat.papo.mobile.resources.audit_entity_user
import chat.papo.mobile.resources.audit_entity_user_role
import chat.papo.mobile.resources.audit_entity_webhook
import chat.papo.mobile.resources.audit_emoji_delete
import chat.papo.mobile.resources.audit_media_upload
import chat.papo.mobile.resources.audit_message_create
import chat.papo.mobile.resources.audit_message_create_webhook
import chat.papo.mobile.resources.audit_message_delete
import chat.papo.mobile.resources.audit_message_delete_webhook
import chat.papo.mobile.resources.audit_message_edit
import chat.papo.mobile.resources.audit_message_edit_webhook
import chat.papo.mobile.resources.audit_message_moderation_blocked
import chat.papo.mobile.resources.audit_message_pin
import chat.papo.mobile.resources.audit_message_unpin
import chat.papo.mobile.resources.audit_role_create
import chat.papo.mobile.resources.audit_role_delete
import chat.papo.mobile.resources.audit_role_update
import chat.papo.mobile.resources.audit_server_create
import chat.papo.mobile.resources.audit_server_update
import chat.papo.mobile.resources.audit_unknown
import chat.papo.mobile.resources.audit_user_ban
import chat.papo.mobile.resources.audit_user_change_password
import chat.papo.mobile.resources.audit_user_change_password_link
import chat.papo.mobile.resources.audit_user_register
import chat.papo.mobile.resources.audit_user_reset_link
import chat.papo.mobile.resources.audit_user_reset_marked
import chat.papo.mobile.resources.audit_user_role_assign
import chat.papo.mobile.resources.audit_user_role_remove
import chat.papo.mobile.resources.audit_user_unban
import chat.papo.mobile.resources.audit_user_update_avatar
import chat.papo.mobile.resources.audit_user_update_banner
import chat.papo.mobile.resources.audit_user_update_profile
import chat.papo.mobile.resources.audit_user_update_settings
import chat.papo.mobile.resources.audit_user_update_status
import chat.papo.mobile.resources.audit_webhook_create
import chat.papo.mobile.resources.audit_webhook_revoke
import chat.papo.mobile.resources.audit_webhook_update
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import org.jetbrains.compose.resources.StringResource

/** Uma linha da auditoria como frase: o texto [res] com os [args] nas posições `%1$s`, `%2$s`... */
class AuditSentence(val res: StringResource, val args: List<String>)

/**
 * A frase de [entry], em português, para cada ação que o servidor grava hoje, e uma frase genérica ([audit_unknown]) para a
 * que o app não conhece ou a que chegou sem o dado de que a frase precisa, de modo que um servidor mais novo nunca quebra a tela.
 *
 * [actor] e [target] já vêm resolvidos por quem desenha: o nome de quem agiu (o `actor_username` do servidor, ou o texto de "alguém"
 * se veio vazio) e o de quem sofreu a ação (`target_user_id` procurado nos usuários, ou "um usuário"). Tudo que o servidor manda
 * (nomes, arquivos, ação desconhecida) entra como texto puro, nunca como marcação.
 */
fun auditSentence(entry: AuditLogEntryDto, actor: String, target: String): AuditSentence {
    val data = entry.metadata
    return when (entry.action.substringBefore('.')) {
        "user" -> userSentence(entry.action, data, actor, target)
        "auth" -> if (entry.action == "auth.connection_drop") connectionSentence(data, actor) else null
        "server" -> namedSentence(entry.action, data, actor, "server.create" to Res.string.audit_server_create, "server.update" to Res.string.audit_server_update)
        "channel" -> channelSentence(entry.action, data, actor)
        "message", "media" -> messageSentence(entry.action, data, actor, target)
        "role" -> roleSentence(entry.action, data, actor)
        "user_role" -> targetSentence(entry.action, actor, target, "user_role.assign" to Res.string.audit_user_role_assign, "user_role.remove" to Res.string.audit_user_role_remove)
        "emoji" -> emojiSentence(entry.action, data, actor)
        "webhook" -> namedSentence(
            entry.action,
            data,
            actor,
            "webhook.create" to Res.string.audit_webhook_create,
            "webhook.update" to Res.string.audit_webhook_update,
            "webhook.revoke" to Res.string.audit_webhook_revoke,
        )
        else -> null
    } ?: AuditSentence(Res.string.audit_unknown, listOf(actor, entry.action.ifBlank { "?" }))
}

/** O nome em português de um tipo de entidade do filtro ([chat.papo.mobile.admin.AUDIT_ENTITY_TYPES]); o texto do próprio tipo se o app não o conhece. */
fun auditEntityRes(type: String): StringResource? = when (type) {
    "user" -> Res.string.audit_entity_user
    "server" -> Res.string.audit_entity_server
    "channel" -> Res.string.audit_entity_channel
    "message" -> Res.string.audit_entity_message
    "attachment" -> Res.string.audit_entity_attachment
    "role" -> Res.string.audit_entity_role
    "user_role" -> Res.string.audit_entity_user_role
    "emoji" -> Res.string.audit_entity_emoji
    "webhook" -> Res.string.audit_entity_webhook
    else -> null
}

private fun userSentence(action: String, data: JsonObject, actor: String, target: String): AuditSentence? = when (action) {
    "user.register" -> AuditSentence(Res.string.audit_user_register, listOf(actor))
    "user.update_settings" -> AuditSentence(Res.string.audit_user_update_settings, listOf(actor))
    "user.update_profile" -> AuditSentence(Res.string.audit_user_update_profile, listOf(actor))
    "user.update_status" -> AuditSentence(Res.string.audit_user_update_status, listOf(actor))
    "user.update_avatar" -> AuditSentence(Res.string.audit_user_update_avatar, listOf(actor))
    "user.update_banner" -> AuditSentence(Res.string.audit_user_update_banner, listOf(actor))
    "user.change_password" ->
        AuditSentence(
            if (data.text("method") == "admin_reset_link") Res.string.audit_user_change_password_link else Res.string.audit_user_change_password,
            listOf(actor),
        )
    "user.ban" -> AuditSentence(Res.string.audit_user_ban, listOf(actor, target))
    "user.unban" -> AuditSentence(Res.string.audit_user_unban, listOf(actor, target))
    // `method` diz como foi: "one_time_link" gera o link; "self_settings" só marca a conta para trocar a senha.
    "user.reset_password" ->
        AuditSentence(
            if (data.text("method") == "one_time_link") Res.string.audit_user_reset_link else Res.string.audit_user_reset_marked,
            listOf(actor, target),
        )
    else -> null
}

private fun connectionSentence(data: JsonObject, actor: String): AuditSentence {
    val all = (data["all"] as? JsonPrimitive)?.booleanOrNull == true
    return AuditSentence(if (all) Res.string.audit_connection_drop_all else Res.string.audit_connection_drop_one, listOf(actor))
}

private fun channelSentence(action: String, data: JsonObject, actor: String): AuditSentence? {
    val name = data.text("name")
    return when (action) {
        "channel.create" -> name?.let {
            val res = when (data.text("type")) {
                "text" -> Res.string.audit_channel_create_text
                "voice" -> Res.string.audit_channel_create_voice
                "category" -> Res.string.audit_channel_create_category
                else -> Res.string.audit_channel_create
            }
            AuditSentence(res, listOf(actor, it))
        }
        "channel.update" -> name?.let { AuditSentence(Res.string.audit_channel_update, listOf(actor, it)) }
        "channel.move_position" -> {
            val from = data.number("old_position")
            val to = data.number("new_position")
            if (from != null && to != null) AuditSentence(Res.string.audit_channel_move, listOf(actor, from.toString(), to.toString())) else AuditSentence(Res.string.audit_channel_move_plain, listOf(actor))
        }
        "channel.delete" -> AuditSentence(Res.string.audit_channel_delete, listOf(actor))
        "channel.permissions_update" ->
            AuditSentence(
                if ((data["removed"] as? JsonPrimitive)?.booleanOrNull == true) Res.string.audit_channel_permissions_removed else Res.string.audit_channel_permissions,
                listOf(actor),
            )
        else -> null
    }
}

private fun messageSentence(action: String, data: JsonObject, actor: String, target: String): AuditSentence? {
    // Uma mensagem de webhook não tem quem agiu (o servidor põe "sistema"): a frase fala do webhook.
    val byWebhook = data.text("webhook_id") != null
    return when (action) {
        "message.create" -> AuditSentence(if (byWebhook) Res.string.audit_message_create_webhook else Res.string.audit_message_create, if (byWebhook) emptyList() else listOf(actor))
        "message.edit" -> AuditSentence(if (byWebhook) Res.string.audit_message_edit_webhook else Res.string.audit_message_edit, if (byWebhook) emptyList() else listOf(actor))
        "message.delete" -> AuditSentence(if (byWebhook) Res.string.audit_message_delete_webhook else Res.string.audit_message_delete, if (byWebhook) emptyList() else listOf(actor))
        "message.pin" -> AuditSentence(Res.string.audit_message_pin, listOf(actor))
        "message.unpin" -> AuditSentence(Res.string.audit_message_unpin, listOf(actor))
        "message.moderation_blocked" -> AuditSentence(Res.string.audit_message_moderation_blocked, listOf(target))
        "media.upload" -> data.text("filename")?.let { AuditSentence(Res.string.audit_media_upload, listOf(actor, it)) }
        else -> null
    }
}

private fun roleSentence(action: String, data: JsonObject, actor: String): AuditSentence? = when (action) {
    "role.create" -> data.text("name")?.let { AuditSentence(Res.string.audit_role_create, listOf(actor, it)) }
    "role.update" -> data.text("name")?.let { AuditSentence(Res.string.audit_role_update, listOf(actor, it)) }
    "role.delete" -> AuditSentence(Res.string.audit_role_delete, listOf(actor))
    else -> null
}

private fun emojiSentence(action: String, data: JsonObject, actor: String): AuditSentence? = when (action) {
    "emoji.create" -> data.text("name")?.let { AuditSentence(Res.string.audit_emoji_create, listOf(actor, it)) }
    "emoji.delete" -> AuditSentence(Res.string.audit_emoji_delete, listOf(actor))
    else -> null
}

/** Frase "[actor] fez algo com [target]" da ação que [options] associa a um texto. */
private fun targetSentence(action: String, actor: String, target: String, vararg options: Pair<String, StringResource>): AuditSentence? =
    options.firstOrNull { it.first == action }?.let { AuditSentence(it.second, listOf(actor, target)) }

/** Frase "[actor] fez algo com [name]", o nome que a própria entrada trouxe; sem ele, a frase genérica. */
private fun namedSentence(action: String, data: JsonObject, actor: String, vararg options: Pair<String, StringResource>): AuditSentence? {
    val name = data.text("name") ?: return null
    return options.firstOrNull { it.first == action }?.let { AuditSentence(it.second, listOf(actor, name)) }
}

/** O valor de [key] se é um texto não vazio; qualquer outro tipo ou a falta dele é nulo. */
private fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

private fun JsonObject.number(key: String): Int? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

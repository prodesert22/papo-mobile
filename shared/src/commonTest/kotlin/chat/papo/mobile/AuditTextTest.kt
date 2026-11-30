package chat.papo.mobile

import chat.papo.mobile.admin.AUDIT_ACTIONS
import chat.papo.mobile.admin.AUDIT_ENTITY_TYPES
import chat.papo.mobile.data.api.AuditLogEntryDto
import chat.papo.mobile.ui.admin.auditEntityRes
import chat.papo.mobile.ui.admin.auditSentence
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** A frase de cada ação da auditoria e o que acontece com uma ação que o app não conhece: a escolha da string, sem renderizar nada. */
class AuditTextTest {
    private fun entry(action: String, metadata: String = "{}") = AuditLogEntryDto(
        id = "a1",
        actorUsername = "ana",
        action = action,
        metadata = Json.parseToJsonElement(metadata).jsonObject,
    )

    private fun key(action: String, metadata: String = "{}") = auditSentence(entry(action, metadata), "Ana", "Bia").res.key

    private fun args(action: String, metadata: String = "{}") = auditSentence(entry(action, metadata), "Ana", "Bia").args

    // Toda ação que o servidor grava hoje tem frase

    /** Cada ação conhecida com o metadado que o servidor grava nela e a frase esperada. */
    private val known = listOf(
        Triple("user.register", "{}", "audit_user_register"),
        Triple("user.update_settings", "{}", "audit_user_update_settings"),
        Triple("user.update_profile", """{"nickname":"x","status":"online","description":""}""", "audit_user_update_profile"),
        Triple("user.update_status", """{"status":"dnd"}""", "audit_user_update_status"),
        Triple("user.update_avatar", "{}", "audit_user_update_avatar"),
        Triple("user.update_banner", "{}", "audit_user_update_banner"),
        Triple("user.change_password", "{}", "audit_user_change_password"),
        Triple("user.ban", """{"banned":true}""", "audit_user_ban"),
        Triple("user.unban", """{"banned":false}""", "audit_user_unban"),
        Triple("user.reset_password", """{"method":"one_time_link","expires_at":"2026-03-01T00:00:00Z"}""", "audit_user_reset_link"),
        Triple("auth.connection_drop", """{"all":true,"dropped":3}""", "audit_connection_drop_all"),
        Triple("server.create", """{"name":"Papo","public":true}""", "audit_server_create"),
        Triple("server.update", """{"name":"Papo","public":false}""", "audit_server_update"),
        Triple("channel.create", """{"name":"geral","type":"text"}""", "audit_channel_create_text"),
        Triple("channel.update", """{"name":"geral"}""", "audit_channel_update"),
        Triple("channel.move_position", """{"old_position":2,"new_position":4}""", "audit_channel_move"),
        Triple("channel.delete", "{}", "audit_channel_delete"),
        Triple("channel.permissions_update", """{"role_id":"r1"}""", "audit_channel_permissions"),
        Triple("message.create", """{"channel_id":"c1"}""", "audit_message_create"),
        Triple("message.edit", """{"channel_id":"c1"}""", "audit_message_edit"),
        Triple("message.delete", """{"channel_id":"c1"}""", "audit_message_delete"),
        Triple("message.pin", """{"channel_id":"c1"}""", "audit_message_pin"),
        Triple("message.unpin", """{"channel_id":"c1"}""", "audit_message_unpin"),
        Triple("message.moderation_blocked", """{"channel_id":"c1","reason":"nudity","sfw_score":0.1}""", "audit_message_moderation_blocked"),
        Triple("media.upload", """{"filename":"foto.png","mime_type":"image/png"}""", "audit_media_upload"),
        Triple("role.create", """{"name":"Moderação"}""", "audit_role_create"),
        Triple("role.update", """{"name":"Moderação"}""", "audit_role_update"),
        Triple("role.delete", "{}", "audit_role_delete"),
        Triple("user_role.assign", """{"role_id":"r1"}""", "audit_user_role_assign"),
        Triple("user_role.remove", """{"role_id":"r1"}""", "audit_user_role_remove"),
        Triple("emoji.create", """{"name":"parrot","format":"PNG"}""", "audit_emoji_create"),
        Triple("emoji.delete", "{}", "audit_emoji_delete"),
        Triple("webhook.create", """{"channel_id":"c1","name":"Deploy"}""", "audit_webhook_create"),
        Triple("webhook.update", """{"channel_id":"c1","name":"Deploy"}""", "audit_webhook_update"),
        Triple("webhook.revoke", """{"channel_id":"c1","name":"Deploy"}""", "audit_webhook_revoke"),
    )

    @Test
    fun todaAcaoDoServidorTemFraseDoApp() {
        assertEquals(AUDIT_ACTIONS.toSet(), known.map { it.first }.toSet())
        known.forEach { (action, metadata, expected) ->
            assertEquals(expected, key(action, metadata), action)
        }
    }

    @Test
    fun nenhumaAcaoConhecidaCaiNaFraseGenerica() {
        AUDIT_ACTIONS.forEach { assertNotEquals("audit_unknown", key(it, known.first { k -> k.first == it }.second), it) }
    }

    @Test
    fun cadaFraseTemAsPosicoesQueOTextoUsa() {
        assertEquals(listOf("Ana"), args("user.register"))
        assertEquals(listOf("Ana", "Bia"), args("user.ban"))
        assertEquals(listOf("Ana", "Bia"), args("user_role.assign", """{"role_id":"r1"}"""))
        assertEquals(listOf("Ana", "geral"), args("channel.update", """{"name":"geral"}"""))
        assertEquals(listOf("Ana", "2", "4"), args("channel.move_position", """{"old_position":2,"new_position":4}"""))
        assertEquals(listOf("Ana", "foto.png"), args("media.upload", """{"filename":"foto.png"}"""))
        // A moderação é do sistema: a frase fala de quem teve a mensagem excluída.
        assertEquals(listOf("Bia"), args("message.moderation_blocked", """{"reason":"nudity"}"""))
    }

    // Variantes de uma ação

    @Test
    fun trocarASenhaPorLinkTemFrasePropria() {
        assertEquals("audit_user_change_password_link", key("user.change_password", """{"method":"admin_reset_link"}"""))
        assertEquals("audit_user_change_password", key("user.change_password", """{"method":"outro"}"""))
    }

    @Test
    fun redefinicaoDeSenhaDiferenciaOLinkDaMarcacao() {
        assertEquals("audit_user_reset_link", key("user.reset_password", """{"method":"one_time_link"}"""))
        assertEquals("audit_user_reset_marked", key("user.reset_password", """{"method":"self_settings"}"""))
        assertEquals("audit_user_reset_marked", key("user.reset_password"))
    }

    @Test
    fun encerrarConexoesDiferenciaTodasDeUma() {
        assertEquals("audit_connection_drop_all", key("auth.connection_drop", """{"all":true,"dropped":2}"""))
        assertEquals("audit_connection_drop_one", key("auth.connection_drop", """{"all":false,"connection_id":"x"}"""))
        assertEquals("audit_connection_drop_one", key("auth.connection_drop"))
        assertEquals("audit_connection_drop_one", key("auth.connection_drop", """{"all":"sim"}"""))
    }

    @Test
    fun criarCanalDiferenciaOTipo() {
        assertEquals("audit_channel_create_text", key("channel.create", """{"name":"a","type":"text"}"""))
        assertEquals("audit_channel_create_voice", key("channel.create", """{"name":"a","type":"voice"}"""))
        assertEquals("audit_channel_create_category", key("channel.create", """{"name":"a","type":"category"}"""))
        assertEquals("audit_channel_create", key("channel.create", """{"name":"a","type":"stage"}"""))
        assertEquals("audit_channel_create", key("channel.create", """{"name":"a"}"""))
    }

    @Test
    fun moverCanalSemAsPosicoesDizSoQueMoveu() {
        assertEquals("audit_channel_move_plain", key("channel.move_position"))
        assertEquals("audit_channel_move_plain", key("channel.move_position", """{"old_position":2}"""))
        assertEquals("audit_channel_move_plain", key("channel.move_position", """{"old_position":"2","new_position":"4"}"""))
    }

    @Test
    fun permissoesDeCanalDiferenciaOCargoRemovido() {
        assertEquals("audit_channel_permissions_removed", key("channel.permissions_update", """{"role_id":"r1","removed":true}"""))
        assertEquals("audit_channel_permissions", key("channel.permissions_update", """{"role_id":"r1","removed":false}"""))
    }

    @Test
    fun mensagemDeWebhookFalaDoWebhookESemQuemAgiu() {
        assertEquals("audit_message_create_webhook", key("message.create", """{"channel_id":"c1","webhook_id":"w1"}"""))
        assertEquals("audit_message_edit_webhook", key("message.edit", """{"webhook_id":"w1"}"""))
        assertEquals("audit_message_delete_webhook", key("message.delete", """{"webhook_id":"w1"}"""))
        assertEquals(emptyList(), args("message.create", """{"webhook_id":"w1"}"""))
    }

    // A frase genérica

    @Test
    fun acaoQueOAppNaoConheceDizOQueFoiFeitoComOTextoDoServidor() {
        val sentence = auditSentence(entry("thing.explode"), "Ana", "Bia")

        assertEquals("audit_unknown", sentence.res.key)
        assertEquals(listOf("Ana", "thing.explode"), sentence.args)
    }

    @Test
    fun familiaConhecidaComAcaoNovaTambemCaiNaGenerica() {
        assertEquals("audit_unknown", key("user.teleport"))
        assertEquals("audit_unknown", key("channel.archive"))
        assertEquals("audit_unknown", key("auth.login"))
        assertEquals("audit_unknown", key("message.react"))
        assertEquals("audit_unknown", key("webhook.rotate", """{"name":"Deploy"}"""))
        assertEquals("audit_unknown", key("server.delete", """{"name":"Papo"}"""))
        assertEquals("audit_unknown", key("user_role.swap"))
    }

    @Test
    fun acaoVaziaOuSemPontoNaoQuebra() {
        assertEquals(listOf("Ana", "?"), args(""))
        assertEquals("audit_unknown", key("explodiu"))
    }

    @Test
    fun faltandoODadoDeQueAFraseDependeCaiNaGenerica() {
        listOf(
            "server.create", "server.update", "channel.update", "role.create", "role.update",
            "emoji.create", "webhook.create", "webhook.update", "webhook.revoke", "channel.create", "media.upload",
        ).forEach { action ->
            assertEquals("audit_unknown", key(action), action)
            assertEquals("audit_unknown", key(action, """{"name":"","filename":" "}"""), action)
            // Um número no lugar do nome também não serve.
            assertEquals("audit_unknown", key(action, """{"name":7,"filename":7}"""), action)
        }
    }

    @Test
    fun oQueOServidorMandaVaiComoTextoPuro() {
        val markup = """<b>oi</b> [x](http://evil.test) %1${'$'}s"""
        val withMarkup = entry("role.create").copy(metadata = buildJsonObject { put("name", markup) })

        val sentence = auditSentence(withMarkup, "<i>Ana</i>", "Bia")

        assertEquals(listOf("<i>Ana</i>", markup), sentence.args)
    }

    // Tipos de entidade

    @Test
    fun cadaTipoDoFiltroTemNomeEUmDesconhecidoNao() {
        AUDIT_ENTITY_TYPES.forEach { assertNotNull(auditEntityRes(it), it) }
        assertEquals(AUDIT_ENTITY_TYPES.size, AUDIT_ENTITY_TYPES.mapNotNull { auditEntityRes(it)?.key }.toSet().size)
        assertNull(auditEntityRes("planeta"))
    }
}

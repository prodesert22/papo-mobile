package chat.papo.mobile

import chat.papo.mobile.admin.channelFlags
import chat.papo.mobile.admin.channelPermissionsJson
import chat.papo.mobile.admin.jsonKey
import chat.papo.mobile.admin.roleFlags
import chat.papo.mobile.admin.rolePermissionsJson
import chat.papo.mobile.chat.ChannelFlag
import chat.papo.mobile.chat.RoleFlag
import chat.papo.mobile.data.api.RolePermissionsDto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** As permissões de cargo e de canal como JSON: o `PUT` troca tudo, então toda chave vai e as desconhecidas voltam. */
class AdminPermissionsTest {
    private fun parse(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test
    fun osNomesDasFlagsDeCargoSaoOsDoServidor() {
        assertEquals(
            setOf("manage_server", "manage_channels", "manage_roles", "manage_webhooks", "ban_members", "pin_message", "everyone_message", "send_attachment"),
            RoleFlag.entries.map { it.jsonKey }.toSet(),
        )
        // Os mesmos nomes do DTO que o app lê de `GET /roles`.
        val dto = Json.encodeToString(RolePermissionsDto.serializer(), RolePermissionsDto(true, true, true, true, true, true, true, true))
        assertEquals(RoleFlag.entries.map { it.jsonKey }.toSet(), parse(dto).keys)
    }

    @Test
    fun osNomesDasFlagsDeCanalSaoOsDoServidor() {
        assertEquals(setOf("read_channel", "send_messages", "delete_messages", "connect_voice"), ChannelFlag.entries.map { it.jsonKey }.toSet())
    }

    @Test
    fun cargoEscreveAsOitoChavesInclusiveAsDesligadas() {
        val json = rolePermissionsJson(setOf(RoleFlag.ManageRoles))

        assertEquals(8, json.size)
        assertEquals(true, json["manage_roles"]!!.jsonPrimitive.boolean)
        assertEquals(7, json.values.count { !it.jsonPrimitive.boolean })
    }

    @Test
    fun cargoSemNenhumaFlagAindaEscreveTodasDesligadas() {
        val json = rolePermissionsJson(emptySet())

        assertEquals(8, json.size)
        assertTrue(json.values.all { !it.jsonPrimitive.boolean })
    }

    @Test
    fun cargoMantemAsChavesQueOAppNaoConheceEDesligaAsQueSaem() {
        val base = parse("""{"manage_server":true,"manage_roles":true,"futura":{"a":1}}""")

        val json = rolePermissionsJson(setOf(RoleFlag.ManageRoles), base)

        assertEquals(false, json["manage_server"]!!.jsonPrimitive.boolean)
        assertEquals(true, json["manage_roles"]!!.jsonPrimitive.boolean)
        assertEquals(parse("""{"a":1}"""), json["futura"])
        assertEquals(9, json.size)
    }

    @Test
    fun canalEscreveAsQuatroChavesEMantemAsDesconhecidas() {
        val base = parse("""{"read_channel":true,"send_messages":true,"outra":"x"}""")

        val json = channelPermissionsJson(setOf(ChannelFlag.Read, ChannelFlag.Voice), base)

        assertEquals(
            parse("""{"read_channel":true,"send_messages":false,"delete_messages":false,"connect_voice":true,"outra":"x"}"""),
            json,
        )
    }

    @Test
    fun leAsFlagsLigadasEIgnoraChaveAusenteOuQueNaoEBooleana() {
        val role = parse("""{"manage_server":true,"manage_roles":false,"pin_message":"true","send_attachment":1,"futura":true}""")
        val channel = parse("""{"read_channel":true,"send_messages":"sim"}""")

        assertEquals(setOf(RoleFlag.ManageServer), role.roleFlags())
        assertEquals(setOf(ChannelFlag.Read), channel.channelFlags())
        assertEquals(emptySet(), JsonObject(emptyMap()).roleFlags())
    }

    @Test
    fun lerEEscreverDaOMesmoConjunto() {
        val flags = setOf(RoleFlag.ManageServer, RoleFlag.PinMessage)

        assertEquals(flags, rolePermissionsJson(flags).roleFlags())
        assertEquals(setOf(ChannelFlag.Delete), channelPermissionsJson(setOf(ChannelFlag.Delete)).channelFlags())
        assertEquals(JsonPrimitive(false), rolePermissionsJson(flags)["manage_roles"])
    }
}

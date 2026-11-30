package chat.papo.mobile

import chat.papo.mobile.admin.entryDraftsOf
import chat.papo.mobile.admin.hasRolePermissions
import chat.papo.mobile.admin.isOpenChannel
import chat.papo.mobile.admin.newEntryDraft
import chat.papo.mobile.admin.rolesWithoutEntry
import chat.papo.mobile.chat.ChannelFlag
import chat.papo.mobile.chat.ChannelType
import chat.papo.mobile.data.api.AdminChannelEntryDto
import chat.papo.mobile.data.api.AdminRoleDto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A entrada de um cargo num canal: muda na memória, vai inteira num `PUT` só e devolve as chaves que o app não conhece. */
class ChannelAccessTest {
    private fun parse(text: String) = Json.parseToJsonElement(text).jsonObject

    private fun entry(roleId: String, permissions: String, name: String = "Cargo $roleId") =
        AdminChannelEntryDto(roleId, name, parse(permissions))

    private fun role(id: String) = AdminRoleDto(id, name = "Cargo $id")

    @Test
    fun entradaLidaDoServidorComecaSalvaEComAsFlagsQueOServidorDeu() {
        val draft = entryDraftsOf(listOf(entry("r1", """{"read_channel":true,"send_messages":false,"delete_messages":true}"""))).single()

        assertEquals(setOf(ChannelFlag.Read, ChannelFlag.Delete), draft.flags)
        assertEquals(draft.flags, draft.saved)
        assertFalse(draft.isNew)
        assertFalse(draft.dirty)
        assertEquals("Cargo r1", draft.roleName)
    }

    @Test
    fun mudarUmaFlagMarcaComoAlteradaEMudarDeVoltaDesmarca() {
        val draft = entryDraftsOf(listOf(entry("r1", """{"read_channel":true}"""))).single()

        val changed = draft.toggled(ChannelFlag.Send)
        assertTrue(changed.dirty)
        assertEquals(setOf(ChannelFlag.Read, ChannelFlag.Send), changed.flags)
        assertFalse(changed.toggled(ChannelFlag.Send).dirty)
        // Desligar uma ligada.
        assertEquals(emptySet(), draft.toggled(ChannelFlag.Read).flags)
    }

    @Test
    fun oCorpoDoPutLevaAsQuatroChavesInclusiveAsDesligadas() {
        val body = entryDraftsOf(listOf(entry("r1", """{"read_channel":true,"send_messages":true}"""))).single().toggled(ChannelFlag.Send).requestBody()

        assertEquals(setOf("read_channel", "send_messages", "delete_messages", "connect_voice"), body.keys)
        assertEquals(true, body["read_channel"]!!.jsonPrimitive.boolean)
        assertEquals(false, body["send_messages"]!!.jsonPrimitive.boolean)
        assertEquals(false, body["delete_messages"]!!.jsonPrimitive.boolean)
        assertEquals(false, body["connect_voice"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun asChavesQueOAppNaoConheceVoltamNoCorpoComoVieram() {
        val draft = entryDraftsOf(listOf(entry("r1", """{"read_channel":true,"futura":{"a":[1,2]}}"""))).single().toggled(ChannelFlag.Voice)

        val body = draft.requestBody()

        assertEquals(parse("""{"a":[1,2]}"""), body["futura"])
        assertEquals(true, body["connect_voice"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun entradaNovaDeCanalDeTextoComecaComLerEEnviar() {
        val draft = newEntryDraft(role("r1"), ChannelType.Text)

        assertEquals(setOf(ChannelFlag.Read, ChannelFlag.Send), draft.flags)
        assertNull(draft.saved)
        assertTrue(draft.isNew)
        assertTrue(draft.dirty)
        assertEquals(JsonObject(emptyMap()), draft.base)
    }

    @Test
    fun entradaNovaDeCanalDeVozComecaComLerEEntrarNaVozENuncaComExcluir() {
        val flags = newEntryDraft(role("r1"), ChannelType.Voice).flags

        assertEquals(setOf(ChannelFlag.Read, ChannelFlag.Voice), flags)
        assertFalse(ChannelFlag.Delete in flags)
    }

    @Test
    fun salvarGuardaOQueOServidorDevolveComoBaseEComoFlagsSalvas() {
        val draft = newEntryDraft(role("r1"), ChannelType.Text)

        val saved = draft.savedAs(parse("""{"read_channel":true,"send_messages":true,"delete_messages":false,"connect_voice":false,"futura":1}"""))

        assertFalse(saved.isNew)
        assertFalse(saved.dirty)
        assertEquals(setOf(ChannelFlag.Read, ChannelFlag.Send), saved.saved)
        assertEquals(JsonPrimitive(1), saved.base["futura"])
    }

    @Test
    fun umCanalSoEAbertoQuandoNaoHaNenhumaEntradaSalva() {
        val saved = entryDraftsOf(listOf(entry("r1", "{}")))

        assertTrue(isOpenChannel(emptyList()))
        // Uma entrada ainda só na memória não fecha o canal: ele só fecha quando o servidor a guarda.
        assertTrue(isOpenChannel(listOf(newEntryDraft(role("r2"), ChannelType.Text))))
        assertFalse(isOpenChannel(saved))
        assertFalse(isOpenChannel(saved + newEntryDraft(role("r2"), ChannelType.Text)))
    }

    @Test
    fun osCargosParaAcrescentarSaoOsQueAindaNaoTemEntrada() {
        val drafts = entryDraftsOf(listOf(entry("r1", "{}"))) + newEntryDraft(role("r3"), ChannelType.Text)

        assertEquals(listOf("r2", "r4"), rolesWithoutEntry(listOf(role("r1"), role("r2"), role("r3"), role("r4")), drafts).map { it.id })
        assertEquals(emptyList(), rolesWithoutEntry(emptyList(), drafts))
    }

    @Test
    fun soCanalDeTextoEDeVozTemPermissoesPorCargo() {
        assertTrue(ChannelType.Text.hasRolePermissions)
        assertTrue(ChannelType.Voice.hasRolePermissions)
        assertFalse(ChannelType.Category.hasRolePermissions)
    }
}

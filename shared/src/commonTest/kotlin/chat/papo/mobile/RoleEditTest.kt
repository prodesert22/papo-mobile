package chat.papo.mobile

import chat.papo.mobile.admin.MAX_ROLE_NAME
import chat.papo.mobile.admin.RoleColorInput
import chat.papo.mobile.admin.RoleForm
import chat.papo.mobile.admin.RoleNameProblem
import chat.papo.mobile.admin.roleColorInput
import chat.papo.mobile.admin.roleFormOf
import chat.papo.mobile.admin.roleNameProblem
import chat.papo.mobile.chat.RoleFlag
import chat.papo.mobile.data.api.AdminRoleDto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.boolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** O formulário de cargo: nome e cor validados, e o corpo do `PUT` que troca tudo sem perder as chaves desconhecidas. */
class RoleEditTest {
    private fun parse(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test
    fun nomeDeCargoVaiDeUmAteTrintaEDoisCaracteresSemContarOsEspacosDasPontas() {
        assertEquals(RoleNameProblem.Empty, roleNameProblem(""))
        assertEquals(RoleNameProblem.Empty, roleNameProblem("   "))
        assertNull(roleNameProblem("a"))
        assertNull(roleNameProblem("a".repeat(MAX_ROLE_NAME)))
        assertNull(roleNameProblem("  " + "a".repeat(MAX_ROLE_NAME) + "  "))
        assertEquals(RoleNameProblem.TooLong, roleNameProblem("a".repeat(MAX_ROLE_NAME + 1)))
    }

    @Test
    fun umEmojiForaDoPlanoBasicoContaComoUmCaractereComoOServidor() {
        assertNull(roleNameProblem("😀".repeat(MAX_ROLE_NAME)))
        assertEquals(RoleNameProblem.TooLong, roleNameProblem("😀".repeat(MAX_ROLE_NAME + 1)))
    }

    @Test
    fun corEmBrancoESemCor() {
        assertEquals(RoleColorInput.None, roleColorInput(""))
        assertEquals(RoleColorInput.None, roleColorInput("   "))
    }

    @Test
    fun corValidaSaiSempreComoHashMaisSeisDigitosEmMaiusculas() {
        assertEquals(RoleColorInput.Valid("#FF8800"), roleColorInput("#ff8800"))
        assertEquals(RoleColorInput.Valid("#FF8800"), roleColorInput("ff8800"))
        assertEquals(RoleColorInput.Valid("#AABBCC"), roleColorInput(" #abc "))
    }

    @Test
    fun corQueNaoEUmaCorEInvalida() {
        assertEquals(RoleColorInput.Invalid, roleColorInput("#ff88"))
        assertEquals(RoleColorInput.Invalid, roleColorInput("vermelho"))
        assertEquals(RoleColorInput.Invalid, roleColorInput("#ff8800aa"))
        assertEquals(RoleColorInput.Invalid, roleColorInput("#gg0000"))
    }

    @Test
    fun soSalvaComNomeValidoECorValidaOuEmBranco() {
        assertFalse(RoleForm(name = "").canSave)
        assertFalse(RoleForm(name = "Mod", color = "xx").canSave)
        assertTrue(RoleForm(name = "Mod", color = "").canSave)
        assertTrue(RoleForm(name = " Mod ", color = "#fff").canSave)
    }

    @Test
    fun oQueVaiAoServidorTemONomeSemEspacosEACorNormalizadaOuNula() {
        val form = RoleForm(name = "  Mod  ", color = "#abc")

        assertEquals("Mod", form.nameToSend)
        assertEquals("#AABBCC", form.colorToSend)
        assertNull(RoleForm(name = "Mod", color = "").colorToSend)
    }

    @Test
    fun cargoNovoEscreveAsOitoPermissoesEntreElasAsDesligadas() {
        val body = RoleForm(name = "Mod").withFlag(RoleFlag.PinMessage).permissionsBody()

        assertEquals(8, body.size)
        assertEquals(true, body["pin_message"]!!.jsonPrimitive.boolean)
        assertEquals(7, body.values.count { !it.jsonPrimitive.boolean })
    }

    @Test
    fun editarPartiDoQueOServidorMandouEOPutLevaTudoDeNovo() {
        val role = AdminRoleDto(
            id = "r1",
            name = "Moderação",
            color = "#ff0000",
            permissions = parse("""{"manage_roles":true,"ban_members":true,"futura":{"x":1}}"""),
        )

        val form = roleFormOf(role).withFlag(RoleFlag.ManageChannels)
        val body = form.permissionsBody()

        assertEquals("r1", form.roleId)
        assertFalse(form.isNew)
        assertEquals("Moderação", form.name)
        assertEquals("#ff0000", form.color)
        assertEquals(setOf(RoleFlag.ManageRoles, RoleFlag.BanMembers, RoleFlag.ManageChannels), form.granted)
        assertEquals(true, body["manage_channels"]!!.jsonPrimitive.boolean)
        assertEquals(true, body["manage_roles"]!!.jsonPrimitive.boolean)
        assertEquals(false, body["manage_server"]!!.jsonPrimitive.boolean)
        // A permissão que o app não conhece e a que o servidor não confere voltam como vieram.
        assertEquals(parse("""{"x":1}"""), body["futura"])
        assertEquals(true, body["ban_members"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun cargoSemCorLidoDoServidorFicaComCampoEmBrancoESemCorNoPut() {
        val form = roleFormOf(AdminRoleDto("r1", name = "Convidados"))

        assertEquals("", form.color)
        assertNull(form.colorToSend)
        assertTrue(form.canSave)
    }

    @Test
    fun ligarEDesligarUmaPermissaoVoltaAoComeco() {
        val form = RoleForm(name = "a")

        assertEquals(setOf(RoleFlag.ManageRoles), form.withFlag(RoleFlag.ManageRoles).granted)
        assertEquals(emptySet(), form.withFlag(RoleFlag.ManageRoles).withFlag(RoleFlag.ManageRoles).granted)
    }

    @Test
    fun osMembrosSoVaoSeForemEscolhidosEMarcarDuasVezesDesmarca() {
        val none = RoleForm(name = "a")
        assertNull(none.membersToSend())

        val two = none.withMember("u1").withMember("u2")
        assertEquals(listOf("u1", "u2"), two.membersToSend())
        assertEquals(listOf("u2"), two.withMember("u1").membersToSend())
    }
}

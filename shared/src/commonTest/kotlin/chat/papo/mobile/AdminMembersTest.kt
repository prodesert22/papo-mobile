package chat.papo.mobile

import chat.papo.mobile.admin.RoleToggle
import chat.papo.mobile.admin.adminMembers
import chat.papo.mobile.admin.memberRoleIds
import chat.papo.mobile.admin.roleToggle
import chat.papo.mobile.chat.PermissionSnapshot
import chat.papo.mobile.chat.User
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A lista da aba Membros (com banidos num grupo à parte) e o que um toque num cargo faz. */
class AdminMembersTest {
    private fun user(id: String, username: String, nickname: String? = null, banned: Boolean = false) =
        User(id, username, nickname, null, null, banned, roleColor = null, avatarVersion = 0)

    private fun names(users: List<User>) = users.map { it.displayName }

    // Lista

    @Test
    fun semUsuariosAListaEstaVazia() {
        val listing = adminMembers(emptyList(), "")

        assertTrue(listing.isEmpty)
        assertEquals(0, listing.total)
    }

    @Test
    fun separaOsBanidosDosOutrosEOrdenaPeloNomeSemAcentoNemMaiuscula() {
        val users = listOf(
            user("1", "zeca"),
            user("2", "bia", nickname = "Álvaro"),
            user("3", "carla", banned = true),
            user("4", "ana"),
            user("5", "bruno", banned = true),
        )

        val listing = adminMembers(users, "")

        // "Álvaro" dobra para "alvaro", que vem antes de "ana".
        assertEquals(listOf("Álvaro", "ana", "zeca"), names(listing.active))
        assertEquals(listOf("bruno", "carla"), names(listing.banned))
        assertEquals(5, listing.total)
        assertFalse(listing.isEmpty)
    }

    @Test
    fun empateDeNomeSegueOUsuarioEDepoisOId() {
        val users = listOf(user("2", "ana", nickname = "Lu"), user("1", "ana", nickname = "Lu"), user("3", "aaa", nickname = "Lu"))

        val ids = adminMembers(users, "").active.map { it.id }

        assertEquals(listOf("3", "1", "2"), ids)
    }

    @Test
    fun buscaAchaPeloNomePeloUsuarioEPeloArrobaSemAcento() {
        val users = listOf(user("1", "joao", nickname = "João"), user("2", "maria"), user("3", "pedro"))

        assertEquals(listOf("1"), adminMembers(users, "joao").active.map { it.id })
        assertEquals(listOf("2"), adminMembers(users, "@mar").active.map { it.id })
        assertEquals(listOf("3"), adminMembers(users, "  PED ").active.map { it.id })
    }

    @Test
    fun buscaInclusiveOsBanidosNoGrupoDeles() {
        val users = listOf(user("1", "ana"), user("2", "anabela", banned = true), user("3", "bia"))

        val listing = adminMembers(users, "ana")

        assertEquals(listOf("1"), listing.active.map { it.id })
        assertEquals(listOf("2"), listing.banned.map { it.id })
        assertEquals(3, listing.total)
    }

    @Test
    fun buscaSemResultadoDeixaAListaVaziaMasOTotalIntacto() {
        val listing = adminMembers(listOf(user("1", "ana")), "zzz")

        assertTrue(listing.isEmpty)
        assertEquals(1, listing.total)
    }

    @Test
    fun buscaOrdenaPorRelevanciaDentroDoGrupo() {
        val users = listOf(user("1", "maranhao"), user("2", "mar"), user("3", "amar"))

        assertEquals(listOf("2", "1", "3"), adminMembers(users, "mar").active.map { it.id })
    }

    // Cargos da pessoa

    @Test
    fun cargosConhecidosSaemDoSnapshot() {
        val snapshot = PermissionSnapshot(userRoles = mapOf("u1" to setOf("r1", "r2")))

        assertEquals(setOf("r1", "r2"), memberRoleIds(snapshot, "u1"))
    }

    @Test
    fun usuarioForaDoMapaSemSincronizacaoCompletaTemCargosDesconhecidos() {
        assertNull(memberRoleIds(PermissionSnapshot(usersComplete = false), "u1"))
    }

    @Test
    fun usuarioForaDoMapaComSincronizacaoCompletaNaoTemCargo() {
        assertEquals(emptySet(), memberRoleIds(PermissionSnapshot(usersComplete = true), "u1"))
    }

    // Toque num cargo

    @Test
    fun tocarNumCargoQueATemTira() {
        assertEquals(RoleToggle.Remove, roleToggle(setOf("r1"), "r1"))
    }

    @Test
    fun tocarNumCargoQueNaoTemDa() {
        assertEquals(RoleToggle.Assign, roleToggle(setOf("r1"), "r2"))
        assertEquals(RoleToggle.Assign, roleToggle(emptySet(), "r2"))
    }

    @Test
    fun comCargosDesconhecidosOToqueNaoFazNada() {
        assertNull(roleToggle(null, "r1"))
    }
}

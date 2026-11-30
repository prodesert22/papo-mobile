package chat.papo.mobile

import chat.papo.mobile.admin.AdminAccess
import chat.papo.mobile.admin.AdminArea
import chat.papo.mobile.admin.adminAccess
import chat.papo.mobile.admin.adminAreas
import chat.papo.mobile.chat.PermissionSnapshot
import chat.papo.mobile.chat.RoleFlag
import chat.papo.mobile.chat.RoleFlags
import kotlin.test.Test
import kotlin.test.assertEquals

/** Que aba a tela de administração mostra quando as permissões mudam com ela aberta. */
class AdminAccessTest {
    private val me = "me"

    private fun areas(vararg flags: RoleFlag) = adminAreas(
        PermissionSnapshot(
            ownerId = "boss",
            ownerKnown = true,
            roles = mapOf("r" to RoleFlags(flags.toSet())),
            userRoles = mapOf(me to setOf("r")),
            usersComplete = true,
        ),
        me,
    )

    @Test
    fun aAbaPedidaAbreQuandoPermitida() {
        assertEquals(AdminAccess.Show(AdminArea.Channels, lostSelected = false), adminAccess(AdminArea.entries, AdminArea.Channels))
    }

    @Test
    fun aAbaSelecionadaFicaEnquantoAsOutrasMudam() {
        val allowed = areas(RoleFlag.ManageRoles)

        assertEquals(listOf(AdminArea.Roles, AdminArea.Members), allowed)
        assertEquals(AdminAccess.Show(AdminArea.Members, lostSelected = false), adminAccess(allowed, AdminArea.Members))
    }

    @Test
    fun perdidaAAbaVaiParaAPrimeiraQueSobrouEAvisa() {
        // Tinha tudo e abriu em Canais; sobrou só `manage_roles`.
        assertEquals(AdminAccess.Show(AdminArea.Roles, lostSelected = true), adminAccess(areas(RoleFlag.ManageRoles), AdminArea.Channels))
    }

    @Test
    fun abrirNumaAreaQueAContaNaoVeCaiNaPrimeiraPermitida() {
        assertEquals(AdminAccess.Show(AdminArea.Channels, lostSelected = true), adminAccess(areas(RoleFlag.ManageChannels), AdminArea.Server))
    }

    @Test
    fun semNenhumaAreaATelaAvisaEFecha() {
        assertEquals(AdminAccess.None, adminAccess(areas(), AdminArea.Server))
    }

    @Test
    fun permissoesDesconhecidasEscondemTudo() {
        assertEquals(AdminAccess.None, adminAccess(adminAreas(PermissionSnapshot.EMPTY, me), AdminArea.Server))
    }
}

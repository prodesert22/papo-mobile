package chat.papo.mobile

import chat.papo.mobile.admin.AdminArea
import chat.papo.mobile.admin.MemberActions
import chat.papo.mobile.admin.adminAreas
import chat.papo.mobile.admin.canAdminister
import chat.papo.mobile.admin.canDeleteEmoji
import chat.papo.mobile.admin.memberActions
import chat.papo.mobile.chat.PermissionSnapshot
import chat.papo.mobile.chat.RoleFlag
import chat.papo.mobile.chat.RoleFlags
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Quem vê cada área de administração e o que pode fazer com um membro: a tabela de permissões do servidor. */
class AdminAreasTest {
    private val me = "me"
    private val boss = "boss"
    private val other = "other"

    /** Tudo conhecido: o dono é [boss] e [me] tem um cargo com as flags de [mine]. */
    private fun snapshot(vararg mine: RoleFlag, owner: String? = boss) = PermissionSnapshot(
        ownerId = owner,
        ownerKnown = true,
        roles = mapOf("r" to RoleFlags(mine.toSet())),
        userRoles = mapOf(me to setOf("r"), boss to emptySet(), other to emptySet()),
        usersComplete = true,
    )

    private fun areas(vararg flags: RoleFlag) = adminAreas(snapshot(*flags), me)

    // Áreas

    @Test
    fun oDonoVeTodasAsAreasNaOrdemDasAbas() {
        val all = listOf(AdminArea.Server, AdminArea.Roles, AdminArea.Channels, AdminArea.Emojis, AdminArea.Webhooks, AdminArea.Members, AdminArea.Audit)

        assertEquals(all, adminAreas(snapshot(), boss))
        assertEquals(all, AdminArea.entries)
    }

    @Test
    fun quemNaoTemCargoNaoVeNada() {
        assertEquals(emptyList(), areas())
    }

    @Test
    fun gerenciarServidorDaServidorEmojisMembrosEAuditoria() {
        assertEquals(listOf(AdminArea.Server, AdminArea.Emojis, AdminArea.Members, AdminArea.Audit), areas(RoleFlag.ManageServer))
    }

    @Test
    fun gerenciarCargosDaCargosEMembros() {
        assertEquals(listOf(AdminArea.Roles, AdminArea.Members), areas(RoleFlag.ManageRoles))
    }

    @Test
    fun gerenciarCanaisDaSoCanais() {
        assertEquals(listOf(AdminArea.Channels), areas(RoleFlag.ManageChannels))
    }

    @Test
    fun gerenciarWebhooksDaSoWebhooks() {
        assertEquals(listOf(AdminArea.Webhooks), areas(RoleFlag.ManageWebhooks))
    }

    @Test
    fun asOutrasFlagsNaoAbremNenhumaArea() {
        // O servidor nunca confere `ban_members`: banir exige `manage_server`.
        assertEquals(emptyList(), areas(RoleFlag.BanMembers, RoleFlag.PinMessage, RoleFlag.EveryoneMessage, RoleFlag.SendAttachment))
    }

    @Test
    fun cadaFlagSoAbreAsSuasAreasEManageServerNaoImplicaAsOutras() {
        assertFalse(canAdminister(snapshot(RoleFlag.ManageServer), me, AdminArea.Roles))
        assertFalse(canAdminister(snapshot(RoleFlag.ManageServer), me, AdminArea.Channels))
        assertFalse(canAdminister(snapshot(RoleFlag.ManageServer), me, AdminArea.Webhooks))
        assertTrue(canAdminister(snapshot(RoleFlag.ManageRoles), me, AdminArea.Members))
        assertTrue(canAdminister(snapshot(RoleFlag.ManageServer), me, AdminArea.Members))
    }

    @Test
    fun membrosAparecemUmaVezSoComAsDuasFlags() {
        assertEquals(1, areas(RoleFlag.ManageRoles, RoleFlag.ManageServer).count { it == AdminArea.Members })
    }

    @Test
    fun oDesconhecidoEscondeAsAreas() {
        assertEquals(emptyList(), adminAreas(PermissionSnapshot.EMPTY, me))
        // Cargos ainda não lidos: não se sabe, então nada aparece, nem para quem talvez seja o dono.
        assertEquals(emptyList(), adminAreas(PermissionSnapshot(ownerId = boss, ownerKnown = true), me))
        // Dono desconhecido e sem cargos conhecidos com a flag.
        assertEquals(emptyList(), adminAreas(PermissionSnapshot(ownerKnown = false, roles = mapOf("r" to RoleFlags(emptySet())), userRoles = mapOf(me to setOf("r"))), me))
    }

    @Test
    fun cargoSemDefinicaoEscondeAsAreas() {
        val snapshot = PermissionSnapshot(ownerId = boss, ownerKnown = true, roles = emptyMap(), userRoles = mapOf(me to setOf("sumiu")), usersComplete = true)

        assertEquals(emptyList(), adminAreas(snapshot, me))
    }

    // Membros

    private fun actions(snapshot: PermissionSnapshot, target: String) = memberActions(snapshot, me, target)

    @Test
    fun oDonoFazTudoComOutroMembro() {
        assertEquals(MemberActions(assignRoles = true, ban = true, resetLink = true), memberActions(snapshot(), boss, other))
    }

    @Test
    fun oDonoNaoBanePeloProprioNemGeraLinkParaSi() {
        assertEquals(MemberActions(assignRoles = true, ban = false, resetLink = false), memberActions(snapshot(), boss, boss))
    }

    @Test
    fun gerenciarServidorBaneMasNaoGeraLinkNemDaCargo() {
        assertEquals(MemberActions(assignRoles = false, ban = true, resetLink = false), actions(snapshot(RoleFlag.ManageServer), other))
    }

    @Test
    fun gerenciarCargosDaCargoMasNaoBaneNemGeraLink() {
        assertEquals(MemberActions(assignRoles = true, ban = false, resetLink = false), actions(snapshot(RoleFlag.ManageRoles), other))
    }

    @Test
    fun ninguemBaneODonoNemSiMesmo() {
        val manager = snapshot(RoleFlag.ManageServer)

        assertFalse(actions(manager, boss).ban)
        assertFalse(actions(manager, me).ban)
    }

    @Test
    fun banMembersSozinhoNaoBane() {
        assertFalse(actions(snapshot(RoleFlag.BanMembers), other).ban)
    }

    @Test
    fun semPermissaoNadaEOferecido() {
        assertEquals(MemberActions(assignRoles = false, ban = false, resetLink = false), actions(snapshot(), other))
    }

    @Test
    fun omembroSoOfereceBanComCertezaDePermissao() {
        assertEquals(MemberActions(assignRoles = false, ban = false, resetLink = false), actions(PermissionSnapshot.EMPTY, other))
    }

    // Emojis

    @Test
    fun oAutorExcluiOProprioEmojiSemGerenciarServidor() {
        assertTrue(canDeleteEmoji(snapshot(), me, createdBy = me))
    }

    @Test
    fun oDonoEQuemGerenciaOServidorExcluemEmojiDeOutro() {
        assertTrue(canDeleteEmoji(snapshot(), boss, createdBy = other))
        assertTrue(canDeleteEmoji(snapshot(RoleFlag.ManageServer), me, createdBy = other))
    }

    @Test
    fun quemNaoCriouNemGerenciaNaoExcluiEmojiDeOutro() {
        assertFalse(canDeleteEmoji(snapshot(RoleFlag.ManageChannels), me, createdBy = other))
    }

    @Test
    fun emojiSemAutorSoQuemGerenciaExclui() {
        assertFalse(canDeleteEmoji(snapshot(), me, createdBy = null))
        assertTrue(canDeleteEmoji(snapshot(RoleFlag.ManageServer), me, createdBy = null))
    }
}

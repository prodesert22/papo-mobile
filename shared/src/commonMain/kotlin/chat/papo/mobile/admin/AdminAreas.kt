package chat.papo.mobile.admin

import chat.papo.mobile.chat.Decision
import chat.papo.mobile.chat.PermissionSnapshot
import chat.papo.mobile.chat.RoleFlag

/**
 * As áreas de administração, na ordem das abas (a mesma do TUI). O backend não tem "administrador": cada área exige uma
 * flag de cargo própria, e `manage_server` não implica as outras.
 */
enum class AdminArea { Server, Roles, Channels, Emojis, Webhooks, Members, Audit }

/**
 * As áreas que [me] pode ver, na ordem das abas. Como em [chat.papo.mobile.chat.canManageChannels], só
 * [Decision.Allowed] mostra uma área: o desconhecido esconde até o [snapshot] chegar, porque oferecer administração a quem
 * não tem a permissão seria uma fileira de 403. O dono do servidor passa em tudo.
 */
fun adminAreas(snapshot: PermissionSnapshot, me: String): List<AdminArea> =
    AdminArea.entries.filter { canAdminister(snapshot, me, it) }

/** Se [me] vê a [area]; ver não é poder tudo dentro dela (ver [memberActions] e [canDeleteEmoji]). */
fun canAdminister(snapshot: PermissionSnapshot, me: String, area: AdminArea): Boolean = when (area) {
    // `PATCH /server`: dono ou `manage_server`, e o dono já passa em toda flag.
    AdminArea.Server, AdminArea.Emojis, AdminArea.Audit -> snapshot.allows(me, RoleFlag.ManageServer)
    AdminArea.Roles -> snapshot.allows(me, RoleFlag.ManageRoles)
    AdminArea.Channels -> snapshot.allows(me, RoleFlag.ManageChannels)
    AdminArea.Webhooks -> snapshot.allows(me, RoleFlag.ManageWebhooks)
    AdminArea.Members -> snapshot.allows(me, RoleFlag.ManageRoles) || snapshot.allows(me, RoleFlag.ManageServer)
}

/** O que [me] pode fazer com um membro: cada ação é uma rota com a sua própria regra no servidor. */
data class MemberActions(
    /** Dar e tirar cargos: `manage_roles`. */
    val assignRoles: Boolean,
    /** Banir e desbanir: dono ou `manage_server` (`ban_members` o servidor nunca confere). Nunca a si mesmo nem o dono. */
    val ban: Boolean,
    /** Link de redefinição de senha: só o dono, e nunca para a própria conta (o servidor não gera link para si). */
    val resetLink: Boolean,
)

fun memberActions(snapshot: PermissionSnapshot, me: String, target: String): MemberActions {
    val other = target != me
    return MemberActions(
        assignRoles = snapshot.allows(me, RoleFlag.ManageRoles),
        // O dono não pode ser banido (409), e banir a si mesmo derrubaria a própria sessão.
        ban = other && !snapshot.isOwner(target) && snapshot.allows(me, RoleFlag.ManageServer),
        resetLink = other && snapshot.isOwner(me),
    )
}

/** Se [me] exclui o emoji criado por [createdBy]: quem o criou, o dono ou `manage_server`. Autor desconhecido não conta. */
fun canDeleteEmoji(snapshot: PermissionSnapshot, me: String, createdBy: String?): Boolean =
    createdBy == me || snapshot.allows(me, RoleFlag.ManageServer)

private fun PermissionSnapshot.allows(me: String, flag: RoleFlag): Boolean = role(me, flag) == Decision.Allowed

private fun PermissionSnapshot.isOwner(userId: String): Boolean = ownerKnown && ownerId == userId

package chat.papo.mobile.admin

import chat.papo.mobile.chat.PermissionSnapshot
import chat.papo.mobile.chat.User
import chat.papo.mobile.chat.foldForSearch
import chat.papo.mobile.chat.searchByName

/**
 * Os membros que a aba Membros mostra: [active] primeiro e [banned] depois, cada grupo na ordem de [adminMembers]. [total] é
 * quantos usuários há, com ou sem busca.
 */
data class AdminMemberListing(val total: Int, val active: List<User>, val banned: List<User>) {
    /** Nenhum usuário casa com a busca (ou não há nenhum). */
    val isEmpty: Boolean get() = active.isEmpty() && banned.isEmpty()
}

/**
 * Monta a lista da aba Membros a partir dos usuários já sincronizados. Ao contrário da gaveta de membros, os banidos entram
 * (é onde se desbane), num grupo à parte. Sem [query] a ordem é alfabética pelo nome de exibição, sem diferenciar acento nem
 * maiúsculas, com o usuário e depois o id desempatando; com ela, vale a ordem de relevância de [searchByName] (nome de exibição,
 * `usuário` ou `@usuário`), mantida dentro de cada grupo.
 */
fun adminMembers(users: Collection<User>, query: String): AdminMemberListing {
    class Keyed(val user: User, val name: String, val username: String)

    val sorted = users
        .map { Keyed(it, foldForSearch(it.displayName), foldForSearch(it.username)) }
        .sortedWith(compareBy({ it.name }, { it.username }, { it.user.id }))
        .map { it.user }
    val shown = if (query.isBlank()) sorted else searchByName(query, sorted) { listOf(it.displayName, it.username, "@${it.username}") }
    return AdminMemberListing(users.size, shown.filterNot { it.banned }, shown.filter { it.banned })
}

/**
 * Os ids dos cargos de [userId], ou null quando o app ainda não sabe (o usuário não veio nas páginas lidas de `GET /users`):
 * então a folha mostra os cargos sem marcar nenhum e sem deixar mudar, em vez de afirmar "sem cargos".
 */
fun memberRoleIds(snapshot: PermissionSnapshot, userId: String): Set<String>? =
    snapshot.userRoles[userId] ?: if (snapshot.usersComplete) emptySet() else null

/** O que um toque num cargo faz com [roleId], dados os cargos que a pessoa tem; null se eles não são conhecidos. */
fun roleToggle(held: Set<String>?, roleId: String): RoleToggle? = when {
    held == null -> null
    roleId in held -> RoleToggle.Remove
    else -> RoleToggle.Assign
}

enum class RoleToggle { Assign, Remove }

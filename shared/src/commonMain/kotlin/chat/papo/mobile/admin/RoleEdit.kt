package chat.papo.mobile.admin

import chat.papo.mobile.chat.RoleFlag
import chat.papo.mobile.chat.codePointLength
import chat.papo.mobile.data.api.AdminRoleDto
import chat.papo.mobile.ui.theme.formatHexColor
import chat.papo.mobile.ui.theme.parseHexColor
import kotlinx.serialization.json.JsonObject

/** O maior nome de cargo que o servidor aceita, contado em pontos de código como ele conta (runas). */
const val MAX_ROLE_NAME = 32

/** Os cargos do servidor como as telas de administração os leem de `GET /roles` (nome, cor e permissões como vieram). */
sealed interface AdminRolesLoad {
    /** Ainda não pedidos: a leitura só começa quando uma tela que precisa deles abre. */
    data object Idle : AdminRolesLoad

    data object Loading : AdminRolesLoad

    data class Ready(val roles: List<AdminRoleDto>) : AdminRolesLoad

    /** A leitura falhou; nada é repetido sozinho, a tela oferece "Tentar de novo". */
    data object Failed : AdminRolesLoad
}

/** Por que um nome não serve para um cargo. */
enum class RoleNameProblem { Empty, TooLong }

/** Se o nome, sem os espaços das pontas, serve de nome de cargo (1 a [MAX_ROLE_NAME] caracteres); nulo se serve. */
fun roleNameProblem(name: String): RoleNameProblem? {
    val trimmed = name.trim()
    return when {
        trimmed.isEmpty() -> RoleNameProblem.Empty
        codePointLength(trimmed) > MAX_ROLE_NAME -> RoleNameProblem.TooLong
        else -> null
    }
}

/** O campo de cor de um cargo: em branco (sem cor), uma cor `#RRGGBB` ou um texto que não é cor. */
sealed interface RoleColorInput {
    data object None : RoleColorInput

    /** [hex] já está na forma que o servidor exige: `#RRGGBB`. */
    data class Valid(val hex: String) : RoleColorInput

    data object Invalid : RoleColorInput
}

/** Lê o texto do campo de cor. Aceita `#RGB` e a forma sem `#`, e devolve sempre `#RRGGBB`, a única forma que o servidor aceita. */
fun roleColorInput(text: String): RoleColorInput {
    if (text.isBlank()) return RoleColorInput.None
    val argb = parseHexColor(text) ?: return RoleColorInput.Invalid
    return RoleColorInput.Valid(formatHexColor(argb))
}

/**
 * O formulário de um cargo, novo ([roleId] nulo) ou em edição. [base] são as permissões como o servidor mandou: o `PUT` troca
 * tudo, então o corpo parte delas e só as chaves que o app conhece mudam; as outras voltam como vieram. [members] só vale para
 * um cargo novo (quem já nasce com ele).
 */
data class RoleForm(
    val roleId: String? = null,
    val name: String = "",
    /** O texto do campo de cor, como a pessoa o vê. */
    val color: String = "",
    val granted: Set<RoleFlag> = emptySet(),
    val base: JsonObject = JsonObject(emptyMap()),
    val members: Set<String> = emptySet(),
) {
    val isNew: Boolean get() = roleId == null

    val nameProblem: RoleNameProblem? get() = roleNameProblem(name)

    val colorInput: RoleColorInput get() = roleColorInput(color)

    val canSave: Boolean get() = nameProblem == null && colorInput != RoleColorInput.Invalid

    val nameToSend: String get() = name.trim()

    /** O que vai em `color`: a cor em `#RRGGBB`, ou nulo (sem cor). Só vale com [canSave]. */
    val colorToSend: String? get() = (colorInput as? RoleColorInput.Valid)?.hex

    /** As oito permissões, todas escritas, sobre [base]. */
    fun permissionsBody(): JsonObject = rolePermissionsJson(granted, base)

    fun withFlag(flag: RoleFlag): RoleForm = copy(granted = if (flag in granted) granted - flag else granted + flag)

    fun withMember(userId: String): RoleForm = copy(members = if (userId in members) members - userId else members + userId)

    /** Os membros que vão no `POST`; nulo quando ninguém foi escolhido (o campo não vai). */
    fun membersToSend(): List<String>? = members.takeIf { it.isNotEmpty() }?.toList()
}

/** O formulário de edição de [role], com as permissões que o servidor mandou. */
fun roleFormOf(role: AdminRoleDto): RoleForm = RoleForm(
    roleId = role.id,
    name = role.name,
    color = role.color.orEmpty(),
    granted = role.permissions.roleFlags(),
    base = role.permissions,
)

package chat.papo.mobile.platform

import androidx.lifecycle.ViewModelStore
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.AdminRolesLoad
import chat.papo.mobile.admin.MAX_ROLE_NAME
import chat.papo.mobile.admin.RoleColorInput
import chat.papo.mobile.admin.RoleNameProblem
import chat.papo.mobile.admin.adminMembers
import chat.papo.mobile.admin.memberActions
import chat.papo.mobile.admin.memberRoleIds
import chat.papo.mobile.admin.roleFlags
import chat.papo.mobile.chat.RoleFlag
import chat.papo.mobile.chat.codePointLength
import chat.papo.mobile.ui.admin.BanConfirm
import chat.papo.mobile.ui.admin.MembersViewModel
import chat.papo.mobile.ui.admin.RolesLoad
import chat.papo.mobile.ui.admin.RolesViewModel
import chat.papo.mobile.ui.admin.labelRes
import chat.papo.mobile.ui.admin.noteRes
import chat.papo.mobile.ui.admin.textRes
import chat.papo.mobile.ui.theme.QuickSwatches
import chat.papo.mobile.ui.theme.formatHexColor
import chat.papo.mobile.ui.theme.parseHexColor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onEach

internal fun createMembers(session: AccountSession): AdminMembersHandle {
    val (viewModel, store) = storedViewModel { MembersViewModel(session) }
    return AdminMembersHandle(viewModel, session, store)
}

internal fun createRoles(session: AccountSession): AdminRolesHandle {
    val (viewModel, store) = storedViewModel { RolesViewModel(session) }
    return AdminRolesHandle(viewModel, session, store)
}

internal fun quickSwatches(): List<AdminSwatch> = QuickSwatches.map { AdminSwatch(formatHexColor(it), it) }

/** Um cargo da lista de escolha de uma folha, com a cor dele (se tem) e se a escolha está marcada. */
class AdminRoleChoice(val id: String, val name: String, val hasColor: Boolean, val color: Int, val checked: Boolean)

private fun roleChoice(id: String, name: String, hex: String?, checked: Boolean): AdminRoleChoice {
    val color = hex?.let { parseHexColor(it) }
    return AdminRoleChoice(id, name, color != null, color ?: 0, checked)
}

class AdminMembersHandle internal constructor(
    val viewModel: MembersViewModel,
    private val session: AccountSession,
    store: ViewModelStore,
) : ScreenHandle(store) {
    /** A tela como está agora: os usuários já sincronizados (com a busca) e a folha do membro aberto. */
    val screen: Flow<AdminMembersData> =
        combine(viewModel.state, viewModel.busy, viewModel.failure, session.chat.users, session.permissions.snapshot) { state, busy, failure, users, snapshot ->
            val me = session.userId
            val listing = adminMembers(users.values, state.query)
            val selected = state.selected
            val user = selected?.let { users[it] }
            val roles = state.roles
            val held = user?.let { memberRoleIds(snapshot, it.id) }
            val actions = user?.let { memberActions(snapshot, me, it.id) }
            AdminMembersData(
                total = listing.total,
                query = state.query,
                active = listing.active.map { memberRow(it, me) },
                banned = listing.banned.map { memberRow(it, me) },
                // Quem saiu do servidor (ou nunca foi lido) não tem folha: o fluxo abaixo a fecha.
                staleSelection = selected != null && user == null,
                sheet = if (user == null || actions == null) {
                    null
                } else {
                    AdminMemberSheetData(
                        member = memberRow(user, me),
                        canAssignRoles = actions.assignRoles,
                        canBan = actions.ban,
                        canResetLink = actions.resetLink,
                        rolesPhase = when (roles) {
                            RolesLoad.Idle, RolesLoad.Loading -> "loading"
                            RolesLoad.Failed -> "failed"
                            is RolesLoad.Ready -> if (roles.roles.isEmpty()) "empty" else "ready"
                        },
                        rolesUnknown = held == null,
                        roles = (roles as? RolesLoad.Ready)?.roles.orEmpty().map { roleChoice(it.id, it.name, it.color, held?.contains(it.id) == true) },
                        confirm = when (state.confirm) {
                            BanConfirm.Ban -> "ban"
                            BanConfirm.Unban -> "unban"
                            null -> ""
                        },
                        resetLink = state.resetLink?.resetUrl,
                        busy = busy,
                        failureKey = failure?.textRes()?.key,
                    )
                },
            )
        }.onEach { if (it.staleSelection) viewModel.close() }

    fun setQuery(value: String) = viewModel.setQuery(value)

    /** Abre a folha de [id]; quem pode dar cargos lê a lista deles, uma vez. */
    fun select(id: String) = viewModel.open(id)

    fun closeSheet() = viewModel.close()

    fun reloadRoles() = viewModel.reloadRoles()

    fun toggleRole(id: String) = viewModel.toggleRole(id)

    fun askBan() = viewModel.askBan()

    fun cancelConfirm() = viewModel.cancelConfirm()

    fun confirmBan() = viewModel.confirmBan()

    fun createResetLink() = viewModel.createResetLink()

    fun dismissResetLink() = viewModel.dismissResetLink()

    fun dismissFailure() = viewModel.dismissFailure()
}

class AdminMemberSheetData(
    val member: AdminMemberRow,
    val canAssignRoles: Boolean,
    val canBan: Boolean,
    val canResetLink: Boolean,
    /** `"loading"`, `"failed"`, `"empty"` ou `"ready"`. */
    val rolesPhase: String,
    /** Os cargos desta pessoa ainda não foram lidos: a lista aparece sem marcar nenhum e sem deixar mudar. */
    val rolesUnknown: Boolean,
    val roles: List<AdminRoleChoice>,
    /** O que a confirmação aberta faz: `""` (nenhuma), `"ban"` ou `"unban"`. */
    val confirm: String,
    /** O link de redefinição de senha: um segredo de uso único, só enquanto o diálogo está aberto. */
    val resetLink: String?,
    val busy: Boolean,
    val failureKey: String?,
)

class AdminMembersData(
    val total: Int,
    val query: String,
    val active: List<AdminMemberRow>,
    val banned: List<AdminMemberRow>,
    val staleSelection: Boolean,
    val sheet: AdminMemberSheetData?,
)

class AdminRolesHandle internal constructor(
    val viewModel: RolesViewModel,
    private val session: AccountSession,
    store: ViewModelStore,
) : ScreenHandle(store) {
    private val pickerQuery = MutableStateFlow("")

    /** A tela como está agora: os cargos lidos do servidor e as janelas abertas. */
    val screen: Flow<AdminRolesData> = combine(viewModel.state, viewModel.busy, viewModel.failure) { state, busy, failure ->
        val form = state.editor
        val input = form?.colorInput
        AdminRolesData(
            phase = when (state.roles) {
                AdminRolesLoad.Idle, AdminRolesLoad.Loading -> "loading"
                AdminRolesLoad.Failed -> "failed"
                is AdminRolesLoad.Ready -> "ready"
            },
            roles = (state.roles as? AdminRolesLoad.Ready)?.roles.orEmpty().map { role ->
                val color = role.color?.let { parseHexColor(it) }
                val granted = role.permissions.roleFlags()
                AdminRoleRow(role.id, role.name, color != null, color ?: 0, granted.map { it.labelRes().key })
            },
            editor = form?.let {
                val preview = (input as? RoleColorInput.Valid)?.let { valid -> parseHexColor(valid.hex) }
                AdminRoleEditorData(
                    isNew = it.isNew,
                    name = it.name,
                    nameProblem = when (it.nameProblem) {
                        RoleNameProblem.Empty -> if (it.name.isNotEmpty()) "empty" else ""
                        RoleNameProblem.TooLong -> "too_long"
                        null -> ""
                    },
                    nameCount = codePointLength(it.name.trim()),
                    nameMax = MAX_ROLE_NAME,
                    color = it.color,
                    colorInvalid = input == RoleColorInput.Invalid,
                    hasPreview = preview != null,
                    preview = preview ?: 0,
                    flags = RoleFlag.entries.map { flag ->
                        // "Banir membros" o servidor nunca confere: aparece desligado para mexer, com o motivo.
                        AdminFlagRow(flag.name, flag.labelRes().key, flag.noteRes().key, flag in it.granted, locked = flag == RoleFlag.BanMembers)
                    },
                    memberCount = it.members.size,
                    canSave = it.canSave,
                )
            },
            deleting = state.deleting?.name,
            busy = busy,
            failureKey = failure?.textRes()?.key,
        )
    }

    /** Os membros ativos já sincronizados, com a busca da janela de escolha, e quais já estão marcados para receber o cargo novo. */
    val picker: Flow<List<AdminPickRow>> = combine(session.chat.users, pickerQuery, viewModel.state) { users, query, state ->
        val chosen = state.editor?.members.orEmpty()
        adminMembers(users.values, query).active.map { AdminPickRow(memberRow(it, session.userId), it.id in chosen) }
    }

    fun setPickerQuery(value: String) {
        pickerQuery.value = value
    }

    fun reload() = viewModel.reload()

    fun openCreate() = viewModel.openCreate()

    fun openEdit(id: String) {
        val role = (viewModel.state.value.roles as? AdminRolesLoad.Ready)?.roles?.firstOrNull { it.id == id } ?: return
        viewModel.openEdit(role)
    }

    fun closeEditor() {
        pickerQuery.value = ""
        viewModel.closeEditor()
    }

    fun setName(value: String) = viewModel.setName(value)

    /** O campo de cor aceita até 16 caracteres, como no Android. */
    fun setColor(value: String) = viewModel.setColor(value.take(MAX_COLOR_INPUT))

    fun toggleFlag(id: String) {
        val flag = RoleFlag.entries.firstOrNull { it.name == id } ?: return
        viewModel.toggleFlag(flag)
    }

    fun toggleMember(id: String) = viewModel.toggleMember(id)

    fun save() = viewModel.save()

    fun askDelete(id: String) {
        val role = (viewModel.state.value.roles as? AdminRolesLoad.Ready)?.roles?.firstOrNull { it.id == id } ?: return
        viewModel.askDelete(role)
    }

    fun cancelDelete() = viewModel.cancelDelete()

    fun confirmDelete() = viewModel.confirmDelete()

    fun dismissFailure() = viewModel.dismissFailure()

    private companion object {
        const val MAX_COLOR_INPUT = 16
    }
}

/** Um cargo da lista, com as permissões ligadas como chaves de texto (na ordem das permissões). */
class AdminRoleRow(val id: String, val name: String, val hasColor: Boolean, val color: Int, val flagKeys: List<String>)

/** Uma permissão de cargo no formulário: [id] é o nome da [RoleFlag]; [locked] a deixa sem poder mudar. */
class AdminFlagRow(val id: String, val labelKey: String, val noteKey: String, val on: Boolean, val locked: Boolean)

class AdminRoleEditorData(
    val isNew: Boolean,
    val name: String,
    /** `""`, `"empty"` ou `"too_long"`. */
    val nameProblem: String,
    val nameCount: Int,
    val nameMax: Int,
    val color: String,
    val colorInvalid: Boolean,
    val hasPreview: Boolean,
    val preview: Int,
    val flags: List<AdminFlagRow>,
    /** Quantas pessoas já recebem o cargo novo (só num cargo novo). */
    val memberCount: Int,
    val canSave: Boolean,
)

class AdminRolesData(
    /** `"loading"`, `"failed"` ou `"ready"`. */
    val phase: String,
    val roles: List<AdminRoleRow>,
    val editor: AdminRoleEditorData?,
    /** O nome do cargo que espera a confirmação de exclusão. */
    val deleting: String?,
    val busy: Boolean,
    val failureKey: String?,
)

/** Um membro ativo na janela de escolha de quem recebe o cargo novo. */
class AdminPickRow(val member: AdminMemberRow, val checked: Boolean)

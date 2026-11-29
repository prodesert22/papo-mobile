package chat.papo.mobile.ui.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.AdminFailure
import chat.papo.mobile.admin.AdminResult
import chat.papo.mobile.admin.AdminRolesLoad
import chat.papo.mobile.admin.RoleForm
import chat.papo.mobile.admin.adminBusyFor
import chat.papo.mobile.admin.reloadList
import chat.papo.mobile.admin.roleFormOf
import chat.papo.mobile.chat.RoleFlag
import chat.papo.mobile.data.api.AdminRoleDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RolesState(
    val roles: AdminRolesLoad = AdminRolesLoad.Idle,
    /** O formulário de cargo (novo ou em edição); nulo com a janela fechada. */
    val editor: RoleForm? = null,
    /** O cargo que espera a confirmação de exclusão. */
    val deleting: AdminRoleDto? = null,
)

/**
 * A aba Cargos da conta de [session]: criar (opcionalmente já com membros), editar e excluir. Uma mudança por vez ([busy],
 * [failure]); nada é repetido sozinho (um 429 muito menos).
 *
 * O servidor não avisa ninguém de um cargo criado, editado ou excluído, e `PUT /roles/{id}` troca tudo: o corpo sempre leva o
 * nome, a cor e as oito permissões, partindo do que o servidor mandou ([roleFormOf]). Depois de cada mudança a lista é relida
 * e as permissões da conta são pedidas de novo (`requestRefresh`), porque o cargo pode ser o desta conta. Excluir também relê
 * canais e usuários: o cargo sai das permissões dos canais e dos membros sem `role_remove`.
 */
class RolesViewModel(private val session: AccountSession) : ViewModel() {
    private val adminBusy = adminBusyFor(session)

    /** Há uma mudança no ar: os botões esperam. */
    val busy: StateFlow<Boolean> = adminBusy.busy

    /** Por que a última mudança não valeu. */
    val failure: StateFlow<AdminFailure?> = adminBusy.failure

    private val _state = MutableStateFlow(RolesState())
    val state: StateFlow<RolesState> = _state.asStateFlow()

    init {
        // Outro administrador pode ter mudado os cargos: a lista se relê ao abrir a aba.
        reload()
    }

    /** Lê os cargos (ao abrir, ou a leitura que falhou); sem efeito enquanto uma leitura corre. */
    fun reload() {
        if (_state.value.roles == AdminRolesLoad.Loading) return
        _state.update { it.copy(roles = AdminRolesLoad.Loading) }
        viewModelScope.launch { readRoles() }
    }

    /** Lê `GET /roles` e guarda o resultado; uma falha vira [AdminRolesLoad.Failed] em vez de uma exceção. */
    private suspend fun readRoles() {
        val next = try {
            AdminRolesLoad.Ready(session.admin.roles())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AdminRolesLoad.Failed
        }
        _state.update { it.copy(roles = next) }
    }

    fun openCreate() {
        adminBusy.clearFailure()
        _state.update { it.copy(editor = RoleForm()) }
    }

    fun openEdit(role: AdminRoleDto) {
        adminBusy.clearFailure()
        _state.update { it.copy(editor = roleFormOf(role)) }
    }

    /** Fecha a janela do cargo, a menos que um envio esteja no ar. */
    fun closeEditor() {
        if (busy.value) return
        adminBusy.clearFailure()
        _state.update { it.copy(editor = null) }
    }

    fun setName(name: String) = updateEditor { it.copy(name = name) }

    fun setColor(color: String) = updateEditor { it.copy(color = color) }

    fun toggleFlag(flag: RoleFlag) = updateEditor { it.withFlag(flag) }

    fun toggleMember(userId: String) = updateEditor { if (it.isNew) it.withMember(userId) else it }

    /**
     * Salva o formulário: cria o cargo (com os membros escolhidos, que o servidor atribui na mesma operação) ou troca o cargo
     * inteiro. Dando certo, a janela fecha; senão ela fica aberta com o motivo em [failure]. Um 404 ao editar (o cargo já não
     * existe) fecha a janela e deixa o aviso na lista; ao criar (alguém escolhido já não existe, e nada foi criado) a janela
     * fica e os usuários são relidos: quem já não está entre eles não vai no próximo envio.
     */
    fun save() {
        val form = _state.value.editor ?: return
        if (!form.canSave) return
        val name = form.nameToSend
        val color = form.colorToSend
        val permissions = form.permissionsBody()
        val members = form.members.filter { it in session.chat.users.value }.takeIf { it.isNotEmpty() }
        viewModelScope.launch {
            val result = adminBusy.run {
                val saved = if (form.roleId == null) {
                    session.admin.createRole(name, color, permissions, members)
                } else {
                    session.admin.updateRole(form.roleId, name, color, permissions)
                }
                readRoles()
                saved
            } ?: return@launch
            when (result) {
                is AdminResult.Done -> {
                    _state.update { it.copy(editor = null) }
                    session.chat.requestRefresh()
                    if (members != null) session.chat.reloadUsers()
                }
                is AdminResult.Failed -> if (result.failure.reloadList) reconcileAfterFailedSave(form, result.failure)
            }
        }
    }

    private suspend fun reconcileAfterFailedSave(form: RoleForm, failure: AdminFailure) {
        readRoles()
        if (failure != AdminFailure.NotFound) return
        if (form.isNew) session.chat.reloadUsers() else _state.update { it.copy(editor = null) }
    }

    fun askDelete(role: AdminRoleDto) {
        adminBusy.clearFailure()
        _state.update { it.copy(deleting = role) }
    }

    fun cancelDelete() = _state.update { it.copy(deleting = null) }

    /**
     * Exclui o cargo que espera a confirmação. Dando certo, ou com um 404 (já não existe), a lista é relida, as permissões da
     * conta são pedidas de novo e os canais e usuários são relidos: o servidor tira o cargo deles sem avisar.
     */
    fun confirmDelete() {
        val role = _state.value.deleting ?: return
        _state.update { it.copy(deleting = null) }
        viewModelScope.launch {
            val result = adminBusy.run {
                session.admin.deleteRole(role.id)
                readRoles()
            } ?: return@launch
            when (result) {
                is AdminResult.Done -> afterDelete()
                is AdminResult.Failed -> if (result.failure.reloadList) {
                    if (result.failure == AdminFailure.NotFound) adminBusy.clearFailure()
                    readRoles()
                    afterDelete()
                }
            }
        }
    }

    private suspend fun afterDelete() {
        session.chat.requestRefresh()
        session.chat.reloadUsers()
        try {
            session.chat.reloadChannels()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Só a leitura falhou: a exclusão valeu, e os canais se corrigem na próxima leitura.
        }
    }

    fun dismissFailure() = adminBusy.clearFailure()

    private fun updateEditor(change: (RoleForm) -> RoleForm) = _state.update { state ->
        state.editor?.let { state.copy(editor = change(it)) } ?: state
    }
}

package chat.papo.mobile.ui.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.AdminFailure
import chat.papo.mobile.admin.AdminResult
import chat.papo.mobile.admin.RoleToggle
import chat.papo.mobile.admin.adminBusyFor
import chat.papo.mobile.admin.memberActions
import chat.papo.mobile.admin.memberRoleIds
import chat.papo.mobile.admin.reloadList
import chat.papo.mobile.admin.roleToggle
import chat.papo.mobile.data.api.PasswordResetLink
import chat.papo.mobile.data.api.RoleDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Os cargos do servidor, com nome e cor, como a folha do membro os mostra (o snapshot de permissões só guarda as flags). */
sealed interface RolesLoad {
    /** Ainda não pedidos: a leitura só começa quando uma folha de quem pode dar cargos abre. */
    data object Idle : RolesLoad

    data object Loading : RolesLoad

    data class Ready(val roles: List<RoleDto>) : RolesLoad

    /** A leitura falhou; nada é repetido sozinho, a folha oferece "Tentar de novo". */
    data object Failed : RolesLoad
}

/** O que a confirmação aberta vai fazer com a pessoa da folha. */
enum class BanConfirm { Ban, Unban }

data class MembersState(
    val query: String = "",
    /** O id do membro cuja folha está aberta. */
    val selected: String? = null,
    val roles: RolesLoad = RolesLoad.Idle,
    val confirm: BanConfirm? = null,
    /**
     * O link de redefinição de senha que o diálogo mostra: um segredo de uso único. Só existe enquanto o diálogo está aberto
     * ([MembersViewModel.dismissResetLink] o apaga, e a folha e a aba também), e o `toString` dele não o mostra.
     */
    val resetLink: PasswordResetLink? = null,
)

/**
 * A aba Membros da conta de [session]: busca, a folha de um membro, dar e tirar cargos, banir e desbanir, e o link de
 * redefinição de senha. Cada ação só existe para quem [memberActions] a permite, conferida de novo aqui na hora de agir. Uma
 * mudança por vez ([busy], [failure]); nada é repetido sozinho (um 429 muito menos) e uma resposta incerta relê o que a tela
 * mostra para a pessoa conferir antes de repetir.
 */
class MembersViewModel(private val session: AccountSession) : ViewModel() {
    private val me = session.userId
    private val adminBusy = adminBusyFor(session)

    /** Há uma mudança no ar: os botões esperam. */
    val busy: StateFlow<Boolean> = adminBusy.busy

    /** Por que a última mudança não valeu. */
    val failure: StateFlow<AdminFailure?> = adminBusy.failure

    private val _state = MutableStateFlow(MembersState())
    val state: StateFlow<MembersState> = _state.asStateFlow()

    fun setQuery(query: String) = _state.update { it.copy(query = query) }

    /** Abre a folha de [userId]. Quem pode dar cargos lê a lista deles, uma vez. */
    fun open(userId: String) {
        adminBusy.clearFailure()
        _state.update { it.copy(selected = userId, confirm = null, resetLink = null) }
        if (actions(userId).assignRoles && _state.value.roles.needsLoad) reloadRoles()
    }

    /** Fecha a folha, e com ela a confirmação e o link de redefinição que houver. */
    fun close() {
        adminBusy.clearFailure()
        _state.update { it.copy(selected = null, confirm = null, resetLink = null) }
    }

    /** Lê os cargos do servidor (`GET /roles`); sem efeito enquanto uma leitura corre. */
    fun reloadRoles() {
        if (_state.value.roles == RolesLoad.Loading) return
        _state.update { it.copy(roles = RolesLoad.Loading) }
        viewModelScope.launch {
            val next = try {
                RolesLoad.Ready(session.api.roles())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                RolesLoad.Failed
            }
            _state.update { it.copy(roles = next) }
        }
    }

    /**
     * Dá o cargo [roleId] ao membro da folha, ou o tira se ele já o tem. Dando certo, o que mudou entra nas permissões na hora
     * (o evento do servidor só confirma) e elas são relidas. Tirar um cargo que a pessoa já não tinha (404) vale como feito:
     * os cargos e os usuários são relidos, sem mostrar erro. Qualquer outra falha que torne a tela velha também os relê.
     */
    fun toggleRole(roleId: String) {
        val userId = _state.value.selected ?: return
        val snapshot = session.permissions.snapshot.value
        if (!memberActions(snapshot, me, userId).assignRoles) return
        val toggle = roleToggle(memberRoleIds(snapshot, userId), roleId) ?: return
        viewModelScope.launch {
            val result = adminBusy.run {
                when (toggle) {
                    RoleToggle.Assign -> session.admin.assignRole(userId, roleId)
                    RoleToggle.Remove -> session.admin.removeRole(userId, roleId)
                }
            } ?: return@launch
            when (result) {
                is AdminResult.Done -> {
                    applyRole(toggle, userId, roleId)
                    session.chat.requestRefresh()
                }
                is AdminResult.Failed -> {
                    if (toggle == RoleToggle.Remove && result.failure == AdminFailure.NotFound) {
                        applyRole(toggle, userId, roleId)
                        adminBusy.clearFailure()
                    }
                    if (result.failure.reloadList) {
                        reloadRoles()
                        session.chat.reloadUsers()
                    }
                }
            }
        }
    }

    private suspend fun applyRole(toggle: RoleToggle, userId: String, roleId: String) = when (toggle) {
        RoleToggle.Assign -> session.permissions.roleAdded(userId, roleId)
        RoleToggle.Remove -> session.permissions.roleRemoved(userId, roleId)
    }

    /** Pede a confirmação para banir, ou desbanir, o membro da folha; sem permissão para isso, ou sem conhecê-lo, não pede. */
    fun askBan() {
        val userId = _state.value.selected ?: return
        if (!actions(userId).ban) return
        val banned = session.chat.users.value[userId]?.banned ?: return
        adminBusy.clearFailure()
        _state.update { it.copy(confirm = if (banned) BanConfirm.Unban else BanConfirm.Ban) }
    }

    fun cancelConfirm() = _state.update { it.copy(confirm = null) }

    /**
     * Faz o que a confirmação aberta pede: um `PUT /users/{id}/ban` só. Dando certo, os usuários são relidos (banir não tem
     * evento) antes de liberar a folha, para ela mostrar o estado novo.
     */
    fun confirmBan() {
        val confirm = _state.value.confirm ?: return
        val userId = _state.value.selected ?: return
        _state.update { it.copy(confirm = null) }
        if (!actions(userId).ban) return
        viewModelScope.launch {
            val result = adminBusy.run {
                session.admin.setBanned(userId, banned = confirm == BanConfirm.Ban)
                session.chat.reloadUsers()
            } ?: return@launch
            if (result is AdminResult.Failed && result.failure.reloadList) session.chat.reloadUsers()
        }
    }

    /** Gera o link de redefinição de senha do membro da folha: só o dono, e nunca para a própria conta. */
    fun createResetLink() {
        val userId = _state.value.selected ?: return
        if (!actions(userId).resetLink) return
        viewModelScope.launch {
            val result = adminBusy.run { session.admin.passwordResetLink(userId) } ?: return@launch
            if (result is AdminResult.Done) _state.update { it.copy(resetLink = result.value) }
        }
    }

    /** Apaga o link de redefinição do estado: o diálogo fechou. */
    fun dismissResetLink() = _state.update { it.copy(resetLink = null) }

    fun dismissFailure() = adminBusy.clearFailure()

    override fun onCleared() {
        // O link é um segredo: não sobrevive à tela.
        _state.update { it.copy(resetLink = null) }
    }

    private fun actions(userId: String) = memberActions(session.permissions.snapshot.value, me, userId)

    private val RolesLoad.needsLoad: Boolean get() = this == RolesLoad.Idle || this == RolesLoad.Failed
}

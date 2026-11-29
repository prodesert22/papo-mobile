package chat.papo.mobile.ui.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.AdminFailure
import chat.papo.mobile.admin.AdminResult
import chat.papo.mobile.admin.AdminRolesLoad
import chat.papo.mobile.admin.ChannelEntryDraft
import chat.papo.mobile.admin.ChannelMove
import chat.papo.mobile.admin.MoveDirection
import chat.papo.mobile.admin.NewChannelForm
import chat.papo.mobile.admin.adminBusyFor
import chat.papo.mobile.admin.channelStep
import chat.papo.mobile.admin.channelToParent
import chat.papo.mobile.admin.entryDraftsOf
import chat.papo.mobile.admin.hasRolePermissions
import chat.papo.mobile.admin.newEntryDraft
import chat.papo.mobile.admin.reloadList
import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.ChannelFlag
import chat.papo.mobile.chat.ChannelType
import chat.papo.mobile.data.api.AdminRoleDto
import chat.papo.mobile.data.api.ChannelParent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** As entradas por cargo do canal que a folha de permissões mostra. */
sealed interface ChannelAccessLoad {
    data object Loading : ChannelAccessLoad

    /** A leitura falhou; nada é repetido sozinho, a folha oferece "Tentar de novo". */
    data object Failed : ChannelAccessLoad

    /** [drafts] são as entradas (as não salvas, na memória, incluídas) e [roles] todos os cargos, para acrescentar uma. */
    data class Ready(val drafts: List<ChannelEntryDraft>, val roles: List<AdminRoleDto>) : ChannelAccessLoad
}

/** A folha de permissões por cargo de um canal de texto ou de voz. [removing] é o cargo cuja entrada espera a confirmação de remoção. */
data class ChannelAccessState(
    val channelId: String,
    val channelName: String,
    val type: ChannelType,
    val load: ChannelAccessLoad,
    val removing: String? = null,
)

/** O andamento de uma mudança de vários pedidos: o [current]-ésimo de [total] está no ar. */
data class MoveProgress(val current: Int, val total: Int)

/** Pausa entre os pedidos de uma mudança de vários: no máximo uns 6 por segundo, abaixo do limite do servidor. */
private const val PLAN_PACE_MILLIS = 150L

data class ChannelsState(
    /** O formulário de novo canal; nulo com a janela fechada. */
    val form: NewChannelForm? = null,
    /** Os cargos que o formulário oferece como "quem tem acesso". */
    val roles: AdminRolesLoad = AdminRolesLoad.Idle,
    /** O canal que espera a confirmação de exclusão. */
    val deleting: Channel? = null,
    /** O canal para o qual a janela "Mover para a categoria" está aberta. */
    val moving: Channel? = null,
    val access: ChannelAccessState? = null,
    /** A última leitura dos canais falhou: a lista pode estar velha. */
    val loadFailed: Boolean = false,
    /** Uma mudança de vários pedidos (mover uma categoria com canais só pela ordem) está no ar; nulo nas de um pedido só. */
    val moveProgress: MoveProgress? = null,
)

/**
 * A aba Canais da conta de [session]: criar, reordenar, mudar de categoria, excluir e as permissões por cargo. A lista é a de
 * `session.chat.channels`. Uma mudança por vez ([busy], [failure]); nada é repetido sozinho (um 429 muito menos).
 *
 * O servidor só avisa o que mudou no canal mexido: reordenar desloca os outros sem evento, e excluir uma categoria deixa os
 * canais dela sem categoria também sem evento. Por isso toda mudança relê os canais antes de liberar a tela, e uma resposta
 * incerta ou um conflito de posição os relê para a pessoa conferir antes de repetir. Ler de novo não faz uma mudança que
 * valeu parecer falha: a falha da leitura só marca [ChannelsState.loadFailed].
 */
class ChannelsViewModel(private val session: AccountSession) : ViewModel() {
    private val adminBusy = adminBusyFor(session)

    /** Há uma mudança no ar: os botões esperam. */
    val busy: StateFlow<Boolean> = adminBusy.busy

    /** Por que a última mudança não valeu. */
    val failure: StateFlow<AdminFailure?> = adminBusy.failure

    private val _state = MutableStateFlow(ChannelsState())
    val state: StateFlow<ChannelsState> = _state.asStateFlow()

    private var accessJob: Job? = null

    init {
        // Não há como saber o que outro administrador mudou: a lista se relê ao abrir a aba.
        reload()
        viewModelScope.launch { session.chat.channels.collect(::dropMissingParent) }
    }

    private fun channels(): List<Channel> = session.chat.channels.value

    /** Relê os canais (ao abrir, ou a leitura que falhou). */
    fun reload() {
        viewModelScope.launch { reloadNow() }
    }

    /**
     * Relê os canais. Também roda dentro de uma mudança que já valeu: se a leitura falhar, a mudança continua valendo e só a
     * lista fica marcada como velha ([ChannelsState.loadFailed]).
     */
    private suspend fun reloadNow() {
        val ok = try {
            // A lista tem de ser a do servidor: um canal que outra pessoa excluiu não pode ficar (ver [ChatStore.reloadChannelsExactly]).
            session.chat.reloadChannelsExactly()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        _state.update { it.copy(loadFailed = !ok) }
    }

    // Novo canal

    fun openForm() {
        adminBusy.clearFailure()
        _state.update { it.copy(form = NewChannelForm()) }
        if (_state.value.roles.needsLoad) loadRoles()
    }

    /** Fecha a janela de novo canal, a menos que um envio esteja no ar. */
    fun closeForm() {
        if (busy.value) return
        adminBusy.clearFailure()
        _state.update { it.copy(form = null) }
    }

    fun setName(name: String) = updateForm { it.copy(name = name) }

    fun setTopic(topic: String) = updateForm { it.copy(topic = topic) }

    fun setType(type: ChannelType) = updateForm { it.withType(type) }

    fun setParent(categoryId: String?) = updateForm { it.copy(parentId = categoryId) }

    fun toggleAccessRole(roleId: String) = updateForm { it.withAccessRole(roleId) }

    /** Lê os cargos que o formulário oferece; sem efeito enquanto uma leitura corre. */
    fun loadRoles() {
        if (_state.value.roles == AdminRolesLoad.Loading) return
        _state.update { it.copy(roles = AdminRolesLoad.Loading) }
        viewModelScope.launch {
            val next = readRoles()
            _state.update { it.withRoles(next) }
        }
    }

    private suspend fun readRoles(): AdminRolesLoad = try {
        AdminRolesLoad.Ready(session.admin.roles())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AdminRolesLoad.Failed
    }

    /**
     * Cria o canal do formulário. Dando certo, a lista é relida e a janela fecha; senão ela fica aberta com o motivo em
     * [failure]. Um 404 (a categoria ou um cargo escolhido já não existe) relê os canais e os cargos e tira do formulário o que
     * sumiu, para a pessoa poder tentar de novo.
     */
    fun create() {
        val form = _state.value.form ?: return
        if (!form.canCreate) return
        viewModelScope.launch {
            val result = adminBusy.run {
                val created = session.admin.createChannel(form.nameToSend, form.type, form.topicToSend, form.parentToSend, form.accessRolesToSend)
                reloadNow()
                created
            } ?: return@launch
            when {
                result is AdminResult.Done -> _state.update { it.copy(form = null) }
                result is AdminResult.Failed && result.failure == AdminFailure.NotFound -> dropMissingFromForm()
                result is AdminResult.Failed && result.failure.reloadList -> reloadNow()
            }
        }
    }

    /** Um 404 diz que a categoria ou um cargo do formulário sumiu: relê ambos, e o formulário perde o que já não existe ao chegarem. */
    private suspend fun dropMissingFromForm() {
        reloadNow()
        _state.update { it.copy(roles = AdminRolesLoad.Loading) }
        val roles = readRoles()
        _state.update { it.withRoles(roles) }
    }

    /** Guarda [roles] e tira do formulário os cargos de acesso que a leitura nova não tem. */
    private fun ChannelsState.withRoles(roles: AdminRolesLoad): ChannelsState {
        if (roles !is AdminRolesLoad.Ready) return copy(roles = roles)
        val known = roles.roles.mapTo(HashSet()) { it.id }
        return copy(roles = roles, form = form?.let { f -> f.copy(accessRoles = f.accessRoles.filterTo(LinkedHashSet()) { it in known }) })
    }

    /** Uma categoria que sumiu dos canais deixa de ser a escolhida no formulário. */
    private fun dropMissingParent(channels: List<Channel>) = _state.update { state ->
        val form = state.form ?: return@update state
        val parent = form.parentId ?: return@update state
        if (channels.any { it.id == parent && it.type == ChannelType.Category }) state else state.copy(form = form.copy(parentId = null))
    }

    // Reordenar e mudar de categoria

    /**
     * Troca o canal com o vizinho de cima ou de baixo (ver [channelStep]); sem vizinho, nada. Subir ou descer uma categoria que
     * tem canais só pela ordem custa um pedido a mais por canal desses, antes do pedido que move o cabeçalho.
     */
    fun move(channelId: String, direction: MoveDirection) = send(channelStep(channels(), channelId, direction))

    /** Abre a janela que pergunta a que categoria levar [channel]; categoria não muda de categoria. */
    fun askMoveToCategory(channel: Channel) {
        if (channel.type == ChannelType.Category) return
        adminBusy.clearFailure()
        _state.update { it.copy(moving = channel) }
    }

    fun cancelMoveToCategory() = _state.update { it.copy(moving = null) }

    /** Leva o canal da janela para [target] ([ChannelParent.Root] tira da categoria), no fim dos canais de lá. */
    fun moveToCategory(target: ChannelParent) {
        val channel = _state.value.moving ?: return
        _state.update { it.copy(moving = null) }
        send(listOfNotNull(channelToParent(channels(), channel.id, target)))
    }

    /**
     * Manda os `change_position` de [plan], um depois do outro, como uma mudança só (uma por vez, do começo ao fim). Para no
     * primeiro erro e não repete nenhum pedido (um 429 muito menos). Um 400 vale como [AdminFailure.InvalidMove] (a posição passa
     * do total, porque excluir não compacta as posições). Os pedidos seguidos saem espaçados: o servidor aceita uma rajada menor
     * que a do app. A lista é relida no fim, com sucesso ou com falha, menos quando a falha foi o limite de requisições (ler de
     * novo agora só pioraria) ou a falta de conexão ou de sessão (a leitura não chegaria).
     */
    private fun send(plan: List<ChannelMove>) {
        if (plan.isEmpty()) return
        viewModelScope.launch {
            // Uma chamada ignorada por haver outra mudança no ar não pode apagar o andamento dessa.
            var started = false
            try {
                val result = adminBusy.run(badRequest = AdminFailure.InvalidMove) {
                    started = true
                    plan.forEachIndexed { index, move ->
                        if (index > 0) delay(PLAN_PACE_MILLIS)
                        if (plan.size > 1) _state.update { it.copy(moveProgress = MoveProgress(index + 1, plan.size)) }
                        session.admin.changeChannelPosition(move.channelId, move.oldPosition, move.newPosition, move.parent)
                    }
                    reloadNow()
                } ?: return@launch
                if (result is AdminResult.Failed && result.failure.worthReloading(plan.size > 1)) reloadNow()
            } finally {
                if (started) _state.update { it.copy(moveProgress = null) }
            }
        }
    }

    private fun AdminFailure.worthReloading(severalRequests: Boolean): Boolean = when {
        reloadList -> true
        this == AdminFailure.RateLimited || this == AdminFailure.NotSent || this == AdminFailure.SessionEnded -> false
        else -> severalRequests
    }

    // Excluir

    fun askDelete(channel: Channel) {
        adminBusy.clearFailure()
        _state.update { it.copy(deleting = channel) }
    }

    fun cancelDelete() = _state.update { it.copy(deleting = null) }

    /**
     * Exclui o canal que espera a confirmação e relê a lista: excluir uma categoria deixa os canais dela sem categoria, sem evento
     * para eles. Um 404 (já não existe) vale como feito.
     */
    fun confirmDelete() {
        val channel = _state.value.deleting ?: return
        _state.update { it.copy(deleting = null) }
        viewModelScope.launch {
            val result = adminBusy.run {
                session.admin.deleteChannel(channel.id)
                reloadNow()
            } ?: return@launch
            if (result is AdminResult.Failed) {
                if (result.failure == AdminFailure.NotFound) adminBusy.clearFailure()
                if (result.failure.reloadList) reloadNow()
            }
        }
    }

    // Permissões por cargo

    /** Abre a folha de permissões de [channel] (texto ou voz) e lê as entradas dele. */
    fun openAccess(channel: Channel) {
        if (!channel.type.hasRolePermissions) return
        adminBusy.clearFailure()
        _state.update { it.copy(access = ChannelAccessState(channel.id, channel.name, channel.type, ChannelAccessLoad.Loading)) }
        loadAccess()
    }

    fun closeAccess() {
        accessJob?.cancel()
        adminBusy.clearFailure()
        _state.update { it.copy(access = null) }
    }

    /**
     * Lê as entradas do canal e os cargos. O que estava na memória e não foi salvo se perde: ler de novo é como a pessoa confere
     * o que o servidor tem depois de uma resposta incerta.
     */
    fun loadAccess() {
        val channelId = _state.value.access?.channelId ?: return
        accessJob?.cancel()
        _state.update { state -> state.updateAccess { it.copy(load = ChannelAccessLoad.Loading, removing = null) } }
        accessJob = viewModelScope.launch {
            val load = try {
                val entries = session.admin.channelPermissions(channelId)
                ChannelAccessLoad.Ready(entryDraftsOf(entries), session.admin.roles())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ChannelAccessLoad.Failed
            }
            _state.update { state -> if (state.access?.channelId == channelId) state.updateAccess { it.copy(load = load) } else state }
        }
    }

    /** Liga ou desliga uma flag da entrada de [roleId], na memória: nada vai ao servidor antes de [saveEntry]. */
    fun toggleFlag(roleId: String, flag: ChannelFlag) {
        if (busy.value) return
        updateDrafts { drafts -> drafts.map { if (it.roleId == roleId) it.toggled(flag) else it } }
    }

    /** Acrescenta, na memória, a entrada de um cargo que ainda não tem uma; ela só passa a existir no servidor ao salvar. */
    fun addEntry(roleId: String) {
        if (busy.value) return
        val access = _state.value.access ?: return
        val ready = access.load as? ChannelAccessLoad.Ready ?: return
        if (ready.drafts.any { it.roleId == roleId }) return
        val role = ready.roles.firstOrNull { it.id == roleId } ?: return
        updateDrafts { it + newEntryDraft(role, access.type) }
    }

    /**
     * Salva a entrada de [roleId] inteira, num `PUT` só, e relê os canais (o servidor avisa a mudança sem as permissões). Sem nada
     * mudado, não envia. Guarda o que o servidor devolveu como a entrada salva.
     */
    fun saveEntry(roleId: String) {
        val access = _state.value.access ?: return
        val ready = access.load as? ChannelAccessLoad.Ready ?: return
        val draft = ready.drafts.firstOrNull { it.roleId == roleId }?.takeIf { it.dirty } ?: return
        viewModelScope.launch {
            val result = adminBusy.run {
                val stored = session.admin.setChannelPermissions(access.channelId, roleId, draft.requestBody())
                reloadNow()
                stored
            } ?: return@launch
            when (result) {
                is AdminResult.Done -> updateDrafts { drafts -> drafts.map { if (it.roleId == roleId) it.savedAs(result.value) else it } }
                is AdminResult.Failed -> if (result.failure.reloadList) {
                    reloadNow()
                    loadAccess()
                }
            }
        }
    }

    /** Tira a entrada de [roleId]: uma que ainda não foi salva só sai da memória; uma salva pede a confirmação antes. */
    fun askRemoveEntry(roleId: String) {
        if (busy.value) return
        val ready = _state.value.access?.load as? ChannelAccessLoad.Ready ?: return
        val draft = ready.drafts.firstOrNull { it.roleId == roleId } ?: return
        if (draft.isNew) {
            updateDrafts { drafts -> drafts.filterNot { it.roleId == roleId } }
            return
        }
        adminBusy.clearFailure()
        _state.update { state -> state.updateAccess { it.copy(removing = roleId) } }
    }

    fun cancelRemoveEntry() = _state.update { state -> state.updateAccess { it.copy(removing = null) } }

    /** Tira do servidor a entrada que espera a confirmação (o cargo não é excluído) e relê os canais. */
    fun confirmRemoveEntry() {
        val access = _state.value.access ?: return
        val roleId = access.removing ?: return
        _state.update { state -> state.updateAccess { it.copy(removing = null) } }
        viewModelScope.launch {
            val result = adminBusy.run {
                session.admin.removeChannelRole(access.channelId, roleId)
                reloadNow()
            } ?: return@launch
            when (result) {
                is AdminResult.Done -> updateDrafts { drafts -> drafts.filterNot { it.roleId == roleId } }
                is AdminResult.Failed -> if (result.failure.reloadList) {
                    reloadNow()
                    loadAccess()
                }
            }
        }
    }

    fun dismissFailure() = adminBusy.clearFailure()

    private fun updateForm(change: (NewChannelForm) -> NewChannelForm) = _state.update { state ->
        state.form?.let { state.copy(form = change(it)) } ?: state
    }

    private fun updateDrafts(change: (List<ChannelEntryDraft>) -> List<ChannelEntryDraft>) = _state.update { state ->
        val ready = state.access?.load as? ChannelAccessLoad.Ready ?: return@update state
        state.updateAccess { it.copy(load = ready.copy(drafts = change(ready.drafts))) }
    }

    private fun ChannelsState.updateAccess(change: (ChannelAccessState) -> ChannelAccessState): ChannelsState =
        access?.let { copy(access = change(it)) } ?: this

    private val AdminRolesLoad.needsLoad: Boolean get() = this == AdminRolesLoad.Idle || this == AdminRolesLoad.Failed
}

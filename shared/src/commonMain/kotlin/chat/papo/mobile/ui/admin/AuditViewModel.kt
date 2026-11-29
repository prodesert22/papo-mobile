package chat.papo.mobile.ui.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.AdminFailure
import chat.papo.mobile.admin.AuditFilter
import chat.papo.mobile.admin.AuditList
import chat.papo.mobile.admin.AuditPhase
import chat.papo.mobile.admin.adminFailure
import chat.papo.mobile.admin.auditError
import chat.papo.mobile.admin.auditFirstPage
import chat.papo.mobile.admin.refreshPermissions
import chat.papo.mobile.admin.toQuery
import chat.papo.mobile.admin.withNextPage
import chat.papo.mobile.data.api.AuditLogPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone

data class AuditState(
    /** Os filtros em vigor: são os da lista que a tela mostra. */
    val filter: AuditFilter = AuditFilter(),
    val list: AuditList = AuditList(),
    /** Os filtros que a janela de filtros está montando; nulo com a janela fechada. */
    val draft: AuditFilter? = null,
)

/**
 * A aba Auditoria da conta de [session]: o registro do servidor, do mais novo ao mais antigo, lido de 100 em 100. É só leitura:
 * não há mudança aqui, então nada é "incerto". A primeira página sai ao abrir e de novo a cada filtro aplicado ou pedido de
 * atualização; as seguintes saem quando a tela chega ao fim da lista ([loadMore]), nunca sozinhas em intervalo. Uma falha (um
 * 429 também) não é repetida sozinha: a tela oferece "Tentar de novo".
 *
 * Só uma leitura corre por vez e ela pertence a esta tela ([job]): pedir outra primeira página cancela a anterior, e a resposta
 * de uma leitura cancelada nunca chega à lista.
 */
class AuditViewModel(
    private val session: AccountSession,
    /** Os dias dos filtros de data são deste fuso. */
    private val zone: TimeZone = TimeZone.currentSystemDefault(),
) : ViewModel() {
    private val _state = MutableStateFlow(AuditState())
    val state: StateFlow<AuditState> = _state.asStateFlow()

    private var job: Job? = null

    init {
        refresh()
    }

    /** Lê a primeira página de novo, com os filtros em vigor, e troca a lista inteira por ela. */
    fun refresh() = start(first = true)

    /** Lê a página seguinte, se há uma e nenhuma leitura corre. A falha mantém a lista e deixa "Tentar de novo" ([retry]). */
    fun loadMore() {
        if (!_state.value.list.canLoadMore) return
        start(first = false)
    }

    /** Repete a leitura que falhou: a primeira página, ou a seguinte. */
    fun retry() = when (_state.value.list.phase) {
        AuditPhase.MoreFailed -> loadMore()
        AuditPhase.Failed -> refresh()
        else -> Unit
    }

    private fun start(first: Boolean) {
        val before = _state.value
        val cursor = if (first) null else before.list.cursor ?: return
        job?.cancel()
        _state.update {
            it.copy(list = if (first) AuditList(phase = AuditPhase.Loading) else it.list.copy(phase = AuditPhase.LoadingMore, error = null))
        }
        val query = before.filter.toQuery(zone, cursor)
        job = viewModelScope.launch {
            val page = try {
                session.admin.auditLogs(query)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(first, adminFailure(e))
                return@launch
            }
            succeed(first, page)
        }
    }

    private fun succeed(first: Boolean, page: AuditLogPage) = _state.update { state ->
        state.copy(list = if (first) auditFirstPage(page) else state.list.withNextPage(page))
    }

    private fun fail(first: Boolean, failure: AdminFailure) {
        // Depois de um 403 a conta pode ter perdido a permissão: relê as permissões, e a aba some se for o caso.
        if (failure.refreshPermissions) session.chat.requestRefresh()
        val error = auditError(failure)
        _state.update { state ->
            state.copy(list = state.list.copy(phase = if (first) AuditPhase.Failed else AuditPhase.MoreFailed, error = error))
        }
    }

    // Filtros

    /** Abre a janela de filtros, começando dos que estão em vigor. */
    fun openFilters() = _state.update { it.copy(draft = it.filter) }

    fun closeFilters() = _state.update { it.copy(draft = null) }

    fun editFilters(change: (AuditFilter) -> AuditFilter) = _state.update { state -> state.draft?.let { state.copy(draft = change(it)) } ?: state }

    /** Põe os filtros da janela em vigor e lê a lista de novo. Com o primeiro dia depois do último, não faz nada. */
    fun applyFilters() {
        val draft = _state.value.draft ?: return
        if (draft.rangeInverted) return
        _state.update { it.copy(filter = draft, draft = null) }
        refresh()
    }

    /** Tira todos os filtros e lê a lista de novo. */
    fun clearFilters() {
        _state.update { it.copy(filter = AuditFilter(), draft = null) }
        refresh()
    }
}

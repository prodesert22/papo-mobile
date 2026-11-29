package chat.papo.mobile.admin

import chat.papo.mobile.account.AccountSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Uma mudança de administração por vez em cada tela: enquanto uma está no ar as outras são ignoradas, porque repetir ou
 * empilhar mudanças sem saber o que a primeira fez é como se perde o estado (regra 15: nada é reenviado sozinho). Cada tela
 * (ou ViewModel) tem o seu; ele não guarda recurso nenhum.
 *
 * [onFailure] roda a cada falha, antes de [run] devolvê-la, para o que vale em toda tela (reler as permissões depois de um 403,
 * ver [adminBusyFor]). Recarregar a lista afetada ([reloadList]) é de cada tela.
 */
class AdminBusy(private val onFailure: (AdminFailure) -> Unit = {}) {
    private val _busy = MutableStateFlow(false)

    /** Há uma mudança no ar: os botões esperam. */
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _failure = MutableStateFlow<AdminFailure?>(null)

    /** Por que a última mudança não valeu; sai quando a próxima começa ou em [clearFailure]. */
    val failure: StateFlow<AdminFailure?> = _failure.asStateFlow()

    fun clearFailure() {
        _failure.value = null
    }

    /**
     * Roda [block], uma mudança (ver [runAdmin] para [badRequest]). Devolve null, sem rodar nada, se outra já está no ar.
     * O cancelamento é repassado e deixa de ocupar a vez.
     */
    suspend fun <T> run(badRequest: AdminFailure? = null, block: suspend () -> T): AdminResult<T>? {
        if (!_busy.compareAndSet(expect = false, update = true)) return null
        _failure.value = null
        try {
            val result = runAdmin(badRequest, block)
            if (result is AdminResult.Failed) {
                _failure.value = result.failure
                onFailure(result.failure)
            }
            return result
        } finally {
            _busy.value = false
        }
    }
}

/** O [AdminBusy] de uma tela da conta [session]: depois de um 403 pede a releitura das permissões (no máximo uma a cada poucos segundos). */
fun adminBusyFor(session: AccountSession): AdminBusy = AdminBusy { if (it.refreshPermissions) session.chat.requestRefresh() }

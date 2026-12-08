package chat.papo.mobile.platform

import chat.papo.mobile.AppGraph
import chat.papo.mobile.core.ProjectRepository
import chat.papo.mobile.update.UpdateOutcome
import chat.papo.mobile.update.UpdateState
import kotlinx.coroutines.flow.StateFlow

/**
 * O aviso de versão nova do Android (`UpdateCheck`) no iOS. A Apple não deixa um app instalar outra versão de si mesmo, então
 * o iOS não baixa nada: só avisa e abre a página da release, onde está o `.ipa` para o instalador de sideload.
 */
object IosUpdates {
    fun state(graph: AppGraph): StateFlow<UpdateState> = graph.updates.state

    fun checkNow(graph: AppGraph) {
        graph.updates.checkNow()
    }

    fun setEnabled(graph: AppGraph, enabled: Boolean) = graph.updates.setEnabled(enabled)

    fun dismiss(graph: AppGraph) = graph.updates.dismiss()

    /** Ao abrir o app: a mesma verificação limitada do Android (no máximo uma por hora). */
    fun onOpened(graph: AppGraph) {
        graph.updates.onOpened()
    }

    fun onForeground(graph: AppGraph) {
        graph.updates.onForeground()
    }

    /** A página da release [version] no GitHub. */
    fun releasePage(version: String): String = "${ProjectRepository.RELEASES_URL}/tag/v$version"

    /** 0 nova versão, 1 em dia, 2 falhou, -1 nada ainda. */
    fun outcome(state: UpdateState): Int = when (state.outcome) {
        UpdateOutcome.Newer -> 0
        UpdateOutcome.UpToDate -> 1
        UpdateOutcome.Failed -> 2
        null -> -1
    }
}

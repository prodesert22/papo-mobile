package chat.papo.mobile.platform

import chat.papo.mobile.AppGraph
import chat.papo.mobile.AppSession
import chat.papo.mobile.core.ProjectRepository
import chat.papo.mobile.security.LockState
import chat.papo.mobile.update.UpdateNotes
import chat.papo.mobile.update.UpdateOutcome
import chat.papo.mobile.update.UpdateReminder
import chat.papo.mobile.update.UpdateState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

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

    /**
     * As notas curtas de [language] (`pt`, `en` ou `es`) no conteúdo do `update-notes.json` que a compilação pôs no pacote do app
     * (o arquivo de `update-notes/` da versão); vazio se o texto não se lê ou a versão não tem notas. São texto puro (regra 6).
     */
    fun installedNotes(json: String, language: String): List<String> = UpdateNotes.parse(json)?.inLanguage(language).orEmpty()

    /** As escolhas de "Lembrar de atualizar", na ordem da tela do Android. */
    fun reminders(): List<UpdateReminder> = UpdateReminder.entries

    /** Passa a valer [reminder]: conta do último lembrete e vale na próxima vez que o app abrir ou voltar para a tela. */
    fun setReminder(graph: AppGraph, reminder: UpdateReminder) = graph.updates.setReminder(reminder)

    /** A pessoa viu a versão nova (abriu "Atualizações"): tira o ponto do ícone de configurações. */
    fun markSeen(graph: AppGraph) = graph.updates.markSeen()

    /** O popup de [version] abriu: ele só abre de novo na hora de lembrar. */
    fun markPrompted(graph: AppGraph, version: String) = graph.updates.markPrompted(version)

    /**
     * A versão cujo popup abre agora, ou nulo: há uma a lembrar ([UpdateState.toPrompt]), o app está destravado e não há chamada
     * (como `canPrompt` e `inCall` do `UpdatePopup` do Android). Muda a cada mudança de uma dessas coisas.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun promptVersion(graph: AppGraph): Flow<String?> =
        graph.lock.state.flatMapLatest<LockState, String?> { lock ->
            val session = (lock as? LockState.Unlocked)?.session as? AppSession ?: return@flatMapLatest flowOf(null)
            combine(graph.updates.state, session.busy) { update, busy -> updatePromptVersion(update, unlocked = true, inCall = busy) }
        }.distinctUntilChanged()
}

/** A versão cujo popup abre, ou nulo; o popup nunca abre com o app trancado nem durante uma chamada. */
internal fun updatePromptVersion(state: UpdateState, unlocked: Boolean, inCall: Boolean): String? =
    if (unlocked && !inCall) state.toPrompt?.version else null

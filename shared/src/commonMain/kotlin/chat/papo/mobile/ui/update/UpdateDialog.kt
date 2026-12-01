package chat.papo.mobile.ui.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.action_cancel
import chat.papo.mobile.resources.action_close
import chat.papo.mobile.resources.action_retry
import chat.papo.mobile.resources.update_confirming
import chat.papo.mobile.resources.update_downloading
import chat.papo.mobile.resources.update_hint
import chat.papo.mobile.resources.update_in_call
import chat.papo.mobile.resources.update_install
import chat.papo.mobile.resources.update_later
import chat.papo.mobile.resources.update_loading
import chat.papo.mobile.resources.update_notes_language
import chat.papo.mobile.resources.update_notes_title
import chat.papo.mobile.resources.update_now
import chat.papo.mobile.resources.update_problem_blocked
import chat.papo.mobile.resources.update_problem_cancelled
import chat.papo.mobile.resources.update_problem_corrupted
import chat.papo.mobile.resources.update_problem_developer
import chat.papo.mobile.resources.update_problem_incompatible
import chat.papo.mobile.resources.update_problem_network
import chat.papo.mobile.resources.update_problem_rejected
import chat.papo.mobile.resources.update_problem_storage
import chat.papo.mobile.resources.update_problem_unavailable
import chat.papo.mobile.resources.update_problem_untrusted
import chat.papo.mobile.resources.update_ready
import chat.papo.mobile.resources.update_title
import chat.papo.mobile.resources.update_versions
import chat.papo.mobile.ui.components.formatBytes
import chat.papo.mobile.update.AppUpdater
import chat.papo.mobile.update.UpdateCheck
import chat.papo.mobile.update.UpdateNotes
import chat.papo.mobile.update.UpdateProblem
import chat.papo.mobile.update.UpdateStage
import chat.papo.mobile.update.UpdaterState
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * O popup da versão nova. Abre sozinho quando é hora de lembrar dela (`UpdateReminder`), já com as notas conferidas, se [canPrompt] deixa (a tela
 * principal, sem outra coisa por cima) e não há chamada ([inCall]); a faixa e as telas Sobre e Atualizações o reabrem. [shown] o esconde na
 * janela flutuante, sem fechá-lo.
 */
@Composable
internal fun UpdatePopup(
    updates: UpdateCheck,
    updater: AppUpdater,
    installedVersion: String,
    inCall: Boolean,
    canPrompt: Boolean,
    shown: Boolean,
) {
    val check by updates.state.collectAsStateWithLifecycle()
    val state by updater.state.collectAsStateWithLifecycle()

    val waiting = check.toPrompt?.version
    LaunchedEffect(waiting) { if (waiting != null) updater.prepare(waiting) }
    val prompt = waiting?.takeIf { canPrompt && !inCall && !state.open && state.offer?.version == it }
    LaunchedEffect(prompt) { if (prompt != null) updater.open(prompt) }

    if (!state.open || !shown) return
    // Com as notas na tela a pessoa já foi lembrada, tenha o popup aberto sozinho ou não. Também se a hora de lembrar chegou com
    // ele aberto (o app voltou do segundo plano): senão ele reabriria assim que fosse fechado.
    val seen = state.offer?.version
    LaunchedEffect(seen, waiting) { if (seen != null) updates.markPrompted(seen) }
    UpdateDialog(
        state = state,
        installedVersion = installedVersion,
        inCall = inCall,
        onUpdate = updater::start,
        onInstall = updater::install,
        onRetry = updater::retry,
        onCancel = updater::cancel,
        onDismiss = updater::dismiss,
    )
}

@Composable
private fun UpdateDialog(
    state: UpdaterState,
    installedVersion: String,
    inCall: Boolean,
    onUpdate: () -> Unit,
    onInstall: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) {
    val stage = state.stage
    val offer = state.offer
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.update_title, state.version.orEmpty())) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (offer != null) {
                    Text(stringResource(Res.string.update_versions, installedVersion, formatBytes(offer.apk.size)))
                    Column(
                        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            stringResource(Res.string.update_notes_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.semantics { heading() },
                        )
                        UpdateNotesList(offer.notes)
                    }
                }
                StageText(stage)
                if (inCall && offer != null) Status(stringResource(Res.string.update_in_call))
            }
        },
        confirmButton = {
            when (stage) {
                UpdateStage.Offered -> TextButton(onClick = onUpdate, enabled = !inCall) { Text(stringResource(Res.string.update_now)) }
                UpdateStage.Ready, UpdateStage.Confirming ->
                    TextButton(onClick = onInstall, enabled = !inCall) { Text(stringResource(Res.string.update_install)) }
                // Sem a oferta, tentar de novo só busca as notas, e a chamada não atrapalha.
                is UpdateStage.Failed -> if (stage.problem.canRetry) {
                    TextButton(onClick = onRetry, enabled = !inCall || offer == null) { Text(stringResource(Res.string.action_retry)) }
                }
                UpdateStage.Loading, is UpdateStage.Downloading -> {}
            }
        },
        dismissButton = {
            when (stage) {
                is UpdateStage.Downloading -> TextButton(onClick = onCancel) { Text(stringResource(Res.string.action_cancel)) }
                UpdateStage.Loading, is UpdateStage.Failed -> TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_close)) }
                else -> TextButton(onClick = onDismiss) { Text(stringResource(Res.string.update_later)) }
            }
        },
    )
}

/** As notas no idioma da interface, como texto puro: nada do que está nelas vira link ou formatação (regra 6). */
@Composable
internal fun UpdateNotesList(notes: UpdateNotes) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (note in notes.inLanguage(stringResource(Res.string.update_notes_language))) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("•")
                Text(note)
            }
        }
    }
}

/** O que acontece agora: abaixo das notas, no popup, ou no lugar delas enquanto não chegam. */
@Composable
internal fun StageText(stage: UpdateStage) {
    when (stage) {
        UpdateStage.Loading -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(stringResource(Res.string.update_loading))
        }
        UpdateStage.Offered -> Text(stringResource(Res.string.update_hint), style = MaterialTheme.typography.bodySmall)
        is UpdateStage.Downloading -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Sem região viva: o leitor de tela anunciaria cada porcento. A barra já diz o progresso a quem a foca.
            Text(stringResource(Res.string.update_downloading, stage.percent))
            LinearProgressIndicator(progress = { stage.percent / 100f }, modifier = Modifier.fillMaxWidth())
        }
        UpdateStage.Ready -> Status(stringResource(Res.string.update_ready))
        UpdateStage.Confirming -> Status(stringResource(Res.string.update_confirming))
        is UpdateStage.Failed -> Status(stringResource(problemText(stage.problem)), MaterialTheme.colorScheme.error)
    }
}

/** Um aviso que o leitor de tela anuncia quando aparece. */
@Composable
private fun Status(text: String, color: Color = Color.Unspecified) {
    Text(text, color = color, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

private fun problemText(problem: UpdateProblem): StringResource = when (problem) {
    UpdateProblem.Network -> Res.string.update_problem_network
    UpdateProblem.Unavailable -> Res.string.update_problem_unavailable
    UpdateProblem.Untrusted -> Res.string.update_problem_untrusted
    UpdateProblem.Corrupted -> Res.string.update_problem_corrupted
    UpdateProblem.Storage -> Res.string.update_problem_storage
    UpdateProblem.Cancelled -> Res.string.update_problem_cancelled
    UpdateProblem.Blocked -> Res.string.update_problem_blocked
    UpdateProblem.DeveloperVerification -> Res.string.update_problem_developer
    UpdateProblem.Incompatible -> Res.string.update_problem_incompatible
    UpdateProblem.Rejected -> Res.string.update_problem_rejected
}

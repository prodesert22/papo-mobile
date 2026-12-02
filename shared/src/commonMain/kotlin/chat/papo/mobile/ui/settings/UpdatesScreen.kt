package chat.papo.mobile.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.about_section_update
import chat.papo.mobile.resources.about_update_check_now
import chat.papo.mobile.resources.about_update_checking
import chat.papo.mobile.resources.about_update_current
import chat.papo.mobile.resources.about_update_failed
import chat.papo.mobile.resources.about_update_source
import chat.papo.mobile.resources.action_retry
import chat.papo.mobile.resources.settings_update_check
import chat.papo.mobile.resources.settings_update_check_body
import chat.papo.mobile.resources.settings_updates
import chat.papo.mobile.resources.update_install
import chat.papo.mobile.resources.update_now
import chat.papo.mobile.resources.update_title
import chat.papo.mobile.resources.updates_installed_none
import chat.papo.mobile.resources.updates_installed_title
import chat.papo.mobile.resources.updates_reminder_body
import chat.papo.mobile.resources.updates_reminder_day
import chat.papo.mobile.resources.updates_reminder_open
import chat.papo.mobile.resources.updates_reminder_title
import chat.papo.mobile.resources.updates_reminder_version
import chat.papo.mobile.resources.updates_reminder_week
import chat.papo.mobile.ui.update.StageText
import chat.papo.mobile.ui.update.UpdateNotesList
import chat.papo.mobile.update.AppUpdater
import chat.papo.mobile.update.UpdateCheck
import chat.papo.mobile.update.UpdateNotes
import chat.papo.mobile.update.UpdateOutcome
import chat.papo.mobile.update.UpdateReminder
import chat.papo.mobile.update.UpdateStage
import chat.papo.mobile.update.UpdateState
import chat.papo.mobile.update.UpdaterState
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Como cada escolha de [UpdateReminder] aparece nas configurações. */
internal fun nameOf(reminder: UpdateReminder): StringResource = when (reminder) {
    UpdateReminder.EveryOpen -> Res.string.updates_reminder_open
    UpdateReminder.Daily -> Res.string.updates_reminder_day
    UpdateReminder.Weekly -> Res.string.updates_reminder_week
    UpdateReminder.OncePerVersion -> Res.string.updates_reminder_version
}

/**
 * Atualizações: o "Verificar agora" (com os avisos ligados), a versão nova com as notas dela e o "Atualizar" (se há uma), a
 * opção dos avisos, quando lembrar de novo e as notas da versão instalada, que vêm do próprio app e não pedem rede. Abrir a
 * tela busca as notas da versão nova, se o app ainda não as tem. [updater] é nulo onde o app não se atualiza.
 */
@Composable
fun UpdatesScreen(
    updates: UpdateCheck,
    updater: AppUpdater?,
    installedVersion: String,
    readInstalledNotes: suspend () -> UpdateNotes?,
    onBack: () -> Unit,
) {
    val state by updates.state.collectAsStateWithLifecycle()
    val offered = state.update?.version?.takeIf { state.enabled }

    // Abrir a tela é ver a versão nova: tira o ponto do ícone de configurações.
    LaunchedEffect(offered) {
        if (offered != null) {
            updates.markSeen()
            updater?.fetch(offered)
        }
    }

    SettingsDetailScaffold(stringResource(Res.string.settings_updates), onBack) {
        // A verificação vem primeiro; com os avisos desligados o app não pergunta nada ao GitHub.
        if (state.enabled) {
            SettingsSectionTitle(stringResource(Res.string.about_section_update))
            UpdateCheckStatus(state, onCheckNow = updates::checkNow)
        }

        if (offered != null && updater != null) NewVersion(offered, updater)

        SettingsSwitchRow(
            title = stringResource(Res.string.settings_update_check),
            body = stringResource(Res.string.settings_update_check_body),
            checked = state.enabled,
            enabled = true,
            onChange = updates::setEnabled,
        )

        SettingsSectionTitle(stringResource(Res.string.updates_reminder_title))
        Text(
            stringResource(Res.string.updates_reminder_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = SettingsPadding),
        )
        for (reminder in UpdateReminder.entries) {
            SettingsChoiceRow(
                selected = reminder == state.reminder,
                title = stringResource(nameOf(reminder)),
                enabled = state.enabled,
                onClick = { updates.setReminder(reminder) },
            )
        }

        InstalledNotes(installedVersion, readInstalledNotes)
        Spacer(Modifier.height(16.dp))
    }
}

/** O resultado da última consulta, anunciado pelo leitor de tela quando aparece, e o "Verificar agora". */
@Composable
private fun UpdateCheckStatus(state: UpdateState, onCheckNow: () -> Unit) {
    val status = when {
        state.checking -> Res.string.about_update_checking
        state.outcome == UpdateOutcome.UpToDate -> Res.string.about_update_current
        state.outcome == UpdateOutcome.Failed -> Res.string.about_update_failed
        else -> null
    }
    if (status != null) {
        Text(
            stringResource(status),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = SettingsPadding).padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    Text(
        stringResource(Res.string.about_update_source),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = SettingsPadding, vertical = 4.dp),
    )
    TextButton(onClick = onCheckNow, enabled = !state.checking, modifier = Modifier.padding(horizontal = SettingsPadding - 12.dp)) {
        Text(stringResource(Res.string.about_update_check_now))
    }
}

/** A versão nova: as notas, depois de conferidas, e o botão que abre o popup já baixando (ou pronto para instalar). */
@Composable
private fun NewVersion(version: String, updater: AppUpdater) {
    val current by updater.state.collectAsStateWithLifecycle()
    // O atualizador ainda pode estar com outra versão: as notas dela não servem aqui.
    val state = current.takeIf { it.version == version } ?: UpdaterState(version)
    val stage = state.stage
    val offer = state.offer
    SettingsSectionTitle(stringResource(Res.string.update_title, version))
    Column(Modifier.fillMaxWidth().padding(horizontal = SettingsPadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (offer != null) {
            UpdateNotesList(offer.notes)
            val downloaded = stage == UpdateStage.Ready || stage == UpdateStage.Confirming
            Button(
                onClick = {
                    updater.open(version)
                    // Já baixada, quem instala é o botão do popup. Numa chamada nada começa, e o popup diz por quê.
                    if (!downloaded) updater.start()
                },
            ) { Text(stringResource(if (downloaded) Res.string.update_install else Res.string.update_now)) }
        } else {
            StageText(stage)
            if (stage is UpdateStage.Failed && stage.problem.canRetry) {
                TextButton(onClick = updater::retry) { Text(stringResource(Res.string.action_retry)) }
            }
        }
    }
    Spacer(Modifier.height(12.dp))
}

/** As notas da versão instalada. Nada aparece enquanto são lidas: vêm do próprio app, num instante. */
@Composable
private fun InstalledNotes(version: String, read: suspend () -> UpdateNotes?) {
    var loaded by remember { mutableStateOf(false) }
    var notes by remember { mutableStateOf<UpdateNotes?>(null) }
    LaunchedEffect(Unit) {
        notes = read()
        loaded = true
    }
    if (!loaded) return
    SettingsSectionTitle(stringResource(Res.string.updates_installed_title, version))
    Column(Modifier.fillMaxWidth().padding(horizontal = SettingsPadding)) {
        val current = notes
        if (current != null) {
            UpdateNotesList(current)
        } else {
            Text(stringResource(Res.string.updates_installed_none), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

package chat.papo.mobile.ui.admin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import chat.papo.mobile.account.AccountManager
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.account.iconBytes
import chat.papo.mobile.admin.IconEdit
import chat.papo.mobile.admin.SERVER_NAME_MAX
import chat.papo.mobile.admin.ServerNameProblem
import chat.papo.mobile.admin.ServerPasswordProblem
import chat.papo.mobile.data.api.ServerDto
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.action_retry
import chat.papo.mobile.resources.admin_server_access_title
import chat.papo.mobile.resources.admin_server_confirm_action
import chat.papo.mobile.resources.admin_server_confirm_body
import chat.papo.mobile.resources.admin_server_confirm_title
import chat.papo.mobile.resources.admin_server_icon_change
import chat.papo.mobile.resources.admin_server_icon_help
import chat.papo.mobile.resources.admin_server_icon_pick
import chat.papo.mobile.resources.admin_server_icon_preparing
import chat.papo.mobile.resources.admin_server_icon_remove
import chat.papo.mobile.resources.admin_server_icon_removing
import chat.papo.mobile.resources.admin_server_icon_undo
import chat.papo.mobile.resources.admin_server_load_failed
import chat.papo.mobile.resources.admin_server_name_empty
import chat.papo.mobile.resources.admin_server_name_help
import chat.papo.mobile.resources.admin_server_name_label
import chat.papo.mobile.resources.admin_server_name_too_long
import chat.papo.mobile.resources.admin_server_password_keep
import chat.papo.mobile.resources.admin_server_password_label
import chat.papo.mobile.resources.admin_server_password_required
import chat.papo.mobile.resources.admin_server_password_too_long
import chat.papo.mobile.resources.admin_server_public_off
import chat.papo.mobile.resources.admin_server_public_on
import chat.papo.mobile.resources.admin_server_public_title
import chat.papo.mobile.resources.admin_server_save
import chat.papo.mobile.resources.admin_server_saved
import chat.papo.mobile.resources.admin_server_sessions_warning
import chat.papo.mobile.resources.password_change_queue
import chat.papo.mobile.resources.password_rules
import chat.papo.mobile.ui.addserver.PasswordField
import chat.papo.mobile.ui.addserver.PrimaryButton
import chat.papo.mobile.ui.components.LocalIoDispatcher
import chat.papo.mobile.ui.components.LocalPlatformUi
import chat.papo.mobile.ui.components.text
import chat.papo.mobile.ui.profile.text
import chat.papo.mobile.ui.settings.ConfirmDialog
import chat.papo.mobile.ui.settings.Details
import chat.papo.mobile.ui.settings.ServerIconImage
import chat.papo.mobile.ui.settings.SettingsPadding
import chat.papo.mobile.ui.settings.SettingsSectionTitle
import chat.papo.mobile.ui.settings.SettingsSwitchRow
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * A aba [chat.papo.mobile.admin.AdminArea.Server]: nome, ícone, dono, criação e contagens do servidor, e para quem pode (dono ou
 * `manage_server`) editar o nome, o ícone e se ele é público ou fechado com senha. A lógica é do [OverviewViewModel]; aqui só se
 * desenha. [onSessionEnded] sai da administração quando a mudança encerrou as sessões, a desta conta inclusive.
 */
@Composable
internal fun OverviewTab(session: AccountSession, accounts: AccountManager, onSessionEnded: () -> Unit) {
    val reducer = LocalPlatformUi.current.imageReducer
    val io = LocalIoDispatcher.current
    // A sessão entra na chave: o que se faz numa sessão nunca passa para outra conta.
    val viewModel = viewModel(key = "admin-overview/${session.accountId}/${session.hashCode()}") {
        OverviewViewModel(
            session,
            reducer,
            onServerChanged = { accounts.applyServer(session.accountId, it) },
            endSession = { accounts.endSession(session.accountId) },
            io = io,
        )
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val failure by viewModel.failure.collectAsStateWithLifecycle()

    LaunchedEffect(state.sessionEnded) { if (state.sessionEnded) onSessionEnded() }

    // O teclado empurra a coluna: o formulário rola dentro dela e o campo em edição continua à vista.
    Column(Modifier.fillMaxSize().imePadding()) {
        AdminFailureNotice(failure, viewModel::dismissFailure)
        val server = state.server
        when {
            server != null -> Form(viewModel, state, server, busy)
            state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> LoadFailed(viewModel::load, Modifier.fillMaxWidth())
        }
    }

    if (state.confirming) {
        val queued = viewModel.queued
        val body = stringResource(Res.string.admin_server_confirm_body)
        ConfirmDialog(
            title = stringResource(Res.string.admin_server_confirm_title),
            body = if (queued > 0) body + "\n\n" + pluralStringResource(Res.plurals.password_change_queue, queued, queued) else body,
            confirm = stringResource(Res.string.admin_server_confirm_action),
            onDismiss = viewModel::cancelSave,
            onConfirm = viewModel::confirmSave,
        )
    }
}

@Composable
private fun LoadFailed(onRetry: () -> Unit, modifier: Modifier) {
    Row(modifier.padding(horizontal = SettingsPadding), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(Res.string.admin_server_load_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRetry) { Text(stringResource(Res.string.action_retry)) }
    }
}

@Composable
private fun Form(viewModel: OverviewViewModel, state: OverviewState, server: ServerDto, busy: Boolean) {
    val enabled = !busy && !state.loading
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (state.loadFailed) LoadFailed(viewModel::load, Modifier.fillMaxWidth())
        IconEditor(viewModel, state, server, enabled)
        NameField(viewModel, state, enabled)
        Details(server, showVisibility = false)
        AccessEditor(viewModel, state, server, enabled)

        val patch = state.patch
        Column(Modifier.padding(horizontal = SettingsPadding, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (patch?.endsSessions == true) {
                Text(stringResource(Res.string.admin_server_sessions_warning), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
            PrimaryButton(stringResource(Res.string.admin_server_save), busy = busy, enabled = state.canSave, onClick = viewModel::save)
            if (state.saved) {
                Text(
                    stringResource(Res.string.admin_server_saved),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
    }
}

/** O ícone como ficará, com os botões de trocar, remover e desfazer, e o motivo de uma imagem recusada. */
@Composable
private fun IconEditor(viewModel: OverviewViewModel, state: OverviewState, server: ServerDto, enabled: Boolean) {
    val pickImage = LocalPlatformUi.current.rememberImagePicker(viewModel::pick)
    val icon = state.draft.icon
    val current = remember(server) { server.iconBytes() }
    Column(Modifier.fillMaxWidth().padding(horizontal = SettingsPadding, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            val shown = when (icon) {
                IconEdit.Keep -> current
                IconEdit.Remove -> null
                is IconEdit.Replace -> icon.image.bytes
            }
            ServerIconImage(shown, state.draft.name.ifBlank { server.name }, MaterialTheme.colorScheme.primary)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // "Escolher" quando não há imagem à vista (o servidor não tem ícone, ou ele será removido); senão "Trocar".
                val hasImage = shown != null
                OutlinedButton(onClick = pickImage, enabled = enabled && !state.preparing) {
                    Text(stringResource(if (hasImage) Res.string.admin_server_icon_change else Res.string.admin_server_icon_pick))
                }
                when {
                    icon != IconEdit.Keep -> TextButton(onClick = viewModel::keepIcon, enabled = enabled) { Text(stringResource(Res.string.admin_server_icon_undo)) }
                    current != null -> TextButton(onClick = viewModel::removeIcon, enabled = enabled) { Text(stringResource(Res.string.admin_server_icon_remove)) }
                }
            }
        }
        val note = when {
            state.preparing -> Res.string.admin_server_icon_preparing
            icon == IconEdit.Remove -> Res.string.admin_server_icon_removing
            else -> Res.string.admin_server_icon_help
        }
        Text(stringResource(note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        state.refusal?.let { Text(it.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun NameField(viewModel: OverviewViewModel, state: OverviewState, enabled: Boolean) {
    val problem = state.problems?.name
    OutlinedTextField(
        value = state.draft.name,
        onValueChange = viewModel::setName,
        label = { Text(stringResource(Res.string.admin_server_name_label)) },
        supportingText = {
            Text(
                when (problem) {
                    ServerNameProblem.Empty -> stringResource(Res.string.admin_server_name_empty)
                    ServerNameProblem.TooLong -> stringResource(Res.string.admin_server_name_too_long, SERVER_NAME_MAX)
                    null -> stringResource(Res.string.admin_server_name_help, SERVER_NAME_MAX)
                },
            )
        },
        isError = problem != null,
        singleLine = true,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsPadding),
    )
    Spacer(Modifier.height(8.dp))
}

/** Público ou fechado e, fechado, a senha: quem passa de um para o outro, ou troca a senha, encerra todas as sessões. */
@Composable
private fun AccessEditor(viewModel: OverviewViewModel, state: OverviewState, server: ServerDto, enabled: Boolean) {
    val draft = state.draft
    SettingsSectionTitle(stringResource(Res.string.admin_server_access_title))
    SettingsSwitchRow(
        title = stringResource(Res.string.admin_server_public_title),
        body = stringResource(if (draft.public) Res.string.admin_server_public_on else Res.string.admin_server_public_off),
        checked = draft.public,
        enabled = enabled,
        onChange = viewModel::setPublic,
    )
    if (draft.public) return
    val problem = state.problems?.password
    // Vazia, a senha só é um erro de verdade quando o servidor era público; num fechado, vazia é "manter a atual".
    val error = when (problem) {
        ServerPasswordProblem.TooLong -> stringResource(Res.string.admin_server_password_too_long)
        is ServerPasswordProblem.Weak -> problem.problems.map { it.text() }.joinToString(" ")
        ServerPasswordProblem.Required, null -> null
    }
    val hint = when {
        problem == ServerPasswordProblem.Required -> stringResource(Res.string.admin_server_password_required)
        !server.public && draft.password.isEmpty() -> stringResource(Res.string.admin_server_password_keep)
        else -> stringResource(Res.string.password_rules)
    }
    Column(Modifier.padding(horizontal = SettingsPadding, vertical = 8.dp)) {
        PasswordField(
            value = draft.password,
            onValueChange = viewModel::setPassword,
            label = stringResource(Res.string.admin_server_password_label),
            enabled = enabled,
            error = error,
            hint = hint,
        )
    }
}

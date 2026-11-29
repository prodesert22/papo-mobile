package chat.papo.mobile.ui.admin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.admin.AUDIT_ACTIONS
import chat.papo.mobile.admin.AUDIT_ENTITY_TYPES
import chat.papo.mobile.admin.AuditError
import chat.papo.mobile.admin.AuditFilter
import chat.papo.mobile.admin.AuditPhase
import chat.papo.mobile.admin.pickedDate
import chat.papo.mobile.admin.toPickerMillis
import chat.papo.mobile.chat.User
import chat.papo.mobile.core.formatDate
import chat.papo.mobile.core.formatDateTime
import chat.papo.mobile.core.parseInstant
import chat.papo.mobile.data.api.AuditLogEntryDto
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.action_apply
import chat.papo.mobile.resources.action_cancel
import chat.papo.mobile.resources.action_retry
import chat.papo.mobile.resources.admin_error_forbidden
import chat.papo.mobile.resources.admin_error_rate_limited
import chat.papo.mobile.resources.audit_actor_unknown
import chat.papo.mobile.resources.audit_empty
import chat.papo.mobile.resources.audit_empty_filtered
import chat.papo.mobile.resources.audit_filter_action
import chat.papo.mobile.resources.audit_filter_action_help
import chat.papo.mobile.resources.audit_filter_action_list
import chat.papo.mobile.resources.audit_filter_actor
import chat.papo.mobile.resources.audit_filter_actor_any
import chat.papo.mobile.resources.audit_filter_clear_all
import chat.papo.mobile.resources.audit_filter_date_any
import chat.papo.mobile.resources.audit_filter_date_clear
import chat.papo.mobile.resources.audit_filter_entity
import chat.papo.mobile.resources.audit_filter_range_inverted
import chat.papo.mobile.resources.audit_filter_since
import chat.papo.mobile.resources.audit_filter_title
import chat.papo.mobile.resources.audit_filter_until
import chat.papo.mobile.resources.audit_filters
import chat.papo.mobile.resources.audit_filters_count
import chat.papo.mobile.resources.audit_load_failed
import chat.papo.mobile.resources.audit_more_failed
import chat.papo.mobile.resources.audit_refresh
import chat.papo.mobile.resources.audit_target_unknown
import chat.papo.mobile.resources.mutation_unauthorized
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import org.jetbrains.compose.resources.stringResource

/**
 * A aba [chat.papo.mobile.admin.AdminArea.Audit]: o registro do servidor, do mais novo ao mais antigo, com filtros e a página
 * seguinte lida quando a lista chega ao fim. É só leitura. A lógica é do [AuditViewModel]; aqui só se desenha. Tudo que o
 * servidor manda (nomes, arquivos, ações) vai como texto puro.
 */
@Composable
internal fun AuditTab(session: AccountSession) {
    // A sessão entra na chave: o que se faz numa sessão nunca passa para outra conta.
    val viewModel = viewModel(key = "admin-audit/${session.accountId}/${session.hashCode()}") { AuditViewModel(session) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val users by session.chat.users.collectAsStateWithLifecycle()
    val list = state.list
    val loading = list.phase == AuditPhase.Loading

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalButton(onClick = viewModel::openFilters) {
                Icon(Icons.Filled.FilterList, contentDescription = null)
                Text(
                    if (state.filter.activeCount == 0) stringResource(Res.string.audit_filters) else stringResource(Res.string.audit_filters_count, state.filter.activeCount),
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            Box(Modifier.weight(1f))
            IconButton(onClick = viewModel::refresh, enabled = !loading) {
                Icon(Icons.Filled.Refresh, contentDescription = stringResource(Res.string.audit_refresh))
            }
        }
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            list.phase == AuditPhase.Failed -> FailureRow(list.error, stringResource(Res.string.audit_load_failed), viewModel::retry)
            list.entries.isEmpty() -> EmptyAudit(filtered = state.filter.activeCount > 0)
            else -> LazyColumn(Modifier.fillMaxSize()) {
                items(list.entries, key = { it.id }, contentType = { "entry" }) { entry -> AuditRow(entry, users) }
                if (list.hasMore) {
                    item(key = "more", contentType = "more") {
                        if (list.phase == AuditPhase.MoreFailed) {
                            FailureRow(list.error, stringResource(Res.string.audit_more_failed), viewModel::retry)
                        } else {
                            // Este item só existe na tela quando a lista chegou ao fim: é o que pede a página seguinte.
                            LaunchedEffect(list.cursor) { viewModel.loadMore() }
                            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp)) }
                        }
                    }
                }
            }
        }
    }

    state.draft?.let { draft -> AuditFilterDialog(viewModel, draft, users) }
}

@Composable
private fun EmptyAudit(filtered: Boolean) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            stringResource(if (filtered) Res.string.audit_empty_filtered else Res.string.audit_empty),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Por que a leitura falhou, no texto que cabe a [error], e "Tentar de novo". Nada é repetido sozinho. */
@Composable
private fun FailureRow(error: AuditError?, fallback: String, onRetry: () -> Unit) {
    val text = when (error) {
        AuditError.RateLimited -> stringResource(Res.string.admin_error_rate_limited)
        AuditError.Forbidden -> stringResource(Res.string.admin_error_forbidden)
        AuditError.SessionEnded -> stringResource(Res.string.mutation_unauthorized)
        AuditError.Other, null -> fallback
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        TextButton(onClick = onRetry) { Text(stringResource(Res.string.action_retry)) }
    }
}

/** Uma linha do registro: a frase da ação e, embaixo, a hora no fuso do aparelho. */
@Composable
private fun AuditRow(entry: AuditLogEntryDto, users: Map<String, User>) {
    val actor = entry.actorUsername.ifBlank { stringResource(Res.string.audit_actor_unknown) }
    val target = entry.targetUserId?.let { users[it]?.displayName } ?: stringResource(Res.string.audit_target_unknown)
    val sentence = remember(entry, actor, target) { auditSentence(entry, actor, target) }
    val time = remember(entry.createdAt) { parseInstant(entry.createdAt)?.formatDateTime().orEmpty() }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(stringResource(sentence.res, *sentence.args.toTypedArray()), style = MaterialTheme.typography.bodyLarge, maxLines = 4, overflow = TextOverflow.Ellipsis)
        if (time.isNotEmpty()) Text(time, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AuditFilterDialog(viewModel: AuditViewModel, draft: AuditFilter, users: Map<String, User>) {
    val sortedUsers = remember(users) { users.values.sortedBy { it.displayName.lowercase() } }
    // O formulário é alto: a janela não se ajusta sozinha ao teclado, então o diálogo recua com ele para os botões ficarem ao
    // alcance (o conteúdo rola por dentro).
    AlertDialog(
        onDismissRequest = viewModel::closeFilters,
        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
        properties = DialogProperties(decorFitsSystemWindows = false),
        title = { Text(stringResource(Res.string.audit_filter_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionField(draft.action) { value -> viewModel.editFilters { it.copy(action = value) } }
                Text(stringResource(Res.string.audit_filter_actor), style = MaterialTheme.typography.labelMedium)
                ActorMenu(draft.actorId, sortedUsers) { id -> viewModel.editFilters { it.copy(actorId = id) } }
                Text(stringResource(Res.string.audit_filter_entity), style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AUDIT_ENTITY_TYPES.forEach { type ->
                        FilterChip(
                            selected = draft.entityType == type,
                            onClick = { viewModel.editFilters { it.copy(entityType = if (it.entityType == type) null else type) } },
                            label = { Text(auditEntityRes(type)?.let { stringResource(it) } ?: type) },
                        )
                    }
                }
                DateField(stringResource(Res.string.audit_filter_since), draft.since) { date -> viewModel.editFilters { it.copy(since = date) } }
                DateField(stringResource(Res.string.audit_filter_until), draft.until) { date -> viewModel.editFilters { it.copy(until = date) } }
                if (draft.rangeInverted) {
                    Text(stringResource(Res.string.audit_filter_range_inverted), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = viewModel::clearFilters) { Text(stringResource(Res.string.audit_filter_clear_all)) }
            }
        },
        confirmButton = { TextButton(onClick = viewModel::applyFilters, enabled = !draft.rangeInverted) { Text(stringResource(Res.string.action_apply)) } },
        dismissButton = { TextButton(onClick = viewModel::closeFilters) { Text(stringResource(Res.string.action_cancel)) } },
    )
}

/** O campo da ação: texto livre (um servidor mais novo pode gravar ações que o app não conhece) com a lista das conhecidas. */
@Composable
private fun ActionField(value: String, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            label = { Text(stringResource(Res.string.audit_filter_action)) },
            supportingText = { Text(stringResource(Res.string.audit_filter_action_help)) },
            singleLine = true,
            trailingIcon = {
                IconButton(onClick = { open = true }) {
                    Icon(Icons.Filled.ArrowDropDown, contentDescription = stringResource(Res.string.audit_filter_action_list))
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            AUDIT_ACTIONS.forEach { action ->
                DropdownMenuItem(
                    text = { Text(action, fontFamily = FontFamily.Monospace) },
                    onClick = {
                        onChange(action)
                        open = false
                    },
                )
            }
        }
    }
}

/** Quem fez: qualquer pessoa, ou uma da lista de usuários do servidor. */
@Composable
private fun ActorMenu(selectedId: String?, users: List<User>, onSelect: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val selected = users.firstOrNull { it.id == selectedId }
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text(selected?.displayName ?: stringResource(Res.string.audit_filter_actor_any), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.audit_filter_actor_any)) },
                onClick = {
                    onSelect(null)
                    open = false
                },
            )
            users.forEach { user ->
                DropdownMenuItem(
                    text = { Text(user.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = {
                        onSelect(user.id)
                        open = false
                    },
                )
            }
        }
    }
}

/** Um dia do filtro: o botão mostra o dia (ou "Qualquer dia") e abre o seletor de datas; "Limpar" tira o dia. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateField(label: String, date: LocalDate?, onChange: (LocalDate?) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { picking = true }, modifier = Modifier.weight(1f)) {
                Text(date?.let { it.atStartOfDayIn(TimeZone.UTC).formatDate(TimeZone.UTC) } ?: stringResource(Res.string.audit_filter_date_any))
            }
            if (date != null) TextButton(onClick = { onChange(null) }) { Text(stringResource(Res.string.audit_filter_date_clear)) }
        }
    }
    if (picking) {
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = date?.toPickerMillis())
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { onChange(pickedDate(it)) }
                        picking = false
                    },
                ) { Text(stringResource(Res.string.action_apply)) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(Res.string.action_cancel)) } },
        ) { DatePicker(pickerState) }
    }
}

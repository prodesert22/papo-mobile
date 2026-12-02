package chat.papo.mobile.ui.share

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import chat.papo.mobile.account.Account
import chat.papo.mobile.chat.IncomingShare
import chat.papo.mobile.chat.ShareGroup
import chat.papo.mobile.chat.ShareTarget
import chat.papo.mobile.chat.SwitchKind
import chat.papo.mobile.chat.filterShareGroups
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.action_cancel
import chat.papo.mobile.resources.channels_direct
import chat.papo.mobile.resources.channels_tab_channels
import chat.papo.mobile.resources.search_clear_text
import chat.papo.mobile.resources.share_all_servers
import chat.papo.mobile.resources.share_files
import chat.papo.mobile.resources.share_search_hint
import chat.papo.mobile.resources.share_title
import chat.papo.mobile.resources.switcher_empty
import chat.papo.mobile.resources.switcher_kind_dm
import chat.papo.mobile.resources.switcher_kind_text
import chat.papo.mobile.resources.switcher_kind_voice
import chat.papo.mobile.ui.components.AccountAvatar
import chat.papo.mobile.ui.components.accentColor
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Para onde vai o que outro aplicativo compartilhou: o resumo do que chegou, uma busca por servidor, canal ou pessoa, o filtro
 * por servidor (com mais de uma conta) e as conversas de cada conta, separadas por servidor, com os canais e as conversas
 * diretas. Tocar numa conversa leva o compartilhamento ao compositor dela ([onPick]); fechar, ou voltar, desiste dele
 * ([onCancel]). Nada é enviado aqui. [accounts] só dá o ícone e a cor de cada conta.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ShareTargetScreen(
    viewModel: ShareTargetViewModel,
    accounts: List<Account>,
    share: IncomingShare,
    onCancel: () -> Unit,
    onPick: (ShareTarget) -> Unit,
) {
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var server by rememberSaveable { mutableStateOf<String?>(null) }
    // Um servidor que deixou de ter destinos (a conta saiu) não filtra mais nada.
    val selected = server?.takeIf { id -> groups?.any { it.accountId == id } == true }
    val shown = remember(groups, query, selected) { groups?.let { filterShareGroups(it, query, selected) } }
    val byId = remember(accounts) { accounts.associateBy { it.id } }

    NavigationBackHandler(state = rememberNavigationEventState(NavigationEventInfo.None), onBackCompleted = onCancel)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.share_title)) },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(Res.string.action_cancel))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            ShareSummary(share)
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(Res.string.share_search_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(Res.string.search_clear_text))
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            val all = groups.orEmpty()
            if (all.size > 1) {
                ServerFilter(all, byId, selected, onSelect = { server = it })
            }
            when {
                // Antes da primeira leitura não se sabe se há conversas: nada de "nenhuma" piscando.
                shown == null -> Unit
                shown.isEmpty() -> Text(
                    stringResource(Res.string.switcher_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(20.dp),
                )
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                    for (group in shown) {
                        stickyHeader(key = "server/${group.accountId}") { ServerHeader(group, byId[group.accountId]) }
                        if (group.channels.isNotEmpty()) {
                            item(key = "channels/${group.accountId}") { SectionLabel(stringResource(Res.string.channels_tab_channels)) }
                            items(group.channels, key = { it.key }) { TargetRow(it, onClick = { onPick(it) }) }
                        }
                        if (group.dms.isNotEmpty()) {
                            item(key = "dms/${group.accountId}") { SectionLabel(stringResource(Res.string.channels_direct)) }
                            items(group.dms, key = { it.key }) { TargetRow(it, onClick = { onPick(it) }) }
                        }
                    }
                }
            }
        }
    }
}

/** O que está sendo compartilhado: quantos arquivos e o começo do texto, como texto (regra 6). */
@Composable
private fun ShareSummary(share: IncomingShare) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (share.hasFiles) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.AttachFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        pluralStringResource(Res.plurals.share_files, share.fileCount, share.fileCount),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            share.text?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** "Todos" e um filtro por conta, com o nome que a pessoa vê na lista de servidores. */
@Composable
private fun ServerFilter(groups: List<ShareGroup>, accounts: Map<String, Account>, selected: String?, onSelect: (String?) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        item(key = "all") {
            FilterChip(selected = selected == null, onClick = { onSelect(null) }, label = { Text(stringResource(Res.string.share_all_servers)) })
        }
        items(groups, key = { it.accountId }) { group ->
            val account = accounts[group.accountId]
            FilterChip(
                selected = selected == group.accountId,
                onClick = { onSelect(if (selected == group.accountId) null else group.accountId) },
                label = { Text(group.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                // A cor da conta, a mesma do aro do ícone dela; o ícone inteiro não cabe legível num filtro.
                leadingIcon = account?.let { { Box(Modifier.size(10.dp).background(it.accentColor(), CircleShape)) } },
            )
        }
    }
}

/** O cabeçalho de uma conta: o ícone do servidor com a cor da conta, o nome e `usuário @ servidor`. */
@Composable
private fun ServerHeader(group: ShareGroup, account: Account?) {
    Column(Modifier.fillMaxWidth()) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxWidth()) {
            Row(
                Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp).semantics { heading() },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (account != null) {
                    AccountAvatar(account, selected = false, ringBackground = MaterialTheme.colorScheme.background, size = 32.dp)
                    Spacer(Modifier.width(10.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        group.label,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        group.handle,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        HorizontalDivider()
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 2.dp).semantics { heading() },
    )
}

@Composable
private fun TargetRow(target: ShareTarget, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            when (target.kind) {
                SwitchKind.Text -> Icons.Filled.Tag
                SwitchKind.Voice -> Icons.AutoMirrored.Filled.VolumeUp
                SwitchKind.Dm -> Icons.Filled.Person
            },
            contentDescription = stringResource(
                when (target.kind) {
                    SwitchKind.Text -> Res.string.switcher_kind_text
                    SwitchKind.Voice -> Res.string.switcher_kind_voice
                    SwitchKind.Dm -> Res.string.switcher_kind_dm
                },
            ),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(target.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            target.username?.let {
                Text(
                    "@$it",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

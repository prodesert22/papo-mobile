package chat.papo.mobile.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.papo.mobile.account.Account
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.badgeText
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.account_settings
import chat.papo.mobile.resources.inbox_bell
import chat.papo.mobile.resources.inbox_bell_unread
import chat.papo.mobile.resources.profile_edit_action
import chat.papo.mobile.resources.search_title
import chat.papo.mobile.resources.switcher_title
import chat.papo.mobile.ui.components.OfflineIcon
import chat.papo.mobile.ui.components.StatusDisc
import chat.papo.mobile.ui.components.UserAvatar
import chat.papo.mobile.ui.components.rememberOffline
import chat.papo.mobile.ui.theme.LocalPapoColors
import org.jetbrains.compose.resources.stringResource

// 48 dp: o alvo de toque mínimo das diretrizes de acessibilidade.
private val HeaderButton = 48.dp

/** O selo de desconectado ao lado do nome do servidor: o ícone e a borda redonda em volta dele. */
private val OfflineBadge = 20.dp

/**
 * O topo da lista de canais: o nome do servidor (ou o apelido da conta), com a troca rápida, a busca e o menu da conta, e
 * embaixo a linha da própria pessoa, com avatar, a cor do status e o nome. Tocar na linha abre a edição do perfil.
 * [accountSession] é nulo enquanto a conta não tem sessão aberta: sem ela não há avatar nem perfil a editar, e a linha some.
 */
@Composable
fun AccountHeader(
    account: Account,
    accountSession: AccountSession?,
    onSearch: (() -> Unit)?,
    /** Abre a caixa de notificações; o sino fica na linha da própria pessoa, que só existe com a sessão aberta. */
    onInbox: () -> Unit,
    onSwitch: () -> Unit,
    onSettings: () -> Unit,
    onEditProfile: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Dois botões a menos de largura que antes e duas linhas de nome: um servidor de nome comprido não é mais cortado.
            BoxWithConstraints(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                // A primeira linha do nome (onde termina, o topo e a base), para o ícone de desconectado ir logo depois dela.
                var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
                Text(
                    account.title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { layout = it },
                )
                // Sem conexão com o servidor: o ícone vai por cima, logo depois da primeira linha e centrado na altura dela.
                // Fora da linha, ele não tira largura do nome nem o faz quebrar. Ele nunca sai da área do nome: quando a
                // linha vai até a borda, fica sobreposto às últimas letras (o fundo redondo o separa delas), longe dos botões.
                val firstLine = layout
                if (firstLine != null && rememberOffline(accountSession) && !account.sessionExpired) {
                    val density = LocalDensity.current
                    val end = with(density) { firstLine.getLineRight(0).toDp() }
                    val middle = with(density) { ((firstLine.getLineTop(0) + firstLine.getLineBottom(0)) / 2).toDp() }
                    Box(
                        Modifier
                            .align(Alignment.TopStart)
                            .offset(x = minOf(end + 4.dp, maxWidth - OfflineBadge), y = middle - OfflineBadge / 2)
                            .background(MaterialTheme.colorScheme.background, CircleShape)
                            .padding(2.dp),
                    ) {
                        OfflineIcon(size = OfflineBadge - 4.dp)
                    }
                }
            }
            IconButton(onClick = onSwitch, modifier = Modifier.size(HeaderButton)) {
                Icon(Icons.Filled.SwapHoriz, contentDescription = stringResource(Res.string.switcher_title))
            }
            if (onSearch != null) {
                IconButton(onClick = onSearch, modifier = Modifier.size(HeaderButton)) {
                    Icon(Icons.Filled.Search, contentDescription = stringResource(Res.string.search_title))
                }
            }
            IconButton(onClick = onSettings, modifier = Modifier.size(HeaderButton)) {
                Icon(Icons.Filled.MoreVert, contentDescription = stringResource(Res.string.account_settings))
            }
        }
        if (accountSession != null) {
            OwnUserRow(account, accountSession, onEditProfile, onInbox)
        }
    }
}

@Composable
private fun OwnUserRow(account: Account, session: AccountSession, onEditProfile: () -> Unit, onInbox: () -> Unit) {
    val users by session.chat.users.collectAsStateWithLifecycle()
    val presence by session.chat.presence.collectAsStateWithLifecycle()
    val me = users[account.userId]
    val status = presence[account.userId]
    val name = me?.displayName?.takeIf { it.isNotBlank() } ?: account.displayName
    Row(Modifier.padding(top = 4.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .weight(1f)
                .clickable(role = Role.Button, onClickLabel = stringResource(Res.string.profile_edit_action), onClick = onEditProfile)
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            UserAvatar(session, me, size = 32.dp, fallbackName = account.username)
            Spacer(Modifier.width(10.dp))
            StatusDisc(status?.status)
            Spacer(Modifier.width(8.dp))
            Text(
                name,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        InboxBell(session, onInbox)
    }
}

/** O sino da caixa de notificações, com o número de menções não lidas da conta. */
@Composable
private fun InboxBell(session: AccountSession, onClick: () -> Unit) {
    val counts by session.mentions.mentions.collectAsStateWithLifecycle()
    val badge = badgeText(counts.total, counts.capped)
    val colors = LocalPapoColors.current
    val label = badge?.let { stringResource(Res.string.inbox_bell_unread, it) } ?: stringResource(Res.string.inbox_bell)
    IconButton(onClick = onClick, modifier = Modifier.size(HeaderButton)) {
        BadgedBox(
            badge = {
                if (badge != null) Badge(containerColor = colors.mention, contentColor = colors.onMention) { Text(badge, maxLines = 1) }
            },
        ) {
            Icon(Icons.Filled.Notifications, contentDescription = label)
        }
    }
}

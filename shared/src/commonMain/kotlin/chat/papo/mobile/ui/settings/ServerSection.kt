package chat.papo.mobile.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import chat.papo.mobile.account.Account
import chat.papo.mobile.account.AccountManager
import chat.papo.mobile.admin.AdminArea
import chat.papo.mobile.core.formatDate
import chat.papo.mobile.core.parseInstant
import chat.papo.mobile.data.api.ServerDto
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.action_retry
import chat.papo.mobile.resources.add_server_insecure_body
import chat.papo.mobile.resources.add_server_insecure_title
import chat.papo.mobile.resources.admin_title
import chat.papo.mobile.resources.members_count
import chat.papo.mobile.resources.server_address_copied
import chat.papo.mobile.resources.server_channels
import chat.papo.mobile.resources.server_closed
import chat.papo.mobile.resources.server_copy_address
import chat.papo.mobile.resources.server_created
import chat.papo.mobile.resources.server_info_edit
import chat.papo.mobile.resources.server_info_section
import chat.papo.mobile.resources.server_info_stale
import chat.papo.mobile.resources.server_owner
import chat.papo.mobile.resources.server_public
import chat.papo.mobile.resources.server_roles
import chat.papo.mobile.resources.server_stale
import chat.papo.mobile.ui.admin.AdminAreaRows
import chat.papo.mobile.ui.components.UiError
import chat.papo.mobile.ui.components.accentColor
import chat.papo.mobile.ui.components.initials
import chat.papo.mobile.ui.components.rememberImage
import chat.papo.mobile.ui.components.text
import chat.papo.mobile.ui.components.toUiError
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** Quanto tempo a confirmação "Endereço copiado" fica na tela. */
private const val NOTICE_MILLIS = 3_000L

/**
 * Informações do servidor da conta: o cabeçalho (ícone, nome, endereço, copiar), os dados do `GET /server` em linhas com
 * ícone e, para quem administra, as áreas da administração ([areas]). O pedido sai uma vez ao abrir e depois só a cada toque
 * em "Tentar de novo" (regra 15); sem rede, o cabeçalho segue com o que está no registro e o erro vem marcado.
 *
 * Nome, endereço e dono são texto simples, nunca interpretados (regra 6). [onAdmin] abre a administração na área pedida.
 */
@Composable
internal fun ServerSection(accounts: AccountManager, account: Account, areas: List<AdminArea>, onAdmin: (AdminArea) -> Unit) {
    var info by remember(account.id) { mutableStateOf<ServerDto?>(null) }
    var error by remember(account.id) { mutableStateOf<UiError?>(null) }
    var loading by remember(account.id) { mutableStateOf(true) }
    // Cada toque em "Tentar de novo" é um pedido novo; nenhum se repete sozinho.
    var attempt by remember(account.id) { mutableIntStateOf(0) }

    LaunchedEffect(account.id, attempt) {
        loading = true
        try {
            // Sem sessão não há o que pedir (nulo): fica o que já se sabia.
            info = accounts.refreshServer(account.id) ?: info
            error = null
        } catch (e: Throwable) {
            error = e.toUiError() // relança o cancelamento
        } finally {
            loading = false
        }
    }

    Header(account, canEdit = AdminArea.Server in areas, onEdit = { onAdmin(AdminArea.Server) })
    // Enquanto o servidor não responde, o cabeçalho continua com o que está gravado neste aparelho.
    if (loading && info == null) {
        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    }
    error?.let { LoadError(it, hasData = info != null, retrying = loading, onRetry = { attempt++ }) }
    info?.let { Details(it) }
    if (areas.isNotEmpty()) {
        SettingsSectionTitle(stringResource(Res.string.admin_title))
        AdminAreaRows(areas, onAdmin)
    }
}

@Composable
private fun Header(account: Account, canEdit: Boolean, onEdit: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    var copied by remember(account.id) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (!copied) return@LaunchedEffect
        delay(NOTICE_MILLIS)
        copied = false
    }

    Column(
        Modifier.fillMaxWidth().padding(horizontal = SettingsPadding, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ServerIcon(account)
        Spacer(Modifier.height(12.dp))
        Text(account.serverName, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text(
            account.server.display,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (!account.server.isSecure) {
            Spacer(Modifier.height(12.dp))
            InsecureNote()
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(
                onClick = {
                    // O endereço inteiro, com o esquema: é o que se cola para adicionar o servidor em outro aparelho.
                    clipboard.setText(AnnotatedString(account.server.value))
                    copied = true
                },
            ) {
                Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(Res.string.server_copy_address))
            }
            if (canEdit) {
                FilledTonalButton(onClick = onEdit) {
                    Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(Res.string.server_info_edit))
                }
            }
        }
        if (copied) {
            Text(
                stringResource(Res.string.server_address_copied),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

/** O ícone do servidor da conta, ou as iniciais do nome na cor da conta enquanto ele não tem um. */
@Composable
private fun ServerIcon(account: Account) = ServerIconImage(account.serverIcon, account.serverName, account.accentColor())

/** O ícone [bytes] (uma imagem já decodificável), ou as iniciais de [name] sobre [color] enquanto não há imagem. */
@Composable
internal fun ServerIconImage(bytes: ByteArray?, name: String, color: Color) {
    val icon = rememberImage(bytes)
    Box(
        Modifier.size(72.dp).clip(RoundedCornerShape(18.dp)).background(color.copy(alpha = 0.28f)),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Image(icon, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Text(initials(name), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
    }
}

/** O mesmo aviso de quando o servidor é adicionado por `http://`: a conexão não é criptografada. */
@Composable
private fun InsecureNote() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(Res.string.add_server_insecure_title), style = MaterialTheme.typography.titleSmall)
    }
    Spacer(Modifier.height(4.dp))
    Text(
        stringResource(Res.string.add_server_insecure_body),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

/** O erro do pedido, o que ele deixou para trás ([hasData]) e o botão que o repete a pedido. */
@Composable
private fun LoadError(error: UiError, hasData: Boolean, retrying: Boolean, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = SettingsPadding, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(error.text(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        Text(
            stringResource(if (hasData) Res.string.server_info_stale else Res.string.server_stale),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(onClick = onRetry, enabled = !retrying) { Text(stringResource(Res.string.action_retry)) }
    }
}

/** Os dados do servidor em linhas; [showVisibility] é falso onde o próprio formulário já mostra se ele é público ou fechado. */
@Composable
internal fun Details(server: ServerDto, showVisibility: Boolean = true) {
    SettingsSectionTitle(stringResource(Res.string.server_info_section))
    if (showVisibility) {
        InfoRow(
            if (server.public) Icons.Filled.Public else Icons.Filled.Lock,
            stringResource(if (server.public) Res.string.server_public else Res.string.server_closed),
        )
    }
    server.ownerUsername?.takeIf { it.isNotBlank() }?.let { InfoRow(Icons.Filled.Person, stringResource(Res.string.server_owner, it)) }
    InfoRow(Icons.Filled.Group, pluralStringResource(Res.plurals.members_count, server.memberCount, server.memberCount))
    InfoRow(Icons.Filled.Tag, pluralStringResource(Res.plurals.server_channels, server.channelCount, server.channelCount))
    InfoRow(Icons.Filled.Shield, pluralStringResource(Res.plurals.server_roles, server.roleCount, server.roleCount))
    parseInstant(server.createdAt)?.let { InfoRow(Icons.Filled.Event, stringResource(Res.string.server_created, it.formatDate())) }
}

/** Um dado do servidor: o ícone e o texto, alinhados com as linhas das configurações, mas sem toque. */
@Composable
private fun InfoRow(icon: ImageVector, text: String) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = SettingsPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(20.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

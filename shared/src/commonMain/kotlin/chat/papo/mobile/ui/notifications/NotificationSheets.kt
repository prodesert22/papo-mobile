package chat.papo.mobile.ui.notifications

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.ChannelNotificationSettings
import chat.papo.mobile.chat.DmNotificationSettings
import chat.papo.mobile.chat.MuteDuration
import chat.papo.mobile.chat.NotificationLevel
import chat.papo.mobile.chat.NotificationPrefs
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.account_delete
import chat.papo.mobile.resources.notif_mute_note_server
import chat.papo.mobile.resources.notif_mute_server
import chat.papo.mobile.resources.rail_menu_notifications
import chat.papo.mobile.resources.rail_menu_sign_out
import chat.papo.mobile.resources.channel_mark_read
import chat.papo.mobile.resources.channel_settings
import chat.papo.mobile.resources.dm_close
import chat.papo.mobile.resources.notif_allow
import chat.papo.mobile.resources.notif_channel_title
import chat.papo.mobile.resources.notif_dm_title
import chat.papo.mobile.resources.notif_level_note_local
import chat.papo.mobile.resources.notif_level_note_synced
import chat.papo.mobile.resources.notif_level_nothing_warning
import chat.papo.mobile.resources.notif_local_only_note
import chat.papo.mobile.resources.notif_saving
import chat.papo.mobile.resources.notif_sync_note_channel
import chat.papo.mobile.resources.notif_level_title
import chat.papo.mobile.resources.notif_mute_channel
import chat.papo.mobile.resources.notif_mute_conversation
import chat.papo.mobile.resources.notif_mute_note_channel
import chat.papo.mobile.resources.notif_mute_note_dm
import chat.papo.mobile.resources.notif_open
import chat.papo.mobile.resources.notif_suppress
import chat.papo.mobile.resources.notif_suppress_everyone
import chat.papo.mobile.resources.notif_suppress_everyone_note
import chat.papo.mobile.resources.notif_suppress_mentions
import chat.papo.mobile.resources.notif_suppress_mentions_note
import chat.papo.mobile.resources.notif_sync_title
import chat.papo.mobile.resources.notif_value_off
import chat.papo.mobile.resources.notif_value_on
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

/** As seções que abrem e fecham nas folhas; só uma fica aberta por vez. */
private enum class Section { Mute, Level, SuppressEveryone, SuppressMentions, Sync }

/**
 * A folha de notificações de um canal: silêncio, nível, supressão de `@everyone` e de menções, e sincronização.
 * Cada opção começa em "Usar padrão do servidor". Para abrir de um toque longo no canal ou do menu da conversa.
 * [onOpenSettings], quando dado, põe "Configurações do canal" no topo: quem abre a folha decide se a conta pode editar o canal.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelNotificationSheet(
    prefs: NotificationPrefs,
    channel: Channel,
    onDismiss: () -> Unit,
    onOpenSettings: (() -> Unit)? = null,
    /** Marca o canal como lido sem abrir a conversa; nulo quando não há o que marcar (nada novo nem menção). */
    onMarkRead: (() -> Unit)? = null,
) {
    val server by prefs.server.collectAsStateWithLifecycle()
    val channels by prefs.channels.collectAsStateWithLifecycle()
    val serverLevels by prefs.serverLevels.collectAsStateWithLifecycle()
    val save by prefs.levelSave.collectAsStateWithLifecycle()
    val edits = remember(prefs) { NotificationEdits(prefs) }
    val state = channelNotificationsState(
        channel.id,
        server,
        channels[channel.id] ?: ChannelNotificationSettings(),
        serverLevels[channel.id] ?: NotificationLevel.OnlyMentions,
        save,
        Clock.System.now(),
    )
    var open by rememberSaveable { mutableStateOf(-1) }
    fun toggle(section: Section) {
        open = if (open == section.ordinal) -1 else section.ordinal
    }
    // Uma falha de gravação é desta folha: a próxima abertura começa limpa.
    DisposableEffect(prefs) { onDispose { prefs.clearLevelFailure() } }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            SheetTitle(stringResource(Res.string.notif_channel_title, channel.name))
            if (onMarkRead != null) {
                SheetAction(Icons.Filled.DoneAll, stringResource(Res.string.channel_mark_read)) {
                    onDismiss()
                    onMarkRead()
                }
            }
            if (onOpenSettings != null) {
                SheetAction(Icons.Filled.Settings, stringResource(Res.string.channel_settings)) {
                    onDismiss()
                    onOpenSettings()
                }
            }

            MuteSection(
                title = stringResource(Res.string.notif_mute_channel),
                status = muteStatusText(state.mute, inheritedFromServer = true),
                canUnmute = state.canUnmute,
                note = stringResource(Res.string.notif_mute_note_channel),
                expanded = open == Section.Mute.ordinal,
                onToggle = { toggle(Section.Mute) },
                onMute = {
                    edits.muteChannel(channel.id, it)
                    open = -1
                },
                onUnmute = { edits.unmuteChannel(channel.id) },
            )

            LevelSection(
                state = state,
                expanded = open == Section.Level.ordinal,
                onToggle = { toggle(Section.Level) },
                onSelect = { edits.setChannelLevel(channel.id, it) },
            )

            SuppressSection(
                title = stringResource(Res.string.notif_suppress_everyone),
                value = state.suppressEveryone,
                serverValue = state.serverSuppressEveryone,
                note = stringResource(Res.string.notif_suppress_everyone_note),
                expanded = open == Section.SuppressEveryone.ordinal,
                onToggle = { toggle(Section.SuppressEveryone) },
                onSelect = { edits.setChannelSuppressEveryone(channel.id, it) },
            )
            SuppressSection(
                title = stringResource(Res.string.notif_suppress_mentions),
                value = state.suppressMentions,
                serverValue = state.serverSuppressMentions,
                note = stringResource(Res.string.notif_suppress_mentions_note),
                expanded = open == Section.SuppressMentions.ordinal,
                onToggle = { toggle(Section.SuppressMentions) },
                onSelect = { edits.setChannelSuppressMentions(channel.id, it) },
            )

            SyncSection(
                value = state.sync,
                serverValue = state.serverSync,
                note = stringResource(Res.string.notif_sync_note_channel),
                expanded = open == Section.Sync.ordinal,
                onToggle = { toggle(Section.Sync) },
                onSelect = { edits.setChannelSync(channel.id, it) },
            )
            NoteText(stringResource(Res.string.notif_local_only_note))
        }
    }
}

/**
 * A folha de uma conversa direta: o silêncio, porque o servidor não tem nível de notificação para elas, e, com
 * [onClose], "Fechar conversa". [name] é o nome da outra pessoa.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DmNotificationSheet(prefs: NotificationPrefs, dmId: String, name: String, onDismiss: () -> Unit, onClose: (() -> Unit)? = null) {
    val server by prefs.server.collectAsStateWithLifecycle()
    val dms by prefs.dms.collectAsStateWithLifecycle()
    val edits = remember(prefs) { NotificationEdits(prefs) }
    val state = dmNotificationsState(server, dms[dmId] ?: DmNotificationSettings(), Clock.System.now())
    var open by rememberSaveable { mutableStateOf(-1) }
    fun toggle(section: Section) {
        open = if (open == section.ordinal) -1 else section.ordinal
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            SheetTitle(if (name.isBlank()) stringResource(Res.string.notif_open) else stringResource(Res.string.notif_dm_title, name))
            if (onClose != null) {
                // Sem confirmação: não apaga o histórico, e uma mensagem nova ou o "+" a trazem de volta.
                SheetAction(Icons.Filled.Close, stringResource(Res.string.dm_close)) {
                    onDismiss()
                    onClose()
                }
            }

            MuteSection(
                title = stringResource(Res.string.notif_mute_conversation),
                status = muteStatusText(state.mute, inheritedFromServer = false),
                canUnmute = state.canUnmute,
                note = stringResource(Res.string.notif_mute_note_dm),
                expanded = open == Section.Mute.ordinal,
                onToggle = { toggle(Section.Mute) },
                onMute = {
                    edits.muteDm(dmId, it)
                    open = -1
                },
                onUnmute = { edits.unmuteDm(dmId) },
            )
            NoteText(stringResource(Res.string.notif_local_only_note))
        }
    }
}

/**
 * A folha de um servidor, aberta ao segurar o ícone dele no trilho, no mesmo padrão das folhas de canal e de conversa: [title]
 * (o nome do servidor) e as ações. Cada ação só aparece quando dá para fazê-la: "Marcar como lido" com algo não lido
 * ([onMarkRead]), "Notificações do servidor" e o silêncio com a sessão aberta ([onOpenNotifications], [prefs]) e "Sair do
 * servidor" com a conta ainda dentro ([onSignOut]). "Apagar servidor" sempre aparece.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerSheet(
    title: String,
    prefs: NotificationPrefs?,
    onDismiss: () -> Unit,
    onMarkRead: (() -> Unit)?,
    onOpenNotifications: (() -> Unit)?,
    onSignOut: (() -> Unit)?,
    onDelete: () -> Unit,
) {
    var muteOpen by rememberSaveable { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            SheetTitle(title)
            if (onMarkRead != null) {
                SheetAction(Icons.Filled.DoneAll, stringResource(Res.string.channel_mark_read)) {
                    onDismiss()
                    onMarkRead()
                }
            }
            if (onOpenNotifications != null) {
                SheetAction(Icons.Filled.Notifications, stringResource(Res.string.rail_menu_notifications)) {
                    onDismiss()
                    onOpenNotifications()
                }
            }
            if (prefs != null) {
                ServerMuteSection(prefs, expanded = muteOpen, onToggle = { muteOpen = !muteOpen }, onMuted = { muteOpen = false })
            }
            if (onSignOut != null) {
                SheetAction(Icons.AutoMirrored.Filled.Logout, stringResource(Res.string.rail_menu_sign_out)) {
                    onDismiss()
                    onSignOut()
                }
            }
            SheetAction(Icons.Filled.Delete, stringResource(Res.string.account_delete), destructive = true) {
                onDismiss()
                onDelete()
            }
        }
    }
}

/** "Silenciar servidor ▸" da folha do servidor: o estado atual com o "Reativar" e, aberta, os tempos; [onMuted] a fecha depois da escolha. */
@Composable
private fun ServerMuteSection(prefs: NotificationPrefs, expanded: Boolean, onToggle: () -> Unit, onMuted: () -> Unit) {
    val server by prefs.server.collectAsStateWithLifecycle()
    val edits = remember(prefs) { NotificationEdits(prefs) }
    val state = serverNotificationsState(server, Clock.System.now())
    MuteSection(
        title = stringResource(Res.string.notif_mute_server),
        status = muteStatusText(state.mute, inheritedFromServer = false),
        canUnmute = state.canUnmute,
        note = stringResource(Res.string.notif_mute_note_server),
        expanded = expanded,
        onToggle = onToggle,
        onMute = {
            edits.muteServer(it)
            onMuted()
        },
        onUnmute = edits::unmuteServer,
    )
}

/** Uma ação da folha, no alto, antes das seções de notificação; [destructive] a pinta na cor de erro. */
@Composable
private fun SheetAction(icon: ImageVector, label: String, destructive: Boolean = false, onClick: () -> Unit) {
    val tint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = ContentPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint)
        Spacer(Modifier.width(16.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun SheetTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().padding(horizontal = ContentPadding, vertical = 8.dp).semantics { heading() },
    )
}

/** "Silenciar ▸": o estado atual com o "Reativar" e, aberta, os tempos de silêncio. */
@Composable
private fun MuteSection(
    title: String,
    status: String?,
    canUnmute: Boolean,
    note: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    onMute: (MuteDuration) -> Unit,
    onUnmute: () -> Unit,
) {
    SectionHeader(title, summary = null, expanded = expanded, onToggle = onToggle)
    if (status != null) MuteStatusRow(status, canUnmute, onUnmute)
    if (expanded) {
        MuteDuration.entries.forEach { duration -> ActionChoice(duration.label()) { onMute(duration) } }
        NoteText(note)
    }
}

/** "Suprimir …": usar o padrão do servidor, suprimir ou permitir. */
@Composable
private fun SuppressSection(
    title: String,
    value: Boolean?,
    serverValue: Boolean,
    note: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    onSelect: (Boolean?) -> Unit,
) {
    val defaultLabel = serverDefaultLabel(onOffLabel(serverValue))
    val suppress = stringResource(Res.string.notif_suppress)
    val allow = stringResource(Res.string.notif_allow)
    SectionHeader(title, summary = triStateSummary(value, defaultLabel, suppress, allow), expanded = expanded, onToggle = onToggle)
    if (expanded) {
        TriStateChoices(value, defaultLabel, suppress, allow, onSelect)
        NoteText(note)
    }
}

/** "Sincronizar com o servidor": usar o padrão do servidor, ligado ou desligado. */
@Composable
private fun SyncSection(
    value: Boolean?,
    serverValue: Boolean,
    note: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    onSelect: (Boolean?) -> Unit,
) {
    val defaultLabel = serverDefaultLabel(onOffLabel(serverValue))
    val on = stringResource(Res.string.notif_value_on)
    val off = stringResource(Res.string.notif_value_off)
    SectionHeader(stringResource(Res.string.notif_sync_title), summary = triStateSummary(value, defaultLabel, on, off), expanded = expanded, onToggle = onToggle)
    if (expanded) {
        TriStateChoices(value, defaultLabel, on, off, onSelect)
        NoteText(note)
    }
}

/**
 * "Notificações": o nível do canal. Sincronizado são as três opções do servidor, com a gravação e as falhas à vista;
 * sem sincronização entra "Usar padrão do servidor", com o nível geral deste aparelho.
 */
@Composable
private fun LevelSection(state: ChannelNotificationsState, expanded: Boolean, onToggle: () -> Unit, onSelect: (NotificationLevel?) -> Unit) {
    val defaultLabel = serverDefaultLabel(state.defaultLevel.label())
    val summary = when {
        state.saving -> stringResource(Res.string.notif_saving)
        state.synced -> state.serverLevel.label()
        else -> state.level?.label() ?: defaultLabel
    }
    SectionHeader(stringResource(Res.string.notif_level_title), summary = summary, expanded = expanded, onToggle = onToggle)
    if (!expanded) return
    RadioGroup {
        if (!state.synced) RadioChoice(state.level == null, defaultLabel) { onSelect(null) }
        NotificationLevel.entries.forEach { level ->
            val selected = if (state.synced) state.serverLevel == level else state.level == level
            // Uma gravação por vez: enquanto ela não volta, as opções esperam.
            RadioChoice(selected, level.label(), enabled = !state.saving) { onSelect(level) }
            if (state.synced && level == NotificationLevel.Nothing) NoteText(stringResource(Res.string.notif_level_nothing_warning))
        }
    }
    if (state.saving) NoteText(stringResource(Res.string.notif_saving))
    state.failure?.let { ErrorText(it.text()) }
    NoteText(stringResource(if (state.synced) Res.string.notif_level_note_synced else Res.string.notif_level_note_local))
}

private fun triStateSummary(value: Boolean?, defaultLabel: String, trueLabel: String, falseLabel: String): String = when (value) {
    null -> defaultLabel
    true -> trueLabel
    false -> falseLabel
}

@Composable
private fun TriStateChoices(value: Boolean?, defaultLabel: String, trueLabel: String, falseLabel: String, onSelect: (Boolean?) -> Unit) {
    RadioGroup {
        RadioChoice(value == null, defaultLabel) { onSelect(null) }
        RadioChoice(value == true, trueLabel) { onSelect(true) }
        RadioChoice(value == false, falseLabel) { onSelect(false) }
    }
}

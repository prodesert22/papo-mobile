package chat.papo.mobile.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.papo.mobile.AppSession
import chat.papo.mobile.account.Account
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.DoubleTapAction
import chat.papo.mobile.chat.DoubleTapChoice
import chat.papo.mobile.chat.DoubleTapSettings
import chat.papo.mobile.chat.EmojiRef
import chat.papo.mobile.chat.doubleTapEmoji
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.double_tap_account_own
import chat.papo.mobile.resources.double_tap_account_reset
import chat.papo.mobile.resources.double_tap_account_same
import chat.papo.mobile.resources.double_tap_all_servers
import chat.papo.mobile.resources.double_tap_body
import chat.papo.mobile.resources.double_tap_copy_hint
import chat.papo.mobile.resources.double_tap_emoji_body
import chat.papo.mobile.resources.double_tap_emoji_hint
import chat.papo.mobile.resources.double_tap_off
import chat.papo.mobile.resources.double_tap_reply_hint
import chat.papo.mobile.resources.msg_copy
import chat.papo.mobile.resources.msg_quick_react
import chat.papo.mobile.resources.msg_reply
import chat.papo.mobile.resources.settings_double_tap
import chat.papo.mobile.ui.chat.EmojiPickerSheet
import chat.papo.mobile.ui.components.emojiLabel
import org.jetbrains.compose.resources.stringResource

/** O que o seletor aberto escolhe: o emoji de todos os servidores, ou o de uma conta. */
private const val ALL_SERVERS = ""

/** O recuo da escolha do emoji: o ícone fica embaixo do texto de "Reagir com", depois do botão de rádio. */
private val ReactionIndent = 40.dp

/**
 * O que o toque duplo numa mensagem faz: reagir com um emoji (👍 até a pessoa escolher outro), responder, copiar o texto ou
 * nada. A ação e o emoji de todos os servidores valem para o app, e esse emoji é um Unicode; cada conta aberta ([app]) pode ter
 * o seu, também um emoji do próprio servidor, guardado no banco dela. A escolha dos emojis só aparece com reagir marcado, logo
 * abaixo dele.
 */
@Composable
fun DoubleTapScreen(settings: DoubleTapSettings, app: AppSession, onBack: () -> Unit) {
    val choice by settings.choice.collectAsStateWithLifecycle()
    val accounts by app.accounts.accounts.collectAsStateWithLifecycle()
    val sessions by app.accounts.sessionMap.collectAsStateWithLifecycle()
    // Nulo: nenhum seletor aberto; ALL_SERVERS: o de todos os servidores; senão o id da conta.
    var picking by rememberSaveable { mutableStateOf<String?>(null) }

    SettingsDetailScaffold(stringResource(Res.string.settings_double_tap), onBack) {
        Text(
            stringResource(Res.string.double_tap_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsPadding).padding(bottom = 8.dp),
        )
        for (action in DoubleTapAction.entries) {
            SettingsChoiceRow(
                selected = choice.action == action,
                title = actionTitle(action, choice.emoji),
                hint = when (action) {
                    DoubleTapAction.Reply -> stringResource(Res.string.double_tap_reply_hint)
                    DoubleTapAction.Copy -> stringResource(Res.string.double_tap_copy_hint)
                    DoubleTapAction.React, DoubleTapAction.Off -> null
                },
            ) { settings.setAction(action) }
            // A escolha do emoji fica logo abaixo de reagir, recuada até o texto da opção, e só com ela marcada.
            if (action == DoubleTapAction.React && choice.action == DoubleTapAction.React) {
                Column(Modifier.padding(start = ReactionIndent)) {
                    Text(
                        stringResource(Res.string.double_tap_emoji_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsPadding).padding(bottom = 4.dp),
                    )
                    SettingsItem(
                        Icons.Filled.EmojiEmotions,
                        stringResource(Res.string.double_tap_all_servers),
                        stringResource(Res.string.double_tap_emoji_hint, choice.emoji),
                        onClick = { picking = ALL_SERVERS },
                    )
                    for (account in accounts) {
                        val session = sessions[account.id] ?: continue
                        AccountEmojiItem(account, session, choice.emoji) { picking = account.id }
                    }
                }
            }
        }
    }

    val target = picking
    if (target != null) {
        val session = if (target == ALL_SERVERS) null else sessions[target]
        EmojiPickerSheet(
            session = session,
            onPick = { ref ->
                when {
                    session != null -> {
                        session.doubleTapEmoji.set(ref)
                        settings.setAction(DoubleTapAction.React)
                    }
                    // Sem conta o seletor só tem emojis Unicode.
                    ref is EmojiRef.Unicode -> settings.setEmoji(ref.char)
                }
                picking = null
            },
            onDismiss = { picking = null },
        )
    }
}

/** A linha de uma conta: o emoji dela, ou o de todos os servidores ([appEmoji]); o X volta a usar o de todos. */
@Composable
private fun AccountEmojiItem(account: Account, session: AccountSession, appEmoji: String, onPick: () -> Unit) {
    val own by session.doubleTapEmoji.emoji.collectAsStateWithLifecycle()
    val server by session.emojis.state.collectAsStateWithLifecycle()
    val current = own
    SettingsItem(
        Icons.Filled.Dns,
        account.title,
        if (current == null) {
            stringResource(Res.string.double_tap_account_same, appEmoji)
        } else {
            stringResource(Res.string.double_tap_account_own, emojiLabel(doubleTapEmoji(current, appEmoji, server), server))
        },
        onClick = onPick,
        trailing = if (current == null) {
            null
        } else {
            {
                IconButton(onClick = { session.doubleTapEmoji.set(null) }) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(Res.string.double_tap_account_reset))
                }
            }
        },
    )
}

/** O resumo do item na aba do app: a ação escolhida, com o emoji da reação de todos os servidores. */
@Composable
internal fun doubleTapSummary(choice: DoubleTapChoice): String = actionTitle(choice.action, choice.emoji)

@Composable
private fun actionTitle(action: DoubleTapAction, emoji: String): String = when (action) {
    DoubleTapAction.React -> stringResource(Res.string.msg_quick_react, emoji)
    DoubleTapAction.Reply -> stringResource(Res.string.msg_reply)
    DoubleTapAction.Copy -> stringResource(Res.string.msg_copy)
    DoubleTapAction.Off -> stringResource(Res.string.double_tap_off)
}

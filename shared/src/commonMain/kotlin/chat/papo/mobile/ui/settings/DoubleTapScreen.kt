package chat.papo.mobile.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEmotions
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
import chat.papo.mobile.chat.DoubleTapAction
import chat.papo.mobile.chat.DoubleTapChoice
import chat.papo.mobile.chat.DoubleTapSettings
import chat.papo.mobile.chat.EmojiRef
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.double_tap_body
import chat.papo.mobile.resources.double_tap_copy_hint
import chat.papo.mobile.resources.double_tap_emoji
import chat.papo.mobile.resources.double_tap_emoji_hint
import chat.papo.mobile.resources.double_tap_off
import chat.papo.mobile.resources.double_tap_reply_hint
import chat.papo.mobile.resources.msg_copy
import chat.papo.mobile.resources.msg_quick_react
import chat.papo.mobile.resources.msg_reply
import chat.papo.mobile.resources.settings_double_tap
import chat.papo.mobile.ui.chat.EmojiPickerSheet
import org.jetbrains.compose.resources.stringResource

/**
 * O que o toque duplo numa mensagem faz: reagir com um emoji (👍 até a pessoa escolher outro), responder, copiar o texto ou
 * nada. Vale para todas as contas, então o emoji é um Unicode, escolhido no seletor sem os emojis de servidor; escolher
 * um emoji também escolhe reagir.
 */
@Composable
fun DoubleTapScreen(settings: DoubleTapSettings, onBack: () -> Unit) {
    val choice by settings.choice.collectAsStateWithLifecycle()
    var picking by rememberSaveable { mutableStateOf(false) }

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
        }
        SettingsItem(
            Icons.Filled.EmojiEmotions,
            stringResource(Res.string.double_tap_emoji),
            stringResource(Res.string.double_tap_emoji_hint, choice.emoji),
            onClick = { picking = true },
        )
    }

    if (picking) {
        EmojiPickerSheet(
            session = null,
            onPick = { ref ->
                // Sem conta o seletor só tem emojis Unicode; escolher um também passa a reagir com ele.
                if (ref is EmojiRef.Unicode) settings.setEmoji(ref.char)
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}

/** O resumo do item na aba do app: a ação escolhida, com o emoji da reação. */
@Composable
internal fun doubleTapSummary(choice: DoubleTapChoice): String = actionTitle(choice.action, choice.emoji)

@Composable
private fun actionTitle(action: DoubleTapAction, emoji: String): String = when (action) {
    DoubleTapAction.React -> stringResource(Res.string.msg_quick_react, emoji)
    DoubleTapAction.Reply -> stringResource(Res.string.msg_reply)
    DoubleTapAction.Copy -> stringResource(Res.string.msg_copy)
    DoubleTapAction.Off -> stringResource(Res.string.double_tap_off)
}

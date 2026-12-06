package chat.papo.mobile.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.papo.mobile.chat.KlipyClient
import chat.papo.mobile.chat.KlipyKeySave
import chat.papo.mobile.chat.KlipyKeyStore
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.klipy_key_body
import chat.papo.mobile.resources.klipy_key_field
import chat.papo.mobile.resources.klipy_key_malformed
import chat.papo.mobile.resources.klipy_key_refused
import chat.papo.mobile.resources.klipy_key_remove
import chat.papo.mobile.resources.klipy_key_remove_failed
import chat.papo.mobile.resources.klipy_key_removed
import chat.papo.mobile.resources.klipy_key_replace
import chat.papo.mobile.resources.klipy_key_save
import chat.papo.mobile.resources.klipy_key_saved
import chat.papo.mobile.resources.klipy_key_unreachable
import chat.papo.mobile.resources.settings_gifs
import chat.papo.mobile.resources.klipy_summary_off
import chat.papo.mobile.resources.klipy_summary_app
import chat.papo.mobile.resources.klipy_summary_own
import chat.papo.mobile.ui.addserver.PasswordField
import chat.papo.mobile.ui.addserver.PrimaryButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * A chave da KLIPY da própria pessoa: o que ela faz, o estado de agora (em [klipySummary]), o campo para colar uma chave, que é
 * conferida com a KLIPY antes de ser guardada, e o botão para removê-la. A chave guardada nunca é mostrada de volta.
 */
@Composable
fun KlipyKeyScreen(store: KlipyKeyStore, client: KlipyClient, onBack: () -> Unit) {
    val own by store.own.collectAsStateWithLifecycle()
    val available by client.available.collectAsStateWithLifecycle()
    var typed by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    // O retorno da última ação, e se foi um erro (do campo) ou um aviso.
    var message by remember { mutableStateOf<Pair<StringResource, Boolean>?>(null) }
    val scope = rememberCoroutineScope()

    fun save() {
        if (busy || typed.isBlank()) return
        busy = true
        message = null
        scope.launch {
            val result = try {
                store.save(typed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                KlipyKeySave.Unreachable // o registro não gravou: a chave em uso não mudou
            }
            busy = false
            message = when (result) {
                KlipyKeySave.Saved -> Res.string.klipy_key_saved to false
                KlipyKeySave.Malformed -> Res.string.klipy_key_malformed to true
                KlipyKeySave.Refused -> Res.string.klipy_key_refused to true
                KlipyKeySave.Unreachable -> Res.string.klipy_key_unreachable to true
            }
            if (result == KlipyKeySave.Saved) typed = ""
        }
    }

    SettingsDetailScaffold(stringResource(Res.string.settings_gifs), onBack) {
        Column(Modifier.fillMaxWidth().padding(horizontal = SettingsPadding)) {
            Text(
                stringResource(Res.string.klipy_key_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Text(stringResource(klipySummary(own, available)), style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(16.dp))
            val error = message?.takeIf { it.second && it.first != Res.string.klipy_key_remove_failed }?.first
            PasswordField(
                value = typed,
                onValueChange = {
                    typed = it
                    if (message?.second == true) message = null
                },
                label = stringResource(if (own) Res.string.klipy_key_replace else Res.string.klipy_key_field),
                enabled = !busy,
                error = error?.let { stringResource(it) },
                onImeAction = ::save,
            )
            Spacer(Modifier.height(12.dp))
            PrimaryButton(stringResource(Res.string.klipy_key_save), busy = busy, enabled = typed.isNotBlank(), onClick = ::save)
            message?.takeIf { !it.second }?.let { (text, _) ->
                Spacer(Modifier.height(12.dp))
                Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
            if (own) {
                Spacer(Modifier.height(16.dp))
                OutlinedButton(
                    onClick = {
                        busy = true
                        message = null
                        scope.launch {
                            try {
                                store.remove()
                                message = Res.string.klipy_key_removed to false
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                // o registro não apagou: a chave continua, e a tela diz isso
                                message = Res.string.klipy_key_remove_failed to true
                            } finally {
                                busy = false
                            }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(Res.string.klipy_key_remove)) }
                if (message?.first == Res.string.klipy_key_remove_failed) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(Res.string.klipy_key_remove_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** O estado da busca de GIFs: com a chave da pessoa ([own]), com a da compilação ou desligada (nenhuma chave, [available] falso). */
internal fun klipySummary(own: Boolean, available: Boolean): StringResource = when {
    own -> Res.string.klipy_summary_own
    available -> Res.string.klipy_summary_app
    else -> Res.string.klipy_summary_off
}

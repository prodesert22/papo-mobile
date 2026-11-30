package chat.papo.mobile.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.papo.mobile.core.AppLanguage
import chat.papo.mobile.core.LanguageChoice
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.action_cancel
import chat.papo.mobile.resources.settings_language
import chat.papo.mobile.resources.settings_language_name_en
import chat.papo.mobile.resources.settings_language_name_es
import chat.papo.mobile.resources.settings_language_name_pt
import chat.papo.mobile.resources.settings_language_system
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** A escolha do idioma do app, para as configurações; nula onde a plataforma não a tem (e então o item não aparece). */
val LocalAppLanguage = staticCompositionLocalOf<AppLanguage?> { null }

private fun nameOf(choice: LanguageChoice): StringResource = when (choice) {
    LanguageChoice.System -> Res.string.settings_language_system
    LanguageChoice.Portuguese -> Res.string.settings_language_name_pt
    LanguageChoice.English -> Res.string.settings_language_name_en
    LanguageChoice.Spanish -> Res.string.settings_language_name_es
}

/** O item "Idioma" das configurações do app: mostra o idioma de agora e abre a lista para trocar. */
@Composable
internal fun LanguageItem(language: AppLanguage) {
    val choice by language.choice.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }
    SettingsItem(Icons.Filled.Language, stringResource(Res.string.settings_language), stringResource(nameOf(choice)), { picking = true })
    if (picking) {
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text(stringResource(Res.string.settings_language)) },
            text = {
                Column {
                    for (option in LanguageChoice.entries) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.RadioButton) {
                                    picking = false
                                    if (option != choice) language.choose(option)
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = option == choice, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(stringResource(nameOf(option)), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(Res.string.action_cancel)) } },
        )
    }
}

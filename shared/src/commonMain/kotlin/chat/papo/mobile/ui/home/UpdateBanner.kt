package chat.papo.mobile.ui.home

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.update_banner
import chat.papo.mobile.resources.update_banner_dismiss
import chat.papo.mobile.resources.update_banner_open
import chat.papo.mobile.ui.components.LocalPlatformUi
import chat.papo.mobile.update.AvailableUpdate
import org.jetbrains.compose.resources.stringResource

/**
 * A faixa discreta de "Versão X disponível": "Ver" abre a página da release no navegador (o endereço já vem conferido
 * por `UpdateCheck`, e a plataforma ainda aplica a regra 6) e o X a dispensa para essa versão. O app não baixa nada.
 */
@Composable
internal fun UpdateBanner(update: AvailableUpdate, onDismiss: () -> Unit) {
    val platformUi = LocalPlatformUi.current
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.update_banner, update.version),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            // Sem aplicativo que abra o link não há o que mostrar aqui; a tela Sobre tem o aviso e a cópia do endereço.
            TextButton(onClick = { platformUi.openExternalUrl(update.url) }) { Text(stringResource(Res.string.update_banner_open)) }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(Res.string.update_banner_dismiss), modifier = Modifier.size(20.dp))
            }
        }
    }
}

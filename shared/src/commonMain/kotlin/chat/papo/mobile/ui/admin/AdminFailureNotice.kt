package chat.papo.mobile.ui.admin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import chat.papo.mobile.admin.AdminFailure
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.action_close
import org.jetbrains.compose.resources.stringResource

/** O aviso de por que a última mudança de administração não valeu, com a opção de fechá-lo; nada quando [failure] é nulo. */
@Composable
internal fun AdminFailureNotice(failure: AdminFailure?, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    if (failure == null) return
    Row(
        modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.errorContainer)
            .padding(start = 16.dp, top = 4.dp, bottom = 4.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            failure.text(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onDismiss) {
            Icon(Icons.Filled.Close, contentDescription = stringResource(Res.string.action_close), tint = MaterialTheme.colorScheme.onErrorContainer)
        }
    }
}

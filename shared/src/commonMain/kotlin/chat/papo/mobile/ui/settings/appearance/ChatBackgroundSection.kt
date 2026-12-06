package chat.papo.mobile.ui.settings.appearance

import org.jetbrains.compose.resources.StringResource
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.papo.mobile.account.ChatBackgroundStore
import chat.papo.mobile.media.PREVIEW_MAX_BYTES
import chat.papo.mobile.media.readAtMost
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.chat_background
import chat.papo.mobile.resources.chat_background_choose
import chat.papo.mobile.resources.chat_background_dim
import chat.papo.mobile.resources.chat_background_failed
import chat.papo.mobile.resources.chat_background_hint
import chat.papo.mobile.resources.chat_background_remove
import chat.papo.mobile.resources.chat_background_replace
import chat.papo.mobile.ui.chat.rememberBackgroundImage
import chat.papo.mobile.ui.components.LocalIoDispatcher
import chat.papo.mobile.ui.components.LocalPlatformUi
import chat.papo.mobile.ui.settings.SettingsPadding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/**
 * A imagem de fundo das conversas desta conta: escolher uma foto da galeria (reduzida em memória e guardada cifrada, ver
 * [ChatBackgroundStore]), trocar, tirar e o quanto a cor do tema a cobre, com a prévia logo acima.
 */
@Composable
fun ChatBackgroundSection(store: ChatBackgroundStore, hint: StringResource = Res.string.chat_background_hint) {
    val platform = LocalPlatformUi.current
    val io = LocalIoDispatcher.current
    val scope = rememberCoroutineScope()
    val background by store.state.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val pick = platform.rememberImagePicker { file ->
        busy = true
        failed = false
        scope.launch {
            val reduced = try {
                withContext(io) { file.readAtMost(PREVIEW_MAX_BYTES) }?.let { platform.shrinkImage(it, ChatBackgroundStore.MAX_PX) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (reduced != null) store.setImage(reduced) else failed = true
            busy = false
        }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = SettingsPadding, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(stringResource(Res.string.chat_background))
        Text(
            stringResource(hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val current = background
        if (current != null) {
            val image = rememberBackgroundImage(current, maxPx = PREVIEW_PX)
            Box(
                Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center,
            ) {
                image?.let { Image(it.painter, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha = current.dim)))
                Text(stringResource(Res.string.chat_background), style = MaterialTheme.typography.bodyLarge)
            }
            Text(stringResource(Res.string.chat_background_dim), style = MaterialTheme.typography.titleSmall)
            Slider(
                value = current.dim,
                onValueChange = { store.setDim(it, save = false) },
                onValueChangeFinished = store::saveDim,
                valueRange = 0f..ChatBackgroundStore.MAX_DIM,
            )
        }
        if (failed) {
            Text(stringResource(Res.string.chat_background_failed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = pick, enabled = !busy) {
                Text(stringResource(if (current == null) Res.string.chat_background_choose else Res.string.chat_background_replace))
            }
            if (current != null) {
                TextButton(onClick = { store.setImage(null) }, enabled = !busy) { Text(stringResource(Res.string.chat_background_remove)) }
            }
            if (busy) CircularProgressIndicator(Modifier.padding(start = 4.dp).height(24.dp))
        }
    }
}

/** A prévia não precisa da imagem inteira. */
private const val PREVIEW_PX = 720

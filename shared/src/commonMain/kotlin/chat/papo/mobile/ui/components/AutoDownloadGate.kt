package chat.papo.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.media.AutoDownloadSettings
import chat.papo.mobile.media.AutoMedia
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.media_tap_to_download
import org.jetbrains.compose.resources.stringResource

/** As escolhas do download automático; null fora do app (prévias de tela, testes), e então tudo baixa sozinho, como antes. */
val LocalAutoDownload = staticCompositionLocalOf<AutoDownloadSettings?> { null }

/**
 * Se a conversa pode buscar agora uma mídia: [open] quando a categoria dela baixa sozinha na rede de agora, ou quando a
 * pessoa pediu este item ([request]). Com a porta fechada, o que já está guardado no aparelho ainda aparece (ver
 * [rememberCached]): só a rede espera.
 */
@Stable
class AutoDownloadGate(val open: Boolean, val request: () -> Unit)

/**
 * A porta da mídia [kind] do item [item] (o id do anexo ou do embed): segue a rede de agora e as escolhas, sem buscar nada.
 * O pedido da pessoa vale enquanto o item estiver na composição; o que ele baixou fica no cache e aparece das próximas vezes.
 */
@Composable
fun rememberAutoDownloadGate(kind: AutoMedia, item: Any): AutoDownloadGate {
    val settings = LocalAutoDownload.current
    var requested by remember(item) { mutableStateOf(false) }
    val auto = if (settings == null) {
        true
    } else {
        val choice by settings.choice.collectAsStateWithLifecycle()
        val network by settings.network.kind.collectAsStateWithLifecycle()
        kind in choice.on(network)
    }
    return AutoDownloadGate(open = auto || requested, request = { requested = true })
}

/**
 * Se o recurso [name] já está guardado no aparelho (memória ou disco), sem ler nem buscar nada: null enquanto confere, e false
 * sem [name] (quem não precisa saber passa null).
 */
@Composable
fun rememberCached(session: AccountSession, name: String?): Boolean? =
    produceState<Boolean?>(if (name == null) false else null, session.accountId, name) {
        value = name?.let { session.media.has(it) } ?: false
    }.value

/**
 * O que fica no quadro de uma mídia que não baixou sozinha: o ícone de baixar num disco e, quando se sabe, o tamanho do
 * arquivo. Quem desenha o quadro cuida do toque, que pede a mídia ([AutoDownloadGate.request]).
 */
@Composable
fun AutoDownloadPlaceholder(sizeBytes: Long?, modifier: Modifier = Modifier) {
    val label = stringResource(Res.string.media_tap_to_download)
    Column(
        modifier.padding(8.dp).semantics { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(44.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Download, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
        }
        sizeBytes?.takeIf { it > 0 }?.let {
            Text(formatBytes(it), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

package chat.papo.mobile.ui.chat

import kotlinx.coroutines.CancellationException
import chat.papo.mobile.ui.components.PlatformImage
import chat.papo.mobile.ui.components.LocalPlatformUi
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.KlipyClient
import chat.papo.mobile.chat.KlipyFeed
import chat.papo.mobile.chat.KlipyFeedState
import chat.papo.mobile.chat.KlipyItem
import chat.papo.mobile.chat.KlipyKind
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.action_retry
import chat.papo.mobile.resources.emoji_search_clear
import chat.papo.mobile.resources.gif_failed
import chat.papo.mobile.resources.gif_none
import chat.papo.mobile.resources.gif_powered_by
import chat.papo.mobile.resources.gif_search
import chat.papo.mobile.resources.gif_send
import chat.papo.mobile.resources.sticker_search
import chat.papo.mobile.ui.components.rememberedPainter
import org.jetbrains.compose.resources.stringResource

/**
 * A aba de GIFs ou de figurinhas da gaveta de emoji: busca na KLIPY (em branco, os em alta) e a grade dos resultados, que pede a
 * próxima página ao chegar perto do fim. O toque num item chama [onPick], que o envia. As miniaturas vêm da KLIPY pelo [client]
 * e ficam só na memória dele: o que se folheia não vai para o disco.
 *
 * [gridModifier] vai em volta da grade (a gaveta põe ali a rolagem aninhada), como no seletor de emoji.
 */
@Composable
fun KlipyPicker(
    session: AccountSession,
    client: KlipyClient,
    kind: KlipyKind,
    onPick: (KlipyItem) -> Unit,
    modifier: Modifier = Modifier,
    gridModifier: Modifier = Modifier,
    onSearchFocusChange: (Boolean) -> Unit = {},
) {
    // O idioma do app, para a KLIPY escolher o que está em alta.
    val locale = Locale.current.language
    val scope = rememberCoroutineScope()
    val feed = remember(client, kind, locale) { KlipyFeed(scope) { q, page -> client.page(kind, q, page, locale) } }
    var query by rememberSaveable(kind) { mutableStateOf("") }
    LaunchedEffect(feed, query) { feed.search(query) }
    val state by feed.state.collectAsStateWithLifecycle()
    val gridState = rememberLazyStaggeredGridState()
    LaunchedEffect(query) { gridState.scrollToItem(0) }
    // Perto do fim da grade, a próxima página. O estado da busca entra na conta: uma página que ainda cabe inteira na tela (ou
    // a volta depois de tentar de novo) não muda o "perto do fim", e sem ele a próxima nunca seria pedida.
    LaunchedEffect(feed, gridState) {
        snapshotFlow {
            val info = gridState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            val near = info.totalItemsCount > 0 && last >= info.totalItemsCount - PREFETCH_ITEMS
            near to feed.state.value
        }.collect { (near, current) ->
            if (near && current is KlipyFeedState.Ready && current.hasNext && !current.loadingMore && !current.moreFailed) feed.more()
        }
    }

    Column(modifier) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(stringResource(if (kind == KlipyKind.Gifs) Res.string.gif_search else Res.string.sticker_search)) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(Res.string.emoji_search_clear))
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .onFocusChanged { onSearchFocusChange(it.isFocused) },
        )

        Box(gridModifier.weight(1f).fillMaxWidth()) {
            when (val current = state) {
                KlipyFeedState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center).size(32.dp))
                KlipyFeedState.Failed -> Failed(Modifier.align(Alignment.Center), feed::retry)
                is KlipyFeedState.Ready -> if (current.items.isEmpty()) {
                    Text(
                        stringResource(Res.string.gif_none),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp),
                    )
                } else {
                    LazyVerticalStaggeredGrid(
                        columns = StaggeredGridCells.Fixed(if (kind == KlipyKind.Gifs) GIF_COLUMNS else STICKER_COLUMNS),
                        state = gridState,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        verticalItemSpacing = 4.dp,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(current.items, key = { it.slug }) { item -> KlipyCell(session, client, item, onPick) }
                        if (current.loadingMore || current.moreFailed) {
                            item(key = ":more", span = StaggeredGridItemSpan.FullLine) {
                                Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                                    if (current.moreFailed) Failed(Modifier, feed::retry) else CircularProgressIndicator(Modifier.size(24.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
        // A atribuição que a KLIPY pede a quem usa a API, junto da busca e do conteúdo.
        Text(
            stringResource(Res.string.gif_powered_by),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        )
    }
}

@Composable
private fun KlipyCell(session: AccountSession, client: KlipyClient, item: KlipyItem, onPick: (KlipyItem) -> Unit) {
    val image = rememberKlipyPreview(client, item.previewUrl)
    val label = stringResource(Res.string.gif_send, item.title.ifBlank { item.slug })
    val sticker = item.kind == KlipyKind.Stickers
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio((item.width.toFloat() / item.height).coerceIn(MIN_ASPECT, MAX_ASPECT))
            .clip(RoundedCornerShape(8.dp))
            // A figurinha tem fundo transparente: o fundo só aparece enquanto a imagem não chega.
            .then(if (sticker && image != null) Modifier else Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh))
            .clickable(onClickLabel = label, role = Role.Button) { onPick(item) },
    ) {
        image?.let { Image(it.rememberedPainter(), contentDescription = label, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
    }
}

@Composable
private fun Failed(modifier: Modifier, onRetry: () -> Unit) {
    Column(modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            stringResource(Res.string.gif_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        TextButton(onClick = onRetry) { Text(stringResource(Res.string.action_retry)) }
    }
}

private const val GIF_COLUMNS = 2
private const val STICKER_COLUMNS = 3
private const val PREFETCH_ITEMS = 6

/** O lado maior com que a miniatura é decodificada: uma coluna de 2 na largura de um celular, com folga. */
private const val PREVIEW_PX = 400
private const val MIN_ASPECT = 0.5f
private const val MAX_ASPECT = 3f

/**
 * A miniatura de um item, decodificada pela plataforma (anima). Os bytes ficam só na memória do [KlipyClient] (ver
 * [KlipyClient.preview]): o que se folheia na KLIPY não vai para o disco. Esta função é a dona da imagem decodificada.
 */
@Composable
private fun rememberKlipyPreview(client: KlipyClient, url: String): PlatformImage? {
    val platform = LocalPlatformUi.current
    val image by produceState<PlatformImage?>(null, url) {
        value = try {
            client.preview(url)?.let { platform.decodeImage(it, PREVIEW_PX, animate = true) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null // sem a miniatura, o quadro fica com o fundo
        }
    }
    val current = image
    DisposableEffect(current) { onDispose { current?.close() } }
    LifecycleStartEffect(current) {
        current?.start()
        onStopOrDispose { current?.stop() }
    }
    return current
}

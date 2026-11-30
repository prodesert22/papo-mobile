package chat.papo.mobile.ui.media

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay
import chat.papo.mobile.ui.components.formatBytes
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.window.DialogProperties
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.account.ServerUrl
import chat.papo.mobile.chat.Message
import chat.papo.mobile.chat.safeLink
import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.media.PlayableMedia
import chat.papo.mobile.media.PlaybackFailure
import chat.papo.mobile.media.playableAttachment
import chat.papo.mobile.media.relayVideo
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.viewer_share_failed
import chat.papo.mobile.resources.viewer_share
import chat.papo.mobile.resources.viewer_saved
import chat.papo.mobile.resources.viewer_save_failed
import chat.papo.mobile.resources.viewer_save
import chat.papo.mobile.resources.action_retry
import chat.papo.mobile.resources.msg_download
import chat.papo.mobile.resources.video_download_failed
import chat.papo.mobile.resources.video_embed_failed_not_found
import chat.papo.mobile.resources.video_embed_failed_unavailable
import chat.papo.mobile.resources.video_failed_forbidden
import chat.papo.mobile.resources.video_failed_gone
import chat.papo.mobile.resources.video_failed_network
import chat.papo.mobile.resources.video_failed_not_found
import chat.papo.mobile.resources.video_failed_rate_limited
import chat.papo.mobile.resources.video_failed_session_ended
import chat.papo.mobile.resources.video_failed_unavailable
import chat.papo.mobile.resources.video_failed_unsupported
import chat.papo.mobile.resources.video_open_in_browser
import chat.papo.mobile.ui.components.LocalPlatformUi
import chat.papo.mobile.ui.components.VideoPlayerState
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Um vídeo que toca numa conversa, no cartão ou em tela cheia: a chave (a do cartão, ou a da mídia na tela cheia), o ponto em
 * que ele está, se está pausado ([paused]) e, na tela cheia, o cartão de onde ela foi aberta ([returnTo]), que volta a tocá-lo
 * quando ela fecha.
 *
 * A [positionMs] e o [paused] não são estado observável de propósito: mudam enquanto o vídeo toca e só importam quando se salva
 * (girar o aparelho) ou se recria o player, então escrevê-los não recompõe a conversa. O [Saver] os lê na hora de salvar.
 */
internal class PlayingVideo(
    val key: String,
    var positionMs: Long = 0L,
    val returnTo: String? = null,
    var paused: Boolean = false,
) {
    companion object {
        val Saver: Saver<PlayingVideo?, Any> = Saver(
            save = { video -> video?.let { listOf(it.key, it.positionMs, it.returnTo ?: "", it.paused) } },
            restore = { saved ->
                val parts = saved as? List<*>
                val key = parts?.getOrNull(0) as? String
                val position = parts?.getOrNull(1) as? Long
                val returnTo = (parts?.getOrNull(2) as? String)?.takeIf { it.isNotEmpty() }
                val paused = parts?.getOrNull(3) as? Boolean ?: false
                if (key == null || position == null) null else PlayingVideo(key, position, returnTo, paused)
            },
        )
    }
}

/**
 * O que o visualizador abre: a [media] e a origem dela. De um anexo, o [attachment] que o **Baixar** salva; de um embed
 * (o relay do servidor), [attachment] é null e [pageUrl] é a página do embed, que o **Abrir no navegador** abre
 * (null se o embed não tem uma URL `http` ou `https`).
 */
internal data class OpenVideo(
    val media: PlayableMedia,
    val attachment: AttachmentDto?,
    val pageUrl: String? = null,
    /** A mensagem do [attachment], para gravá-lo como bloqueado se o servidor responder 410; null de um embed. */
    val messageId: String? = null,
) {
    /** Só há dois jeitos de chegar aqui: anexo (tem arquivo para baixar) ou embed (só o relay, sem arquivo). */
    val isEmbed: Boolean get() = attachment == null
}

/**
 * Refaz o [OpenVideo] de [key] a partir das [messages], que são de quem dá o servidor: depois de girar o aparelho só a
 * chave sobrevive (a mídia não se salva). Null se nenhum anexo nem embed toca mais com essa chave, por exemplo porque a
 * mensagem foi apagada ou os embeds dela foram trocados.
 */
internal fun findOpenVideo(server: ServerUrl, messages: List<Message>, key: String): OpenVideo? {
    for (message in messages) {
        for (attachment in message.attachments) {
            val media = playableAttachment(server, attachment) ?: continue
            if (media.key == key) return OpenVideo(media, attachment, messageId = message.id)
        }
        for (embed in message.embeds) {
            val media = relayVideo(server, embed) ?: continue
            if (media.key == key) return OpenVideo(media, attachment = null, pageUrl = webLink(embed.url))
        }
    }
    return null
}

/** O link da web de [url], ou null se não for um: a regra é a de [safeLink] (só `http` e `https`, regra 6). */
internal fun webLink(url: String?): String? = safeLink(url)

/** O que o painel de falha oferece além de fechar. */
internal data class FailureActions(val retry: Boolean, val download: Boolean, val browser: Boolean = false)

/**
 * Repetir só faz sentido onde a falha pode passar sozinha ([PlaybackFailure.RateLimited], [PlaybackFailure.Unavailable]
 * e [PlaybackFailure.Network]); sem sessão ([PlaybackFailure.SessionEnded]), sem acesso, sem arquivo e formato sem
 * suporte, o mesmo pedido falharia igual. Baixar precisa de um arquivo no servidor ([canDownload]) e de um pedido que
 * ainda possa dar certo, e é a saída do formato que o aparelho não toca. O vídeo de embed não tem arquivo, e a saída
 * dele é a página de origem no navegador ([canOpenInBrowser]), onde o pedido não adianta repetir: relay que não serve
 * o vídeo, vídeo que mudou ou formato que o aparelho não toca. Sem sessão ou sem acesso, nem a página resolve.
 */
internal fun failureActions(failure: PlaybackFailure, canDownload: Boolean, canOpenInBrowser: Boolean = false): FailureActions =
    when (failure) {
        PlaybackFailure.SessionEnded, PlaybackFailure.Forbidden -> FailureActions(retry = false, download = false)
        PlaybackFailure.NotFound, PlaybackFailure.Gone -> FailureActions(retry = false, download = false, browser = canOpenInBrowser)
        PlaybackFailure.Unsupported -> FailureActions(retry = false, download = canDownload, browser = canOpenInBrowser)
        PlaybackFailure.RateLimited, PlaybackFailure.Unavailable, PlaybackFailure.Network ->
            FailureActions(retry = true, download = canDownload)
    }

/**
 * O texto de cada falha. No vídeo de [embed] o servidor é quem o busca na origem, então 404 (o relay não serve este
 * vídeo) e 5xx (a origem falhou, ou as vagas do relay estão cheias) dizem isso, e não "enviar" como no anexo.
 */
internal fun failureMessage(failure: PlaybackFailure, embed: Boolean): StringResource = when (failure) {
    PlaybackFailure.SessionEnded -> Res.string.video_failed_session_ended
    PlaybackFailure.Forbidden -> Res.string.video_failed_forbidden
    PlaybackFailure.NotFound -> if (embed) Res.string.video_embed_failed_not_found else Res.string.video_failed_not_found
    PlaybackFailure.Gone -> Res.string.video_failed_gone
    PlaybackFailure.RateLimited -> Res.string.video_failed_rate_limited
    PlaybackFailure.Unavailable -> if (embed) Res.string.video_embed_failed_unavailable else Res.string.video_failed_unavailable
    PlaybackFailure.Unsupported -> Res.string.video_failed_unsupported
    PlaybackFailure.Network -> Res.string.video_failed_network
}

/** Último ponto conhecido do vídeo: um campo comum, sem recompor, lido só quando o player é recriado. */
private class Resume(var positionMs: Long)

/**
 * Tela cheia do vídeo, em fundo preto: o player da plataforma, que fala com o servidor pelo `PapoClient` da [session] dona
 * da mensagem, com os controles do app por cima ([VideoControls]) e a barra de título com o botão de fechar, que aparece e
 * some junto com eles. Se o player desiste, o painel diz o motivo e oferece o que ainda adianta (ver [failureActions]);
 * **Tentar de novo** recria o player no último ponto conhecido.
 *
 * [startAtMs] é só o ponto de partida; [onPosition] recebe o ponto atual enquanto toca.
 */
@Composable
internal fun VideoViewer(
    session: AccountSession,
    video: OpenVideo,
    startAtMs: Long,
    onPosition: (Long) -> Unit,
    onPaused: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val platform = LocalPlatformUi.current
    val uriHandler = LocalUriHandler.current
    val download = video.attachment?.let { rememberAttachmentDownload(session, it) }
    // Salvar e Compartilhar do vídeo anexado, como no visualizador de imagem: o de um link não tem arquivo do servidor para entregar.
    val scope = rememberCoroutineScope()
    var notice by remember { mutableStateOf<StringResource?>(null) }
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(NOTICE_MS)
            notice = null
        }
    }
    val exportable = video.attachment?.let { attachment -> video.messageId?.let { attachment to it } }
    val saveAction = remember(session, exportable?.first?.id) {
        exportable?.let { (attachment, messageId) ->
            ViewerAction(scope, onDone = { ok -> notice = if (ok) Res.string.viewer_saved else Res.string.viewer_save_failed }) { onProgress ->
                saveAttachment(platform, session, messageId, attachment, onProgress)
            }
        }
    }
    val shareAction = remember(session, exportable?.first?.id) {
        exportable?.let { (attachment, messageId) ->
            ViewerAction(scope, onDone = { ok -> if (!ok) notice = Res.string.viewer_share_failed }) { onProgress ->
                shareAttachment(platform, session, messageId, attachment, onProgress)
            }
        }
    }
    var attempt by remember { mutableIntStateOf(0) }
    var failure by remember { mutableStateOf<PlaybackFailure?>(null) }
    val playerState = remember { VideoPlayerState() }
    // Pausado ou terminado aqui, o vídeo volta parado ao cartão quando a tela cheia fecha ([onPaused]).
    val currentOnPaused by rememberUpdatedState(onPaused)
    LaunchedEffect(playerState) {
        snapshotFlow { !playerState.playWhenReady || playerState.ended }.collect { currentOnPaused(it) }
    }
    // A barra de título acompanha os controles do vídeo: some com eles e deixa o vídeo limpo.
    val controls = rememberVideoControlsVisibility(playerState)
    val resume = remember { Resume(startAtMs) }
    // 410: o anexo foi bloqueado pela moderação. Gravá-lo troca o cartão pelo aviso e, sem o vídeo tocável, a tela se fecha.
    LaunchedEffect(failure) {
        val messageId = video.messageId
        val attachment = video.attachment
        if (failure == PlaybackFailure.Gone && messageId != null && attachment != null) {
            session.chat.markBlocked(messageId, attachment.id)
        }
    }
    // Enquanto o vídeo está aberto as capas dos cartões esperam: o player e elas disputariam o limite de pedidos.
    DisposableEffect(session) {
        session.videoPosters.playerOpened()
        onDispose { session.videoPosters.playerClosed() }
    }
    // Tela cheia de verdade: sem a largura padrão do diálogo e sem deixar a janela ao redor das barras do sistema. A
    // barra de título abaixo já respeita os recuos, então nada importante fica sob elas.
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // As barras ficam escondidas enquanto o visualizador está aberto, com o player ou com o painel de falha no lugar dele.
        platform.HideSystemBars()
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val failed = failure
            if (failed == null) {
                // O ponto de partida é fixado por tentativa: mudá-lo durante a reprodução não pode reiniciar o player.
                val startAt = remember(attempt) { resume.positionMs }
                key(attempt) {
                    platform.VideoPlayer(
                        client = session.client,
                        media = video.media,
                        startAtMs = startAt,
                        startPaused = false,
                        modifier = Modifier.fillMaxSize(),
                        state = playerState,
                        onPosition = {
                            resume.positionMs = it
                            onPosition(it)
                        },
                        onFailure = { failure = it },
                    )
                }
                VideoControls(playerState, controls, Modifier.fillMaxSize())
            } else {
                FailurePanel(
                    message = failureMessage(failed, embed = video.isEmbed),
                    actions = failureActions(failed, canDownload = download != null, canOpenInBrowser = video.pageUrl != null),
                    download = download,
                    onRetry = {
                        failure = null
                        attempt++
                    },
                    onOpenInBrowser = { video.pageUrl?.let { openInBrowser(uriHandler, it) } },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            // Sem o player (painel de falha) não há controles, e o título com o fechar fica sempre à vista.
            AnimatedVisibility(
                visible = controls.visible || failure != null,
                modifier = Modifier.align(Alignment.TopStart),
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                ViewerTopBar(
                    title = video.media.title,
                    counter = null,
                    onDismiss = onDismiss,
                    subtitle = downloadSubtitle(saveAction, shareAction, idle = video.attachment?.sizeBytes?.takeIf { it > 0 }?.let(::formatBytes)),
                ) {
                    saveAction?.let { ActionButton(it, Icons.Filled.Download, Res.string.viewer_save) }
                    shareAction?.let { ActionButton(it, Icons.Filled.Share, Res.string.viewer_share) }
                }
            }
            notice?.let { Notice(it, Modifier.align(Alignment.BottomCenter)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FailurePanel(
    message: StringResource,
    actions: FailureActions,
    download: AttachmentDownload?,
    onRetry: () -> Unit,
    onOpenInBrowser: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.padding(horizontal = 24.dp, vertical = 72.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = Color.White, modifier = Modifier.size(40.dp))
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(message),
            style = MaterialTheme.typography.bodyLarge,
            color = Color.White,
            textAlign = TextAlign.Center,
        )
        if (actions.retry || actions.browser || (actions.download && download != null)) {
            Spacer(Modifier.height(20.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (actions.retry) {
                    Button(onClick = onRetry, colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)) {
                        Text(stringResource(Res.string.action_retry))
                    }
                }
                if (actions.browser) {
                    OutlinedButton(
                        onClick = onOpenInBrowser,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(Res.string.video_open_in_browser))
                    }
                }
                if (actions.download && download != null) {
                    OutlinedButton(
                        onClick = download::start,
                        enabled = !download.downloading,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White, disabledContentColor = Color.White.copy(alpha = 0.6f)),
                    ) {
                        if (download.downloading) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                        } else {
                            Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(Res.string.msg_download))
                    }
                }
            }
            if (download?.failed == true) {
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(Res.string.video_download_failed),
                    style = MaterialTheme.typography.labelLarge,
                    color = DownloadFailedColor,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** O vermelho de erro do tema escuro, legível sobre o preto nos dois temas do app. */
private val DownloadFailedColor = Color(0xFFFFB4AB)

/**
 * Abre [url] (já filtrada por [webLink]) no navegador do aparelho. Sem um aplicativo que a abra o Compose lança
 * [IllegalArgumentException]; não há o que mostrar além de nada acontecer, e a mensagem do erro leva a URL, que não vai
 * a lugar nenhum.
 */
internal fun openInBrowser(handler: UriHandler, url: String) {
    try {
        handler.openUri(url)
    } catch (_: IllegalArgumentException) {
        // Sem navegador instalado: o botão não tem como avisar, e a falha de abrir uma página não derruba o visualizador.
    }
}

package chat.papo.mobile.platform

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.ktor.KtorDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.compose.ContentFrame
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import chat.papo.mobile.data.api.PapoClient
import chat.papo.mobile.media.PlayableMedia
import chat.papo.mobile.media.PlaybackFailure
import chat.papo.mobile.ui.components.VideoPlayerCommands
import chat.papo.mobile.ui.components.VideoPlayerState
import kotlinx.coroutines.delay
import kotlin.math.abs

/** De quanto em quanto tempo a posição vai para a tela guardá-la (girar o aparelho) enquanto o vídeo toca. */
private const val POSITION_INTERVAL_MS = 1_000L

/** Num player adotado, a diferença de ponto abaixo da qual ele segue de onde está, sem buscar (o ponto que a tela guarda anda de segundo em segundo). */
private const val ADOPT_SEEK_TOLERANCE_MS = 1_500L

/** De quanto em quanto tempo o [VideoPlayerState] recebe o ponto e o trecho baixado enquanto o vídeo toca: a barra anda sem saltos. */
private const val STATE_INTERVAL_MS = 250L

/**
 * Fonte de dados dos players: os pedidos saem pelo `http` do [client], o da conta dona do vídeo.
 * Dele vêm o cookie `Auth` (regra 4), a única renovação depois de um 401 e o motor, o mesmo OkHttp
 * do resto do app (regra 16). Sem `CacheDataSource`: nada vai para o disco (regra 8). O `Range` sai
 * da posição que o player pede, e um 416 no fim do arquivo é uma leitura vazia, não um erro.
 */
@OptIn(UnstableApi::class)
fun papoDataSourceFactory(client: PapoClient): DataSource.Factory = KtorDataSource.Factory(client.http)

/** A tag do diagnóstico do player no logcat: `adb shell setprop log.tag.PapoVideo DEBUG` o liga. Desligado, nada é registrado. */
private const val VIDEO_LOG_TAG = "PapoVideo"

/**
 * O que o player faz de rede e de estado, para achar de onde vem um vídeo lento: cada carga (bytes, tempo e `Content-Range`), a
 * banda que o Media3 estima, o formato (taxa de bits e tamanho) e cada troca de estado. Só o caminho do endereço, nunca cookie,
 * cabeçalho de pedido nem o endereço inteiro (regra 5).
 */
@OptIn(UnstableApi::class)
private class VideoDiagnostics : AnalyticsListener {
    private fun log(text: String) {
        Log.d(VIDEO_LOG_TAG, text)
    }

    private fun LoadEventInfo.describe(): String {
        val range = responseHeaders["Content-Range"]?.firstOrNull() ?: responseHeaders["Content-Length"]?.firstOrNull()?.let { "length $it" }
        return "${uri.encodedPath} $bytesLoaded B em $loadDurationMs ms (${range ?: "sem tamanho"})"
    }

    override fun onLoadCompleted(eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData) =
        log("carga terminou: ${loadEventInfo.describe()}")

    override fun onLoadCanceled(eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData) =
        log("carga cancelada: ${loadEventInfo.describe()}")

    override fun onLoadError(
        eventTime: AnalyticsListener.EventTime,
        loadEventInfo: LoadEventInfo,
        mediaLoadData: MediaLoadData,
        error: java.io.IOException,
        wasCanceled: Boolean,
    ) = log("erro de carga: ${error.javaClass.simpleName} em ${loadEventInfo.describe()} (cancelada=$wasCanceled)")

    override fun onBandwidthEstimate(eventTime: AnalyticsListener.EventTime, totalLoadTimeMs: Int, totalBytesLoaded: Long, bitrateEstimate: Long) =
        log("banda estimada: ${bitrateEstimate / 1000} kbit/s ($totalBytesLoaded B em $totalLoadTimeMs ms)")

    override fun onDownstreamFormatChanged(eventTime: AnalyticsListener.EventTime, mediaLoadData: MediaLoadData) {
        val format = mediaLoadData.trackFormat ?: return
        log("formato: ${format.sampleMimeType} ${format.width}x${format.height} ${format.bitrate / 1000} kbit/s")
    }

    override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
        val name = when (state) {
            Player.STATE_IDLE -> "ocioso"
            Player.STATE_BUFFERING -> "carregando"
            Player.STATE_READY -> "pronto"
            else -> "terminou"
        }
        log("estado: $name em ${eventTime.currentPlaybackPositionMs} ms (buffer ${eventTime.totalBufferedDurationMs} ms)")
    }
}

/** Quanto tempo um player sem dono espera que outra tela o adote antes de ser liberado. */
private const val HANDOFF_GRACE_MS = 2_000L

/**
 * Os players em uso, para um vídeo passar de uma tela a outra sem baixar de novo: o cartão que abre a tela cheia (ou o
 * visualizador de várias mídias) entrega o player que já tem o trecho baixado e o ponto. O buffer fica só na memória do
 * player, como antes; nada vai para o disco (regra 8).
 *
 * Um player vale para o par (conta, mídia): o [PapoClient] é o da conta dona do vídeo (regra 4), comparado por identidade.
 * Cada tela que o usa é um dono; o cartão e a tela cheia podem se sobrepor por um quadro, e o player passa sem parar. Sem
 * dono, ele pausa na hora (o cartão rolou para fora, a tela fechou) e espera [HANDOFF_GRACE_MS] por quem o adote; senão é
 * liberado, e continua havendo um player por vez (o servidor limita os pedidos, e o relay tem poucas vagas). Tudo na thread
 * principal, onde a composição roda.
 */
@OptIn(UnstableApi::class)
private object PlayerHandoff {
    private class Entry(val client: PapoClient, val key: String, val player: ExoPlayer) {
        var owners = 0
        var pendingRelease: Runnable? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private val entries = mutableListOf<Entry>()

    fun acquire(context: Context, client: PapoClient, key: String): ExoPlayer {
        val entry = entries.firstOrNull { it.client === client && it.key == key }
            ?: Entry(client, key, newPlayer(context, client)).also(entries::add)
        entry.pendingRelease?.let(main::removeCallbacks)
        entry.pendingRelease = null
        entry.owners++
        return entry.player
    }

    fun release(player: ExoPlayer) {
        val entry = entries.firstOrNull { it.player === player } ?: return
        entry.owners--
        if (entry.owners > 0) return
        player.pause()
        val release = Runnable {
            entries.remove(entry)
            entry.player.release()
        }
        entry.pendingRelease = release
        main.postDelayed(release, HANDOFF_GRACE_MS)
    }

    private fun newPlayer(context: Context, client: PapoClient): ExoPlayer = ExoPlayer.Builder(
        context.applicationContext,
        DefaultMediaSourceFactory(papoDataSourceFactory(client)).setLoadErrorHandlingPolicy(PapoLoadErrorPolicy),
    )
        // Vídeo é mídia: pede o foco de áudio (pausa quando outro app toma o som, como uma chamada)
        // e pausa sozinho se o fone for desconectado.
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            true,
        )
        .setHandleAudioBecomingNoisy(true)
        .build()
}

/**
 * Um dono do `ExoPlayer` de [key] ([PlayerHandoff]): pega o player quando o `remember` entra na composição e o devolve
 * ao sair dela, inclusive se a composição for abandonada antes de aplicada (regra 7). Quem o libera de fato é o
 * [PlayerHandoff], quando ninguém mais o quer.
 */
@OptIn(UnstableApi::class)
private class PlayerHolder(context: Context, client: PapoClient, key: String) : RememberObserver {
    val player: ExoPlayer = PlayerHandoff.acquire(context, client, key)
    private var returned = false

    override fun onRemembered() = Unit

    override fun onForgotten() = giveBack()

    override fun onAbandoned() = giveBack()

    private fun giveBack() {
        if (returned) return
        returned = true
        PlayerHandoff.release(player)
    }
}

/**
 * Escreve em [state] o que o [player] diz de si. "Carregando" é querer tocar sem ter dados (abrindo ou esperando o que baixar):
 * pausado, o player não está carregando para quem olha, ainda que baixe adiante.
 */
private fun VideoPlayerState.publish(player: Player) {
    val playbackState = player.playbackState
    val wantsToPlay = player.playWhenReady
    update(
        playWhenReady = wantsToPlay,
        loading = wantsToPlay && (playbackState == Player.STATE_BUFFERING || playbackState == Player.STATE_IDLE),
        ended = playbackState == Player.STATE_ENDED,
        positionMs = player.currentPosition.coerceAtLeast(0L),
        durationMs = player.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0L) ?: 0L,
        bufferedMs = player.bufferedPosition.coerceAtLeast(0L),
    )
}

/**
 * O player de vídeo do Android: um `ExoPlayer` por composição, que desenha só a superfície do vídeo; os controles são da
 * tela comum, que fala com o player pelo [state]. O contrato está em `PlatformUi.VideoPlayer`.
 *
 * O player vale para o par ([client], [media]); [startAtMs] só conta na primeira composição, porque a tela devolve a posição
 * que recebe de [onPosition] e ela não pode reiniciar o vídeo.
 *
 * A superfície é uma `TextureView`, e não a `SurfaceView` que o Media3 usa por padrão: o cartão do chat tem cantos
 * arredondados e fica numa `LazyColumn`, e o visualizador passa as páginas num `HorizontalPager`. A `SurfaceView` é uma
 * janela à parte, que não recorta em cantos arredondados nem acompanha a rolagem quadro a quadro; a `TextureView` é uma
 * view comum, recortada e movida como o resto. O custo é uma cópia a mais por quadro na GPU.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun AndroidVideoPlayer(
    client: PapoClient,
    media: PlayableMedia,
    startAtMs: Long,
    startPaused: Boolean,
    modifier: Modifier,
    state: VideoPlayerState,
    onPosition: (Long) -> Unit,
    onFailure: (PlaybackFailure) -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentOnPosition by rememberUpdatedState(onPosition)
    val currentOnFailure by rememberUpdatedState(onFailure)
    val player = remember(client, media.key) { PlayerHolder(context, client, media.key) }.player

    DisposableEffect(player, state) {
        fun reportPosition() {
            // Terminado, o próximo ponto de partida é o começo; ficar no fim reabriria um vídeo parado.
            currentOnPosition(if (player.playbackState == Player.STATE_ENDED) 0L else player.currentPosition)
        }

        var failed = false
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // O player só chega aqui depois da política de repetição: o motivo é definitivo.
                if (failed) return
                failed = true
                currentOnFailure(failureOf(error.cause, error.errorCode))
            }

            override fun onEvents(source: Player, events: Player.Events) = state.publish(source)

            override fun onRenderedFirstFrame() {
                state.hasPicture = true
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying) reportPosition()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) reportPosition()
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) reportPosition()
            }
        }
        val commands = object : VideoPlayerCommands {
            override fun play() {
                // Parado pelo ciclo de vida (`ON_STOP`) o player precisa abrir o vídeo de novo antes de tocar.
                if (!failed && player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            }

            override fun pause() = player.pause()

            override fun seekTo(positionMs: Long) = player.seekTo(positionMs)
        }
        state.attach(commands)
        player.addListener(listener)
        val diagnostics = if (Log.isLoggable(VIDEO_LOG_TAG, Log.DEBUG)) VideoDiagnostics() else null
        diagnostics?.let(player::addAnalyticsListener)
        // Um player adotado de outra tela ([PlayerHandoff]) já tem este vídeo aberto, com o trecho baixado: continua dali, e só
        // busca se o ponto pedido for outro (uma busca dentro do trecho baixado não pede nada ao servidor). Os outros abrem o vídeo.
        val start = startAtMs.coerceAtLeast(0L)
        if (player.currentMediaItem?.localConfiguration?.uri?.toString() == media.url && player.playbackState != Player.STATE_IDLE) {
            if (abs(player.currentPosition - start) > ADOPT_SEEK_TOLERANCE_MS) player.seekTo(start)
        } else {
            player.setMediaItem(MediaItem.fromUri(media.url), start)
        }
        player.playWhenReady = !startPaused
        state.publish(player)

        // O vídeo só carrega com a tela visível. Ao sair, pausa e para de baixar: em segundo plano o
        // sistema derruba a rede do app, e a falha de carga chegaria como erro na volta; a conexão
        // aberta também prenderia uma das poucas vagas do relay do servidor. Voltar não retoma
        // sozinho (`playWhenReady` fica falso): quem retoma é o usuário, do mesmo ponto.
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> if (!failed && player.playbackState == Player.STATE_IDLE) player.prepare()
                Lifecycle.Event.ON_STOP -> if (!failed) {
                    player.pause()
                    reportPosition()
                    player.stop()
                }
                else -> Unit
            }
        }
        // Numa tela já iniciada o registro repete ON_START: é ele que dá o primeiro `prepare`.
        lifecycle.addObserver(observer)

        onDispose {
            lifecycle.removeObserver(observer)
            diagnostics?.let(player::removeAnalyticsListener)
            player.removeListener(listener)
            state.detach(commands)
        }
    }

    // O ponto vai para o estado em passos curtos, e para a tela guardá-lo a cada segundo, para um giro de aparelho voltar ao mesmo ponto.
    LaunchedEffect(player, state) {
        var sinceReport = 0L
        while (true) {
            delay(STATE_INTERVAL_MS)
            if (!player.isPlaying) continue
            state.publish(player)
            sinceReport += STATE_INTERVAL_MS
            if (sinceReport >= POSITION_INTERVAL_MS) {
                sinceReport = 0L
                currentOnPosition(player.currentPosition)
            }
        }
    }

    // A tela fica acesa enquanto o vídeo quer tocar, como o `PlayerView` fazia sozinho; pausado ou terminado ela volta ao tempo normal.
    val view = LocalView.current
    LaunchedEffect(view, state) {
        snapshotFlow { state.playWhenReady && !state.ended }.collect { view.keepScreenOn = it }
    }
    DisposableEffect(view) { onDispose { view.keepScreenOn = false } }

    // O preto é o fundo do vídeo, que fica inteiro (`Fit`) com tarjas se a caixa tem outra proporção. Antes do primeiro
    // quadro a própria `ContentFrame` cobre a superfície de preto; quem quer outra coisa ali põe por cima (a capa do cartão).
    ContentFrame(
        player = player,
        modifier = modifier.background(Color.Black),
        surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
        contentScale = ContentScale.Fit,
        artwork = null,
    )
}

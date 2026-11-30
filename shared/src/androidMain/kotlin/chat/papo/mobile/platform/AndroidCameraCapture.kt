package chat.papo.mobile.platform

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import chat.papo.mobile.chat.MAX_ATTACHMENT_BYTES
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.media.CameraProblem
import chat.papo.mobile.media.PhotoNormalizer
import chat.papo.mobile.media.RecordedVideo
import chat.papo.mobile.media.VIDEO_MAX_SECONDS
import chat.papo.mobile.media.capturedPhoto
import chat.papo.mobile.media.decideVideo
import chat.papo.mobile.media.photoFileName
import chat.papo.mobile.media.uprightPhoto
import chat.papo.mobile.media.videoFileName
import chat.papo.mobile.ui.components.PlatformImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.Instant

/** O que o aplicativo de câmera pode fazer com o endereço da captura: gravar a foto e relê-la. */
private const val CAPTURE_GRANT = Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION

/**
 * O aplicativo de câmera do sistema com o endereço onde ele escreve a foto (`EXTRA_OUTPUT`). A concessão que acompanha o
 * endereço é de escrita e de leitura, a mesma que o Android dá sozinho a um `ACTION_IMAGE_CAPTURE`: há aplicativos de câmera
 * (o da Samsung) que releem a foto que acabaram de gravar para mostrar a confirmação, e sem a leitura ela aparece preta e a
 * foto não volta. O que se lê é só a própria foto: o provedor ([PhotoCaptureProvider]) recusa o que não for a captura em
 * curso. O resultado é só "tirou" ou "desistiu"; a foto está na memória do app, não no resultado.
 */
private object CaptureToUri : ActivityResultContract<Uri, Boolean>() {
    override fun createIntent(context: Context, input: Uri): Intent =
        Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, input).apply {
            // O `ClipData` leva a concessão ao aplicativo de câmera, que o sistema escolhe.
            clipData = ClipData.newRawUri(PhotoCapture.NAME, input)
            addFlags(CAPTURE_GRANT)
        }

    override fun parseResult(resultCode: Int, intent: Intent?): Boolean = resultCode == Activity.RESULT_OK
}

/** Como terminou a gravação do vídeo no aplicativo de câmera: [completed] é o `RESULT_OK`; [returned], o endereço que ele devolveu em `data`, se devolveu. */
internal class VideoResult(val completed: Boolean, val returned: Uri?)

/**
 * O aplicativo de câmera do sistema gravando um vídeo na entrada da galeria que o app criou ([GalleryVideos]): o endereço dela
 * vai em `EXTRA_OUTPUT`, com a concessão de escrita e de leitura (a mesma da foto) levada pelo `ClipData` ao aplicativo que o
 * sistema escolher. O `MediaRecorder` do aplicativo de câmera grava nele como em qualquer arquivo; sem `EXTRA_OUTPUT` os limites
 * abaixo fazem o aplicativo do AOSP quebrar. Pede no máximo [VIDEO_MAX_SECONDS] segundos e o maior arquivo que o envio aceita,
 * na qualidade alta. Os dois limites são pedidos: há aplicativos que os ignoram, e o app confere o tamanho ao anexar.
 */
private object RecordVideo : ActivityResultContract<Uri, VideoResult>() {
    override fun createIntent(context: Context, input: Uri): Intent =
        Intent(MediaStore.ACTION_VIDEO_CAPTURE)
            .putExtra(MediaStore.EXTRA_OUTPUT, input)
            .putExtra(MediaStore.EXTRA_SIZE_LIMIT, MAX_ATTACHMENT_BYTES)
            .putExtra(MediaStore.EXTRA_DURATION_LIMIT, VIDEO_MAX_SECONDS)
            .putExtra(MediaStore.EXTRA_VIDEO_QUALITY, 1)
            .apply {
                clipData = ClipData.newRawUri(input.lastPathSegment ?: "video", input)
                addFlags(CAPTURE_GRANT)
            }

    override fun parseResult(resultCode: Int, intent: Intent?): VideoResult = VideoResult(resultCode == Activity.RESULT_OK, intent?.data)
}

/**
 * Fecha a gravação: decide qual é o vídeo ([decideVideo]), publica a entrada do app se é ela, e apaga a entrada quando não
 * serve (desistência, falha ou arquivo vazio) para não deixar lixo na galeria. Roda até o fim mesmo que quem pediu saia no
 * meio: interromper depois de a câmera gravar deixaria uma entrada pendente ou um vídeo que o app não entregou. A entrada que a
 * câmera ignorou e devolveu outro endereço é apagada; o outro endereço não é do app e fica como está. Uma publicação que o
 * `MediaStore` recusa vira [RecordedVideo.None].
 */
internal suspend fun settleVideo(videos: GalleryVideos, result: VideoResult, own: Uri?): RecordedVideo<Uri> = withContext(NonCancellable + Dispatchers.IO) {
    val ownHasBytes = result.completed && own != null && videos.hasBytes(own)
    val decided = decideVideo(result.completed, own, ownHasBytes, result.returned?.takeIf(::isGalleryUri))
    val settled = if (decided is RecordedVideo.Own && !videos.publish(decided.uri)) RecordedVideo.None else decided
    if (own != null && !(settled is RecordedVideo.Own)) videos.discard(own)
    settled
}

/**
 * O endereço que o aplicativo de câmera devolveu é um item da galeria do sistema (`content://media/…`)? Só esse é aceito. O
 * resultado vem de outro aplicativo, e o app o abriria com os próprios privilégios: um `content://` de um provedor do próprio
 * Papo (as imagens das notificações, a foto em memória, o que foi compartilhado) ou um `file://` de dentro dele seria lido e
 * enviado como anexo a pedido de quem não pode lê-lo ("confused deputy"). Fora da galeria, o vídeo devolvido é ignorado.
 */
fun isGalleryUri(uri: Uri): Boolean = uri.scheme == ContentResolver.SCHEME_CONTENT && uri.authority == MediaStore.AUTHORITY

/** O aparelho tem câmera e há um aplicativo que atende [action] (o manifesto declara a consulta, que o Android 11 exige)? */
internal fun cameraAppAvailable(context: Context, action: String): Boolean {
    val packages = context.packageManager
    return packages.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) && Intent(action).resolveActivity(packages) != null
}

/**
 * Entrega o resultado de uma captura encerrada ([PhotoCaptureStore.finish]): a foto como anexo, ou o problema. Quem desistiu
 * não recebe nada. Sem captura em curso (o app foi recriado e a memória se foi, ou o bloqueio a apagou) um "tirou" vira
 * [CameraProblem.Failed]. A foto que o EXIF manda girar (a de retrato, num celular) é regravada em pé por [normalizer] antes
 * de chegar a [onPhoto]; se quem espera sai no meio, ela chega como veio.
 */
internal suspend fun deliverCapture(
    finished: PhotoFinish,
    now: Instant,
    decode: suspend (bytes: ByteArray, maxPx: Int) -> PlatformImage?,
    normalizer: PhotoNormalizer,
    onPhoto: (OutgoingFile) -> Unit,
    onProblem: (CameraProblem) -> Unit,
) {
    when (finished) {
        is PhotoFinish.Taken -> {
            val bytes = finished.bytes
            val name = photoFileName(now)
            val original = capturedPhoto(name, bytes) { maxPx -> decode(bytes, maxPx) }
            deliverUpright(original, onPhoto) { normalizer.uprightPhoto(name, bytes, decode) }
        }
        PhotoFinish.TooLarge -> onProblem(CameraProblem.TooLarge)
        PhotoFinish.Lost -> onProblem(CameraProblem.Failed)
        PhotoFinish.Cancelled -> Unit
    }
}

/**
 * A ação de tirar uma foto, ou null se o aparelho não tem câmera ou aplicativo de câmera. Pede a câmera na primeira vez (o app
 * declara a permissão por causa das chamadas, e então o Android a exige também para abrir o aplicativo de câmera). Os
 * lançadores são da composição: se a atividade for recriada enquanto o aplicativo de câmera está aberto, o resultado chega ao
 * mesmo lançador da composição nova, e a foto, que mora na memória do processo, segue valendo; se o processo morreu, a captura
 * se perdeu e o resultado vira [CameraProblem.Failed], sem anexar nada.
 */
@Composable
internal fun rememberPhotoCapture(
    context: Context,
    host: Context,
    images: AndroidImages,
    normalizer: PhotoNormalizer,
    onPhoto: (OutgoingFile) -> Unit,
    onProblem: (CameraProblem) -> Unit,
): (() -> Unit)? {
    val latestPhoto by rememberUpdatedState(onPhoto)
    val latestProblem by rememberUpdatedState(onProblem)
    val available = remember(context) { cameraAppAvailable(context, MediaStore.ACTION_IMAGE_CAPTURE) }
    // Dona de quem deixa a foto em pé: a composição que a pediu (a foto chega como veio se ela sai no meio).
    val scope = rememberCoroutineScope()

    val capture = rememberLauncherForActivityResult(CaptureToUri) { completed ->
        val token = PhotoCapture.store.activeToken
        val finished = PhotoCapture.store.finish(completed)
        // A concessão acaba com a captura: o provedor já recusa o endereço, e o sistema não o guarda.
        if (token != null) context.revokeUriPermission(PhotoCapture.uri(context, token), CAPTURE_GRANT)
        val now = Clock.System.now()
        val onPhoto = latestPhoto
        val onProblem = latestProblem
        scope.launch {
            deliverCapture(
                finished = finished,
                now = now,
                decode = { bytes, maxPx -> images.decode(bytes, maxPx, animate = false) },
                normalizer = normalizer,
                onPhoto = onPhoto,
                onProblem = onProblem,
            )
        }
    }

    val open = rememberCameraGate(context, host, denied = CameraProblem.Denied, onProblem = onProblem) {
        val token = PhotoCapture.store.begin()
        // Com o app ainda na tela, que é quando o sistema deixa subir um serviço em primeiro plano: ele segura o processo
        // enquanto a câmera está na frente. Quem o desce é quem observa a captura (ver `createAppGraph`).
        PhotoCaptureService.start(context)
        try {
            capture.launch(PhotoCapture.uri(context, token))
        } catch (e: ActivityNotFoundException) {
            PhotoCapture.store.cancel()
            latestProblem(CameraProblem.Failed)
        }
    }
    return open.takeIf { available }
}

/**
 * A ação de gravar um vídeo no aplicativo de câmera do sistema, ou null se o aparelho não tem câmera ou aplicativo que grave
 * vídeo. Antes de abrir a câmera o app cria a entrada do vídeo na galeria ([GalleryVideos]) e a dá a ela em `EXTRA_OUTPUT`
 * (ver [RecordVideo]); no resultado, [settleVideo] publica a entrada, ou apaga a que não serviu. [onRecorded] recebe o endereço
 * do vídeo, que quem anexa lê pelo provedor, em fluxo, como o de qualquer outro escolhido na galeria. O app guarda a espera do
 * bloqueio e o serviço que segura o processo, como na foto, para o resultado voltar à atividade. O endereço da entrada espera o
 * resultado num estado que sobrevive à recriação da atividade e à morte do processo, e se o resultado se perde mesmo assim o
 * vídeo continua na galeria: o problema é [CameraProblem.VideoFailed], cujo texto manda escolhê-lo em "Foto ou vídeo". Pede a
 * câmera na primeira vez, como a foto.
 */
@Composable
internal fun rememberVideoRecording(
    context: Context,
    host: Context,
    onRecorded: (Uri) -> Unit,
    onProblem: (CameraProblem) -> Unit,
): (() -> Unit)? {
    val latestRecorded by rememberUpdatedState(onRecorded)
    val latestProblem by rememberUpdatedState(onProblem)
    val available = remember(context) { cameraAppAvailable(context, MediaStore.ACTION_VIDEO_CAPTURE) }
    val videos = remember(context) { GalleryVideos(context.contentResolver) }
    // Dona de quem fecha a gravação: a composição que a pediu (settleVideo roda até o fim mesmo se ela sai no meio).
    val scope = rememberCoroutineScope()
    // A entrada que espera o resultado da câmera; só uma gravação por vez.
    var pending by rememberSaveable { mutableStateOf<Uri?>(null) }
    var creating by remember { mutableStateOf(false) }

    val record = rememberLauncherForActivityResult(RecordVideo) { result ->
        PhotoCapture.store.cancel() // a câmera voltou: o serviço e a espera do bloqueio acabam
        val own = pending
        pending = null
        // A concessão acaba com a gravação, como na foto.
        if (own != null) context.revokeUriPermission(own, CAPTURE_GRANT)
        scope.launch {
            when (val settled = settleVideo(videos, result, own)) {
                is RecordedVideo.Own -> latestRecorded(settled.uri)
                is RecordedVideo.Returned -> latestRecorded(settled.uri)
                RecordedVideo.None -> latestProblem(CameraProblem.VideoFailed)
                RecordedVideo.Cancelled -> Unit
            }
        }
    }

    val open = rememberCameraGate(context, host, denied = CameraProblem.VideoDenied, onProblem = onProblem) {
        if (!creating) {
            creating = true
            scope.launch {
                // A inserção no MediaStore é uma chamada ao provedor do sistema: fora da thread principal.
                val entry = withContext(Dispatchers.IO) {
                    pending?.let(videos::discard) // uma entrada que ficou esperando um resultado que não veio
                    videos.create(videoFileName(Clock.System.now()))
                }
                creating = false
                if (entry == null) {
                    latestProblem(CameraProblem.VideoFailed)
                } else {
                    pending = entry
                    PhotoCapture.store.beginVideo()
                    // Com o app ainda na tela, que é quando o sistema deixa subir o serviço em primeiro plano (como na foto).
                    PhotoCaptureService.start(context)
                    try {
                        record.launch(entry)
                    } catch (e: ActivityNotFoundException) {
                        PhotoCapture.store.cancel()
                        pending = null
                        withContext(Dispatchers.IO) { videos.discard(entry) }
                        latestProblem(CameraProblem.VideoFailed)
                    }
                }
            }
        }
    }
    return open.takeIf { available }
}

/**
 * A ação que pede a câmera, se ainda falta, e então chama [start]. Sem a permissão, [onProblem] recebe [denied] (o pedido pode
 * vir de novo) ou [CameraProblem.Blocked] (só as configurações do aparelho liberam).
 */
@Composable
private fun rememberCameraGate(
    context: Context,
    host: Context,
    denied: CameraProblem,
    onProblem: (CameraProblem) -> Unit,
    start: () -> Unit,
): () -> Unit {
    val latestStart by rememberUpdatedState(start)
    val latestProblem by rememberUpdatedState(onProblem)
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        when {
            granted -> latestStart()
            // O Android não diz "não pergunto mais" direto: depois de recusar, só enquanto ele ainda explicaria o pedido de
            // novo a recusa é simples; sem a atividade não houve pedido.
            host is Activity && ActivityCompat.shouldShowRequestPermissionRationale(host, Manifest.permission.CAMERA) ->
                latestProblem(denied)
            host is Activity -> latestProblem(CameraProblem.Blocked)
            else -> latestProblem(denied)
        }
    }
    return {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            latestStart()
        } else {
            permission.launch(Manifest.permission.CAMERA)
        }
    }
}

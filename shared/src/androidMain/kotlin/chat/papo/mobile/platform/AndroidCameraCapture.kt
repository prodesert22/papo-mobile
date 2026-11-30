package chat.papo.mobile.platform

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.media.CameraProblem
import chat.papo.mobile.media.PhotoNormalizer
import chat.papo.mobile.media.capturedPhoto
import chat.papo.mobile.media.photoFileName
import chat.papo.mobile.media.uprightPhoto
import chat.papo.mobile.ui.components.PlatformImage
import kotlinx.coroutines.launch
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

/** O aparelho tem câmera e há um aplicativo que atende `ACTION_IMAGE_CAPTURE` (o manifesto declara a consulta, que o Android 11 exige)? */
internal fun cameraAppAvailable(context: Context): Boolean {
    val packages = context.packageManager
    return packages.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) &&
        Intent(MediaStore.ACTION_IMAGE_CAPTURE).resolveActivity(packages) != null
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
    val available = remember(context) { cameraAppAvailable(context) }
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

    fun start() {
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

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        when {
            granted -> start()
            // O Android não diz "não pergunto mais" direto: depois de recusar, só enquanto ele ainda explicaria o pedido de
            // novo a recusa é simples; sem a atividade não houve pedido.
            host is Activity && ActivityCompat.shouldShowRequestPermissionRationale(host, Manifest.permission.CAMERA) ->
                latestProblem(CameraProblem.Denied)
            host is Activity -> latestProblem(CameraProblem.Blocked)
            else -> latestProblem(CameraProblem.Denied)
        }
    }

    if (!available) return null
    return {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            start()
        } else {
            permission.launch(Manifest.permission.CAMERA)
        }
    }
}

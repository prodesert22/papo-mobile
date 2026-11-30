package chat.papo.mobile.media

import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.ui.components.PlatformImage
import io.ktor.utils.io.ByteReadChannel
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** O tipo da foto que a câmera entrega. */
const val PHOTO_TYPE = "image/jpeg"

/**
 * A duração máxima pedida ao aplicativo de câmera para um vídeo, em segundos: fica abaixo dos cerca de três minutos do serviço
 * que segura o processo e da espera do bloqueio do app pela captura, que contam desde que a câmera abre: sobram uns 30 s para
 * abrir a câmera, começar a gravar e confirmar o vídeo.
 */
const val VIDEO_MAX_SECONDS = 150

/** Por que a foto (só na memória) ou o vídeo (salvo na galeria) da câmera não virou um anexo. Desistir não é um problema: não chama ninguém. */
enum class CameraProblem {
    /** A pessoa negou a câmera; o pedido pode vir de novo. */
    Denied,

    /** O sistema não pergunta mais: só as configurações do aparelho liberam a câmera. */
    Blocked,

    /** A foto passou do teto que o app guarda na memória. */
    TooLarge,

    /** O aplicativo de câmera não abriu, ou disse que tirou a foto mas ela se perdeu (o app foi recriado, por exemplo). */
    Failed,

    /** [Denied], para o vídeo (o texto manda tocar em "Vídeo" de novo). */
    VideoDenied,

    /**
     * O vídeo não chegou: o app não conseguiu criar a entrada dele na galeria, o aplicativo de câmera não abriu, ou terminou sem
     * gravar nada nem devolver outro endereço. Um vídeo que a câmera chegou a gravar fica na galeria: o texto manda escolhê-lo em
     * "Foto ou vídeo".
     */
    VideoFailed,
}

/** O item "Câmera" do menu do clipe. */
enum class CameraItem {
    /** O aparelho não tem câmera ou aplicativo de câmera: o item nem aparece. */
    Hidden,

    /** A câmera está com a chamada: o item aparece desligado, com o motivo. */
    Disabled,

    Enabled,
}

/** Como o item "Câmera" se mostra: [available] é se há câmera e aplicativo para ela; [cameraInCall], se a chamada está com a câmera ligada. */
fun cameraItem(available: Boolean, cameraInCall: Boolean): CameraItem = when {
    !available -> CameraItem.Hidden
    cameraInCall -> CameraItem.Disabled
    else -> CameraItem.Enabled
}

/** `foto-aaaammdd-hhmmss.jpg` no fuso do aparelho. */
fun photoFileName(at: Instant, zone: TimeZone = TimeZone.currentSystemDefault()): String = captureFileName("foto", "jpg", at, zone)

/** `video-aaaammdd-hhmmss.mp4` no fuso do aparelho: o nome da entrada que o app cria na galeria para a câmera gravar. */
fun videoFileName(at: Instant, zone: TimeZone = TimeZone.currentSystemDefault()): String = captureFileName("video", "mp4", at, zone)

private fun captureFileName(prefix: String, extension: String, at: Instant, zone: TimeZone): String {
    val t = at.toLocalDateTime(zone)
    val date = t.year.pad(4) + (t.month.ordinal + 1).pad(2) + t.day.pad(2)
    return "$prefix-$date-${t.hour.pad(2)}${t.minute.pad(2)}${t.second.pad(2)}.$extension"
}

private fun Int.pad(width: Int) = toString().padStart(width, '0')

/** O que fazer com o resultado do aplicativo de câmera que gravou um vídeo (ver [decideVideo]). */
sealed interface RecordedVideo<out T> {
    /** A pessoa desistiu: a entrada que o app criou para o vídeo é apagada, sem aviso. */
    data object Cancelled : RecordedVideo<Nothing>

    /** O aplicativo gravou na entrada do app, que então é publicada e anexada. */
    data class Own<T>(val uri: T) : RecordedVideo<T>

    /** O aplicativo ignorou o endereço de saída e gravou em outro lugar, que se anexa; a entrada vazia do app é apagada. */
    data class Returned<T>(val uri: T) : RecordedVideo<T>

    /** Disse que gravou, mas não há vídeo em lugar nenhum: a entrada do app é apagada e o aviso é [CameraProblem.VideoFailed]. */
    data object None : RecordedVideo<Nothing>
}

/**
 * Qual é o vídeo que o aplicativo de câmera gravou. [completed] é o `RESULT_OK`; [own] é a entrada que o app criou (null se não
 * conseguiu criá-la) e [ownHasBytes], se ela recebeu bytes; [returned] é o endereço que o resultado traz, quando traz. Vale a
 * entrada do app se tem bytes; senão o endereço devolvido, se for outro; senão não há vídeo.
 */
fun <T : Any> decideVideo(completed: Boolean, own: T?, ownHasBytes: Boolean, returned: T?): RecordedVideo<T> = when {
    !completed -> RecordedVideo.Cancelled
    own != null && ownHasBytes -> RecordedVideo.Own(own)
    returned != null && returned != own -> RecordedVideo.Returned(returned)
    else -> RecordedVideo.None
}

/**
 * A foto tirada pela câmera como um anexo, só na memória (regra 8): os bytes ficam com o arquivo até o envio ou até a pessoa
 * tirá-lo do compositor, e a fila lê a memória a cada tentativa. [preview] é a miniatura, que a plataforma decodifica.
 */
fun capturedPhoto(name: String, bytes: ByteArray, preview: suspend (maxPx: Int) -> PlatformImage?): OutgoingFile =
    OutgoingFile(name = name, mimeType = PHOTO_TYPE, size = bytes.size.toLong(), open = { ByteReadChannel(bytes) }, preview = preview)

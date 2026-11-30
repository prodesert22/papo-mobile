package chat.papo.mobile.media

import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.ui.components.PlatformImage
import io.ktor.utils.io.ByteReadChannel
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** O tipo da foto que a câmera entrega. */
const val PHOTO_TYPE = "image/jpeg"

/** Por que a foto da câmera não virou um anexo. Desistir não é um problema: não chama ninguém. */
enum class CameraProblem {
    /** A pessoa negou a câmera; o pedido pode vir de novo. */
    Denied,

    /** O sistema não pergunta mais: só as configurações do aparelho liberam a câmera. */
    Blocked,

    /** A foto passou do teto que o app guarda na memória. */
    TooLarge,

    /** O aplicativo de câmera não abriu, ou disse que tirou a foto mas ela se perdeu (o app foi recriado, por exemplo). */
    Failed,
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
fun photoFileName(at: Instant, zone: TimeZone = TimeZone.currentSystemDefault()): String {
    val t = at.toLocalDateTime(zone)
    val date = t.year.pad(4) + (t.month.ordinal + 1).pad(2) + t.day.pad(2)
    return "foto-$date-${t.hour.pad(2)}${t.minute.pad(2)}${t.second.pad(2)}.jpg"
}

private fun Int.pad(width: Int) = toString().padStart(width, '0')

/**
 * A foto tirada pela câmera como um anexo, só na memória (regra 8): os bytes ficam com o arquivo até o envio ou até a pessoa
 * tirá-lo do compositor, e a fila lê a memória a cada tentativa. [preview] é a miniatura, que a plataforma decodifica.
 */
fun capturedPhoto(name: String, bytes: ByteArray, preview: suspend (maxPx: Int) -> PlatformImage?): OutgoingFile =
    OutgoingFile(name = name, mimeType = PHOTO_TYPE, size = bytes.size.toLong(), open = { ByteReadChannel(bytes) }, preview = preview)

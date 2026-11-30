package chat.papo.mobile.platform

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore

/**
 * A entrada de vídeo que o app cria na galeria do aparelho (`MediaStore`) para o aplicativo de câmera do sistema gravar. O
 * `MediaRecorder` dos aplicativos de câmera não grava em um descritor "proxy" da memória do app, e alguns (o AOSP) quebram se
 * recebem os limites de duração e tamanho sem um `EXTRA_OUTPUT`; o que todos aceitam é um endereço de `MediaStore` com
 * concessão de escrita, e é o que se dá a eles aqui. O app é o dono da entrada que cria: nos aparelhos de Android 10 em diante
 * (o mínimo do app é o 11) ele a insere, escreve nela (ou concede a escrita a outro aplicativo), lê e apaga sem pedir permissão
 * de armazenamento.
 *
 * A entrada nasce já publicada (`IS_PENDING` = 0): um item pendente só pode ser aberto pelo dono, e o aplicativo de câmera,
 * mesmo com a concessão de escrita, quebra ao tentar ("Only owner is able to interact with pending/trashed item", visto na
 * câmera AOSP). Por isso a galeria pode mostrar a entrada, ainda vazia, enquanto a câmera grava; desistência, falha ou
 * arquivo vazio a apagam ([discard]). Fica em `Movies/Papo`, a pasta de vídeos do sistema, numa subpasta própria: não se
 * mistura com o rolo da câmera (`DCIM`), onde o aplicativo de câmera grava os dele, e a pessoa acha e apaga o que veio do Papo.
 * Se o processo morre durante a gravação, a entrada fica na galeria com o que a câmera gravou (ou vazia).
 */
class GalleryVideos(private val resolver: ContentResolver) {
    /** Cria a entrada (já publicada, ver a classe) de [name] e devolve o endereço dela; null se o `MediaStore` a recusa. */
    fun create(name: String): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, MIME_TYPE)
            put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_PATH)
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return try {
            resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
        } catch (e: Exception) {
            null // volume indisponível, ou o provedor se recusa
        }
    }

    /** O arquivo de [uri] tem bytes? Falso também se não abre: para quem decide qual vídeo anexar, é o mesmo que "vazio". */
    fun hasBytes(uri: Uri): Boolean = try {
        resolver.openFileDescriptor(uri, "r")?.use { it.statSize > 0 } ?: false
    } catch (e: Exception) {
        false
    }

    /** Tira [uri] de pendente: a galeria passa a mostrá-la. Devolve false se o `MediaStore` não a atualizou. */
    fun publish(uri: Uri): Boolean = try {
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) > 0
    } catch (e: Exception) {
        false
    }

    /** Apaga a entrada de [uri] e o arquivo dela, pendente ou não. Não lança: uma que já se foi não é um problema. */
    fun discard(uri: Uri) {
        try {
            resolver.delete(uri, null, null)
        } catch (e: Exception) {
            // Sem o que apagar (ou sem acesso a uma entrada que não é do app): fica para o prazo do sistema.
        }
    }

    companion object {
        const val MIME_TYPE = "video/mp4"
        const val RELATIVE_PATH = "Movies/Papo"
    }
}

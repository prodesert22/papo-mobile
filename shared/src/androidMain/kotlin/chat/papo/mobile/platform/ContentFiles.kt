package chat.papo.mobile.platform

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Size
import chat.papo.mobile.chat.nameFor
import chat.papo.mobile.data.api.OutgoingFile
import chat.papo.mobile.media.PhotoNormalizer
import chat.papo.mobile.media.uprighted
import chat.papo.mobile.ui.components.PlatformImage
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.jvm.javaio.toByteReadChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException

/**
 * Arquivos que chegam por um endereço `content://` de outro aplicativo (o seletor do sistema, o "Compartilhar") descritos como
 * [OutgoingFile]: nada é copiado, e o conteúdo só é lido no envio, direto do provedor. Usa só o contexto da aplicação.
 */
internal class ContentFiles(context: Context, private val images: AndroidImages, private val normalizer: PhotoNormalizer) {
    private val app = context.applicationContext

    /**
     * Descreve o arquivo sem ler o conteúdo: nome, tipo e tamanho vêm do provedor. Abrir o arquivo uma vez já aqui
     * mostra o que sumiu ou o acesso que o sistema não deu (vira [OutgoingFile.unavailable]) e dá o tamanho exato.
     * Faz leitura bloqueante do provedor: chame fora da thread principal.
     */
    fun describe(uri: Uri): OutgoingFile {
        val resolver = app.contentResolver
        var displayName: String? = null
        var size: Long? = null
        var mime: String? = null
        var unavailable = false
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) displayName = cursor.getString(0)
            }
            mime = resolver.getType(uri)
            val descriptor = resolver.openAssetFileDescriptor(uri, "r")
            if (descriptor == null) unavailable = true
            // Tamanho desconhecido (-1) ou zero: o provedor não sabe, e declarar o que não é lido estragaria o corpo.
            descriptor?.use { size = it.length.takeIf { length -> length > 0 } }
        } catch (e: Exception) {
            // Sem permissão (SecurityException), arquivo que sumiu (FileNotFoundException) ou provedor que se recusa: o
            // cartão avisa e o usuário decide, em vez de o envio descobrir depois.
            unavailable = true
        }
        val type = mime ?: "application/octet-stream"
        val name = nameFor(displayName, type)
        val video = type.startsWith("video/", ignoreCase = true) && !unavailable
        return OutgoingFile(
            name = name,
            mimeType = type,
            size = size,
            open = { openStream(uri, name) },
            preview = { maxPx -> thumbnail(uri, maxPx) },
            unavailable = unavailable,
            video = if (video) AndroidCompressibleVideo(app, uri) else null,
        )
    }

    /** [uris] descritos fora da thread principal, na ordem. */
    suspend fun describeAll(uris: List<Uri>): List<OutgoingFile> = withContext(Dispatchers.IO) { uris.map(::describe) }

    /** [files] com as fotos JPEG que o EXIF manda girar regravadas em pé, uma de cada vez (para a memória de uma só). */
    suspend fun upright(files: List<OutgoingFile>): List<OutgoingFile> = withContext(Dispatchers.IO) {
        files.map { file -> file.uprighted(normalizer) { bytes, maxPx -> images.decode(bytes, maxPx, animate = false) } }
    }

    private fun openStream(uri: Uri, name: String): ByteReadChannel {
        val stream = app.contentResolver.openInputStream(uri) ?: throw FileNotFoundException("o provedor não abriu o arquivo")
        return GuardedFileStream(stream, name).toByteReadChannel()
    }

    /**
     * A miniatura que o sistema gera (reduzida na leitura: a foto inteira nunca vai para a memória), ou null se o
     * provedor não sabe fazê-la. Um quadro só: um GIF aparece parado, e o selo diz o que ele é. Se o chamador cancela,
     * a leitura em curso termina e o resultado é descartado.
     */
    private suspend fun thumbnail(uri: Uri, maxPx: Int): PlatformImage? = withContext(Dispatchers.IO) {
        try {
            StillImage(app.contentResolver.loadThumbnail(uri, Size(maxPx, maxPx), null))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null // sem prévia: o cartão mostra o ícone do tipo
        }
    }
}

package chat.papo.mobile.platform

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import chat.papo.mobile.media.PHOTO_TYPE
import java.io.FileNotFoundException
import java.io.IOException
import java.security.SecureRandom

/** A captura de foto em curso no processo e o endereço dela, que o aplicativo de câmera recebe para escrever a foto. */
object PhotoCapture {
    private val random = SecureRandom()

    val store = PhotoCaptureStore(newToken = {
        ByteArray(TOKEN_BYTES).also(random::nextBytes).joinToString("") { "%02x".format(it) }
    })

    /** O nome que o endereço leva no fim, e que o provedor responde como `DISPLAY_NAME`. */
    const val NAME = "foto.jpg"

    private const val TOKEN_BYTES = 16
    private val TOKEN = Regex("[0-9a-f]{${TOKEN_BYTES * 2}}")

    fun authority(context: Context): String = "${context.packageName}.capture"

    /** O endereço de [token]: só ele aceita a escrita da foto. */
    fun uri(context: Context, token: String): Uri =
        Uri.Builder().scheme("content").authority(authority(context)).appendPath(token).appendPath(NAME).build()

    /** [text] tem a forma de um token da captura? Um endereço qualquer não passa nem chega ao depósito. */
    fun isToken(text: String): Boolean = TOKEN.matches(text)

    // A thread que atende os descritores abertos: nasce com o primeiro e é encerrada quando o último é fechado.
    private var thread: HandlerThread? = null
    private var openFiles = 0

    /** Quem atende um descritor novo; cada chamada tem de ser seguida de [fileReleased], quando ele fecha ou quando não chega a abrir. */
    @Synchronized
    internal fun handlerForFile(): Handler {
        val serving = thread ?: HandlerThread("papo-photo").also {
            it.start()
            thread = it
        }
        openFiles++
        return Handler(serving.looper)
    }

    /** O descritor fechou: sem outros abertos, a thread acaba (depois de atender o que já estava na fila). */
    @Synchronized
    internal fun fileReleased() {
        openFiles--
        if (openFiles > 0) return
        thread?.quitSafely()
        thread = null
    }
}

/**
 * Recebe, na memória, a foto que o aplicativo de câmera do sistema escreve para o endereço que o app deu a ele
 * (`ACTION_IMAGE_CAPTURE` com `EXTRA_OUTPUT`). Não é exportado: só o alcança quem o sistema autorizou naquela captura
 * (`grantUriPermissions`; a concessão é de escrita e de leitura, porque há aplicativos de câmera que releem a foto que
 * gravaram para mostrar a confirmação). O que o provedor aceita:
 *  - só o endereço da captura em curso ([PhotoCapture.store]); outro endereço, ou uma captura que já terminou, foi cancelada
 *    ou perdida com o bloqueio do app, não abre nada, nem para ler;
 *  - os modos `w`, `wt`, `rw` e `rwt` (o `t` esvazia a foto antes de escrever) e `r`, que só lê a própria foto da captura;
 *    `a` é recusado;
 *  - nada além de abrir o arquivo: inserir e alterar não fazem nada, e apagar o endereço só esvazia a foto da captura em
 *    curso (é como alguns aplicativos recomeçam ao tirar a foto de novo). Nenhuma dessas chamadas lança, porque a exceção
 *    chegaria ao aplicativo de câmera.
 * O descritor que o aplicativo recebe é de um arquivo "proxy" do sistema ([StorageManager.openProxyFileDescriptor]): cada leitura
 * e escrita dele volta para o [PhotoBuffer] na memória do app, que recusa o que passar do teto. Ele busca posições, como um
 * arquivo de verdade, e nada é escrito em `files/`, em `cache/` nem em qualquer outra pasta. Quem atende os descritores é uma
 * thread (`papo-photo`) que nasce com o primeiro e acaba quando o último é fechado ([PhotoCapture.fileReleased]).
 */
class PhotoCaptureProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String? = bufferOf(uri)?.let { PHOTO_TYPE }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val buffer = bufferOf(uri) ?: return null
        val columns = (projection ?: COLUMNS).filter { it in COLUMNS }
        val cursor = MatrixCursor(columns.toTypedArray(), 1)
        cursor.addRow(columns.map { if (it == OpenableColumns.SIZE) buffer.size.toLong() else PhotoCapture.NAME })
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val buffer = bufferOf(uri) ?: throw FileNotFoundException("não há captura em curso para este endereço")
        val access = accessOf(mode) ?: throw FileNotFoundException("modo não aceito")
        if (access.truncate) buffer.truncate()
        val storage = context?.getSystemService(StorageManager::class.java) ?: throw FileNotFoundException("sem armazenamento do sistema")
        val handler = PhotoCapture.handlerForFile()
        return try {
            storage.openProxyFileDescriptor(access.fileMode, PhotoFile(buffer), handler)
        } catch (e: IOException) {
            PhotoCapture.fileReleased()
            throw FileNotFoundException("não foi possível abrir a foto")
        } catch (e: RuntimeException) {
            PhotoCapture.fileReleased()
            throw e
        }
    }

    // O que não é abrir o arquivo responde "nada feito" em vez de lançar: uma exceção daqui chega ao aplicativo de câmera, e
    // há os que apagam ou atualizam o endereço de saída no meio da captura (ao tirar a foto de novo, por exemplo).
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    /** Apagar o endereço da captura em curso esvazia a foto, para o aplicativo gravar outra; a captura continua aberta. */
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        val buffer = bufferOf(uri) ?: return 0
        buffer.truncate()
        return 1
    }

    private fun bufferOf(uri: Uri): PhotoBuffer? {
        val token = uri.pathSegments.firstOrNull()?.takeIf(PhotoCapture::isToken) ?: return null
        return PhotoCapture.store.bufferOf(token)
    }

    /** Como um [mode] de escrita abre o arquivo: o modo do descritor e se o `t` pede para esvaziá-lo. */
    internal class Access(val fileMode: Int, val truncate: Boolean)

    /** O que atende o descritor que o aplicativo de câmera recebe: cada pedido dele vai para o [buffer], na memória. */
    private class PhotoFile(private val buffer: PhotoBuffer) : ProxyFileDescriptorCallback() {
        override fun onGetSize(): Long = buffer.size.toLong()

        override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
            if (!buffer.isOpen) throw ErrnoException("onRead", OsConstants.EBADF)
            return buffer.read(offset, data, size)
        }

        override fun onWrite(offset: Long, size: Int, data: ByteArray): Int = when (buffer.write(offset, data, size)) {
            PhotoWrite.Done -> size
            PhotoWrite.TooBig -> throw ErrnoException("onWrite", OsConstants.EFBIG)
            PhotoWrite.Closed -> throw ErrnoException("onWrite", OsConstants.EBADF)
        }

        override fun onFsync() = Unit

        override fun onRelease() = PhotoCapture.fileReleased()
    }

    internal companion object {
        val COLUMNS = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)

        /** O acesso de [mode], ou null se não é um modo que o provedor aceita. */
        fun accessOf(mode: String): Access? = when (mode) {
            "r" -> Access(ParcelFileDescriptor.MODE_READ_ONLY, truncate = false)
            "w" -> Access(ParcelFileDescriptor.MODE_WRITE_ONLY, truncate = false)
            "wt" -> Access(ParcelFileDescriptor.MODE_WRITE_ONLY, truncate = true)
            "rw" -> Access(ParcelFileDescriptor.MODE_READ_WRITE, truncate = false)
            "rwt" -> Access(ParcelFileDescriptor.MODE_READ_WRITE, truncate = true)
            else -> null
        }
    }
}

package chat.papo.mobile.platform

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.FileNotFoundException

/**
 * O depósito do processo de que o [NotificationImageProvider] lê, e como se monta e se concede o endereço de uma imagem nele.
 * O depósito começa fechado: quem sabe se o app pode mostrar imagens (o bloqueio) o abre e fecha ([setServing]).
 */
object NotificationImages {
    /** O pacote que desenha a barra de notificações: é quem lê o endereço que uma notificação carrega. */
    private const val SYSTEM_UI = "com.android.systemui"

    /** O nome que o endereço leva no fim, e que o provedor responde como `DISPLAY_NAME`. */
    const val NAME = "imagem"

    @Volatile
    private var app: Context? = null

    val store = NotificationImageStore(released = ::revoke)

    fun authority(context: Context): String = "${context.packageName}.notification"

    fun uri(context: Context, token: String): Uri =
        Uri.Builder().scheme("content").authority(authority(context)).appendPath(token).appendPath(NAME).build()

    /** Guarda o contexto do app, de que sai a revogação das concessões quando uma imagem deixa o depósito. */
    fun attach(context: Context) {
        app = context.applicationContext
    }

    /** O app pode mostrar imagens nas notificações? Aberto, o depósito guarda e serve; fechado, esquece tudo e para de servir. */
    fun setServing(serving: Boolean) {
        if (serving) store.open() else store.close()
    }

    /**
     * O endereço da imagem da linha [lineId] da notificação [owner], com a leitura concedida ao sistema, ou nulo com o depósito
     * fechado. A concessão é só de leitura, por endereço, e termina quando a imagem sai do depósito.
     */
    fun uriOf(context: Context, owner: String, lineId: String, mimeType: String, bytes: ByteArray): Uri? {
        val token = store.put(owner, lineId, mimeType, bytes) ?: return null
        val uri = uri(context, token)
        try {
            context.grantUriPermission(SYSTEM_UI, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: RuntimeException) {
            // O sistema não deixou: sem a concessão ele não lê, e a notificação fica só com o texto (o `retain` que vem depois da
            // notificação solta esta imagem, que nenhuma linha aponta).
            return null
        }
        return uri
    }

    private fun revoke(token: String) {
        val context = app ?: return
        try {
            context.revokeUriPermission(SYSTEM_UI, uri(context, token), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: RuntimeException) {
            // Nada a revogar: o token já não existe no depósito, então o endereço não entrega mais nada.
        }
    }
}

/**
 * Entrega ao sistema as miniaturas das notificações ([NotificationImages.store]), só da memória (nenhum arquivo em disco). Não é
 * exportado: só lê quem o sistema autorizou (`grantUriPermissions`; a concessão é do próprio app, só para a barra de notificações
 * e por endereço). É só de leitura. Com o app bloqueado o depósito está fechado e nada é entregue: o que o sistema já desenhou
 * fica como está até a notificação ser trocada ou tirada, mas uma imagem que ele precise ler de novo não carrega.
 */
class NotificationImageProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String? = imageOf(uri)?.mimeType

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val image = imageOf(uri) ?: return null
        val columns = (projection ?: COLUMNS).filter { it in COLUMNS }
        val cursor = MatrixCursor(columns.toTypedArray(), 1)
        cursor.addRow(columns.map { if (it == OpenableColumns.SIZE) image.bytes.size.toLong() else NotificationImages.NAME })
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("somente leitura")
        val image = imageOf(uri) ?: throw FileNotFoundException("não há imagem para este endereço")
        return SharedMediaProvider.pipeOf(image.bytes)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri = throw UnsupportedOperationException(READ_ONLY)

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException(READ_ONLY)

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException(READ_ONLY)

    private fun imageOf(uri: Uri): NotificationImageStore.Image? =
        uri.pathSegments.firstOrNull()?.takeIf(NotificationImageStore::isToken)?.let(NotificationImages.store::imageOf)

    private companion object {
        val COLUMNS = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        const val READ_ONLY = "somente leitura"
    }
}

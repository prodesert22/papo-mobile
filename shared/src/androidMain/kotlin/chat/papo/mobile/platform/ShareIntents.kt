package chat.papo.mobile.platform

import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import androidx.core.content.IntentCompat
import chat.papo.mobile.chat.IncomingShare
import chat.papo.mobile.chat.MAX_ATTACHMENTS
import chat.papo.mobile.chat.sharedText

/** O que um compartilhamento trouxe, já conferido: os endereços dos arquivos e o texto. */
data class SharedItems(val uris: List<Uri>, val text: String?)

/**
 * O "Compartilhar" do sistema: a leitura do que outro aplicativo manda (`ACTION_SEND` e `ACTION_SEND_MULTIPLE`, qualquer tipo)
 * na [ShareActivity] e o repasse à activity principal, que o entrega à tela.
 *
 * Tudo o que chega por aqui é de fora do app (regra 6). Só se aceitam endereços `content://` de outro aplicativo: um `file://`
 * ou um provedor do próprio Papo apontariam para dentro dos dados do app, e o que a pessoa enviasse sairia deles. O texto é só
 * texto, cortado em [chat.papo.mobile.chat.MAX_SHARED_TEXT]. Extras malformados não derrubam nada: o compartilhamento é
 * ignorado.
 *
 * O acesso que o outro aplicativo dá a cada arquivo é temporário e da activity que o recebeu. A [ShareActivity] fecha logo e o
 * repassa à activity principal com a concessão de leitura (o sistema só deixa repassar o que o app recebeu): o arquivo é lido
 * depois, no envio, enquanto ela estiver aberta, sem cópia no aparelho.
 */
object ShareIntents {
    /** O repasse da [ShareActivity] à activity principal. A ação é própria: o sistema não a trata como um `ACTION_SEND`. */
    private const val ACTION_FORWARD = "chat.papo.mobile.action.SHARE"
    private const val EXTRA_URIS = "chat.papo.mobile.extra.SHARED_URIS"
    private const val EXTRA_TEXT = "chat.papo.mobile.extra.SHARED_TEXT"

    /** Até quantos endereços um compartilhamento guarda; o compositor aceita bem menos, e avisa o que ficou de fora. */
    private const val MAX_URIS = 100

    /** O que [intent], o "Compartilhar" de outro aplicativo, traz; null se não é um compartilhamento ou não sobra nada. */
    fun read(context: Context, intent: Intent?): SharedItems? {
        val action = intent?.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return null
        return guarded {
            val streams = listOfNotNull(
                attempt { IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) },
            ) + attempt { IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) }.orEmpty()
            val clip = attempt { intent.clipData }?.let { data -> List(data.itemCount) { data.getItemAt(it).uri } }.orEmpty()
            val texts = listOfNotNull(attempt { intent.getCharSequenceExtra(Intent.EXTRA_TEXT) }) +
                attempt { intent.getCharSequenceArrayListExtra(Intent.EXTRA_TEXT) }.orEmpty()
            items(context, (streams + clip).filterNotNull(), texts.joinToString("\n") { it.toString() })
        }
    }

    /**
     * O pedido que leva [items] à activity principal, na tarefa do Papo (e não na do aplicativo que compartilhou), ou null se o
     * app não tem lançador. Só os endereços que o app pode ler por uma concessão vão nela, com a concessão de leitura: pedir a
     * concessão de um endereço que o app não pode ler faria o sistema recusar o pedido inteiro. Os outros seguem na lista, e a
     * leitura deles diz se o provedor os entrega.
     */
    fun forward(context: Context, items: SharedItems): Intent? {
        val launcher = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component ?: return null
        val intent = Intent(ACTION_FORWARD)
            .setComponent(launcher)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putParcelableArrayListExtra(EXTRA_URIS, ArrayList(items.uris))
        items.text?.let { intent.putExtra(EXTRA_TEXT, it) }
        val granted = items.uris.filter { context.canRead(it) }
        if (granted.isNotEmpty()) {
            val clip = ClipData.newRawUri(null, granted.first())
            granted.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
            intent.clipData = clip
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return intent
    }

    /**
     * O compartilhamento que [intent], o repasse da [ShareActivity], traz para a tela; null se não é um repasse ou não sobra
     * nada. A activity principal é exportada, então o repasse passa pela mesma conferência da leitura.
     */
    fun receive(context: Context, intent: Intent?): IncomingShare? {
        if (intent?.action != ACTION_FORWARD) return null
        val items = guarded {
            val uris = attempt { IntentCompat.getParcelableArrayListExtra(intent, EXTRA_URIS, Uri::class.java) }.orEmpty()
            items(context, uris.filterNotNull(), attempt { intent.getStringExtra(EXTRA_TEXT) })
        } ?: return null
        return incoming(context.applicationContext, items)
    }

    /**
     * [items] para a tela. Os arquivos só são descritos quando a conversa os pede, e só os que cabem numa mensagem mais um: o
     * excedente basta para o compositor avisar que nem todos entraram.
     */
    private fun incoming(app: Context, items: SharedItems): IncomingShare {
        val described = items.uris.take(MAX_ATTACHMENTS + 1)
        return IncomingShare(items.text, items.uris.size) {
            val files = ContentFiles(app, AndroidImages(app), AndroidPhotoNormalizer())
            files.upright(files.describeAll(described))
        }
    }

    /** Os endereços aceitos de [uris], sem repetir, e o texto de [text]; null se não sobra nada. */
    private fun items(context: Context, uris: List<Uri>, text: String?): SharedItems? {
        val accepted = uris.distinct().filter { context.accepts(it) }.take(MAX_URIS)
        val shared = sharedText(text)
        return if (accepted.isEmpty() && shared == null) null else SharedItems(accepted, shared)
    }

    /**
     * Um endereço `content://` de um provedor que não é do Papo. O provedor de outro aplicativo pode nem ser visível ao app
     * (o Android 11 esconde os pacotes): ele vale, e a leitura diz se o acesso foi dado.
     */
    private fun Context.accepts(uri: Uri): Boolean {
        if (!ContentResolver.SCHEME_CONTENT.equals(uri.scheme, ignoreCase = true)) return false
        // `10@autoridade` aponta para o provedor de outro usuário do aparelho; o que conta é a autoridade depois do `@`.
        val authority = uri.authority?.substringAfterLast('@')?.takeIf { it.isNotEmpty() } ?: return false
        val owner = attempt { packageManager.resolveContentProvider(authority, 0) }?.packageName
        return owner != packageName
    }

    /** O app recebeu uma concessão para ler [uri] (a do aplicativo que compartilhou). */
    private fun Context.canRead(uri: Uri): Boolean =
        checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** [block], ou null se um extra malformado (de outro aplicativo) o derrubou. */
    private inline fun <T> guarded(block: () -> T): T? = try {
        block()
    } catch (e: RuntimeException) {
        null
    }

    /** Um extra lido sozinho: o de tipo errado vira null sem levar os outros. */
    private inline fun <T> attempt(block: () -> T): T? = guarded(block)
}

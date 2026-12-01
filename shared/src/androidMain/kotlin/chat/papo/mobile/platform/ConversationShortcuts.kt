package chat.papo.mobile.platform

import android.content.Context
import android.graphics.Bitmap
import android.os.PersistableBundle
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import chat.papo.mobile.chat.conversationTag
import chat.papo.mobile.chat.isConversationTagOf
import kotlinx.coroutines.delay
import java.nio.ByteBuffer
import kotlin.time.Duration.Companion.milliseconds

/** Quantas vezes [ConversationShortcuts.hideFromLauncher] olha se o sistema já guardou o atalho, e de quanto em quanto tempo. */
private const val HIDE_ATTEMPTS = 10
private val HIDE_INTERVAL = 200.milliseconds

/**
 * Os atalhos das conversas que já notificaram. O Android só mostra uma notificação como conversa (o título ao lado da hora, quem
 * escreveu e a mensagem em linhas separadas, com a imagem da conversa) quando ela aponta um atalho de longa duração do app, e
 * tira o título e a imagem dele.
 *
 * É uma exceção à regra 8, por decisão do mantenedor: o sistema guarda o atalho fora da cifra do app, também com ele bloqueado.
 * Por isso ele só tem o título e o ícone grande da notificação (servidor e canal; numa conversa direta, o servidor e a foto da
 * pessoa, ou as iniciais dela), um resumo dos dois ([EXTRA_STAMP]) e os ids que o toque leva: nunca mensagem, nem quem escreveu
 * num canal. Quem chama não publica nada com o conteúdo das notificações escondido. O atalho sai com a conta, com os dados locais e ao esconder o conteúdo ([forgetAccount],
 * [forgetAll]). Ele não fica entre os que aparecem ao segurar o ícone do app, que mostrariam as conversas também com o app
 * bloqueado ([hideFromLauncher]); `setExcludedFromSurfaces` não serve, porque um atalho fora do lançador o sistema nem guarda.
 *
 * O id é a marca da notificação da conversa ([conversationTag]), que tem a conta: nada de uma conta troca o de outra (regra 4).
 * Nenhuma falha daqui impede a notificação: sem atalho, ela sai no estilo de mensagens comum.
 */
class ConversationShortcuts(context: Context) {
    private val app = context.applicationContext

    /**
     * Publica o atalho da conversa, ou o atualiza se algo mudou, e devolve o id dele; nulo se o sistema não o aceitou. Sem rótulo
     * longo: o sistema o mostraria no lugar do título. Chame fora da thread principal: fala com o sistema e compara a imagem.
     */
    fun publish(accountId: String, conversationId: String, label: String, icon: Bitmap?): String? {
        if (label.isBlank()) return null
        val id = conversationTag(accountId, conversationId)
        val stamp = "$label|${icon?.let(::pixelHash)}"
        return quietly {
            // Só quando muda: publicar a cada mensagem gastaria a cota de atualizações que o sistema dá a um app fora da tela.
            if (published().none { it.id == id && it.extras?.getString(EXTRA_STAMP) == stamp }) {
                val intent = NotificationIntents.openConversation(app, accountId, conversationId) ?: return@quietly null
                val shortcut = ShortcutInfoCompat.Builder(app, id)
                    .setShortLabel(label)
                    .setLongLived(true)
                    .setIntent(intent)
                    .setExtras(PersistableBundle().apply { putString(EXTRA_STAMP, stamp) })
                icon?.let { shortcut.setIcon(IconCompat.createWithBitmap(it)) }
                if (!ShortcutManagerCompat.pushDynamicShortcut(app, shortcut.build())) return@quietly null
            }
            id
        }
    }

    /**
     * Tira o atalho da conversa dos que o lançador mostra, depois que a notificação que o aponta chegou ao sistema. Ele guarda uma
     * cópia do atalho para a notificação, e só com ela feita o atalho sai: assim a notificação continua sendo uma conversa. A cópia
     * chega um instante depois da notificação, daí a espera, curta; sem ela o atalho fica, porque tirá-lo desfaria a conversa.
     */
    suspend fun hideFromLauncher(accountId: String, conversationId: String) {
        val id = conversationTag(accountId, conversationId)
        repeat(HIDE_ATTEMPTS) {
            val shortcut = quietly { published().firstOrNull { it.id == id } }
            if (shortcut == null || !shortcut.isDynamic) return
            if (shortcut.isCached) {
                quietly { ShortcutManagerCompat.removeDynamicShortcuts(app, listOf(id)) }
                return
            }
            delay(HIDE_INTERVAL)
        }
    }

    /**
     * O atalho da conversa [conversationId] de um push, que não diz de que conta é: só se uma conta a tem. Duas contas do mesmo
     * servidor no mesmo canal têm um atalho cada, e então não dá para saber de qual é.
     */
    fun ofConversation(conversationId: String): String? = quietly {
        published().map { it.id }.filter { isConversationTagOf(it, conversationId) }.distinct().singleOrNull()
    }

    /** Apaga os atalhos da conta [accountId]. */
    fun forgetAccount(accountId: String) = forget { it.startsWith(conversationTag(accountId, "")) }

    /** Apaga os atalhos de todas as contas. */
    fun forgetAll() = forget { true }

    private fun forget(which: (String) -> Boolean) {
        quietly {
            val ids = published().map { it.id }.filter(which).distinct()
            // Também os que o sistema guardou por conta de uma notificação, que `removeDynamicShortcuts` deixaria.
            if (ids.isNotEmpty()) ShortcutManagerCompat.removeLongLivedShortcuts(app, ids)
        }
    }

    /** Os publicados e os que o sistema guardou por conta própria depois de saírem dos publicados. */
    private fun published(): List<ShortcutInfoCompat> =
        ShortcutManagerCompat.getShortcuts(app, ShortcutManagerCompat.FLAG_MATCH_DYNAMIC or ShortcutManagerCompat.FLAG_MATCH_CACHED)

    private fun pixelHash(bitmap: Bitmap): Int {
        val pixels = ByteBuffer.allocate(bitmap.byteCount)
        bitmap.copyPixelsToBuffer(pixels)
        return pixels.array().contentHashCode()
    }

    /** O sistema recusa com exceção (aparelho ainda sem o primeiro desbloqueio, limite, imagem): sem atalho a notificação sai assim mesmo. */
    private inline fun <T> quietly(block: () -> T): T? = try {
        block()
    } catch (_: RuntimeException) {
        null
    }

    private companion object {
        /** Nos extras do atalho: o que ele mostra, resumido, para saber se mudou sem ler a imagem de volta. */
        const val EXTRA_STAMP = "chat.papo.mobile.shortcut.STAMP"
    }
}

package chat.papo.mobile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import chat.papo.mobile.chat.conversationTag
import chat.papo.mobile.platform.ConversationShortcuts
import chat.papo.mobile.platform.NotificationIntents
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Os atalhos das conversas no Android de verdade: o que o sistema guarda, a separação das contas e a limpeza. Usa só contas
 * inventadas e apaga só os atalhos delas: `forgetAll` tiraria os do app instalado, então não é chamado aqui.
 */
@RunWith(AndroidJUnit4::class)
class ConversationShortcutsTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val shortcuts = ConversationShortcuts(context)
    private val contaA = "teste-atalho-a"
    private val contaB = "teste-atalho-b"
    private val canal = "7a2e2c1b-aaaa-4222-8222-222222222222"
    private val outro = "7a2e2c1b-bbbb-4222-8222-222222222222"

    @Before
    @After
    fun clean() {
        shortcuts.forgetAccount(contaA)
        shortcuts.forgetAccount(contaB)
    }

    private fun icon(color: Int) = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    private fun stored(id: String): ShortcutInfoCompat? =
        ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_DYNAMIC or ShortcutManagerCompat.FLAG_MATCH_CACHED)
            .firstOrNull { it.id == id }

    @Test
    fun publicaSoOTituloEUmIntentSemMensagem() {
        val id = assertNotNull(shortcuts.publish(contaA, canal, "Servidor #geral", icon(Color.RED)))

        assertEquals(conversationTag(contaA, canal), id)
        val shortcut = assertNotNull(stored(id))
        assertEquals("Servidor #geral", shortcut.shortLabel.toString())
        val open = assertNotNull(NotificationIntents.parse(shortcut.intent))
        assertEquals(contaA to canal, open.accountId to open.conversationId)
        assertNull(open.target)
    }

    @Test
    fun oTituloNovoTrocaOAntigoNoMesmoAtalho() {
        val id = assertNotNull(shortcuts.publish(contaA, canal, "Antigo #geral", icon(Color.RED)))
        assertEquals(id, shortcuts.publish(contaA, canal, "Novo #geral", icon(Color.BLUE)))

        assertEquals("Novo #geral", stored(id)?.shortLabel.toString())
    }

    @Test
    fun oPushSoAchaOAtalhoDaConversaSeUmaContaATem() {
        assertNull(shortcuts.ofConversation(canal))
        val a = assertNotNull(shortcuts.publish(contaA, canal, "Servidor #geral", null))
        assertEquals(a, shortcuts.ofConversation(canal))
        assertNull(shortcuts.ofConversation(outro))

        // A segunda conta do mesmo servidor, no mesmo canal: o push não diz de qual é.
        assertNotNull(shortcuts.publish(contaB, canal, "Servidor #geral", null))
        assertNull(shortcuts.ofConversation(canal))
    }

    @Test
    fun apagarUmaContaNaoMexeNaOutra() {
        val a = assertNotNull(shortcuts.publish(contaA, canal, "A #geral", null))
        val a2 = assertNotNull(shortcuts.publish(contaA, outro, "A #outro", null))
        val b = assertNotNull(shortcuts.publish(contaB, canal, "B #geral", null))

        shortcuts.forgetAccount(contaA)

        assertNull(stored(a))
        assertNull(stored(a2))
        assertEquals("B #geral", stored(b)?.shortLabel.toString())
    }

    @Test
    fun semTituloNaoPublicaNada() {
        assertNull(shortcuts.publish(contaA, canal, " ", null))
        assertNull(stored(conversationTag(contaA, canal)))
    }
}

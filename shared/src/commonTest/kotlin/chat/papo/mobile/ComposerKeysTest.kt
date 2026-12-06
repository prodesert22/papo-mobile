package chat.papo.mobile

import chat.papo.mobile.ui.chat.ComposerKey
import chat.papo.mobile.ui.chat.composerKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** As teclas do teclado físico no campo de mensagem. */
class ComposerKeysTest {
    private fun key(enter: Boolean = false, k: Boolean = false, shift: Boolean = false, ctrl: Boolean = false, alt: Boolean = false) =
        composerKey(enter, k, shift, ctrl, alt)

    @Test
    fun enterSozinhoEnvia() {
        assertEquals(ComposerKey.Send, key(enter = true))
    }

    @Test
    fun enterComModificadorQuebraALinha() {
        assertNull(key(enter = true, shift = true))
        assertNull(key(enter = true, alt = true))
        assertNull(key(enter = true, ctrl = true))
    }

    @Test
    fun ctrlKTrocaDeConversa() {
        assertEquals(ComposerKey.QuickSwitch, key(k = true, ctrl = true))
        assertNull(key(k = true)) // o "k" digitado
        assertNull(key(k = true, ctrl = true, shift = true))
    }
}

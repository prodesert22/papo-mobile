package chat.papo.mobile

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.text.TextRange
import chat.papo.mobile.chat.EmojiCompletion
import chat.papo.mobile.chat.EmojiEdit
import chat.papo.mobile.ui.chat.applyEmojiEdit
import kotlin.test.Test
import kotlin.test.assertEquals

/** Como o campo de texto com emoji (descrição do canal) recebe uma sugestão escolhida ou um `:atalho:` fechado. */
class EmojiTextFieldTest {
    @Test
    fun sugestaoDoServidorTrocaOTrechoDigitadoPeloNomeEntreDoisPontosEDeixaOCursorDepois() {
        val field = TextFieldState("oi :par", TextRange(7))
        val query = EmojiCompletion.queryBefore("oi :par", 7)!!

        field.applyEmojiEdit(EmojiCompletion.replace(field.text.toString(), field.selection.start, query, ":party:"))

        assertEquals("oi :party:", field.text.toString())
        assertEquals(TextRange(10), field.selection)
    }

    @Test
    fun sugestaoUnicodeTrocaOQueFoiDigitadoPeloCaractereEMantemOTextoDepoisDoCursor() {
        val field = TextFieldState("a :joy e b", TextRange(6))
        val query = EmojiCompletion.queryBefore("a :joy e b", 6)!!

        field.applyEmojiEdit(EmojiCompletion.replace(field.text.toString(), field.selection.start, query, "😂"))

        assertEquals("a 😂 e b", field.text.toString())
        assertEquals(TextRange(4), field.selection)
    }

    @Test
    fun edicaoSemMudarOTextoSoMoveOCursor() {
        val field = TextFieldState("igual", TextRange(0))

        field.applyEmojiEdit(EmojiEdit("igual", 5))

        assertEquals("igual", field.text.toString())
        assertEquals(TextRange(5), field.selection)
    }

    @Test
    fun cursorForaDoTextoFicaDentroDele() {
        val field = TextFieldState("abc")

        field.applyEmojiEdit(EmojiEdit("ab", 40))

        assertEquals("ab", field.text.toString())
        assertEquals(TextRange(2), field.selection)
    }
}

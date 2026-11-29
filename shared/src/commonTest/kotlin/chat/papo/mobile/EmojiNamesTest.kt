package chat.papo.mobile

import chat.papo.mobile.admin.EMOJI_NAME_MAX
import chat.papo.mobile.admin.EmojiNameProblem
import chat.papo.mobile.admin.emojiNameProblem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** O nome de emoji que o app deixa criar: `[A-Za-z0-9_]{1,32}`, o que `:nome:` reconhece nas mensagens. */
class EmojiNamesTest {
    @Test
    fun letrasAlgarismosESublinhadoServem() {
        assertNull(emojiNameProblem("parrot"))
        assertNull(emojiNameProblem("Party_Parrot_2"))
        assertNull(emojiNameProblem("_"))
        assertNull(emojiNameProblem("0"))
    }

    @Test
    fun vazioNaoServe() {
        assertEquals(EmojiNameProblem.Empty, emojiNameProblem(""))
    }

    @Test
    fun trintaEDoisCaracteresServemETrintaETresNao() {
        assertNull(emojiNameProblem("a".repeat(EMOJI_NAME_MAX)))
        assertEquals(EmojiNameProblem.TooLong, emojiNameProblem("a".repeat(EMOJI_NAME_MAX + 1)))
    }

    @Test
    fun acentoEspacoHifenDoisPontosEEmojiNaoServem() {
        for (name in listOf("coração", "dois nomes", "a-b", ":parrot:", "a.b", "😀", " parrot", "parrot ", "ñ")) {
            assertEquals(EmojiNameProblem.InvalidCharacters, emojiNameProblem(name), name)
        }
    }

    @Test
    fun nomeLongoComCaractereInvalidoDizQueEMuitoLongo() {
        assertEquals(EmojiNameProblem.TooLong, emojiNameProblem("ç".repeat(EMOJI_NAME_MAX + 1)))
    }
}

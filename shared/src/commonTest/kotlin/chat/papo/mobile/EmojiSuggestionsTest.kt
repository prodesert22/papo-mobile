package chat.papo.mobile

import chat.papo.mobile.chat.EmojiRef
import chat.papo.mobile.chat.ServerEmoji
import chat.papo.mobile.chat.ServerEmojis
import chat.papo.mobile.chat.UnicodeEmojiCatalog
import chat.papo.mobile.chat.emojiInsertText
import chat.papo.mobile.chat.emojiSuggestions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EmojiSuggestionsTest {
    private val catalog = UnicodeEmojiCatalog.parse(
        listOf(
            "😂\t0\trosto chorando de rir\tface with tears of joy\trir\tjoy",
            "🙂\t0\trosto sorrindo\tslightly smiling face\tsorriso\tjoyful|slight_smile",
            "🌞\t5\tsol com rosto\tsun with face\tsol\t",
            "🎉\t6\tfesta\tparty popper\tfesta\tjoyous_party|tada",
            "🥳\t0\trosto festivo\tpartying face\tfesta\tjoy_party",
            "😄\t0\trosto rindo\tgrinning face with smiling eyes\trir\tjoy_smile",
            "😆\t0\trosto rindo forte\tlaughing\trir\tjoy_laugh",
        ).joinToString("\n"),
    )

    private fun server(vararg names: String) = ServerEmojis(list = names.mapIndexed { index, name -> ServerEmoji("id$index", name) })

    @Test
    fun semNadaQueCombineNaoHaSugestao() {
        assertTrue(emojiSuggestions("zzz", catalog, server("party", "ok")).isEmpty())
    }

    @Test
    fun osDoServidorVemAntesDosUnicodeComOTextoQueVaiParaOCampo() {
        val found = emojiSuggestions("joy", catalog, server("joystick"))

        val first = found.first()
        assertEquals(":joystick:", first.label)
        assertEquals(":joystick:", first.insert)
        assertEquals(EmojiRef.Custom("id0"), first.ref)
        assertEquals("joystick", first.server?.name)
        assertNull(first.unicode)
        val unicode = found[1]
        assertEquals(":joy:", unicode.label)
        assertEquals("😂", unicode.insert)
        assertEquals(EmojiRef.Unicode("😂"), unicode.ref)
        assertNull(unicode.server)
    }

    @Test
    fun onomeDoServidorCasaSemDiferenciarMaiusculas() {
        val found = emojiSuggestions("PAR", null, server("Party", "ok"))

        assertEquals(listOf(":Party:"), found.map { it.insert })
    }

    @Test
    fun osDoServidorSaoNoMaximoTresEOsUnicodeCompletamAteSeis() {
        val found = emojiSuggestions("joy", catalog, server("joy_a", "joy_b", "joy_c", "joy_d"))

        assertEquals(6, found.size)
        assertEquals(listOf(":joy_a:", ":joy_b:", ":joy_c:"), found.take(3).map { it.insert })
        assertTrue(found.drop(3).all { it.unicode != null })
    }

    @Test
    fun semCatalogoAindaHaOsDoServidor() {
        val found = emojiSuggestions("ok", null, server("ok_hand"))

        assertEquals(listOf(":ok_hand:"), found.map { it.insert })
    }

    @Test
    fun semCatalogoENemEmojiDoServidorNaoHaSugestao() {
        assertTrue(emojiSuggestions("ok", null, ServerEmojis()).isEmpty())
    }

    @Test
    fun umUnicodeSemAtalhoUsaONomeNoRotulo() {
        // Só uma palavra do nome casa, e o emoji não tem atalho.
        val found = emojiSuggestions("sol", catalog, ServerEmojis())

        val sun = found.single { it.insert == "🌞" }
        assertEquals(":sol com rosto:", sun.label)
    }

    @Test
    fun oTextoDeUmEmojiEscolhido() {
        val emojis = server("party")

        assertEquals("😂", emojiInsertText(EmojiRef.Unicode("😂"), emojis))
        assertEquals(":party:", emojiInsertText(EmojiRef.Custom("id0"), emojis))
    }

    @Test
    fun umEmojiDoServidorQueSumiuNaoTemTexto() {
        assertNull(emojiInsertText(EmojiRef.Custom("id9"), server("party")))
    }
}

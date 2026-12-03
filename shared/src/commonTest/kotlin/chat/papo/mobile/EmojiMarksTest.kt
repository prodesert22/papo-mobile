package chat.papo.mobile

import chat.papo.mobile.chat.EmojiMarks
import chat.papo.mobile.chat.EmojiRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class EmojiMarksTest {
    private val thumbs = EmojiRef.Unicode("👍")
    private val heart = EmojiRef.Unicode("❤️")
    private val parrot = EmojiRef.Custom("id1")
    private val gone = EmojiRef.Custom("apagado")

    @Test
    fun favoritarPoeNoFimEMarcarDeNovoNaoMudaAPosicao() {
        val marks = EmojiMarks().withFavorite(thumbs, true).withFavorite(parrot, true).withFavorite(heart, true)
        assertEquals(listOf(thumbs, parrot, heart), marks.favorites)
        val again = marks.withFavorite(thumbs, true)
        assertSame(marks, again)
        assertEquals(listOf(thumbs, parrot, heart), again.favorites)
    }

    @Test
    fun desfavoritarTiraSoEsseEmojiESemEleNaoMudaNada() {
        val marks = EmojiMarks().withFavorite(thumbs, true).withFavorite(parrot, true)
        assertEquals(listOf(parrot), marks.withFavorite(thumbs, false).favorites)
        assertSame(marks, marks.withFavorite(heart, false))
    }

    @Test
    fun ocultarEMostrarSeguemAsMesmasRegras() {
        val marks = EmojiMarks().withHidden(parrot, true).withHidden(thumbs, true)
        assertEquals(listOf(parrot, thumbs), marks.hidden)
        assertSame(marks, marks.withHidden(parrot, true))
        assertEquals(listOf(thumbs), marks.withHidden(parrot, false).hidden)
        assertSame(marks, marks.withHidden(heart, false))
    }

    @Test
    fun ocultarUmFavoritoNaoOTiraDosFavoritosEMostrarODevolve() {
        val favorite = EmojiMarks().withFavorite(thumbs, true)
        val hidden = favorite.withHidden(thumbs, true)
        assertTrue(hidden.isFavorite(thumbs))
        assertTrue(hidden.isHidden(thumbs))
        val shown = hidden.withHidden(thumbs, false)
        assertTrue(shown.isFavorite(thumbs))
        assertFalse(shown.isHidden(thumbs))
        assertEquals(favorite, shown)
    }

    @Test
    fun consultaDistingueUnicodeEDoServidor() {
        val marks = EmojiMarks(favorites = listOf(EmojiRef.Unicode("id1")), hidden = listOf(parrot))
        assertTrue(marks.isFavorite(EmojiRef.Unicode("id1")))
        assertFalse(marks.isFavorite(parrot))
        assertTrue(marks.isHidden(parrot))
        assertFalse(marks.isHidden(EmojiRef.Unicode("id1")))
    }

    @Test
    fun naoPassaDoLimiteDeCadaLista() {
        val full = (1..EmojiMarks.MAX).map { EmojiRef.Unicode("e$it") }
        val marks = EmojiMarks(favorites = full, hidden = full)
        assertSame(marks, marks.withFavorite(thumbs, true))
        assertSame(marks, marks.withHidden(thumbs, true))
        // Quem já está na lista cheia continua podendo sair, e a vaga reabre.
        val freed = marks.withFavorite(full.first(), false).withFavorite(thumbs, true)
        assertEquals(EmojiMarks.MAX, freed.favorites.size)
        assertEquals(thumbs, freed.favorites.last())
    }

    @Test
    fun keepingCustomEsqueceSoOsDoServidorQueSumiram() {
        val marks = EmojiMarks(favorites = listOf(gone, thumbs, parrot), hidden = listOf(parrot, gone, heart))
        val kept = marks.keepingCustom(setOf("id1"))
        assertEquals(listOf(thumbs, parrot), kept.favorites)
        assertEquals(listOf(parrot, heart), kept.hidden)
    }

    @Test
    fun keepingCustomMudaMesmoQuandoSoUmaDasListasPerdeAlgo() {
        val soOcultos = EmojiMarks(favorites = listOf(thumbs), hidden = listOf(gone))
        assertEquals(EmojiMarks(favorites = listOf(thumbs)), soOcultos.keepingCustom(emptySet()))
        val soFavoritos = EmojiMarks(favorites = listOf(gone), hidden = listOf(heart))
        assertEquals(EmojiMarks(hidden = listOf(heart)), soFavoritos.keepingCustom(emptySet()))
    }

    @Test
    fun keepingCustomSemNadaParaEsquecerDevolveOMesmoObjeto() {
        val marks = EmojiMarks(favorites = listOf(thumbs, parrot), hidden = listOf(heart))
        assertSame(marks, marks.keepingCustom(setOf("id1", "outro")))
        assertSame(EmojiMarks.None, EmojiMarks.None.keepingCustom(emptySet()))
    }

    @Test
    fun keepingCustomComListaDoServidorVaziaEsqueceTodosOsDoServidor() {
        val marks = EmojiMarks(favorites = listOf(parrot, thumbs), hidden = listOf(gone))
        val kept = marks.keepingCustom(emptySet())
        assertEquals(listOf(thumbs), kept.favorites)
        assertEquals(emptyList(), kept.hidden)
    }
}

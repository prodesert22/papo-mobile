package chat.papo.mobile

import chat.papo.mobile.chat.EmojiPiece
import chat.papo.mobile.chat.previewPieces
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PreviewTextTest {
    private val emojis = mapOf("party_parrot" to "id1", "ok" to "id2")
    private val bia = "22222222-2222-4222-8222-222222222222"
    private val caio = "33333333-3333-4333-8333-333333333333"
    private val names = mapOf(bia to "Bia", caio to ":ok: Caio")

    private fun mention(id: String) = "@mention(<@$id>)"

    private fun pieces(content: String, prefix: String = "", fallback: String = "", idByName: Map<String, String> = emojis) =
        previewPieces(content, idByName, names::get, prefix, fallback)

    @Test
    fun spoilerNaoApareceNaPrevia() {
        assertEquals(listOf(EmojiPiece.Plain("oi ▇▇▇ fim")), pieces("oi ||o segredo todo|| fim"))
        assertEquals(listOf(EmojiPiece.Plain("segredo **spoiler:** ▇▇▇")), pieces("segredo **spoiler:** escondido fim"))
    }

    @Test
    fun emojiEMencaoDentroDeSpoilerNaoSobram() {
        assertEquals(
            listOf(EmojiPiece.Plain("a ▇▇▇ b "), EmojiPiece.Custom("ok", "id2")),
            pieces("a ||:party_parrot: ${mention(bia)}|| b :ok:"),
        )
    }

    @Test
    fun mensagemSoDeSpoilerNaoCaiNoTextoDeReserva() {
        assertEquals(listOf(EmojiPiece.Plain("▇▇▇")), pieces("||segredo||", fallback = "foto.jpg"))
    }

    @Test
    fun textoSemEmojiNemMencaoFicaUmTrechoSo() {
        assertEquals(listOf(EmojiPiece.Plain("bom dia")), pieces("bom dia"))
    }

    @Test
    fun emojiDoServidorViraTrechoProprioAoRedorDoTexto() {
        assertEquals(
            listOf(EmojiPiece.Plain("oi "), EmojiPiece.Custom("party_parrot", "id1"), EmojiPiece.Plain(" tchau")),
            pieces("oi :party_parrot: tchau"),
        )
    }

    @Test
    fun doisEmojisSeguidosSaemSeparados() {
        assertEquals(
            listOf(EmojiPiece.Custom("ok", "id2"), EmojiPiece.Custom("party_parrot", "id1")),
            pieces(":ok::party_parrot:"),
        )
    }

    @Test
    fun emojiUnicodeContinuaTextoJuntoDaVizinhanca() {
        assertEquals(
            listOf(EmojiPiece.Plain("😀 oi "), EmojiPiece.Custom("ok", "id2"), EmojiPiece.Plain(" 👍")),
            pieces("😀 oi :ok: 👍"),
        )
    }

    @Test
    fun doisPontosQueNaoSaoEmojiDoServidorFicamComoTextoENaoQuebramOTrecho() {
        assertEquals(listOf(EmojiPiece.Plain("a :nao: b às 10:30:45")), pieces("a :nao: b às 10:30:45"))
    }

    @Test
    fun semEmojisNaContaOShortcodeFicaTexto() {
        assertEquals(listOf(EmojiPiece.Plain("oi :ok:")), pieces("oi :ok:", idByName = emptyMap()))
    }

    @Test
    fun mencaoViraONomeComoTexto() {
        assertEquals(
            listOf(EmojiPiece.Plain("oi @Bia, "), EmojiPiece.Custom("ok", "id2")),
            pieces("oi ${mention(bia)}, :ok:"),
        )
    }

    @Test
    fun mencaoDeQuemOAppNaoConheceViraUsuario() {
        assertEquals(listOf(EmojiPiece.Plain("@?!")), pieces("${mention("44444444-4444-4444-8444-444444444444")}!"))
    }

    @Test
    fun nomeComShortcodeDentroDeUmaMencaoNaoViraEmoji() {
        assertEquals(
            listOf(EmojiPiece.Plain("@:ok: Caio "), EmojiPiece.Custom("ok", "id2")),
            pieces("${mention(caio)} :ok:"),
        )
    }

    @Test
    fun prefixoVemAntesESeJuntaAoTextoSeguinte() {
        assertEquals(
            listOf(EmojiPiece.Plain("Ana: oi "), EmojiPiece.Custom("ok", "id2")),
            pieces("oi :ok:", prefix = "Ana: "),
        )
    }

    @Test
    fun conteudoEmBrancoMostraOArquivoDoAnexo() {
        assertEquals(listOf(EmojiPiece.Plain("Ana: foto.png")), pieces("  \n", prefix = "Ana: ", fallback = "foto.png"))
    }

    @Test
    fun conteudoEmBrancoSemAnexoDeixaSoOPrefixo() {
        assertEquals(listOf(EmojiPiece.Plain("Ana: ")), pieces("", prefix = "Ana: "))
    }

    @Test
    fun conteudoEmBrancoSemPrefixoNemAnexoNaoTemTrechos() {
        assertTrue(pieces("").isEmpty())
    }

    @Test
    fun oAnexoNaoEntraQuandoHaTexto() {
        assertEquals(listOf(EmojiPiece.Plain("texto")), pieces("texto", fallback = "foto.png"))
    }
}

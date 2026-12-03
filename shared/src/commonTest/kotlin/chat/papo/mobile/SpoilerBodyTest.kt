package chat.papo.mobile

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import chat.papo.mobile.chat.previewsHiddenLink
import chat.papo.mobile.data.api.EmbedDto
import chat.papo.mobile.ui.chat.MessagePart
import chat.papo.mobile.ui.chat.MessageText
import chat.papo.mobile.ui.chat.SpoilerRange
import chat.papo.mobile.ui.chat.SpoilerReveals
import chat.papo.mobile.ui.chat.messageText
import chat.papo.mobile.ui.chat.spokenText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** O corpo da mensagem com spoilers: o que fica escondido, o que o toque faz e o que o leitor de tela lê. */
class SpoilerBodyTest {
    private val id = "0b0e7c1e-1111-2222-3333-444455556666"
    private val tint = Color(0x22112233)

    private fun build(
        content: String,
        revealed: Set<Int> = emptySet(),
        emojis: Map<String, String> = emptyMap(),
        onReveal: (Int) -> Unit = {},
    ) = messageText(
        content = content,
        nameOf = { if (it == id) "Ana" else null },
        accent = Color.Blue,
        codeBackground = Color.Gray,
        muted = Color.DarkGray,
        emojiIds = emojis,
        revealed = revealed,
        spoilerTint = tint,
        onReveal = onReveal,
    )

    private fun MessageText.part(index: Int = 0) = parts[index] as MessagePart.Text

    private fun AnnotatedString.linksIn(start: Int = 0, end: Int = length) = getLinkAnnotations(start, end)

    private fun ranges(part: MessagePart.Text) = part.hidden.map { Triple(it.id, it.start, it.end) }

    @Test
    fun spoilerEscondidoGuardaOTextoTransparenteEOndeVaiABarra() {
        val part = build("a ||segredo|| b").part()
        assertEquals("a segredo b", part.text.text)
        assertEquals(listOf(Triple(0, 2, 9)), ranges(part))
        val transparent = part.text.spanStyles.filter { it.item.color == Color.Transparent }
        assertEquals(listOf(2 to 9), transparent.map { it.start to it.end })
    }

    @Test
    fun tocarNoSpoilerEscondidoChamaOReveladorComOSeuNumero() {
        val shown = ArrayList<Int>()
        val part = build("a ||um|| b ||dois||", onReveal = { shown += it }).part()
        val taps = part.text.linksIn().map { it.item }
        assertEquals(2, taps.size)
        taps.forEach { link ->
            assertIs<LinkAnnotation.Clickable>(link)
            link.linkInteractionListener!!.onClick(link)
        }
        assertEquals(listOf(0, 1), shown)
    }

    @Test
    fun linkMencaoEEmojiDentroDeSpoilerEscondidoNaoRespondemAoToque() {
        val built = build("||veja https://x.test e @mention(<@$id>) e :ok:||", emojis = mapOf("ok" to "e1"))
        val part = built.part()
        // Só o toque que mostra o spoiler: nenhum link de verdade, nenhuma imagem de emoji.
        val links = part.text.linksIn().map { it.item }
        assertEquals(1, links.size)
        assertIs<LinkAnnotation.Clickable>(links.single())
        assertTrue(built.emojiIds.isEmpty())
        assertEquals("veja https://x.test e @Ana e :ok:", part.text.text)
    }

    @Test
    fun spoilerMostradoVoltaAoNormalComFundoELinkAtivo() {
        val part = build("a ||veja https://x.test|| b", revealed = setOf(0)).part()
        assertTrue(part.hidden.isEmpty())
        assertEquals("a veja https://x.test b", part.text.text)
        val link = part.text.linksIn().single().item
        assertIs<LinkAnnotation.Url>(link)
        assertEquals(tint, part.text.spanStyles.single { it.item.background == tint }.item.background)
        assertTrue(part.text.spanStyles.none { it.item.color == Color.Transparent })
    }

    @Test
    fun soOsSpoilersMostradosSaemDaBarra() {
        val part = build("||um|| ||dois|| ||tres||", revealed = setOf(1)).part()
        assertEquals(listOf(0, 2), part.hidden.map { it.id })
        assertEquals("um dois tres", part.text.text)
    }

    @Test
    fun spoilerQuePassaDeUmaLinhaFicaNumaBarraSoNoTexto() {
        val part = build("||um\ndois||").part()
        assertEquals("um\ndois", part.text.text)
        assertEquals(listOf(Triple(0, 0, 7)), ranges(part))
    }

    @Test
    fun spoilerEmItemDeListaTemABarraNoItem() {
        val part = build("- a ||b||").part()
        assertEquals(1, part.hidden.size)
        val range = part.hidden.single()
        assertEquals("b", part.text.text.substring(range.start, range.end))
    }

    @Test
    fun spoilerQueAtravessaBlocosGuardaUmaBarraEmCadaUm() {
        val built = build("||a\n\n- b||")
        val first = built.part(0)
        val second = built.part(1)
        assertEquals(listOf(0), first.hidden.map { it.id })
        assertEquals(listOf(0), second.hidden.map { it.id })
    }

    @Test
    fun rotuloDaPonteDoDiscordSomeEEscondeOResto() {
        val part = build("segredo **spoiler:** escondido fim").part()
        assertEquals("segredo escondido fim", part.text.text)
        val range = part.hidden.single()
        assertEquals("escondido fim", part.text.text.substring(range.start, range.end))
    }

    @Test
    fun mensagemSemSpoilerNaoTemBarra() {
        assertTrue(build("oi **tudo** bem").part().hidden.isEmpty())
    }

    @Test
    fun leitorDeTelaLeAPalavraNoLugarDoSpoiler() {
        val part = build("a ||segredo|| b ||outro|| c").part()
        assertEquals("a spoiler b spoiler c", spokenText(part.text.text, part.hidden, "spoiler"))
    }

    @Test
    fun leitorDeTelaSemSpoilerLeOTextoInteiro() {
        assertEquals("oi", spokenText("oi", emptyList(), "spoiler"))
    }

    @Test
    fun leitorDeTelaIgnoraBarraForaDoTexto() {
        assertEquals("abcspoiler", spokenText("abc", listOf(SpoilerRange(0, 4, 9)), "spoiler"))
    }

    // --- o que o app guarda dos spoilers mostrados

    @Test
    fun spoilerMostradoFicaMostradoSoNaMensagemDele() {
        val reveals = SpoilerReveals()
        assertTrue(reveals.textOf("m1", "t").isEmpty())
        reveals.revealText("m1", "t", 0)
        reveals.revealText("m1", "t", 2)
        reveals.revealText("m2", "t", 0)
        assertEquals(setOf(0, 2), reveals.textOf("m1", "t"))
        assertEquals(setOf(0), reveals.textOf("m2", "t"))
        assertTrue(reveals.textOf("m3", "t").isEmpty())
    }

    @Test
    fun mostrarDeNovoUmSpoilerNaoMudaNada() {
        val reveals = SpoilerReveals()
        reveals.revealText("m1", "t", 1)
        reveals.revealText("m1", "t", 1)
        assertEquals(setOf(1), reveals.textOf("m1", "t"))
    }

    @Test
    fun mensagemEditadaEscondeDeNovoOsSpoilers() {
        val reveals = SpoilerReveals()
        reveals.revealText("m1", "||a|| texto", 0)
        // A edição pôs outro spoiler na posição 0: ele não aparece mostrado.
        assertTrue(reveals.textOf("m1", "||novo segredo|| ||a||").isEmpty())
        // Mostrar no texto novo esquece o do antigo.
        reveals.revealText("m1", "||novo segredo|| ||a||", 1)
        assertEquals(setOf(1), reveals.textOf("m1", "||novo segredo|| ||a||"))
        assertTrue(reveals.textOf("m1", "||a|| texto").isEmpty())
    }

    // --- a prévia de um link dentro de spoiler

    private fun embed(url: String?, source: String? = null) = EmbedDto(id = "e1", url = url, sourceType = source)

    @Test
    fun previaDeLinkEscondidoEsperaOSpoiler() {
        val hidden = setOf("https://a.test/x")
        assertTrue(embed("https://a.test/x").previewsHiddenLink(hidden, emptyList()))
        // A barra no fim do endereço, o `www.` e as maiúsculas do servidor não fazem diferença.
        assertTrue(embed("https://a.test/x/").previewsHiddenLink(hidden, emptyList()))
        assertTrue(embed("https://WWW.A.test/x").previewsHiddenLink(hidden, emptyList()))
        // Um embed que a mensagem mandou, de outro endereço, aparece.
        assertFalse(embed("https://b.test", "custom").previewsHiddenLink(hidden, emptyList()))
    }

    @Test
    fun previaDeLinkComOEnderecoDaPaginaEsperaSeNaoBateComUmLinkAVista() {
        // `||https://youtu.be/abc||`: a prévia vem com o og:url da página, que não é o digitado.
        val hidden = setOf("https://youtu.be/abc")
        val page = embed("https://www.youtube.com/watch?v=abc", "link")
        assertTrue(page.previewsHiddenLink(hidden, emptyList()))
        // A prévia de um link à vista, com outro link escondido na mesma mensagem, aparece.
        val shown = listOf("https://youtube.com/watch?v=abc")
        assertFalse(page.previewsHiddenLink(hidden, shown))
        assertTrue(embed(null, "link").previewsHiddenLink(hidden, shown))
    }

    @Test
    fun previaSemEnderecoOuSemLinkEscondidoApareceSempre() {
        assertFalse(embed(null).previewsHiddenLink(setOf("https://a.test"), emptyList()))
        assertFalse(embed("https://a.test", "link").previewsHiddenLink(emptySet(), emptyList()))
    }
}

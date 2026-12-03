package chat.papo.mobile

import chat.papo.mobile.chat.captionImageLabel
import chat.papo.mobile.chat.notificationName
import chat.papo.mobile.chat.notificationPreview
import chat.papo.mobile.chat.notificationText
import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.data.api.EmbedDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** O texto simples que a notificação mostra: sem marcação, sem controle e sem nada que o servidor marcou como sensível. */
class NotificationTextTest {
    private val texts = testTexts()
    private val ana = "abcdef01-1111-4111-8111-111111111111"
    private val names = mapOf(ana to "Ana")

    private fun text(
        content: String?,
        attachments: List<AttachmentDto> = emptyList(),
        embeds: List<EmbedDto> = emptyList(),
        nameOf: (String) -> String? = names::get,
    ) = notificationText(content, attachments, embeds, nameOf, texts)

    private fun file(mime: String, name: String = "arquivo", status: String? = null, thumbnail: String? = null) =
        AttachmentDto(id = "a-$name", mimeType = mime, fileName = name, thumbnailId = thumbnail, moderationStatus = status)

    private val foto = file("image/jpeg", "foto.jpg", thumbnail = "t1")

    @Test
    fun textoSimplesFicaComoEsta() {
        assertEquals("bom dia, pessoal", text("bom dia, pessoal"))
    }

    @Test
    fun spoilerViraAMascaraSemMostrarOQueEscondia() {
        assertEquals("olha ▇▇▇ e ▇▇▇ fim", text("olha ||o final|| e ||outro|| fim"))
    }

    @Test
    fun spoilerComMarkdownEMencaoDentroViraUmaMascaraSo() {
        assertEquals("oi ▇▇▇ fim", text("oi ||**negrito** e @mention(<@$ana>) e https://x.test/y|| fim"))
    }

    @Test
    fun rotuloDeSpoilerEscondeOResto() {
        assertEquals("▇▇▇", text("spoiler: o assassino é o mordomo"))
        assertEquals("segredo ▇▇▇", text("segredo **spoiler:** escondido fim"))
    }

    @Test
    fun previaDoPushSemSessaoTambemEscondeOSpoiler() {
        assertEquals("oi ▇▇▇", notificationPreview("oi ||segredo||", "reserva"))
        assertEquals("segredo ▇▇▇", notificationPreview("segredo **spoiler:** escondido fim", "reserva"))
        assertEquals("sem nada", notificationPreview("sem nada", "reserva"))
    }

    @Test
    fun textoDoServidorCortadoNoMeioDoSpoilerNaoMostraOQueEleEscondia() {
        // O servidor corta o texto do push em 512 caracteres: o `||` do fim ficou de fora.
        assertEquals("olha ▇▇▇", notificationPreview("olha ||o assassino é o mord", "reserva"))
        assertEquals(
            "olha ▇▇▇",
            notificationText("olha ||o assassino é o mord", emptyList(), emptyList(), { null }, texts, cut = true),
        )
        // Uma mensagem inteira com `||` sem par mostra as barras, como no chat.
        assertEquals("a || b", text("a || b"))
    }

    @Test
    fun marcacaoDoMarkdownSai() {
        assertEquals("negrito itálico riscado código", text("**negrito** *itálico* ~~riscado~~ `código`"))
    }

    @Test
    fun linkComTextoMostraSoOTextoENuncaOEndereco() {
        assertEquals("veja isto agora", text("veja [isto](https://exemplo.test/x) agora"))
    }

    @Test
    fun mencaoViraArrobaENomeDeExibicao() {
        assertEquals("oi @Ana, tudo bem?", text("oi @mention(<@$ana>), tudo bem?"))
    }

    @Test
    fun mencaoDeQuemOAppNaoConheceViraUsuario() {
        assertEquals("oi @usuário", text("oi @mention(<@$ana>)", nameOf = { null }))
    }

    @Test
    fun mencaoComNomeSoDeEspacosViraUsuario() {
        assertEquals("oi @usuário", text("oi @mention(<@$ana>)", nameOf = { "   " }))
    }

    @Test
    fun everyoneFicaComoTexto() {
        assertEquals("atenção @everyone", text("atenção @everyone"))
    }

    @Test
    fun linhasESeparadoresViramUmEspaco() {
        assertEquals("primeira segunda terceira", text("primeira\n\n  segunda\t\tterceira  "))
    }

    @Test
    fun mensagemSoComFotoDizFoto() {
        assertEquals("📷 Foto", text(null, listOf(foto)))
        assertEquals("📷 Foto", text("   ", listOf(foto)))
    }

    @Test
    fun mensagemComTextoEAnexoMostraOTexto() {
        assertEquals("olha isto", text("olha isto", listOf(foto)))
    }

    @Test
    fun cadaTipoDeAnexoTemSeuTexto() {
        assertEquals("GIF", text(null, listOf(file("image/gif", "a.gif", thumbnail = "t"))))
        assertEquals("🎥 Vídeo", text(null, listOf(file("video/mp4", "v.mp4", thumbnail = "t"))))
        assertEquals("🎥 Vídeo", text(null, listOf(file("video/mp4", "v.mp4"))))
        assertEquals("🎵 Áudio", text(null, listOf(file("audio/mpeg", "musica.mp3"))))
        assertEquals("🎤 Mensagem de voz", text(null, listOf(file("audio/webm", "audio_1700000000000.webm"))))
    }

    @Test
    fun gravacaoDeVozQueOServidorFarejouComoVideoContinuaSendoVoz() {
        assertEquals("🎤 Mensagem de voz", text(null, listOf(file("video/webm", "audio_1700000000000.webm"))))
    }

    @Test
    fun arquivoComumMostraONomeLimpoELimitado() {
        assertEquals("📄 relatorio.pdf", text(null, listOf(file("application/pdf", "relatorio.pdf"))))
        assertEquals("📄 a b", text(null, listOf(file("application/pdf", "a\n‮b"))))
        assertEquals("📄 " + "n".repeat(64) + "…", text(null, listOf(file("application/pdf", "n".repeat(100)))))
    }

    @Test
    fun arquivoSemNomeDizArquivo() {
        assertEquals("📄 Arquivo", text(null, listOf(file("application/pdf", "  "))))
    }

    @Test
    fun variosAnexosDoMesmoTipoViramContagem() {
        assertEquals("📷 3 fotos", text(null, listOf(foto, foto, foto)))
        assertEquals("2 GIFs", text(null, List(2) { file("image/gif", "a.gif", thumbnail = "t") }))
        assertEquals("🎥 2 vídeos", text(null, List(2) { file("video/mp4") }))
        assertEquals("🎤 2 mensagens de voz", text(null, List(2) { file("audio/webm", "audio_1.webm") }))
        assertEquals("🎵 2 áudios", text(null, List(2) { file("audio/mpeg", "a.mp3") }))
        assertEquals("📄 2 arquivos", text(null, List(2) { file("application/pdf", "x.pdf") }))
    }

    @Test
    fun anexosDeTiposDiferentesViramContagemGenerica() {
        assertEquals("📎 2 anexos", text(null, listOf(foto, file("video/mp4"))))
        assertEquals("📎 3 anexos", text(null, listOf(foto, file("application/pdf", "x.pdf"), file("audio/mpeg", "a.mp3"))))
    }

    @Test
    fun anexoSensivelOuBloqueadoNuncaDizOQueEENemOSeuNome() {
        assertEquals("Anexo", text(null, listOf(file("image/png", "segredo.png", status = "sensitive", thumbnail = "t"))))
        assertEquals("Anexo", text(null, listOf(file("application/pdf", "segredo.pdf", status = "blocked"))))
        assertEquals("📎 2 anexos", text(null, listOf(file("image/png", status = "sensitive"), file("image/png", "b.png", status = "blocked"))))
    }

    @Test
    fun anexoSensivelJuntoDeOutroTipoViraContagemGenerica() {
        assertEquals("📎 2 anexos", text(null, listOf(foto, file("image/png", "s.png", status = "sensitive", thumbnail = "t"))))
    }

    @Test
    fun estadoDeModeracaoDoQueNaoEhSensivelNemBloqueadoApareceNormal() {
        assertEquals("📷 Foto", text(null, listOf(file("image/jpeg", "f.jpg", status = "pending", thumbnail = "t"))))
        assertEquals("📷 Foto", text(null, listOf(file("image/jpeg", "f.jpg", status = "clean", thumbnail = "t"))))
    }

    @Test
    fun mensagemSoDeEmbedUsaOTituloOuADescricaoOuEmbed() {
        assertEquals("Lançamento 1.2", text(null, embeds = listOf(EmbedDto(id = "e1", title = " Lançamento\n1.2 "))))
        assertEquals("só a descrição", text(null, embeds = listOf(EmbedDto(id = "e1", description = "só a descrição"))))
        assertEquals("Embed", text(null, embeds = listOf(EmbedDto(id = "e1", title = "  "))))
        assertEquals("segundo", text(null, embeds = listOf(EmbedDto(id = "e1"), EmbedDto(id = "e2", title = "segundo"))))
    }

    @Test
    fun mensagemSemTextoNemAnexoNemEmbedConhecidoDizEmbed() {
        // O `message` do tempo real não traz embeds: sem texto nem anexo só pode ser um embed que ainda não chegou.
        assertEquals("Embed", text(null))
        assertEquals("Embed", text("\n \n"))
    }

    @Test
    fun anexoGanhaDoEmbedQuandoNaoHaTexto() {
        assertEquals("📷 Foto", text(null, listOf(foto), listOf(EmbedDto(id = "e1", title = "título"))))
    }

    @Test
    fun textoGanhaDeAnexoEDeEmbed() {
        assertEquals("oi", text("oi", listOf(foto), listOf(EmbedDto(id = "e1", title = "título"))))
    }

    @Test
    fun nuncaDevolveTextoVazio() {
        val casos = listOf(
            text(null),
            text(""),
            text(" \u0000 "),
            text(null, listOf(file("application/pdf", "\u0000"))),
            text(null, embeds = listOf(EmbedDto(id = "e", title = "\u0000", description = "\n"))),
        )
        assertTrue(casos.all { it.isNotBlank() }, casos.toString())
    }

    @Test
    fun controlesEMarcasDeInversaoDeLeituraSaem() {
        val sujo = "a\u0000b‮c⁦d‏e"
        assertEquals("abcde", text(sujo))
    }

    @Test
    fun textoLongoEhCortadoComReticencias() {
        val longo = "a".repeat(500)

        val result = text(longo)

        assertEquals(301, result.length)
        assertTrue(result.endsWith("…"))
    }

    @Test
    fun textoNoLimiteNaoEhCortado() {
        val exato = "b".repeat(300)

        assertEquals(exato, text(exato))
    }

    @Test
    fun oCorteNaoPartePareSubstituto() {
        // O 300º caractere é a primeira metade de um emoji: o corte o leva junto, em vez de deixar meio emoji.
        val emoji = "😀"
        val result = text("c".repeat(299) + emoji + "fim")

        assertFalse(result.any { it.isHighSurrogate() })
        assertEquals("c".repeat(299) + "…", result)
    }

    @Test
    fun nomeNuloOuVazioUsaOReserva() {
        assertEquals("usuário", notificationName(null, "usuário"))
        assertEquals("usuário", notificationName("  \u0000 ", "usuário"))
    }

    @Test
    fun nomeSaiLimpoELimitado() {
        assertEquals("Ana Maria", notificationName("Ana‮  Maria\n", "x"))
        assertEquals(65, notificationName("n".repeat(100), "x").length)
    }

    @Test
    fun fotoComLegendaTemORotuloDaMiniaturaESemLegendaNao() {
        val foto = AttachmentDto(id = "a1", mimeType = "image/jpeg", fileName = "f.jpg", thumbnailId = "t1")
        assertEquals("📷 Foto", captionImageLabel("quem vai pagar pra mim", listOf(foto), { null }, texts))
        // Sem texto, o texto da linha já é o rótulo.
        assertNull(captionImageLabel(null, listOf(foto), { null }, texts))
        assertNull(captionImageLabel("   ", listOf(foto), { null }, texts))
        // Sem anexo que apareça (sem miniatura do servidor), não há imagem.
        assertNull(captionImageLabel("oi", listOf(foto.copy(thumbnailId = null)), { null }, texts))
        assertNull(captionImageLabel("oi", emptyList(), { null }, texts))
        // Um spoiler é texto mascarado, e continua legenda.
        assertEquals("📷 Foto", captionImageLabel("||segredo||", listOf(foto), { null }, texts))
    }
}

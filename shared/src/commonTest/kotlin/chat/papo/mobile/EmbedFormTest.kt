package chat.papo.mobile

import chat.papo.mobile.chat.AttachmentProblem
import chat.papo.mobile.chat.EmbedForm
import chat.papo.mobile.chat.EmbedFormField
import chat.papo.mobile.chat.EmbedFormMedia
import chat.papo.mobile.chat.EmbedIssue
import chat.papo.mobile.chat.EmbedProblem
import chat.papo.mobile.chat.EmbedSpot
import chat.papo.mobile.chat.MAX_EMBED_AUTHOR
import chat.papo.mobile.chat.MAX_EMBED_DESCRIPTION
import chat.papo.mobile.chat.MAX_EMBED_FIELDS
import chat.papo.mobile.chat.MAX_EMBED_FIELD_NAME
import chat.papo.mobile.chat.MAX_EMBED_FIELD_VALUE
import chat.papo.mobile.chat.MAX_EMBED_FOOTER
import chat.papo.mobile.chat.MAX_EMBED_SITE_NAME
import chat.papo.mobile.chat.MAX_EMBED_TITLE
import chat.papo.mobile.chat.MAX_EMBED_TOTAL_TEXT
import chat.papo.mobile.chat.MAX_EMBED_URL
import chat.papo.mobile.chat.embedUrlHost
import chat.papo.mobile.chat.normalizedColor
import chat.papo.mobile.chat.previewEmbed
import chat.papo.mobile.chat.servedMedia
import chat.papo.mobile.chat.toOutgoing
import chat.papo.mobile.chat.totalText
import chat.papo.mobile.chat.validate
import chat.papo.mobile.chat.withField
import chat.papo.mobile.chat.withFieldChanged
import chat.papo.mobile.chat.withFieldMoved
import chat.papo.mobile.chat.withoutField
import chat.papo.mobile.data.api.EmbedAuthorInput
import chat.papo.mobile.data.api.EmbedFieldInput
import chat.papo.mobile.data.api.EmbedFooterInput
import chat.papo.mobile.data.api.EmbedInput
import chat.papo.mobile.data.api.EmbedMediaInput
import chat.papo.mobile.data.api.decodeEmbeds
import chat.papo.mobile.data.api.encodeEmbeds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EmbedFormTest {
    /** Um embed mínimo que passa: o teste muda só o que quer provar. */
    private val base = EmbedForm(title = "Título")

    private fun photo(name: String = "foto.png", type: String = "image/png") = bytesFile(name, type, byteArrayOf(1, 2, 3))

    private fun EmbedForm.problems() = validate().map { it.problem }

    private fun EmbedForm.problemAt(spot: EmbedSpot) = validate().filter { it.spot == spot }.map { it.problem }

    // ---- limites de texto: no limite passa, um a mais não ----

    @Test
    fun cadaTextoPassaNoLimiteEFalhaUmAcima() {
        data class Case(val spot: EmbedSpot, val limit: Int, val fill: EmbedForm.(String) -> EmbedForm)
        val cases = listOf(
            Case(EmbedSpot.Title, MAX_EMBED_TITLE) { copy(title = it) },
            Case(EmbedSpot.Description, MAX_EMBED_DESCRIPTION) { copy(title = "", description = it) },
            Case(EmbedSpot.SiteName, MAX_EMBED_SITE_NAME) { copy(siteName = it) },
            Case(EmbedSpot.AuthorName, MAX_EMBED_AUTHOR) { copy(title = "", authorName = it) },
            Case(EmbedSpot.Footer, MAX_EMBED_FOOTER) { copy(title = "", footer = it) },
        )
        for (case in cases) {
            assertEquals(emptyList(), base.run { case.fill(this, "a".repeat(case.limit)) }.validate(), "no limite: ${case.spot}")
            assertEquals(
                listOf(EmbedIssue(case.spot, EmbedProblem.TooLong(case.limit))),
                base.run { case.fill(this, "a".repeat(case.limit + 1)) }.validate().filter { it.spot == case.spot },
                "um acima: ${case.spot}",
            )
        }
    }

    @Test
    fun nomeEValorDeCampoTemLimiteProprio() {
        val field = EmbedFormField(1, "n".repeat(MAX_EMBED_FIELD_NAME), "v".repeat(MAX_EMBED_FIELD_VALUE))
        assertEquals(emptyList(), EmbedForm(fields = listOf(field)).validate())

        val longName = EmbedForm(fields = listOf(field.copy(name = "n".repeat(MAX_EMBED_FIELD_NAME + 1))))
        assertEquals(listOf(EmbedProblem.TooLong(MAX_EMBED_FIELD_NAME)), longName.problemAt(EmbedSpot.FieldName(1)))
        val longValue = EmbedForm(fields = listOf(field.copy(value = "v".repeat(MAX_EMBED_FIELD_VALUE + 1))))
        assertEquals(listOf(EmbedProblem.TooLong(MAX_EMBED_FIELD_VALUE)), longValue.problemAt(EmbedSpot.FieldValue(1)))
    }

    @Test
    fun oLimiteContaPontosDeCodigoEEspacosDasPontasNaoContam() {
        val emoji = "😀" // dois Char, um ponto de código
        assertEquals(emptyList(), EmbedForm(title = emoji.repeat(MAX_EMBED_TITLE)).validate())
        assertEquals(listOf(EmbedProblem.TooLong(MAX_EMBED_TITLE)), EmbedForm(title = emoji.repeat(MAX_EMBED_TITLE + 1)).problems())
        assertEquals(emptyList(), EmbedForm(title = "  " + "a".repeat(MAX_EMBED_TITLE) + "\n").validate())
    }

    // ---- a soma de 6000 ----

    @Test
    fun aSomaDoTextoPassaEmSeisMilEFalhaEmSeisMilEUm() {
        val footerFits = MAX_EMBED_TOTAL_TEXT - MAX_EMBED_DESCRIPTION
        val atLimit = EmbedForm(description = "d".repeat(MAX_EMBED_DESCRIPTION), footer = "f".repeat(footerFits))
        assertEquals(MAX_EMBED_TOTAL_TEXT, atLimit.totalText())
        assertEquals(emptyList(), atLimit.validate())

        val over = atLimit.copy(footer = "f".repeat(footerFits + 1))
        assertEquals(listOf(EmbedIssue(EmbedSpot.Whole, EmbedProblem.TotalTooLong(MAX_EMBED_TOTAL_TEXT))), over.validate())
    }

    @Test
    fun aSomaContaTituloAutorRodapeECamposMasNaoONomeDoSite() {
        val form = EmbedForm(
            title = "1234", description = "12345", authorName = "123456", footer = "1234567", siteName = "x".repeat(MAX_EMBED_SITE_NAME),
            fields = listOf(EmbedFormField(1, "12", "123")),
        )
        assertEquals(4 + 5 + 6 + 7 + 2 + 3, form.totalText())
    }

    // ---- campos ----

    @Test
    fun ateVinteECincoCamposEOVigesimoSextoNaoEntra() {
        var form = EmbedForm()
        repeat(MAX_EMBED_FIELDS) { form = form.withField(EmbedFormField(it, "n$it", "v$it")) }
        assertEquals(emptyList(), form.validate())
        assertEquals(form, form.withField(EmbedFormField(99, "x", "y")))

        // Fora da tela (um formulário montado à mão) o limite também vale na validação.
        val over = form.copy(fields = form.fields + EmbedFormField(99, "x", "y"))
        assertEquals(listOf(EmbedIssue(EmbedSpot.Fields, EmbedProblem.TooManyFields(MAX_EMBED_FIELDS))), over.validate())
    }

    @Test
    fun campoComSoUmLadoPreenchidoApontaOLadoVazio() {
        val onlyName = EmbedForm(title = "t", fields = listOf(EmbedFormField(1, "nome", "  ")))
        assertEquals(listOf(EmbedIssue(EmbedSpot.FieldValue(1), EmbedProblem.FieldIncomplete)), onlyName.validate())
        val onlyValue = EmbedForm(title = "t", fields = listOf(EmbedFormField(2, "", "valor")))
        assertEquals(listOf(EmbedIssue(EmbedSpot.FieldName(2), EmbedProblem.FieldIncomplete)), onlyValue.validate())
    }

    @Test
    fun campoEmBrancoPorInteiroSomeAoEnviarENaoContaComoConteudo() {
        val form = EmbedForm(title = "t", fields = listOf(EmbedFormField(1), EmbedFormField(2, "n", "v")))
        assertEquals(emptyList(), form.validate())
        assertEquals(listOf(EmbedFieldInput("n", "v")), form.toOutgoing()?.input?.fields)

        assertEquals(listOf(EmbedProblem.Empty), EmbedForm(fields = listOf(EmbedFormField(1))).problems())
    }

    @Test
    fun adicionarRemoverAlterarEMoverCampos() {
        val a = EmbedFormField(1, "a", "1")
        val b = EmbedFormField(2, "b", "2")
        val c = EmbedFormField(3, "c", "3")
        val form = EmbedForm(fields = listOf(a, b, c))

        assertEquals(listOf(2, 1, 3), form.withFieldMoved(2, -1).fields.map { it.id })
        assertEquals(listOf(1, 3, 2), form.withFieldMoved(2, 1).fields.map { it.id })
        assertEquals(form, form.withFieldMoved(1, -1)) // já é o primeiro
        assertEquals(form, form.withFieldMoved(3, 1)) // já é o último
        assertEquals(form, form.withFieldMoved(9, 1)) // não existe
        assertEquals(listOf(1, 3), form.withoutField(2).fields.map { it.id })
        assertEquals("novo", form.withFieldChanged(3) { it.copy(name = "novo") }.fields.last().name)
        assertEquals(form, form.withoutField(9))
    }

    // ---- cor ----

    @Test
    fun corAceitaRRGGBBComOuSemOJogoDaVelhaENormalizaEmMaiusculas() {
        assertEquals("#1E88E5", normalizedColor("#1e88e5"))
        assertEquals("#1E88E5", normalizedColor(" 1E88E5 "))
        assertEquals("#AABBCC", normalizedColor("aAbBcC"))
        assertNull(normalizedColor(""))
        assertNull(normalizedColor("#12345"))
        assertNull(normalizedColor("#1234567"))
        assertNull(normalizedColor("#GGGGGG"))
        assertNull(normalizedColor("##123456"))
    }

    @Test
    fun corInvalidaEUmProblemaEVaziaNao() {
        assertEquals(emptyList(), base.copy(color = "").validate())
        assertEquals(emptyList(), base.copy(color = "#1e88e5").validate())
        assertEquals(listOf(EmbedIssue(EmbedSpot.Color, EmbedProblem.BadColor)), base.copy(color = "azul").validate())
    }

    // ---- endereços ----

    @Test
    fun enderecoDePaginaAceitaHttpEHttpsMasNaoOutrosEsquemas() {
        for (ok in listOf("https://exemplo.test/a?b=1#c", "http://exemplo.test", "HTTPS://Exemplo.test/x", "https://exemplo.test:443/x", "http://exemplo.test:80/x", "https://[::1]/x")) {
            assertEquals(emptyList(), base.copy(url = ok).validate(), ok)
        }
        for (bad in listOf("ftp://exemplo.test", "javascript:alert(1)", "exemplo.test", "https:///x", "https://a b.test", "file:///etc/passwd", "intent://x#Intent;end")) {
            assertEquals(listOf(EmbedIssue(EmbedSpot.Url, EmbedProblem.BadUrl)), base.copy(url = bad).validate(), bad)
        }
    }

    @Test
    fun oServidorRecusaUsuarioNoEnderecoEPortaQueNaoSejaAPadrao() {
        for (bad in listOf("https://user@exemplo.test", "https://user:senha@exemplo.test/x", "https://exemplo.test:8443/x", "http://exemplo.test:443", "https://exemplo.test:80", "https://[::1]:8443/")) {
            assertEquals(listOf(EmbedProblem.BadUrl), base.copy(url = bad).problems(), bad)
        }
    }

    @Test
    fun enderecoTemAte2048CaracteresEUmAMaisFalha() {
        val prefix = "https://exemplo.test/"
        assertEquals(emptyList(), base.copy(url = prefix + "a".repeat(MAX_EMBED_URL - prefix.length)).validate())
        assertEquals(
            listOf(EmbedIssue(EmbedSpot.Url, EmbedProblem.TooLong(MAX_EMBED_URL))),
            base.copy(url = prefix + "a".repeat(MAX_EMBED_URL - prefix.length + 1)).validate(),
        )
    }

    @Test
    fun imagemIconeEVideoExigemHttpsMasOLinkDoTituloEDoAutorAceitamHttp() {
        val http = "http://exemplo.test/x"
        assertEquals(emptyList(), base.copy(url = http, authorName = "a", authorUrl = http).validate())
        assertEquals(listOf(EmbedIssue(EmbedSpot.Image, EmbedProblem.NotHttps)), base.copy(image = EmbedFormMedia(url = http)).validate())
        assertEquals(listOf(EmbedIssue(EmbedSpot.Thumbnail, EmbedProblem.NotHttps)), base.copy(thumbnail = EmbedFormMedia(url = http)).validate())
        assertEquals(
            listOf(EmbedIssue(EmbedSpot.AuthorIcon, EmbedProblem.NotHttps)),
            base.copy(authorName = "a", authorIconUrl = http).validate(),
        )
        assertEquals(
            listOf(EmbedIssue(EmbedSpot.VideoUrl, EmbedProblem.NotHttps)),
            base.copy(videoUrl = http, videoType = "video/mp4").validate(),
        )
    }

    @Test
    fun autorSemNomeComLinkOuIconePedeONome() {
        assertEquals(listOf(EmbedIssue(EmbedSpot.AuthorName, EmbedProblem.NeedsName)), base.copy(authorUrl = "https://a.test").validate())
        assertEquals(listOf(EmbedIssue(EmbedSpot.AuthorName, EmbedProblem.NeedsName)), base.copy(authorIconUrl = "https://a.test/i.png").validate())
        assertEquals(emptyList(), base.copy(authorName = "Ana", authorUrl = "https://a.test", authorIconUrl = "https://a.test/i.png").validate())
    }

    // ---- imagens: uma URL ou um arquivo, nunca os dois ----

    @Test
    fun oArquivoEscolhidoVencEOEnderecoDigitadoSaiDoEmbed() {
        val form = base.copy(image = EmbedFormMedia(url = "https://exemplo.test/a.png", file = photo()))
        val sent = form.toOutgoing()!!

        assertEquals(EmbedMediaInput(attachmentName = "embed-image.png"), sent.input.image)
        assertNull(sent.input.image?.url)
        assertEquals(listOf("embed-image.png"), sent.files.map { it.name })
    }

    @Test
    fun soOEnderecoSaiComUrlESemNomeDeArquivo() {
        val sent = base.copy(thumbnail = EmbedFormMedia(url = " HTTPS://Exemplo.test/t.png ")).toOutgoing()!!

        assertEquals(EmbedMediaInput(url = "https://Exemplo.test/t.png"), sent.input.thumbnail)
        assertTrue(sent.files.isEmpty())
    }

    @Test
    fun imagemEscolhidaTemQueSerJpegPngWebpOuGifEEstarDisponivel() {
        for (type in listOf("image/jpeg", "image/png", "image/webp", "image/gif", "IMAGE/PNG; charset=x")) {
            assertEquals(emptyList(), base.copy(image = EmbedFormMedia(file = photo(type = type))).validate(), type)
        }
        for (type in listOf("image/heic", "image/svg+xml", "video/mp4", "text/plain")) {
            assertEquals(
                listOf(EmbedIssue(EmbedSpot.Image, EmbedProblem.BadImageType)),
                base.copy(image = EmbedFormMedia(file = photo(type = type))).validate(),
                type,
            )
        }
        val lost = chat.papo.mobile.data.api.OutgoingFile("x.png", "image/png", 3, open = { error("sumiu") }, unavailable = true)
        assertEquals(listOf(EmbedIssue(EmbedSpot.Thumbnail, EmbedProblem.Unavailable)), base.copy(thumbnail = EmbedFormMedia(file = lost)).validate())
    }

    @Test
    fun osArquivosDoEmbedContamNosLimitesDeUmaMensagemJuntoDosAnexos() {
        val form = base.copy(image = EmbedFormMedia(file = photo()), thumbnail = EmbedFormMedia(file = photo("b.png")))
        val nine = List(9) { sizedFile("a$it.bin", 10) }

        assertEquals(listOf(EmbedIssue(EmbedSpot.Image, EmbedProblem.Attachments(AttachmentProblem.TooMany))), form.validate(nine))
        assertEquals(emptyList(), form.validate(nine.take(8)))
        val huge = listOf(sizedFile("grande.bin", 100L * 1024 * 1024))
        assertEquals(
            listOf(EmbedIssue(EmbedSpot.Image, EmbedProblem.Attachments(AttachmentProblem.TotalTooLarge))),
            base.copy(image = EmbedFormMedia(file = bytesFile("c.png", "image/png", ByteArray(6 * 1024 * 1024)))).validate(huge),
        )
        assertNull(form.toOutgoing(otherFiles = nine))
    }

    // ---- vídeo ----

    @Test
    fun videoPedeOTipoEOTipoTemQueSerDosTresAceitos() {
        val url = "https://exemplo.test/v"
        for (type in listOf("video/mp4", "video/webm", "video/ogg")) {
            assertEquals(emptyList(), base.copy(videoUrl = url, videoType = type).validate(), type)
        }
        for (type in listOf("", "video/avi", "VIDEO/MP4", "mp4")) {
            assertEquals(listOf(EmbedIssue(EmbedSpot.VideoType, EmbedProblem.NeedsVideoType)), base.copy(videoUrl = url, videoType = type).validate(), type)
        }
    }

    @Test
    fun tipoDeVideoSemEnderecoEIgnoradoENaoSai() {
        val form = base.copy(videoType = "video/mp4")
        assertEquals(emptyList(), form.validate())
        assertNull(form.toOutgoing()!!.input.video)
    }

    @Test
    fun videoSaiComUrlETipo() {
        val sent = base.copy(videoUrl = "https://exemplo.test/v.mp4", videoType = "video/mp4").toOutgoing()!!
        assertEquals(EmbedMediaInput(url = "https://exemplo.test/v.mp4", mimeType = "video/mp4"), sent.input.video)
    }

    // ---- embed vazio ----

    @Test
    fun semNadaQueAparecaNaoEnvia() {
        assertEquals(listOf(EmbedIssue(EmbedSpot.Whole, EmbedProblem.Empty)), EmbedForm().validate())
        // Só endereço, cor ou nome do site: o cartão não desenharia nada.
        val bare = EmbedForm(url = "https://a.test", color = "#112233", siteName = "site", videoType = "video/mp4")
        assertEquals(listOf(EmbedProblem.Empty), bare.problems())
        assertNull(EmbedForm().toOutgoing())
    }

    @Test
    fun qualquerConteudoVisivelBastaParaOEmbedNaoSerVazio() {
        val visible = listOf(
            EmbedForm(title = "t"),
            EmbedForm(description = "d"),
            EmbedForm(authorName = "a"),
            EmbedForm(footer = "f"),
            EmbedForm(fields = listOf(EmbedFormField(1, "n", "v"))),
            EmbedForm(image = EmbedFormMedia(url = "https://a.test/i.png")),
            EmbedForm(thumbnail = EmbedFormMedia(file = photo())),
            EmbedForm(videoUrl = "https://a.test/v", videoType = "video/ogg"),
        )
        for (form in visible) assertFalse(EmbedProblem.Empty in form.problems(), form.toString())
        assertEquals(listOf(EmbedProblem.Empty), EmbedForm(title = "   ", description = "\n").problems())
    }

    // ---- o que sai ----

    @Test
    fun oJsonUsaOsNomesDaOpenApiEOrdemEstavel() {
        val form = EmbedForm(
            title = " Título ", description = "Linha 1\nLinha 2", url = "https://a.test/x", color = "1e88e5", siteName = "Site",
            authorName = "Ana", authorUrl = "https://a.test/ana", authorIconUrl = "https://a.test/ana.png",
            fields = listOf(EmbedFormField(1, "N", "V", inline = true), EmbedFormField(2, " N2 ", " V2 ")),
            image = EmbedFormMedia(file = photo("Foto.JPG", "image/jpeg")),
            thumbnail = EmbedFormMedia(url = "https://a.test/t.png"),
            videoUrl = "https://a.test/v.mp4", videoType = "video/mp4", footer = "Rodapé",
        )

        val sent = form.toOutgoing()!!

        assertEquals(
            """[{"title":"Título","description":"Linha 1\nLinha 2","url":"https://a.test/x","color":"#1E88E5","site_name":"Site",""" +
                """"author":{"name":"Ana","url":"https://a.test/ana","icon_url":"https://a.test/ana.png"},"footer":{"text":"Rodapé"},""" +
                """"thumbnail":{"url":"https://a.test/t.png"},"image":{"attachment_name":"embed-image.jpg"},""" +
                """"video":{"url":"https://a.test/v.mp4","mime_type":"video/mp4"},""" +
                """"fields":[{"name":"N","value":"V","inline":true},{"name":"N2","value":"V2"}]}]""",
            encodeEmbeds(listOf(sent.input)),
        )
    }

    @Test
    fun oQueNaoFoiPreenchidoFicaForaDoJson() {
        assertEquals("""[{"title":"T"}]""", encodeEmbeds(listOf(EmbedForm(title = "T").toOutgoing()!!.input)))
        assertEquals("""[{"description":"só"}]""", encodeEmbeds(listOf(EmbedForm(title = "  ", description = "só", color = "", url = " ").toOutgoing()!!.input)))
        assertEquals("[]", encodeEmbeds(emptyList()))
    }

    @Test
    fun oJsonDaVoltaSemPerderNada() {
        val input = EmbedInput(
            title = "t", description = "d", url = "https://a.test", color = "#112233", siteName = "s",
            author = EmbedAuthorInput("a", "https://a.test/a", "https://a.test/i.png"), footer = EmbedFooterInput("f"),
            thumbnail = EmbedMediaInput(url = "https://a.test/t.png"), image = EmbedMediaInput(attachmentName = "embed-image.png"),
            video = EmbedMediaInput(url = "https://a.test/v", mimeType = "video/webm"), fields = listOf(EmbedFieldInput("n", "v", true)),
        )
        assertEquals(listOf(input), decodeEmbeds(encodeEmbeds(listOf(input))))
        assertTrue(input.referencesFile)
        assertFalse(input.copy(image = null).referencesFile)
        assertTrue(input.copy(image = null, thumbnail = EmbedMediaInput(attachmentName = "x.png")).referencesFile)
    }

    @Test
    fun osArquivosDoEmbedSaemComONomeQueOJsonCitaEUnicoNaMensagem() {
        val form = base.copy(image = EmbedFormMedia(file = photo("a.PNG")), thumbnail = EmbedFormMedia(file = photo("b.png")))

        val plain = form.toOutgoing()!!
        assertEquals(listOf("embed-image.png", "embed-thumbnail.png"), plain.files.map { it.name })
        assertEquals(plain.files.map { it.name }, listOfNotNull(plain.input.image?.attachmentName, plain.input.thumbnail?.attachmentName).sorted())

        // O anexo do compositor já tem o nome: o servidor exige um arquivo só por nome, então o do embed ganha um número.
        val clash = form.toOutgoing(takenNames = setOf("embed-image.png", "embed-thumbnail.png"))!!
        assertEquals(listOf("embed-image-2.png", "embed-thumbnail-2.png"), clash.files.map { it.name })
        assertEquals("embed-image-2.png", clash.input.image?.attachmentName)
        assertEquals("embed-thumbnail-2.png", clash.input.thumbnail?.attachmentName)
    }

    @Test
    fun aExtensaoDoNomeSaiSoComLetrasENumerosOuVemDoTipo() {
        fun name(file: chat.papo.mobile.data.api.OutgoingFile) =
            base.copy(image = EmbedFormMedia(file = file)).toOutgoing()!!.files.single().name

        assertEquals("embed-image.png", name(photo("sem extensão", "image/png")))
        assertEquals("embed-image.jpg", name(photo("sem", "image/jpeg")))
        assertEquals("embed-image.webp", name(photo("sem", "image/webp")))
        assertEquals("embed-image.gif", name(photo("sem", "image/gif")))
        assertEquals("embed-image.png", name(photo("a.p%n/g", "image/png")))
        assertEquals("embed-image.veryl", name(photo("a.verylongextension", "image/png")))
        assertEquals("embed-image.jpg", name(photo("foto.", "image/jpeg")))
    }

    @Test
    fun oArquivoRenomeadoContinuaAbrindoOMesmoConteudo() {
        val sent = base.copy(image = EmbedFormMedia(file = photo("x.png"))).toOutgoing()!!
        val file = sent.files.single()
        assertEquals("image/png", file.mimeType)
        assertEquals(3L, file.size)
        assertNotNull(file.open())
    }

    @Test
    fun formularioComProblemaNaoViraEmbed() {
        assertNull(base.copy(color = "azul").toOutgoing())
        assertNull(base.copy(url = "ftp://a.test").toOutgoing())
    }

    // ---- prévia ----

    @Test
    fun aPreviaTemAFormaDeUmEmbedCustomizadoDoServidor() {
        val form = EmbedForm(
            title = "T", description = "D", url = "https://a.test/x", color = "abc123", siteName = "S", footer = "R",
            authorName = "Ana", authorUrl = "https://a.test/a", authorIconUrl = "https://a.test/i.png",
            fields = listOf(EmbedFormField(7, "a", "1"), EmbedFormField(8, "", ""), EmbedFormField(9, "b", "2", inline = true)),
            thumbnail = EmbedFormMedia(file = photo()),
            image = EmbedFormMedia(url = "https://a.test/img.png"),
            videoUrl = "https://a.test/v.mp4", videoType = "video/mp4",
        )

        val embed = form.previewEmbed()

        assertEquals("preview", embed.id)
        assertEquals("custom", embed.sourceType)
        assertEquals("manual", embed.fetchMethod)
        assertEquals("T", embed.title)
        assertEquals("#ABC123", embed.color)
        assertEquals("S", embed.siteName)
        assertEquals("https://a.test/x", embed.url)
        assertEquals("R", embed.footer?.text)
        assertEquals("Ana", embed.author?.name)
        assertEquals("https://a.test/a", embed.author?.url)
        assertEquals("https://a.test/i.png", embed.author?.media?.url)
        assertEquals(listOf("a" to 0, "b" to 1), embed.fields.map { it.name to it.position }) // o campo vazio some
        assertEquals(true, embed.fields.last().inline)
        assertNotNull(embed.thumbnail) // o arquivo escolhido: sem URL
        assertNull(embed.thumbnail?.url)
        assertEquals("https://a.test/img.png", embed.image?.url)
        assertEquals("video/mp4", embed.video?.mimeType)
    }

    @Test
    fun aPreviaNaoDesenhaEnderecosQueOServidorRecusaMasMostraOQueEstaDigitado() {
        val embed = EmbedForm(
            title = "só digitando", color = "azul", url = "ftp://a.test", authorName = "a", authorIconUrl = "http://a.test/i.png",
            image = EmbedFormMedia(url = "http://a.test/i.png"), videoUrl = "http://a.test/v",
        ).previewEmbed()

        assertEquals("só digitando", embed.title)
        assertNull(embed.color)
        assertNull(embed.url)
        assertNull(embed.author?.media)
        assertNull(embed.image)
        assertNull(embed.video)
    }

    @Test
    fun aPreviaSemTipoDeVideoNaoInventaOTipo() {
        assertNull(EmbedForm(videoUrl = "https://a.test/v").previewEmbed().video?.mimeType)
    }

    @Test
    fun aImagemQueOServidorServeEAMiniaturaESemElaAImagem() {
        val thumb = EmbedFormMedia(url = "https://a.test/t.png")
        val image = EmbedFormMedia(file = photo())

        assertEquals(thumb, EmbedForm(thumbnail = thumb, image = image).servedMedia())
        assertEquals(image, EmbedForm(thumbnail = EmbedFormMedia(), image = image).servedMedia())
        // Uma miniatura que o servidor recusaria não aparece, e a imagem passa a valer.
        assertEquals(image, EmbedForm(thumbnail = EmbedFormMedia(url = "http://a.test/t.png"), image = image).servedMedia())
        assertNull(EmbedForm().servedMedia())
    }

    @Test
    fun oServidorDaImagemSaiSemPortaEEmMinusculas() {
        assertEquals("exemplo.test", embedUrlHost("https://Exemplo.TEST:443/a?b#c"))
        assertEquals("exemplo.test", embedUrlHost("  http://exemplo.test  "))
        assertEquals("[::1]", embedUrlHost("https://[::1]/x"))
        assertNull(embedUrlHost("ftp://exemplo.test"))
        assertNull(embedUrlHost("exemplo.test"))
        assertNull(embedUrlHost("https://u@exemplo.test"))
    }
}

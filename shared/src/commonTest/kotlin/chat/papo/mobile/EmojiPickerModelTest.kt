package chat.papo.mobile

import chat.papo.mobile.chat.EmojiMarks
import chat.papo.mobile.chat.EmojiPickerModel
import chat.papo.mobile.chat.EmojiRef
import chat.papo.mobile.chat.PickerCell
import chat.papo.mobile.chat.PickerSection
import chat.papo.mobile.chat.ServerEmoji
import chat.papo.mobile.chat.ServerEmojis
import chat.papo.mobile.chat.UnicodeEmojiCatalog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EmojiPickerModelTest {
    private val unicode = UnicodeEmojiCatalog.parse(
        listOf(
            "😀\t0\trosto risonho\tgrinning face\tfeliz\tgrinning",
            "👍\t1\tpolegar para cima\tthumbs up\tjoia\t+1|thumbsup",
            "🐶\t2\trosto de cachorro\tdog face\tcão|cachorro\tdog",
            "🇧🇷\t8\tbandeira: Brasil\tflag: Brazil\tpaís\tflag_br",
        ).joinToString("\n"),
    )
    private val parrot = ServerEmoji("id1", "party_parrot", "GIF")
    private val ok = ServerEmoji("id2", "ok_hand", "PNG")
    private val server = ServerEmojis(list = listOf(ok, parrot), complete = true)

    private fun sections(cells: List<PickerCell>) = cells.filterIsInstance<PickerCell.Header>().map { it.section }

    @Test
    fun semBuscaMostraRecentesServidorEOsGruposQueTemEmoji() {
        val cells = EmojiPickerModel.cells("", unicode, server, listOf(EmojiRef.Unicode("👍")))
        assertEquals(
            listOf(PickerSection.Recent, PickerSection.Server, PickerSection.Smileys, PickerSection.People, PickerSection.Animals, PickerSection.Flags),
            sections(cells),
        )
    }

    @Test
    fun semRecentesNemServidorNaoHaCabecalhoVazio() {
        // Servidor sem emoji nenhum: a leitura terminou e a lista veio vazia.
        val cells = EmojiPickerModel.cells("", unicode, ServerEmojis(complete = true), emptyList())
        assertEquals(listOf(PickerSection.Smileys, PickerSection.People, PickerSection.Animals, PickerSection.Flags), sections(cells))
    }

    @Test
    fun recenteQueNaoExisteMaisFicaDeFora() {
        val cells = EmojiPickerModel.cells(
            "",
            unicode,
            server,
            listOf(EmojiRef.Custom("apagado"), EmojiRef.Unicode("🦄"), EmojiRef.Custom("id1"), EmojiRef.Unicode("👍")),
        )
        val recent = cells.filter { (it as? PickerCell.Unicode)?.section == PickerSection.Recent || (it as? PickerCell.Server)?.section == PickerSection.Recent }
        assertEquals(listOf("s:Recent:id1", "u:Recent:👍"), recent.map { it.key })
    }

    @Test
    fun chavesNuncaSeRepetem() {
        // O mesmo emoji aparece em Recentes e no grupo; a grade exige chave única.
        val cells = EmojiPickerModel.cells("", unicode, server, listOf(EmojiRef.Unicode("👍"), EmojiRef.Custom("id1")))
        assertEquals(cells.size, cells.map { it.key }.toSet().size)
    }

    @Test
    fun buscaAchaDoServidorEUnicodeSemAcento() {
        val cells = EmojiPickerModel.cells("PARROT", unicode, server, emptyList())
        assertEquals(listOf(PickerSection.ServerResults), sections(cells))
        assertEquals(listOf("s:ServerResults:id1"), cells.drop(1).map { it.key })

        val polegar = EmojiPickerModel.cells("polegar", unicode, server, emptyList())
        assertEquals(listOf(PickerSection.UnicodeResults), sections(polegar))
        assertEquals("u:UnicodeResults:👍", polegar[1].key)
    }

    @Test
    fun buscaDoServidorColocaQuemComecaComOTextoPrimeiro() {
        val list = listOf(ServerEmoji("a", "my_ok", null), ServerEmoji("b", "ok_hand", null), ServerEmoji("c", "zok", null))
        val cells = EmojiPickerModel.cells(":ok:", unicode, ServerEmojis(list = list, complete = true), emptyList())
        assertEquals(listOf("b", "a", "c"), cells.filterIsInstance<PickerCell.Server>().map { it.emoji.id })
    }

    @Test
    fun buscaSemResultadoNaoDevolveNada() {
        assertTrue(EmojiPickerModel.cells("zzzzzz", unicode, server, emptyList()).isEmpty())
    }

    @Test
    fun buscaSoDeEspacosOuDoisPontosVoltaAoNavegar() {
        // Em branco é "sem busca": mostra tudo. Só dois-pontos não casa nada.
        assertTrue(EmojiPickerModel.cells("   ", unicode, server, emptyList()).isNotEmpty())
        assertTrue(EmojiPickerModel.cells("::", unicode, server, emptyList()).isEmpty())
    }

    @Test
    fun reacoesRapidasPoemOsRecentesNaFrenteEOsPadroesDepois() {
        val quick = EmojiPickerModel.quickReactions(listOf(EmojiRef.Unicode("🔥"), EmojiRef.Custom("id1")), server)
        assertEquals(6, quick.size)
        assertEquals(listOf(EmojiRef.Unicode("🔥"), EmojiRef.Custom("id1")), quick.take(2))
        assertEquals(EmojiRef.Unicode("👍"), quick[2])
    }

    @Test
    fun reacoesRapidasNaoRepetemNemTrazemEmojiDoServidorQueSumiu() {
        val quick = EmojiPickerModel.quickReactions(
            listOf(EmojiRef.Custom("apagado"), EmojiRef.Unicode("😂"), EmojiRef.Unicode("😂")),
            server,
        )
        assertEquals(6, quick.size)
        assertEquals(quick.size, quick.toSet().size)
        assertEquals(EmojiRef.Unicode("😂"), quick.first())
        assertTrue(EmojiRef.Custom("apagado") !in quick)
    }

    @Test
    fun reacoesRapidasSemRecentesSaoOsPadroes() {
        val quick = EmojiPickerModel.quickReactions(emptyList(), ServerEmojis())
        assertEquals(EmojiPickerModel.DEFAULT_REACTIONS.map { EmojiRef.Unicode(it) }, quick)
    }

    @Test
    fun reacoesRapidasRespeitamOLimite() {
        val many = (1..10).map { EmojiRef.Unicode("e$it") }
        assertEquals(many.take(6), EmojiPickerModel.quickReactions(many, ServerEmojis()))
    }

    @Test
    fun primeiraLeituraMostraLugaresReservadosEmVezDaListaParcial() {
        val growing = ServerEmojis(list = listOf(parrot), loading = true, complete = false)
        val cells = EmojiPickerModel.cells("", unicode, growing, emptyList())
        val serverCells = cells.dropWhile { it != PickerCell.Header(PickerSection.Server) }.drop(1)
            .takeWhile { it !is PickerCell.Header }
        assertEquals(EmojiPickerModel.SERVER_PLACEHOLDERS, serverCells.size)
        assertTrue(serverCells.all { it is PickerCell.Placeholder })
        assertEquals(cells.size, cells.map { it.key }.toSet().size)
        // E a busca também não usa a lista pela metade.
        assertTrue(EmojiPickerModel.cells("parrot", unicode, growing, emptyList()).isEmpty())
    }

    @Test
    fun releituraComListaGuardadaMostraAListaEnquantoCarrega() {
        val refreshing = ServerEmojis(list = listOf(parrot, ok), loading = true, complete = true)
        val cells = EmojiPickerModel.cells("", unicode, refreshing, emptyList())
        assertEquals(2, cells.count { it is PickerCell.Server })
        assertTrue(cells.none { it is PickerCell.Placeholder })
    }

    @Test
    fun falhaNaPrimeiraLeituraMostraOQueChegouSemLugaresReservados() {
        val failed = ServerEmojis(list = listOf(parrot), failed = true)
        val cells = EmojiPickerModel.cells("", unicode, failed, emptyList())
        assertEquals(1, cells.count { it is PickerCell.Server })
        assertTrue(cells.none { it is PickerCell.Placeholder })
    }

    @Test
    fun falhaSemNadaTerChegadoNaoMostraSecaoNemLugaresReservados() {
        val cells = EmojiPickerModel.cells("", unicode, ServerEmojis(failed = true), emptyList())
        assertEquals(listOf(PickerSection.Smileys, PickerSection.People, PickerSection.Animals, PickerSection.Flags), sections(cells))
        assertTrue(cells.none { it is PickerCell.Placeholder })
    }

    private val thumbs = EmojiRef.Unicode("👍")
    private val dog = EmojiRef.Unicode("🐶")
    private val parrotRef = EmojiRef.Custom("id1")
    private val okRef = EmojiRef.Custom("id2")

    private fun PickerCell.sectionOrNull(): PickerSection? = when (this) {
        is PickerCell.Header -> section
        is PickerCell.Unicode -> section
        is PickerCell.Server -> section
        is PickerCell.Placeholder -> section
    }

    /** As chaves das células de emoji de uma seção, na ordem em que aparecem. */
    private fun keysIn(cells: List<PickerCell>, section: PickerSection) =
        cells.filter { it !is PickerCell.Header && it.sectionOrNull() == section }.map { it.key }

    private fun marksOf(favorites: List<EmojiRef> = emptyList(), hidden: List<EmojiRef> = emptyList()) = EmojiMarks(favorites, hidden)

    @Test
    fun favoritosFicamAntesDosRecentesNaOrdemEmQueForamMarcados() {
        val cells = EmojiPickerModel.cells("", unicode, server, listOf(thumbs), marksOf(favorites = listOf(parrotRef, thumbs, dog)))
        assertEquals(
            listOf(
                PickerSection.Favorites, PickerSection.Recent, PickerSection.Server,
                PickerSection.Smileys, PickerSection.People, PickerSection.Animals, PickerSection.Flags,
            ),
            sections(cells),
        )
        assertEquals(listOf("s:Favorites:id1", "u:Favorites:👍", "u:Favorites:🐶"), keysIn(cells, PickerSection.Favorites))
    }

    @Test
    fun semFavoritosQueExistamNaoHaSecaoDeFavoritos() {
        // Um emoji do servidor apagado e um Unicode que o aparelho não desenha.
        val marks = marksOf(favorites = listOf(EmojiRef.Custom("apagado"), EmojiRef.Unicode("🦄")))
        val cells = EmojiPickerModel.cells("", unicode, server, emptyList(), marks)
        assertTrue(PickerSection.Favorites !in sections(cells))
        assertEquals(sections(EmojiPickerModel.cells("", unicode, server, emptyList())), sections(cells))
    }

    @Test
    fun favoritoTemEstrelaEmTodoLugarOndeAparece() {
        val marks = marksOf(favorites = listOf(thumbs, parrotRef))
        val cells = EmojiPickerModel.cells("", unicode, server, listOf(thumbs, parrotRef, dog), marks)
        val flags = cells.mapNotNull {
            when (it) {
                is PickerCell.Unicode -> it.key to it.favorite
                is PickerCell.Server -> it.key to it.favorite
                else -> null
            }
        }.toMap()
        val starred = flags.filterValues { it }.keys
        assertEquals(
            setOf("u:Favorites:👍", "s:Favorites:id1", "u:Recent:👍", "s:Recent:id1", "s:Server:id1", "u:People:👍"),
            starred,
        )
        assertEquals(false, flags["u:Recent:🐶"])
        assertEquals(false, flags["s:Server:id2"])

        val polegar = EmojiPickerModel.cells("polegar", unicode, server, emptyList(), marks)
        assertTrue((polegar[1] as PickerCell.Unicode).favorite)
        val porNome = EmojiPickerModel.cells("parrot", unicode, server, emptyList(), marks)
        assertTrue((porNome[1] as PickerCell.Server).favorite)
    }

    @Test
    fun ocultoSaiDeTodasAsSecoesEVaiParaOcultosNoFim() {
        val marks = marksOf(favorites = listOf(thumbs, parrotRef, dog), hidden = listOf(thumbs, parrotRef))
        val cells = EmojiPickerModel.cells("", unicode, server, listOf(thumbs, parrotRef, dog), marks)
        // O grupo "Pessoas" só tinha o polegar: some junto com ele.
        assertEquals(
            listOf(
                PickerSection.Favorites, PickerSection.Recent, PickerSection.Server,
                PickerSection.Smileys, PickerSection.Animals, PickerSection.Flags, PickerSection.Hidden,
            ),
            sections(cells),
        )
        assertEquals(listOf("u:Favorites:🐶"), keysIn(cells, PickerSection.Favorites))
        assertEquals(listOf("u:Recent:🐶"), keysIn(cells, PickerSection.Recent))
        assertEquals(listOf("s:Server:id2"), keysIn(cells, PickerSection.Server))
        assertEquals(listOf("u:Hidden:👍", "s:Hidden:id1"), keysIn(cells, PickerSection.Hidden))
        assertEquals(PickerCell.Header(PickerSection.Hidden), cells.filterIsInstance<PickerCell.Header>().last())
        val hiddenCells = cells.filter { it.sectionOrNull() == PickerSection.Hidden && it !is PickerCell.Header }
        // O favorito oculto continua favorito, e a célula diz que está oculta.
        assertTrue(hiddenCells.all { (it as? PickerCell.Unicode)?.hidden ?: (it as PickerCell.Server).hidden })
        assertTrue(hiddenCells.all { (it as? PickerCell.Unicode)?.favorite ?: (it as PickerCell.Server).favorite })
        assertEquals(cells.size, cells.map { it.key }.toSet().size)
    }

    @Test
    fun mostrarDeNovoDevolveOEmojiAosFavoritosETiraOcultos() {
        val hidden = marksOf(favorites = listOf(thumbs), hidden = listOf(thumbs))
        assertTrue(PickerSection.Favorites !in sections(EmojiPickerModel.cells("", unicode, server, emptyList(), hidden)))

        val shown = hidden.withHidden(thumbs, false)
        val cells = EmojiPickerModel.cells("", unicode, server, emptyList(), shown)
        assertEquals(listOf("u:Favorites:👍"), keysIn(cells, PickerSection.Favorites))
        assertTrue(PickerSection.Hidden !in sections(cells))
        assertTrue(PickerSection.People in sections(cells))
    }

    @Test
    fun todosOsEmojisDoServidorOcultosTiramASecaoSemLugaresReservados() {
        val cells = EmojiPickerModel.cells("", unicode, server, emptyList(), marksOf(hidden = listOf(parrotRef, okRef)))
        assertTrue(PickerSection.Server !in sections(cells))
        assertTrue(cells.none { it is PickerCell.Placeholder })
        assertEquals(listOf("s:Hidden:id1", "s:Hidden:id2"), keysIn(cells, PickerSection.Hidden))
    }

    @Test
    fun ocultoQueNaoExisteMaisNaoCriaASecaoDeOcultos() {
        val marks = marksOf(hidden = listOf(EmojiRef.Custom("apagado"), EmojiRef.Unicode("🦄")))
        val cells = EmojiPickerModel.cells("", unicode, server, emptyList(), marks)
        assertTrue(PickerSection.Hidden !in sections(cells))
    }

    @Test
    fun aBuscaAindaAchaOOcultoMasMarcado() {
        val marks = marksOf(favorites = listOf(thumbs), hidden = listOf(thumbs, parrotRef))
        val polegar = EmojiPickerModel.cells("polegar", unicode, server, emptyList(), marks)
        assertEquals(listOf(PickerSection.UnicodeResults), sections(polegar))
        val unicodeCell = polegar[1] as PickerCell.Unicode
        assertTrue(unicodeCell.hidden)
        assertTrue(unicodeCell.favorite)

        val parrot = EmojiPickerModel.cells("parrot", unicode, server, emptyList(), marks)
        val serverCell = parrot[1] as PickerCell.Server
        assertTrue(serverCell.hidden)
        assertFalse(serverCell.favorite)
    }

    @Test
    fun emojiSemMarcaNaoSaiMarcado() {
        val cells = EmojiPickerModel.cells("", unicode, server, listOf(thumbs), marksOf(favorites = listOf(dog), hidden = listOf(parrotRef)))
        val thumbsCells = cells.filterIsInstance<PickerCell.Unicode>().filter { it.emoji.char == "👍" }
        assertTrue(thumbsCells.isNotEmpty())
        assertTrue(thumbsCells.none { it.favorite || it.hidden })
    }

    @Test
    fun reacoesRapidasNaoTrazemOcultos() {
        val marks = marksOf(hidden = listOf(EmojiRef.Unicode("🔥"), thumbs))
        val quick = EmojiPickerModel.quickReactions(listOf(EmojiRef.Unicode("🔥"), parrotRef), server, marks = marks)
        assertEquals(6, quick.size)
        assertEquals(parrotRef, quick.first())
        assertTrue(EmojiRef.Unicode("🔥") !in quick)
        assertTrue(thumbs !in quick)
    }

    @Test
    fun reacoesRapidasComTodosOsPadroesOcultosFicamSoComOsRecentes() {
        val marks = marksOf(hidden = EmojiPickerModel.DEFAULT_REACTIONS.map { EmojiRef.Unicode(it) })
        assertEquals(emptyList(), EmojiPickerModel.quickReactions(emptyList(), ServerEmojis(), marks = marks))
        assertEquals(listOf(EmojiRef.Unicode("🔥")), EmojiPickerModel.quickReactions(listOf(EmojiRef.Unicode("🔥")), ServerEmojis(), marks = marks))
    }
}

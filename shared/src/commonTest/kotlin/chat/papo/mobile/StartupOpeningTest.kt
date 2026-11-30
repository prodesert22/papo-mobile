package chat.papo.mobile

import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.ChannelType
import chat.papo.mobile.chat.LastRead
import chat.papo.mobile.ui.home.StartupInput
import chat.papo.mobile.ui.home.StartupOpening
import chat.papo.mobile.ui.home.StartupStep
import chat.papo.mobile.ui.home.step
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Quando a abertura automática abre o canal do topo: uma vez por abertura do app, e só se quem usa ainda não mexeu. */
class StartupOpeningTest {
    private val ana = "conta-ana"
    private val bia = "conta-bia"

    private fun channel(id: String, type: ChannelType = ChannelType.Text, position: Int = 0) = Channel(
        id = id,
        name = id,
        type = type,
        position = position,
        topic = null,
        parentId = null,
        lastMessageId = null,
        lastMessageAt = null,
        lastMessageText = null,
        lastMessageAuthor = null,
        lastReadMessage = null,
        notification = null,
    )

    private val avisos = channel("canal-avisos", position = 1)
    private val geral = channel("canal-geral", position = 2)
    private val sala = channel("canal-sala", ChannelType.Voice, position = 0)
    private val dmComBia = "dm-bia"

    private fun known(id: String?) = LastRead.Known(id)

    /** Tudo pronto para abrir: a conta de Ana, sincronizada, sem conversa estacionada, na tela principal. */
    private fun input(
        accountId: String? = ana,
        sessionExpired: Boolean = false,
        hasParkedChat: Boolean = false,
        onHome: Boolean = true,
        synced: Boolean = true,
        channels: List<Channel> = listOf(geral, avisos, sala),
        last: LastRead = LastRead.Known(null),
        openableIds: Set<String> = setOf(geral.id, avisos.id, sala.id, dmComBia),
    ) = StartupInput(accountId, sessionExpired, hasParkedChat, onHome, synced, channels, last, openableIds)

    private val done = StartupStep(StartupOpening.Done)
    private val waiting = StartupStep(StartupOpening.Waiting(ana))

    // Fresh

    @Test
    fun abreOCanalDeTextoMaisAoTopoComAListaPronta() {
        assertEquals(StartupStep(StartupOpening.Done, open = "canal-avisos"), StartupOpening.Fresh.step(input()))
    }

    @Test
    fun canalDeVozNaFrenteNaoContaEAbreOPrimeiroDeTexto() {
        val step = StartupOpening.Fresh.step(input(channels = listOf(sala, geral)))

        assertEquals("canal-geral", step.open)
    }

    @Test
    fun listaAindaNaoSincronizadaEspera() {
        assertEquals(waiting, StartupOpening.Fresh.step(input(synced = false, channels = emptyList())))
    }

    @Test
    fun listaDoBancoDeOutraSessaoNaoBastaEsperaASincronizacao() {
        assertEquals(waiting, StartupOpening.Fresh.step(input(synced = false, channels = listOf(avisos))))
    }

    @Test
    fun contasAindaCarregandoEsperaSemDesistir() {
        // No primeiro quadro a conta pode ainda ser nula; desistir aqui deixava o app na lista para sempre.
        assertEquals(StartupStep(StartupOpening.Fresh), StartupOpening.Fresh.step(input(accountId = null)))
    }

    @Test
    fun sessaoEncerradaFicaNaListaSemEsperarNada() {
        assertEquals(done, StartupOpening.Fresh.step(input(sessionExpired = true, synced = false)))
    }

    @Test
    fun contaComConversaEstacionadaNaoAbre() {
        assertEquals(done, StartupOpening.Fresh.step(input(hasParkedChat = true)))
    }

    @Test
    fun comOutraTelaPorCimaDaPrincipalNaoAbre() {
        assertEquals(done, StartupOpening.Fresh.step(input(onHome = false)))
    }

    @Test
    fun sincronizadaComAListaAindaVaziaEspera() {
        // O aviso dos canais pode chegar antes de a lista relida do banco: lista vazia faz esperar, não desistir.
        assertEquals(waiting, StartupOpening.Fresh.step(input(channels = emptyList())))
    }

    @Test
    fun sincronizadaSoComCanaisDeVozFicaNaLista() {
        assertEquals(done, StartupOpening.Fresh.step(input(channels = listOf(sala))))
    }

    // Waiting

    @Test
    fun esperandoContinuaEsperandoAteASincronizacao() {
        assertEquals(waiting, StartupOpening.Waiting(ana).step(input(synced = false)))
    }

    @Test
    fun esperandoAbreQuandoAListaChega() {
        assertEquals(StartupStep(StartupOpening.Done, open = "canal-avisos"), StartupOpening.Waiting(ana).step(input()))
    }

    @Test
    fun esperandoNaoAbreSeAListaChegaSemCanalDeTexto() {
        assertEquals(done, StartupOpening.Waiting(ana).step(input(channels = listOf(sala))))
    }

    @Test
    fun aContaMostradaMudandoDuranteAEsperaAbreOCanalDela() {
        // A conta salva era de uma conta que saiu e o app escolheu a de Bia ao carregar (ou quem usa trocou no trilho antes
        // de abrir qualquer coisa): a abertura segue a conta que a tela mostra.
        assertEquals(StartupStep(StartupOpening.Done, open = "canal-avisos"), StartupOpening.Waiting(ana).step(input(accountId = bia)))
    }

    @Test
    fun esperandoComAContaSumindoVoltaAEsperarAConta() {
        assertEquals(StartupStep(StartupOpening.Fresh), StartupOpening.Waiting(ana).step(input(accountId = null)))
    }

    @Test
    fun quemAbreUmaConversaDuranteAEsperaNaoVeOutraPorCima() {
        assertEquals(done, StartupOpening.Waiting(ana).step(input(hasParkedChat = true)))
    }

    @Test
    fun sessaoQueEncerraDuranteAEsperaFicaNaLista() {
        assertEquals(done, StartupOpening.Waiting(ana).step(input(sessionExpired = true)))
    }

    @Test
    fun sairDaTelaPrincipalDuranteAEsperaEncerra() {
        assertEquals(done, StartupOpening.Waiting(ana).step(input(onHome = false)))
    }

    // A última conversa gravada

    private val abreGeral = StartupStep(StartupOpening.Done, open = "canal-geral")

    @Test
    fun gravadaQueAindaAbreVoltaEmVezDoCanalDoTopo() {
        assertEquals(abreGeral, StartupOpening.Fresh.step(input(last = known(geral.id))))
    }

    @Test
    fun gravadaDeVozQueAContaLeVolta() {
        assertEquals(StartupStep(StartupOpening.Done, open = sala.id), StartupOpening.Fresh.step(input(last = known(sala.id))))
    }

    @Test
    fun gravadaDeVozSoParaEntrarNaChamadaNaoVoltaEAbreOCanalDoTopo() {
        // A lista mostra o canal de voz, mas o painel só abre o chat dele a quem lê: fora dos abríveis, vale o topo.
        val step = StartupOpening.Fresh.step(input(last = known(sala.id), openableIds = setOf(geral.id, avisos.id)))

        assertEquals("canal-avisos", step.open)
    }

    @Test
    fun gravadaQueEraConversaDiretaVolta() {
        assertEquals(StartupStep(StartupOpening.Done, open = dmComBia), StartupOpening.Fresh.step(input(last = known(dmComBia))))
    }

    @Test
    fun gravadaQueEraConversaDiretaVoltaMesmoSemNenhumCanal() {
        val step = StartupOpening.Fresh.step(input(channels = emptyList(), openableIds = setOf(dmComBia), last = known(dmComBia)))

        assertEquals(StartupStep(StartupOpening.Done, open = dmComBia), step)
    }

    @Test
    fun gravadaQueFoiApagadaOuSemAcessoAbreOCanalDoTopo() {
        assertEquals("canal-avisos", StartupOpening.Fresh.step(input(last = known("canal-apagado"))).open)
    }

    @Test
    fun gravadaQueEraConversaDiretaJaFechadaAbreOCanalDoTopo() {
        val step = StartupOpening.Fresh.step(input(last = known(dmComBia), openableIds = setOf(geral.id, avisos.id)))

        assertEquals(StartupStep(StartupOpening.Done, open = "canal-avisos"), step)
    }

    @Test
    fun nadaGravadoAbreOCanalDoTopo() {
        assertEquals("canal-avisos", StartupOpening.Fresh.step(input(last = known(null))).open)
    }

    @Test
    fun gravadaQueABaseAindaTemVoltaSemEsperarASincronizacao() {
        // A lista é a do banco, de uma sessão anterior, mas a conversa gravada abre na hora: o histórico dela já está no aparelho.
        assertEquals(StartupStep(StartupOpening.Done, open = geral.id), StartupOpening.Fresh.step(input(synced = false, last = known(geral.id))))
    }

    @Test
    fun gravadaQueABaseNaoTemEsperaASincronizacaoParaEscolherOCanalDoTopo() {
        assertEquals(waiting, StartupOpening.Fresh.step(input(synced = false, last = known("canal-apagado"))))
        assertEquals(waiting, StartupOpening.Fresh.step(input(synced = false, last = known(null))))
    }

    @Test
    fun gravadaAindaSendoLidaDoBancoEspera() {
        assertEquals(waiting, StartupOpening.Fresh.step(input(last = LastRead.Loading)))
    }

    @Test
    fun esperandoAbreAGravadaQuandoElaChega() {
        assertEquals(waiting, StartupOpening.Waiting(ana).step(input(last = LastRead.Loading)))
        assertEquals(abreGeral, StartupOpening.Waiting(ana).step(input(last = known(geral.id))))
    }

    @Test
    fun gravadaFaltandoComAListaAindaVaziaEspera() {
        assertEquals(waiting, StartupOpening.Fresh.step(input(channels = emptyList(), openableIds = emptySet(), last = known(geral.id))))
    }

    @Test
    fun gravadaFaltandoSemCanalDeTextoFicaNaLista() {
        assertEquals(done, StartupOpening.Fresh.step(input(channels = listOf(sala), last = known("canal-apagado"))))
    }

    @Test
    fun comConversaEstacionadaAGravadaNaoMudaNada() {
        assertEquals(done, StartupOpening.Fresh.step(input(hasParkedChat = true, last = known(geral.id))))
        assertEquals(done, StartupOpening.Waiting(ana).step(input(hasParkedChat = true, last = known(geral.id))))
    }

    @Test
    fun gravadaNaoAbreComSessaoEncerradaNemComOutraTelaPorCima() {
        assertEquals(done, StartupOpening.Fresh.step(input(sessionExpired = true, last = known(geral.id))))
        assertEquals(done, StartupOpening.Fresh.step(input(onHome = false, last = known(geral.id))))
    }

    @Test
    fun gravadaComContasAindaCarregandoEsperaSemDesistir() {
        assertEquals(StartupStep(StartupOpening.Fresh), StartupOpening.Fresh.step(input(accountId = null, last = known(geral.id))))
    }

    @Test
    fun gravadaAbreUmaVezSo() {
        val first = StartupOpening.Fresh.step(input(last = known(geral.id)))
        val second = first.next.step(input(last = known(geral.id)))

        assertEquals("canal-geral", first.open)
        assertNull(second.open)
    }

    // Done

    @Test
    fun resolvidaNuncaMaisAbreMesmoComTudoPronto() {
        assertEquals(done, StartupOpening.Done.step(input()))
    }

    @Test
    fun abreUmaVezSoPorAbertura() {
        val first = StartupOpening.Fresh.step(input())
        assertEquals("canal-avisos", first.open)

        val second = first.next.step(input())
        assertNull(second.open)
        assertEquals(StartupOpening.Done, second.next)
    }

    @Test
    fun esperaAListaAbreQuandoEstaChegaENaoReabre() {
        var state: StartupOpening = StartupOpening.Fresh
        val opened = mutableListOf<String>()
        fun see(input: StartupInput) {
            val step = state.step(input)
            state = step.next
            step.open?.let(opened::add)
        }

        see(input(synced = false, channels = emptyList()))
        see(input(synced = false, channels = listOf(geral)))
        assertEquals(emptyList(), opened)
        see(input())
        see(input(channels = listOf(geral)))
        see(input(accountId = bia, channels = listOf(geral)))

        assertEquals(listOf("canal-avisos"), opened)
    }

    // O estado salvo

    @Test
    fun cadaEstadoVoltaIgualDoEstadoSalvo() {
        listOf(StartupOpening.Fresh, StartupOpening.Waiting(ana), StartupOpening.Waiting("conta:com:dois-pontos"), StartupOpening.Done)
            .forEach { assertEquals(it, StartupOpening.decode(it.encode())) }
    }

    @Test
    fun estadoSalvoQueFaltaOuEstragadoValeResolvidaEntaoNaoAbreNada() {
        listOf(null, "", "waiting:", "waiting", "fresh!", "lixo").forEach {
            assertEquals(StartupOpening.Done, StartupOpening.decode(it), "decode($it)")
        }
    }
}

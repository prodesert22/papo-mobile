package chat.papo.mobile

import chat.papo.mobile.chat.BackgroundNotifications
import chat.papo.mobile.chat.BackgroundService
import chat.papo.mobile.chat.BackgroundSession
import chat.papo.mobile.chat.BootAction
import chat.papo.mobile.chat.LinkStatus
import chat.papo.mobile.chat.ServicePlan
import chat.papo.mobile.chat.ServiceVerdict
import chat.papo.mobile.chat.bootAction
import chat.papo.mobile.chat.nextLinkStatus
import chat.papo.mobile.chat.pausesRealtimeInBackground
import chat.papo.mobile.chat.servicePlan
import chat.papo.mobile.data.ws.WsState
import chat.papo.mobile.security.AppPrefs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class BackgroundNotificationsTest {
    private class FakeService : BackgroundService {
        var startResult = true
        var starts = 0
        var stops = 0
        var noticesShown = 0
        var noticesCleared = 0
        var closed = 0

        override fun start(): Boolean {
            starts++
            return startResult
        }

        override fun stop() {
            stops++
        }

        override fun showReopenNotice() {
            noticesShown++
        }

        override fun clearReopenNotice() {
            noticesCleared++
        }

        override fun close() {
            closed++
        }
    }

    private class FakeSession(var lock: Boolean = false, var open: Boolean = false, var canOpen: Boolean = true) : BackgroundSession {
        var opens = 0
        override val lockEnabled: Boolean get() = lock
        override val isOpen: Boolean get() = open

        override suspend fun openWithoutUser(): Boolean {
            opens++
            if (canOpen) open = true
            return canOpen
        }
    }

    private class FakePrefs(val map: MutableMap<String, String> = mutableMapOf()) : AppPrefs {
        override fun getString(key: String) = map[key]
        override fun putString(key: String, value: String?) {
            if (value == null) map.remove(key) else map[key] = value
        }
    }

    private class Fixture(test: TestScope, enabled: Boolean = false) {
        val prefs = FakePrefs(if (enabled) mutableMapOf("notifications.background" to "true") else mutableMapOf())
        val service = FakeService()
        val session = FakeSession()
        val links = MutableStateFlow<List<WsState>?>(null)
        val permission = MutableStateFlow(true)
        var now = 1_000L
        val background = BackgroundNotifications(prefs, service, session, links, permission, test.backgroundScope, now = { now })

        /** Começa a acompanhar e deixa as primeiras leituras correrem. */
        fun begin(): Fixture {
            background.start()
            return this
        }
    }

    // As decisões puras

    @Test
    fun oServicoSobeComOpcaoPermissaoEContaComSessao() {
        assertEquals(ServicePlan.Start, servicePlan(enabled = true, accounts = 2, permissionGranted = true, running = false))
    }

    @Test
    fun comOServicoDePeEOsRequisitosValendoNaoFazNada() {
        assertEquals(ServicePlan.Leave, servicePlan(enabled = true, accounts = 1, permissionGranted = true, running = true))
    }

    @Test
    fun opcaoDesligadaParaOServicoQueEstavaDePe() {
        assertEquals(ServicePlan.Stop, servicePlan(enabled = false, accounts = 1, permissionGranted = true, running = true))
        assertEquals(ServicePlan.Leave, servicePlan(enabled = false, accounts = 1, permissionGranted = true, running = false))
    }

    @Test
    fun semPermissaoDeNotificarOServicoNaoSobeEOQueEstavaDePeParaOperacao() {
        assertEquals(ServicePlan.Leave, servicePlan(enabled = true, accounts = 1, permissionGranted = false, running = false))
        assertEquals(ServicePlan.Stop, servicePlan(enabled = true, accounts = 1, permissionGranted = false, running = true))
    }

    @Test
    fun semContasOServicoQueEstavaDePeParaESemServicoNaoSobe() {
        assertEquals(ServicePlan.Stop, servicePlan(enabled = true, accounts = 0, permissionGranted = true, running = true))
        assertEquals(ServicePlan.Leave, servicePlan(enabled = true, accounts = 0, permissionGranted = true, running = false))
    }

    @Test
    fun semSessaoAbertaNaoSeSabeDasContasEOServicoFicaComoEsta() {
        assertEquals(ServicePlan.Leave, servicePlan(enabled = true, accounts = null, permissionGranted = true, running = true))
        assertEquals(ServicePlan.Leave, servicePlan(enabled = true, accounts = null, permissionGranted = true, running = false))
    }

    @Test
    fun noBootSemBloqueioODoAppOServicoVoltaSozinho() {
        assertEquals(BootAction.StartService, bootAction(enabled = true, permissionGranted = true, lockEnabled = false))
    }

    @Test
    fun noBootComBloqueioDoAppSoAvisaParaAbrirOApp() {
        assertEquals(BootAction.ShowReopenNotice, bootAction(enabled = true, permissionGranted = true, lockEnabled = true))
    }

    @Test
    fun noBootComAOpcaoDesligadaOuSemPermissaoNaoFazNada() {
        assertEquals(BootAction.Nothing, bootAction(enabled = false, permissionGranted = true, lockEnabled = false))
        assertEquals(BootAction.Nothing, bootAction(enabled = false, permissionGranted = true, lockEnabled = true))
        assertEquals(BootAction.Nothing, bootAction(enabled = true, permissionGranted = false, lockEnabled = false))
    }

    @Test
    fun oTempoRealSoDesligaEmSegundoPlanoSemChamadaESemOServico() {
        assertTrue(pausesRealtimeInBackground(busy = false, serviceRunning = false))
        assertFalse(pausesRealtimeInBackground(busy = false, serviceRunning = true))
        assertFalse(pausesRealtimeInBackground(busy = true, serviceRunning = false))
        assertFalse(pausesRealtimeInBackground(busy = true, serviceRunning = true))
    }

    // O estado da conexão

    @Test
    fun semServicoOuSemContaAConexaoEstaForaDeServico() {
        assertEquals(LinkStatus.Off, nextLinkStatus(LinkStatus.Off, listOf(WsState.Connected), running = false, now = 5))
        assertEquals(LinkStatus.Off, nextLinkStatus(LinkStatus.Connected(1), null, running = true, now = 5))
        assertEquals(LinkStatus.Off, nextLinkStatus(LinkStatus.Connected(1), emptyList(), running = true, now = 5))
    }

    @Test
    fun contaSemSessaoNaoContaNemParaConectadoNemParaReconectando() {
        assertEquals(LinkStatus.Off, nextLinkStatus(LinkStatus.Off, listOf(WsState.Unauthorized), running = true, now = 5))
        assertEquals(
            LinkStatus.Connected(5),
            nextLinkStatus(LinkStatus.Off, listOf(WsState.Connected, WsState.Unauthorized), running = true, now = 5),
        )
    }

    @Test
    fun todasConectadasViramConectadoDesdeAgoraEOInstanteSoMudaComOEstado() {
        val first = nextLinkStatus(LinkStatus.Off, listOf(WsState.Connected, WsState.Connected), running = true, now = 5)
        assertEquals(LinkStatus.Connected(5), first)
        assertEquals(LinkStatus.Connected(5), nextLinkStatus(first, listOf(WsState.Connected, WsState.Connected), running = true, now = 99))
    }

    @Test
    fun algumaContaForaDoArViraReconectandoDesdeQuandoCaiu() {
        val down = nextLinkStatus(LinkStatus.Connected(5), listOf(WsState.Connected, WsState.Connecting), running = true, now = 20)
        assertEquals(LinkStatus.Reconnecting(20), down)
        assertEquals(LinkStatus.Reconnecting(20), nextLinkStatus(down, listOf(WsState.Disconnected, WsState.Connected), running = true, now = 30))
        assertEquals(LinkStatus.Connected(40), nextLinkStatus(down, listOf(WsState.Connected, WsState.Connected), running = true, now = 40))
    }

    // A opção

    @Test
    fun nasceDesligadaEGuardaAEscolhaNasPreferencias() = runTest {
        val f = Fixture(this)
        assertFalse(f.background.enabled.value)

        f.background.setEnabled(true)

        assertTrue(f.background.enabled.value)
        assertEquals("true", f.prefs.map["notifications.background"])
        assertTrue(Fixture(this, enabled = true).background.enabled.value)
    }

    @Test
    fun valorGravadoQueNaoEBooleanoContaComoDesligada() = runTest {
        val f = Fixture(this)
        f.prefs.map["notifications.background"] = "talvez"
        val again = BackgroundNotifications(f.prefs, f.service, f.session, f.links, f.permission, backgroundScope)
        assertFalse(again.enabled.value)
    }

    @Test
    fun ligarComContaComSessaoSobeOServicoUmaVezSo() = runTest {
        val f = Fixture(this).begin()
        f.links.value = listOf(WsState.Connected)
        runCurrent()
        assertEquals(0, f.service.starts)

        f.background.setEnabled(true)
        runCurrent()
        f.background.setEnabled(true)
        f.links.value = listOf(WsState.Connecting)
        runCurrent()

        assertEquals(1, f.service.starts)
        assertTrue(f.background.running.value)
    }

    @Test
    fun ligarSemSessaoAbertaNaoSobeOServicoAteAsContasAparecerem() = runTest {
        val f = Fixture(this).begin()
        f.background.setEnabled(true)
        runCurrent()
        assertEquals(0, f.service.starts)
        assertFalse(f.background.running.value)

        f.links.value = listOf(WsState.Connected)
        runCurrent()

        assertEquals(1, f.service.starts)
    }

    @Test
    fun desligarParaOServicoUmaVezESoltaOAvisoDeReabrir() = runTest {
        val f = Fixture(this, enabled = true).begin()
        f.links.value = listOf(WsState.Connected)
        runCurrent()
        val cleared = f.service.noticesCleared

        f.background.setEnabled(false)
        runCurrent()

        assertEquals(1, f.service.stops)
        assertFalse(f.background.running.value)
        assertEquals(cleared + 1, f.service.noticesCleared)
    }

    @Test
    fun aUltimaContaSaindoParaOServico() = runTest {
        val f = Fixture(this, enabled = true).begin()
        f.links.value = listOf(WsState.Connected, WsState.Connected)
        runCurrent()
        f.links.value = listOf(WsState.Connected)
        runCurrent()
        assertEquals(0, f.service.stops)

        f.links.value = emptyList()
        runCurrent()

        assertEquals(1, f.service.stops)
        assertFalse(f.background.running.value)
    }

    @Test
    fun semSessaoAbertaOServicoNaoParaPorFaltaDeContas() = runTest {
        val f = Fixture(this, enabled = true).begin()
        f.links.value = listOf(WsState.Connected)
        runCurrent()

        // O fluxo vira nulo quando a sessão fecha: não se sabe das contas, então quem para o serviço é outra condição, não esta.
        f.links.value = null
        runCurrent()

        assertEquals(0, f.service.stops)
        assertTrue(f.background.running.value)
    }

    @Test
    fun permissaoDeNotificarRevogadaParaOServicoEVoltarASubirQuandoVolta() = runTest {
        val f = Fixture(this, enabled = true).begin()
        f.links.value = listOf(WsState.Connected)
        runCurrent()
        assertEquals(1, f.service.starts)

        f.permission.value = false
        runCurrent()
        assertEquals(1, f.service.stops)
        assertFalse(f.background.running.value)

        f.permission.value = true
        runCurrent()
        assertEquals(2, f.service.starts)
        assertTrue(f.background.running.value)
    }

    @Test
    fun oSistemaRecusarOInicioMostraOAvisoEOServicoNaoFicaDePe() = runTest {
        val f = Fixture(this, enabled = true)
        f.service.startResult = false
        f.begin()

        f.links.value = listOf(WsState.Connected)
        runCurrent()

        assertFalse(f.background.running.value)
        assertEquals(1, f.service.noticesShown)
    }

    @Test
    fun comecarDuasVezesAcompanhaUmaVezSo() = runTest {
        val f = Fixture(this, enabled = true)
        f.background.start()
        f.background.start()
        f.links.value = listOf(WsState.Connected)
        runCurrent()

        assertEquals(1, f.service.starts)
    }

    // Voltar para a tela

    @Test
    fun aoVoltarParaATelaTiraOAvisoETentaDeNovoOServicoQueOSistemaRecusou() = runTest {
        val f = Fixture(this, enabled = true)
        f.service.startResult = false
        f.begin()
        f.links.value = listOf(WsState.Connected)
        runCurrent()
        assertEquals(1, f.service.starts)

        f.service.startResult = true
        f.background.onForeground()

        assertEquals(1, f.service.noticesCleared)
        assertEquals(2, f.service.starts)
        assertTrue(f.background.running.value)
    }

    @Test
    fun aoVoltarParaATelaComOServicoDePeNaoSobeOutro() = runTest {
        val f = Fixture(this, enabled = true).begin()
        f.links.value = listOf(WsState.Connected)
        runCurrent()

        f.background.onForeground()

        assertEquals(1, f.service.starts)
    }

    // Depois de reiniciar o aparelho ou atualizar o app

    @Test
    fun noBootComOBloqueioDesligadoOServicoSobe() = runTest {
        val f = Fixture(this, enabled = true).begin()

        f.background.onBoot()

        assertEquals(1, f.service.starts)
        assertTrue(f.background.running.value)
        assertEquals(0, f.service.noticesShown)
    }

    @Test
    fun noBootComOBloqueioLigadoSoMostraOAvisoSemSubirOServico() = runTest {
        val f = Fixture(this, enabled = true).begin()
        f.session.lock = true

        f.background.onBoot()

        assertEquals(0, f.service.starts)
        assertEquals(1, f.service.noticesShown)
        assertFalse(f.background.running.value)
    }

    @Test
    fun noBootComAOpcaoDesligadaNadaAcontece() = runTest {
        val f = Fixture(this).begin()

        f.background.onBoot()

        assertEquals(0, f.service.starts)
        assertEquals(0, f.service.noticesShown)
    }

    @Test
    fun noBootSemPermissaoDeNotificarNadaAcontece() = runTest {
        val f = Fixture(this, enabled = true).begin()
        f.permission.value = false

        f.background.onBoot()

        assertEquals(0, f.service.starts)
        assertEquals(0, f.service.noticesShown)
    }

    @Test
    fun noBootSeOSistemaRecusarOInicioMostraOAviso() = runTest {
        val f = Fixture(this, enabled = true).begin()
        f.service.startResult = false

        f.background.onBoot()

        assertEquals(1, f.service.noticesShown)
        assertFalse(f.background.running.value)
    }

    @Test
    fun comOServicoSubidoNoBootEAindaSemSessaoAbertaAsContasNaoOParam() = runTest {
        val f = Fixture(this, enabled = true).begin()
        f.background.onBoot()
        runCurrent()

        assertEquals(0, f.service.stops)
        assertTrue(f.background.running.value)
    }

    // O serviço já de pé

    @Test
    fun comAOpcaoDesligadaOServicoQueSubiuRecebeParaESemAbrirNada() = runTest {
        val f = Fixture(this)

        assertEquals(ServiceVerdict.Stop, f.background.onServiceStarted())

        assertEquals(0, f.session.opens)
        assertFalse(f.background.running.value)
    }

    @Test
    fun comASessaoJaAbertaOServicoFica() = runTest {
        val f = Fixture(this, enabled = true)
        f.session.open = true

        assertEquals(ServiceVerdict.Keep, f.background.onServiceStarted())

        assertEquals(0, f.session.opens)
        assertTrue(f.background.running.value)
        assertEquals(1, f.service.noticesCleared)
    }

    @Test
    fun semSessaoEComOBloqueioDesligadoOServicoAbreOsDadosSemAPessoa() = runTest {
        val f = Fixture(this, enabled = true)

        assertEquals(ServiceVerdict.Keep, f.background.onServiceStarted())

        assertEquals(1, f.session.opens)
        assertTrue(f.background.running.value)
    }

    @Test
    fun semSessaoEComOBloqueioLigadoNaoTentaAbrirEMostraOAviso() = runTest {
        val f = Fixture(this, enabled = true)
        f.session.lock = true

        assertEquals(ServiceVerdict.Stop, f.background.onServiceStarted())

        assertEquals(0, f.session.opens)
        assertEquals(1, f.service.noticesShown)
        assertFalse(f.background.running.value)
    }

    @Test
    fun seOsDadosNaoAbremOServicoParaEMostraOAviso() = runTest {
        val f = Fixture(this, enabled = true)
        f.session.canOpen = false

        assertEquals(ServiceVerdict.Stop, f.background.onServiceStarted())

        assertEquals(1, f.session.opens)
        assertEquals(1, f.service.noticesShown)
        assertFalse(f.background.running.value)
    }

    @Test
    fun oSistemaRecusarOPrimeiroPlanoMostraOAvisoEDesligaOEstado() = runTest {
        val f = Fixture(this, enabled = true)
        f.background.onBoot()
        assertTrue(f.background.running.value)

        f.background.onServiceRefused()

        assertFalse(f.background.running.value)
        assertEquals(1, f.service.noticesShown)
    }

    @Test
    fun oSistemaDerrubarOServicoDesligaOEstadoSemMostrarAviso() = runTest {
        val f = Fixture(this, enabled = true)
        f.background.onBoot()

        f.background.onServiceStopped()

        assertFalse(f.background.running.value)
        assertEquals(0, f.service.noticesShown)
    }

    // O estado mostrado na tela da opção

    @Test
    fun oEstadoSegueOServicoEAConexaoDasContas() = runTest {
        val f = Fixture(this, enabled = true).begin()
        assertEquals(LinkStatus.Off, f.background.status.value)

        f.links.value = listOf(WsState.Connecting)
        runCurrent()
        assertEquals(LinkStatus.Reconnecting(1_000L), f.background.status.value)

        f.now = 2_000L
        f.links.value = listOf(WsState.Connected)
        runCurrent()
        assertEquals(LinkStatus.Connected(2_000L), f.background.status.value)

        f.background.setEnabled(false)
        runCurrent()
        assertEquals(LinkStatus.Off, f.background.status.value)
    }
}

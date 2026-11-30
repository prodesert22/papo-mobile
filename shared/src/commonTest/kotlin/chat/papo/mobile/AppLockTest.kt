package chat.papo.mobile

import chat.papo.mobile.core.crypto.Crypto
import chat.papo.mobile.core.crypto.KeyRing
import chat.papo.mobile.security.AppLock
import chat.papo.mobile.security.AppPrefs
import chat.papo.mobile.security.AuthPrompt
import chat.papo.mobile.security.CAPTURE_HOLD
import chat.papo.mobile.security.KeyProtection
import chat.papo.mobile.security.KeyResult
import chat.papo.mobile.security.LockChange
import chat.papo.mobile.security.LockState
import chat.papo.mobile.security.LockTimeout
import chat.papo.mobile.security.MasterKeyStore
import chat.papo.mobile.security.UnlockedSession
import chat.papo.mobile.security.UserAuthAvailability
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class AppLockTest {
    private class FakeKeyStore : MasterKeyStore {
        var protection = KeyProtection.None
        var availability = UserAuthAvailability.Available
        var nextUnlock: KeyResult? = null
        var wiped = 0
        var prompts = 0
        private var master: ByteArray? = null

        override fun protection() = protection
        override fun userAuthAvailability() = availability

        override suspend fun create(): KeyResult {
            master = ByteArray(Crypto.KEY_SIZE) { 7 }
            protection = KeyProtection.Device
            return KeyResult.Success(master!!.copyOf())
        }

        override suspend fun unlock(prompt: AuthPrompt): KeyResult {
            if (protection == KeyProtection.UserAuth) prompts++
            return nextUnlock?.also { nextUnlock = null } ?: KeyResult.Success(master!!.copyOf())
        }

        override suspend fun protect(masterKey: ByteArray, userAuth: Boolean, prompt: AuthPrompt): KeyResult {
            protection = if (userAuth) KeyProtection.UserAuth else KeyProtection.Device
            master = masterKey.copyOf()
            return KeyResult.Success(masterKey)
        }

        override fun wipe() {
            wiped++
            master = null
            protection = KeyProtection.None
        }
    }

    private class FakePrefs : AppPrefs {
        val map = mutableMapOf<String, String>()
        override fun getString(key: String) = map[key]
        override fun putString(key: String, value: String?) {
            if (value == null) map.remove(key) else map[key] = value
        }
    }

    private object NoCrypto : Crypto {
        override fun randomBytes(size: Int) = ByteArray(size)
        override fun hmacSha256(key: ByteArray, data: ByteArray) = ByteArray(32)
        override fun seal(key: ByteArray, plaintext: ByteArray, aad: ByteArray) = plaintext
        override fun open(key: ByteArray, sealed: ByteArray, aad: ByteArray) = sealed
    }

    private class FakeSession : UnlockedSession {
        override val busy = MutableStateFlow(false)
        var closed = false
        var locked = 0
        var failOnLocked: Exception? = null
        override suspend fun onLocked() {
            locked++
            failOnLocked?.let { throw it }
        }

        override suspend fun close() {
            closed = true
        }
    }

    private class Fixture(scope: TestScope) {
        val keyStore = FakeKeyStore()
        val prefs = FakePrefs()
        val sessions = mutableListOf<FakeSession>()
        var wipes = 0
        var closes = 0
        var onClose: () -> Unit = {}

        /** O serviço do segundo plano está de pé: bloquear não fecha a sessão. */
        var keep = false
        val lock = AppLock(
            keyStore = keyStore,
            crypto = NoCrypto,
            prefs = prefs,
            wiper = { wipes++ },
            scope = scope.backgroundScope,
            openSession = { _: KeyRing -> FakeSession().also { sessions += it } },
            timeSource = scope.testScheduler.timeSource,
            onSessionClosed = { closes++; onClose() },
            keepWhenLocked = { keep },
        )
        val prompt = AuthPrompt("t", "s")
    }

    @Test
    fun primeiraExecucaoCriaChaveEAbreSemPedirNada() = runTest {
        val f = Fixture(this)
        f.lock.start()
        assertIs<LockState.Unlocked>(f.lock.state.value)
        assertEquals(KeyProtection.Device, f.keyStore.protection)
        assertEquals(0, f.keyStore.prompts)
        assertEquals(false, f.lock.lockEnabled.value)
    }

    @Test
    fun comBloqueioLigadoComecaBloqueadoESoAbreAoAutenticar() = runTest {
        val f = Fixture(this)
        f.lock.start()
        assertEquals(LockChange.Done, f.lock.setLockEnabled(true, f.prompt))

        // Novo processo com a mesma chave guardada.
        val restarted = AppLock(f.keyStore, NoCrypto, f.prefs, { }, backgroundScope, { FakeSession() }, testScheduler.timeSource)
        restarted.start()
        assertIs<LockState.Locked>(restarted.state.value)

        f.keyStore.nextUnlock = KeyResult.Cancelled
        restarted.unlock(f.prompt)
        assertIs<LockState.Locked>(restarted.state.value)

        restarted.unlock(f.prompt)
        assertIs<LockState.Unlocked>(restarted.state.value)
        assertEquals(2, f.keyStore.prompts)
    }

    @Test
    fun bloqueiaAoVoltarDoSegundoPlanoDepoisDoTempo() = runTest {
        val f = Fixture(this)
        f.lock.start()
        f.lock.setLockEnabled(true, f.prompt)
        f.lock.setTimeout(LockTimeout.OneMinute)

        f.lock.onBackground()
        advanceTimeBy(30.seconds)
        f.lock.onForeground()
        runCurrent()
        assertIs<LockState.Unlocked>(f.lock.state.value)

        f.lock.onBackground()
        advanceTimeBy(61.seconds)
        runCurrent()
        assertIs<LockState.Locked>(f.lock.state.value)
        assertTrue(f.sessions.single().closed)
    }

    @Test
    fun bloqueioImediatoFechaASessaoAoSairDaTela() = runTest {
        val f = Fixture(this)
        f.lock.start()
        f.lock.setLockEnabled(true, f.prompt)
        f.lock.onBackground()
        runCurrent()
        assertIs<LockState.Locked>(f.lock.state.value)
        assertTrue(f.sessions.single().closed)
    }

    @Test
    fun semBloqueioLigadoNaoBloqueiaEmSegundoPlano() = runTest {
        val f = Fixture(this)
        f.lock.start()
        f.lock.onBackground()
        advanceTimeBy(600.seconds)
        f.lock.onForeground()
        runCurrent()
        assertIs<LockState.Unlocked>(f.lock.state.value)
    }

    @Test
    fun cameraAbertaPeloAppNaoBloqueiaNaHoraNemAoVoltar() = runTest {
        val f = Fixture(this)
        f.lock.start()
        f.lock.setLockEnabled(true, f.prompt)

        f.lock.holdForCapture()
        f.lock.onBackground()
        advanceTimeBy(90.seconds)
        runCurrent()
        assertIs<LockState.Unlocked>(f.lock.state.value)

        // A foto volta: o app reaparece ainda com a captura em curso, e só depois ela é dada por encerrada.
        f.lock.onForeground()
        f.lock.releaseCapture()
        runCurrent()
        assertIs<LockState.Unlocked>(f.lock.state.value)

        // Sem captura, sair da tela volta a bloquear na hora.
        f.lock.onBackground()
        runCurrent()
        assertIs<LockState.Locked>(f.lock.state.value)
    }

    @Test
    fun cameraEsquecidaAbertaBloqueiaQuandoOTetoVence() = runTest {
        val f = Fixture(this)
        f.lock.start()
        f.lock.setLockEnabled(true, f.prompt)

        f.lock.holdForCapture()
        f.lock.onBackground()
        advanceTimeBy(CAPTURE_HOLD - 1.seconds)
        runCurrent()
        assertIs<LockState.Unlocked>(f.lock.state.value)

        advanceTimeBy(2.seconds)
        runCurrent()
        assertIs<LockState.Locked>(f.lock.state.value)
        assertTrue(f.sessions.single().closed)
    }

    @Test
    fun voltarDepoisDoTetoDaCameraEncontraOAppBloqueado() = runTest {
        val f = Fixture(this)
        f.lock.start()
        f.lock.setLockEnabled(true, f.prompt)
        f.lock.setTimeout(LockTimeout.OneMinute)

        f.lock.holdForCapture()
        f.lock.onBackground()
        advanceTimeBy(CAPTURE_HOLD + 1.seconds)
        f.lock.onForeground()
        runCurrent()
        assertIs<LockState.Locked>(f.lock.state.value)
    }

    @Test
    fun capturaEncerradaComOAppForaDaTelaVoltaAContarOTempoDesdeASaida() = runTest {
        val f = Fixture(this)
        f.lock.start()
        f.lock.setLockEnabled(true, f.prompt)
        f.lock.setTimeout(LockTimeout.OneMinute)

        f.lock.holdForCapture()
        f.lock.onBackground()
        advanceTimeBy(40.seconds)
        // A câmera foi fechada sem voltar ao app (a pessoa foi para a tela inicial).
        f.lock.releaseCapture()
        advanceTimeBy(19.seconds)
        runCurrent()
        assertIs<LockState.Unlocked>(f.lock.state.value)

        advanceTimeBy(2.seconds)
        runCurrent()
        assertIs<LockState.Locked>(f.lock.state.value)
    }

    @Test
    fun capturaEncerradaForaDaTelaComBloqueioNaHoraBloqueiaLogo() = runTest {
        val f = Fixture(this)
        f.lock.start()
        f.lock.setLockEnabled(true, f.prompt)

        f.lock.holdForCapture()
        f.lock.onBackground()
        advanceTimeBy(10.seconds)
        f.lock.releaseCapture()
        runCurrent()
        assertIs<LockState.Locked>(f.lock.state.value)
    }

    @Test
    fun encerrarCapturaQueNaoHaviaNaoMexeNoBloqueio() = runTest {
        val f = Fixture(this)
        f.lock.start()
        f.lock.setLockEnabled(true, f.prompt)
        f.lock.setTimeout(LockTimeout.OneMinute)

        f.lock.onBackground()
        advanceTimeBy(30.seconds)
        f.lock.releaseCapture()
        advanceTimeBy(29.seconds)
        runCurrent()
        assertIs<LockState.Unlocked>(f.lock.state.value)

        advanceTimeBy(2.seconds)
        runCurrent()
        assertIs<LockState.Locked>(f.lock.state.value)
    }

    @Test
    fun chamadaEmCursoAdiaOBloqueioAutomatico() = runTest {
        val f = Fixture(this)
        f.lock.start()
        f.lock.setLockEnabled(true, f.prompt)
        f.sessions.single().busy.value = true
        f.lock.onBackground()
        runCurrent()
        assertIs<LockState.Unlocked>(f.lock.state.value)
    }

    @Test
    fun naoLigaBloqueioSemBiometriaCadastrada() = runTest {
        val f = Fixture(this)
        f.lock.start()
        f.keyStore.availability = UserAuthAvailability.NotEnrolled
        assertEquals(LockChange.Unavailable, f.lock.setLockEnabled(true, f.prompt))
        assertEquals(false, f.lock.lockEnabled.value)
    }

    @Test
    fun chaveInvalidadaApagaOsDadosLocaisERecomeca() = runTest {
        val f = Fixture(this)
        f.lock.start()
        f.lock.setLockEnabled(true, f.prompt)
        f.lock.lockNow()
        assertIs<LockState.Locked>(f.lock.state.value)

        f.keyStore.nextUnlock = KeyResult.Invalidated
        f.lock.unlock(f.prompt)

        assertIs<LockState.Unlocked>(f.lock.state.value)
        assertEquals(1, f.wipes)
        assertEquals(1, f.keyStore.wiped)
        assertEquals(true, f.lock.dataWasWiped.value)
        assertEquals(false, f.lock.lockEnabled.value)
    }

    @Test
    fun travarApagaOQueFicouForaDaSessaoAntesDeFecharla() = runTest {
        val f = Fixture(this)
        f.lock.start()
        f.lock.setLockEnabled(true, f.prompt)
        assertEquals(0, f.closes)
        var sessionClosedAtHook = true
        f.onClose = { sessionClosedAtHook = f.sessions.single().closed }

        f.lock.lockNow()

        assertEquals(1, f.closes)
        assertEquals(false, sessionClosedAtHook)
        assertTrue(f.sessions.single().closed)
    }

    @Test
    fun abrirEDesbloquearNaoApagamNada() = runTest {
        val f = Fixture(this)
        f.lock.start()
        f.lock.setLockEnabled(true, f.prompt)
        f.lock.lockNow()
        f.lock.unlock(f.prompt)

        assertIs<LockState.Unlocked>(f.lock.state.value)
        assertEquals(1, f.closes)
    }

    @Test
    fun semBloqueioLigadoOHookNaoRoda() = runTest {
        val f = Fixture(this)
        f.lock.start()

        f.lock.lockNow()

        assertEquals(0, f.closes)
        assertIs<LockState.Unlocked>(f.lock.state.value)
    }

    @Test
    fun apagarOsDadosLocaisTambemApagaOQueFicouForaDaSessao() = runTest {
        val f = Fixture(this)
        f.lock.start()

        f.lock.resetLocalData()

        assertEquals(1, f.closes)
        assertEquals(1, f.wipes)
    }

    @Test
    fun umHookQueFalhaNaoImpedeOBloqueio() = runTest {
        val f = Fixture(this)
        f.lock.start()
        f.lock.setLockEnabled(true, f.prompt)
        f.onClose = { error("o WebView já não existia") }

        f.lock.lockNow()

        assertIs<LockState.Locked>(f.lock.state.value)
        assertTrue(f.sessions.single().closed)
    }

    @Test
    fun umHookQueSinalizaCancelamentoNaoEEngolido() = runTest {
        val f = Fixture(this)
        f.lock.start()
        f.lock.setLockEnabled(true, f.prompt)
        f.onClose = { throw CancellationException("cancelado") }

        assertFailsWith<CancellationException> { f.lock.lockNow() }
    }

    @Test
    fun osTempoDeBloqueioAntigosContinuamComOsMesmosIds() {
        assertEquals(LockTimeout.Immediately, LockTimeout.fromId("immediately"))
        assertEquals(LockTimeout.OneMinute, LockTimeout.fromId("1m"))
        assertEquals(LockTimeout.FiveMinutes, LockTimeout.fromId("5m"))
        assertEquals(LockTimeout.FifteenMinutes, LockTimeout.fromId("15m"))
        assertEquals(LockTimeout.OneHour, LockTimeout.fromId("1h"))
        assertEquals(LockTimeout.Immediately, LockTimeout.fromId(null))
        assertEquals(LockTimeout.Immediately, LockTimeout.fromId("2h"))
        assertEquals(15.minutes, LockTimeout.FifteenMinutes.duration)
        assertEquals(1.hours, LockTimeout.OneHour.duration)
    }

    @Test
    fun otempoDe15MinutosEDe1HoraFicamGravadosELidosNaProximaAbertura() = runTest {
        val f = Fixture(this)
        f.lock.setTimeout(LockTimeout.FifteenMinutes)
        assertEquals("15m", f.prefs.map["lock.timeout"])
        f.lock.setTimeout(LockTimeout.OneHour)
        assertEquals("1h", f.prefs.map["lock.timeout"])

        val restarted = AppLock(f.keyStore, NoCrypto, f.prefs, { }, backgroundScope, { FakeSession() }, testScheduler.timeSource)
        assertEquals(LockTimeout.OneHour, restarted.timeout.value)
    }

    @Test
    fun bloqueiaSoDepoisDe15MinutosQuandoEsseEOTempo() = runTest {
        val f = Fixture(this)
        f.lock.start()
        f.lock.setLockEnabled(true, f.prompt)
        f.lock.setTimeout(LockTimeout.FifteenMinutes)

        f.lock.onBackground()
        advanceTimeBy(14.minutes)
        runCurrent()
        assertIs<LockState.Unlocked>(f.lock.state.value)

        advanceTimeBy(2.minutes)
        runCurrent()
        assertIs<LockState.Locked>(f.lock.state.value)
    }

    @Test
    fun bloqueiaSoDepoisDe1HoraQuandoEsseEOTempo() = runTest {
        val f = Fixture(this)
        f.lock.start()
        f.lock.setLockEnabled(true, f.prompt)
        f.lock.setTimeout(LockTimeout.OneHour)

        f.lock.onBackground()
        advanceTimeBy(59.minutes)
        runCurrent()
        assertIs<LockState.Unlocked>(f.lock.state.value)

        advanceTimeBy(2.minutes)
        runCurrent()
        assertIs<LockState.Locked>(f.lock.state.value)
    }

    @Test
    fun semEscolhaGravadaASelecaoDeCapturaFicaNula() = runTest {
        val f = Fixture(this)
        assertNull(f.lock.secureScreen.value)
    }

    @Test
    fun escolhaGravadaComoTrueOuFalseEReaproveitada() = runTest {
        val f = Fixture(this)
        f.prefs.map["lock.secure_screen"] = "false"
        val permitindo = AppLock(f.keyStore, NoCrypto, f.prefs, { }, backgroundScope, { FakeSession() }, testScheduler.timeSource)
        assertEquals(false, permitindo.secureScreen.value)

        f.prefs.map["lock.secure_screen"] = "true"
        val bloqueando = AppLock(f.keyStore, NoCrypto, f.prefs, { }, backgroundScope, { FakeSession() }, testScheduler.timeSource)
        assertEquals(true, bloqueando.secureScreen.value)
    }

    @Test
    fun valorGravadoQueNaoEBooleanoContaComoSemEscolha() = runTest {
        val f = Fixture(this)
        f.prefs.map["lock.secure_screen"] = "talvez"
        val restarted = AppLock(f.keyStore, NoCrypto, f.prefs, { }, backgroundScope, { FakeSession() }, testScheduler.timeSource)
        assertNull(restarted.secureScreen.value)
    }

    @Test
    fun escolherCapturaGravaOValorEAtualizaOFluxo() = runTest {
        val f = Fixture(this)
        f.lock.setSecureScreen(false)
        assertEquals("false", f.prefs.map["lock.secure_screen"])
        assertEquals(false, f.lock.secureScreen.value)
        f.lock.setSecureScreen(true)
        assertEquals("true", f.prefs.map["lock.secure_screen"])
        assertEquals(true, f.lock.secureScreen.value)
    }

    // Sessão mantida com a tela trancada (as notificações em segundo plano, a exceção à regra 7)

    private suspend fun Fixture.lockedWithLockEnabled(): FakeSession {
        lock.start()
        lock.setLockEnabled(true, prompt)
        return sessions.single()
    }

    @Test
    fun semOServicoBloquearFechaASessaoEATelaNaoTemSessaoViva() = runTest {
        val f = Fixture(this)
        val session = f.lockedWithLockEnabled()

        f.lock.lockNow()

        assertIs<LockState.Locked>(f.lock.state.value)
        assertTrue(session.closed)
        assertEquals(0, session.locked)
        assertNull(f.lock.liveSession.value)
    }

    @Test
    fun comOServicoBloquearTrancaATelaMasMantemASessaoAberta() = runTest {
        val f = Fixture(this)
        val session = f.lockedWithLockEnabled()
        f.keep = true

        f.lock.lockNow()

        // A interface só enxerga a sessão no estado desbloqueado: trancada, só a tela de bloqueio.
        assertIs<LockState.Locked>(f.lock.state.value)
        assertEquals(false, session.closed)
        assertEquals(1, session.locked)
        assertSame(session, f.lock.liveSession.value)
        // O que ficou fora da sessão e fora da cifra sai mesmo assim (o WebView do player do YouTube).
        assertEquals(1, f.closes)
    }

    @Test
    fun comOServicoDesbloquearPedeABiometriaEVoltaASessaoQueFicouSemAbrirOutra() = runTest {
        val f = Fixture(this)
        val session = f.lockedWithLockEnabled()
        f.keep = true
        f.lock.lockNow()
        val promptsBefore = f.keyStore.prompts

        f.lock.unlock(f.prompt)

        assertEquals(promptsBefore + 1, f.keyStore.prompts)
        assertEquals(1, f.sessions.size)
        val state = assertIs<LockState.Unlocked>(f.lock.state.value)
        assertSame(session, state.session)
        assertEquals(false, session.closed)
    }

    @Test
    fun comOServicoABiometriaCanceladaOuQueFalhaNaoDaAcessoENaoFechaASessao() = runTest {
        val f = Fixture(this)
        val session = f.lockedWithLockEnabled()
        f.keep = true
        f.lock.lockNow()

        f.keyStore.nextUnlock = KeyResult.Cancelled
        f.lock.unlock(f.prompt)
        assertIs<LockState.Locked>(f.lock.state.value)

        f.keyStore.nextUnlock = KeyResult.Failed("sem biometria")
        f.lock.unlock(f.prompt)
        assertIs<LockState.Locked>(f.lock.state.value)

        assertEquals(false, session.closed)
        assertSame(session, f.lock.liveSession.value)
    }

    @Test
    fun quandoOServicoParaASessaoMantidaFechaComoNumBloqueioComum() = runTest {
        val f = Fixture(this)
        val session = f.lockedWithLockEnabled()
        f.keep = true
        f.lock.lockNow()
        f.keep = false

        f.lock.releaseKeptSession()

        assertTrue(session.closed)
        assertNull(f.lock.liveSession.value)
        assertIs<LockState.Locked>(f.lock.state.value)
        assertEquals(2, f.closes)

        // Sem sessão mantida, desbloquear abre uma nova, como sempre.
        f.lock.unlock(f.prompt)
        assertEquals(2, f.sessions.size)
        assertIs<LockState.Unlocked>(f.lock.state.value)
    }

    @Test
    fun liberarSemSessaoMantidaNaoFazNada() = runTest {
        val f = Fixture(this)
        val session = f.lockedWithLockEnabled()

        f.lock.releaseKeptSession()

        assertEquals(false, session.closed)
        assertIs<LockState.Unlocked>(f.lock.state.value)
        assertSame(session, f.lock.liveSession.value)
        assertEquals(0, f.closes)
    }

    @Test
    fun chaveInvalidadaComSessaoMantidaFechaAMantidaEAbreOutraDoZero() = runTest {
        val f = Fixture(this)
        val session = f.lockedWithLockEnabled()
        f.keep = true
        f.lock.lockNow()

        f.keyStore.nextUnlock = KeyResult.Invalidated
        f.lock.unlock(f.prompt)

        assertTrue(session.closed)
        assertEquals(1, f.wipes)
        assertEquals(2, f.sessions.size)
        assertIs<LockState.Unlocked>(f.lock.state.value)
        assertSame(f.sessions.last(), f.lock.liveSession.value)
    }

    @Test
    fun apagarOsDadosLocaisTambemFechaASessaoMantida() = runTest {
        val f = Fixture(this)
        val session = f.lockedWithLockEnabled()
        f.keep = true
        f.lock.lockNow()

        f.lock.resetLocalData()

        assertTrue(session.closed)
        assertEquals(1, f.wipes)
        assertEquals(2, f.sessions.size)
    }

    @Test
    fun semBloqueioLigadoOServicoNaoMudaNada() = runTest {
        val f = Fixture(this)
        f.lock.start()
        f.keep = true

        f.lock.lockNow()

        assertIs<LockState.Unlocked>(f.lock.state.value)
        assertEquals(0, f.sessions.single().locked)
    }

    @Test
    fun comOServicoUmaChamadaEmCursoAindaAdiaOBloqueioAutomatico() = runTest {
        val f = Fixture(this)
        val session = f.lockedWithLockEnabled()
        f.keep = true
        session.busy.value = true

        f.lock.onBackground()
        runCurrent()

        assertIs<LockState.Unlocked>(f.lock.state.value)
        assertEquals(0, session.locked)
    }

    @Test
    fun comOServicoOBloqueioAutomaticoTambemMantemASessao() = runTest {
        val f = Fixture(this)
        val session = f.lockedWithLockEnabled()
        f.keep = true
        f.lock.setTimeout(LockTimeout.OneMinute)

        f.lock.onBackground()
        advanceTimeBy(61.seconds)
        runCurrent()

        assertIs<LockState.Locked>(f.lock.state.value)
        assertEquals(false, session.closed)
        assertEquals(1, session.locked)
    }

    @Test
    fun trancarDuasVezesComSessaoMantidaSoSoltaATelaUmaVez() = runTest {
        val f = Fixture(this)
        val session = f.lockedWithLockEnabled()
        f.keep = true

        f.lock.lockNow()
        f.lock.lockNow()

        assertEquals(1, session.locked)
    }

    @Test
    fun falhaAoSoltarOQueEraDaTelaNaoImpedeOBloqueio() = runTest {
        val f = Fixture(this)
        val session = f.lockedWithLockEnabled()
        session.failOnLocked = IllegalStateException("a gravação já tinha acabado")
        f.keep = true

        f.lock.lockNow()

        assertIs<LockState.Locked>(f.lock.state.value)
        assertEquals(false, session.closed)
        assertSame(session, f.lock.liveSession.value)
    }

    @Test
    fun cancelamentoAoSoltarOQueEraDaTelaNaoEEngolido() = runTest {
        val f = Fixture(this)
        val session = f.lockedWithLockEnabled()
        session.failOnLocked = CancellationException("cancelado")
        f.keep = true

        assertFailsWith<CancellationException> { f.lock.lockNow() }
    }
}

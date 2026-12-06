package chat.papo.mobile

import chat.papo.mobile.account.AccountSettings
import chat.papo.mobile.data.api.ApiException
import chat.papo.mobile.data.api.DisplayConfig
import chat.papo.mobile.data.api.UserConfig
import chat.papo.mobile.data.api.WhoamiSettings
import chat.papo.mobile.data.db.account.AccountDb
import chat.papo.mobile.data.db.account.MetaQueries
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** As preferências da conta que o servidor guarda: o guardado, a leitura do servidor, o envio agrupado e a volta na falha. */
@OptIn(ExperimentalCoroutinesApi::class)
class AccountSettingsTest {
    private val dark = UserConfig(theme = "dark")

    /** Um servidor falso: [remote] é o que ele tem; [sent] guarda cada envio; com [refuse] o envio falha. */
    private class Server(var remote: WhoamiSettings = WhoamiSettings()) {
        val sent = mutableListOf<UserConfig>()
        var fetches = 0
        var refuse = false

        suspend fun fetch(): WhoamiSettings {
            fetches++
            return remote
        }

        suspend fun send(config: UserConfig): WhoamiSettings {
            sent += config
            if (refuse) throw ApiException(429, "Muitas requisições", null, null)
            remote = WhoamiSettings(remote.version + 1, config)
            return remote
        }
    }

    private fun TestScope.settings(
        server: Server,
        meta: MetaQueries = AccountDb(TestResources.driver()).metaQueries,
        now: () -> Long = { 1_000_000L },
        scope: CoroutineScope? = null,
    ): AccountSettings {
        // Um escopo sobre o agendador do teste, não o `backgroundScope`: o `advanceUntilIdle` não espera o trabalho deste, e
        // o envio fica parado num `delay`. Nada aqui fica rodando sem fim.
        val dispatcher = StandardTestDispatcher(testScheduler)
        return AccountSettings(meta, scope ?: CoroutineScope(dispatcher), dispatcher, fetch = server::fetch, send = server::send, nowMillis = now)
    }

    @Test
    fun semStartNaoPedeNadaAoServidor() = runTest {
        val server = Server(WhoamiSettings(3, dark))
        val store = settings(server)
        advanceUntilIdle()
        assertEquals(0, server.fetches)
        assertEquals(UserConfig(), store.config.value)
    }

    @Test
    fun startLeUmaVezEGuardaParaAProximaSessao() = runTest {
        val meta = AccountDb(TestResources.driver()).metaQueries
        val server = Server(WhoamiSettings(3, dark))
        val store = settings(server, meta)
        store.start()
        store.start()
        advanceUntilIdle()
        assertEquals(1, server.fetches)
        assertEquals(dark, store.config.value)

        // Outra sessão abre já com o guardado, antes de o servidor responder.
        val next = settings(Server(), meta)
        advanceUntilIdle()
        assertEquals(dark, next.config.value)
    }

    @Test
    fun servidorSemPreferenciasNaoApagaOGuardado() = runTest {
        val meta = AccountDb(TestResources.driver()).metaQueries
        settings(Server(WhoamiSettings(2, dark)), meta).start()
        advanceUntilIdle()
        val store = settings(Server(WhoamiSettings(0, UserConfig())), meta)
        store.start()
        advanceUntilIdle()
        assertEquals(dark, store.config.value)
    }

    @Test
    fun mudancasSeguidasSaemNumEnvioSo() = runTest {
        val server = Server()
        val store = settings(server)
        store.start()
        advanceUntilIdle()
        store.update { it.copy(theme = "light") }
        assertEquals("light", store.config.value.theme) // vale já
        advanceTimeBy(AccountSettings.SEND_DELAY.inWholeMilliseconds / 2)
        store.update { it.copy(display = DisplayConfig(fontSize = "huge")) }
        advanceUntilIdle()
        assertEquals(listOf(UserConfig(theme = "light", display = DisplayConfig(fontSize = "huge"))), server.sent)
        assertEquals(1, server.remote.version)
        assertFalse(store.failed.value)
    }

    @Test
    fun falhaVoltaAoValorDoServidorAvisaENaoRepete() = runTest {
        val server = Server(WhoamiSettings(5, dark)).apply { refuse = true }
        val store = settings(server)
        store.start()
        advanceUntilIdle()
        store.update { it.copy(theme = "light") }
        advanceUntilIdle()
        assertEquals(1, server.sent.size)
        assertEquals(dark, store.config.value)
        assertTrue(store.failed.value)
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(1, server.sent.size)
        store.clearFailure()
        assertFalse(store.failed.value)
    }

    @Test
    fun aLeituraDoServidorNaoDesfazUmaMudancaAindaNaoEnviada() = runTest {
        val server = Server(WhoamiSettings(4, dark))
        val store = settings(server)
        runCurrent()
        store.update { it.copy(theme = "light") }
        store.start()
        runCurrent()
        assertEquals("light", store.config.value.theme)
        advanceUntilIdle()
        assertEquals(listOf(UserConfig(theme = "light")), server.sent)
        assertEquals("light", store.config.value.theme)
    }

    @Test
    fun oEnvioMudaSoOQueFoiMudadoAquiSobreOQueOServidorTem() = runTest {
        // A leitura da abertura falhou (ou nem houve): o app só conhece o padrão, e outro cliente gravou fonte enorme.
        val web = UserConfig(theme = "dark", display = DisplayConfig(fontSize = "huge"))
        val server = Server(WhoamiSettings(7, web))
        val store = settings(server)
        advanceUntilIdle()
        store.update { it.copy(notifications = it.notifications.copy(sound = false)) }
        advanceUntilIdle()
        val sent = server.sent.single()
        assertEquals("dark", sent.theme)
        assertEquals("huge", sent.display.fontSize)
        assertFalse(sent.notifications.sound)
        assertEquals(sent, store.config.value)
    }

    @Test
    fun umaLeituraMaisVelhaNaoDesfazOQueFoiEnviado() = runTest {
        val meta = AccountDb(TestResources.driver()).metaQueries
        val server = Server(WhoamiSettings(5, dark))
        val first = settings(server, meta)
        first.start()
        advanceUntilIdle()
        first.update { it.copy(theme = "light") }
        advanceUntilIdle()
        assertEquals(6, server.remote.version)

        // Uma réplica atrasada ainda responde a versão 5.
        var now = 1_000_000L
        val stale = Server(WhoamiSettings(5, dark))
        val next = settings(stale, meta, now = { now })
        now += AccountSettings.READ_INTERVAL.inWholeMilliseconds
        next.start()
        advanceUntilIdle()
        assertEquals(1, stale.fetches)
        assertEquals("light", next.config.value.theme)
    }

    @Test
    fun aMudancaDeUmaSessaoQueFechouSaiNaProxima() = runTest {
        val meta = AccountDb(TestResources.driver()).metaQueries
        val server = Server(WhoamiSettings(2, dark))
        val closing = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        val first = settings(server, meta, scope = closing)
        advanceUntilIdle()
        first.update { it.copy(display = it.display.copy(showTimestamps = false)) }
        runCurrent() // guardada; o envio espera
        closing.cancel() // o app bloqueou antes do envio
        advanceUntilIdle()
        assertEquals(0, server.sent.size)

        val next = settings(server, meta)
        advanceUntilIdle()
        assertFalse(next.config.value.display.showTimestamps) // abre já com a mudança
        next.start()
        advanceUntilIdle()
        assertEquals(1, server.sent.size)
        assertFalse(server.remote.config.display.showTimestamps)
        assertEquals("dark", server.remote.config.theme)
        assertFalse(next.failed.value)
    }

    @Test
    fun aAberturaLeOServidorNoMaximoUmaVezPorHora() = runTest {
        val meta = AccountDb(TestResources.driver()).metaQueries
        var now = 1_000_000L
        val server = Server(WhoamiSettings(3, dark))
        settings(server, meta, now = { now }).start()
        advanceUntilIdle()
        settings(server, meta, now = { now }).start()
        advanceUntilIdle()
        assertEquals(1, server.fetches)
        now += AccountSettings.READ_INTERVAL.inWholeMilliseconds
        settings(server, meta, now = { now }).start()
        advanceUntilIdle()
        assertEquals(2, server.fetches)
    }
}

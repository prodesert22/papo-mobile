package chat.papo.mobile

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import chat.papo.mobile.account.AccountManager
import chat.papo.mobile.account.AccountResources
import chat.papo.mobile.account.AccountStore
import chat.papo.mobile.chat.OutboxStore
import chat.papo.mobile.chat.PendingStatus
import chat.papo.mobile.core.AppDispatchers
import chat.papo.mobile.core.crypto.KeyRing
import chat.papo.mobile.data.db.account.AccountDb
import chat.papo.mobile.data.db.registry.RegistryDb
import chat.papo.mobile.platform.JcaCrypto
import chat.papo.mobile.security.AppPrefs
import chat.papo.mobile.voice.CallManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.isActive
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** O que a sessão solta quando a tela tranca e ela fica de pé para o serviço do segundo plano (a exceção à regra 7). */
@OptIn(ExperimentalCoroutinesApi::class)
class AppSessionLockTest {
    private class Prefs : AppPrefs {
        private val map = mutableMapOf<String, String>()
        override fun getString(key: String) = map[key]
        override fun putString(key: String, value: String?) {
            if (value == null) map.remove(key) else map[key] = value
        }
    }

    @Test
    fun trancarATelaTiraAConversaDaTelaMasMantemAsContasEOsEscopos() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val registry = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { RegistryDb.Schema.create(it) }
        val accounts = AccountManager(
            store = AccountStore(RegistryDb(registry), dispatcher),
            engine = FakeBackend().engine,
            prefs = Prefs(),
            dispatchers = AppDispatchers(dispatcher, dispatcher, dispatcher),
            scope = backgroundScope,
            openResources = { TestResources.inMemory(dispatcher) },
            deleteLocalData = {},
        ).also {
            it.load()
            it.setForeground(false) // o motor falso não fala WebSocket
        }
        val account = accounts.begin(accounts.probe("papo.test")).login("ana", "Senha@123").account
        val chat = accounts.session(account.id)!!.chat
        chat.setViewing("canal-1")
        val session = AppSession(accounts, KeyRing(ByteArray(32), JcaCrypto()), CallManager(null, backgroundScope), registry, backgroundScope)

        session.onLocked()

        // Nenhuma conversa conta como "na tela": as notificações não a dão por vista.
        assertNull(chat.viewingChannel.value)
        assertEquals(false, session.busy.value)
        // A sessão segue de pé para o serviço: a conta e o escopo dela continuam, e nada foi fechado.
        val kept = assertNotNull(accounts.session(account.id))
        assertTrue(kept.scope.isActive)
        assertEquals(1, accounts.sessionMap.value.size)
    }

    /**
     * Mandar e bloquear em seguida: a gravação da fila de envio ainda espera a vez no escopo da sessão quando o bloqueio fecha
     * a sessão (cancela o escopo e fecha o banco). Sem gravar antes de fechar, a mensagem que a tela mostrou como "Enviando…"
     * nunca chega ao disco e some na próxima abertura.
     */
    @Test
    fun fecharASessaoGravaAMensagemQueAindaEsperavaOBanco() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val registry = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { RegistryDb.Schema.create(it) }
        val file = File.createTempFile("papo-account", ".db").also { it.deleteOnExit() }
        val accounts = AccountManager(
            store = AccountStore(RegistryDb(registry), dispatcher),
            engine = FakeBackend().engine,
            prefs = Prefs(),
            dispatchers = AppDispatchers(dispatcher, dispatcher, dispatcher),
            scope = backgroundScope,
            // O banco da conta é um arquivo: sobrevive ao fechamento, como o do aparelho.
            openResources = {
                val driver = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}").also { if (file.length() == 0L) AccountDb.Schema.create(it) }
                AccountResources(driver, TestResources.inMemory(dispatcher).media)
            },
            deleteLocalData = {},
        ).also {
            it.load()
            it.setForeground(false) // o motor falso não fala WebSocket
        }
        val account = accounts.begin(accounts.probe("papo.test")).login("ana", "Senha@123").account
        runCurrent() // a fila lida do disco: só então ela passa a gravar
        val session = AppSession(accounts, KeyRing(ByteArray(32), JcaCrypto()), CallManager(null, backgroundScope), registry, backgroundScope)

        accounts.session(account.id)!!.chat.enqueue("c1", "oi", null, emptyList())
        session.close() // sem nenhum passo do relógio entre mandar e fechar

        val reopened = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}")
        val stored = OutboxStore.decode(AccountDb(reopened).metaQueries.get(OutboxStore.KEY).executeAsOneOrNull())
        assertEquals(listOf("oi" to PendingStatus.Queued), stored.map { it.content to it.status })
        reopened.close()
    }
}

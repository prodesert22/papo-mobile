package chat.papo.mobile

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import chat.papo.mobile.account.AccountManager
import chat.papo.mobile.account.AccountStore
import chat.papo.mobile.core.AppDispatchers
import chat.papo.mobile.core.crypto.KeyRing
import chat.papo.mobile.data.db.registry.RegistryDb
import chat.papo.mobile.platform.JcaCrypto
import chat.papo.mobile.security.AppPrefs
import chat.papo.mobile.voice.CallManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.isActive
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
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
}

package chat.papo.mobile

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import chat.papo.mobile.account.AccountStore
import chat.papo.mobile.data.db.registry.RegistryDb
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** O registro de contas gravado pela versão 1 do esquema abre na versão de agora sem perder nada. */
class RegistryMigrationTest {
    @Test
    fun registroDaVersao1GanhaAColunaDeSaidaComAsContasIntactas() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        // A tabela como a versão 1 (até o 0.14.0) a criava.
        driver.execute(
            null,
            """
            CREATE TABLE account (
                id TEXT NOT NULL PRIMARY KEY,
                base_url TEXT NOT NULL,
                user_id TEXT NOT NULL,
                username TEXT NOT NULL,
                nickname TEXT,
                server_name TEXT NOT NULL,
                server_icon BLOB,
                label TEXT,
                color INTEGER,
                position INTEGER NOT NULL,
                auth_cookie TEXT,
                session_expired INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                UNIQUE (base_url, user_id)
            )
            """.trimIndent(),
            0,
        )
        driver.execute(
            null,
            "INSERT INTO account (id, base_url, user_id, username, server_name, label, position, auth_cookie, session_expired, created_at) " +
                "VALUES ('a1', 'https://papo.test', 'id-ana', 'ana', 'Papo', 'Casa', 0, 'jwt', 0, 1), " +
                "('a2', 'https://papo.test', 'id-bia', 'bia', 'Papo', NULL, 1, NULL, 1, 2)",
            0,
        )

        assertEquals(3L, RegistryDb.Schema.version)
        RegistryDb.Schema.migrate(driver, 1, RegistryDb.Schema.version)

        val store = AccountStore(RegistryDb(driver), StandardTestDispatcher(testScheduler))
        val all = store.all()
        assertEquals(listOf("a1" to "jwt", "a2" to null), all.map { it.first.id to it.second })
        assertEquals("Casa", all[0].first.label)
        assertFalse(all.any { it.first.signedOut })
        assertTrue(all[1].first.sessionExpired)

        store.setSignedOut("a1")
        assertTrue(store.get("a1")!!.signedOut)

        // Versão 3: a tabela das configurações do app existe e começa vazia.
        val settings = RegistryDb(driver).settingQueries
        assertEquals(null, settings.get("ui.chat_background").executeAsOneOrNull())
        settings.put("ui.chat_background", "{}")
        assertEquals("{}", settings.get("ui.chat_background").executeAsOneOrNull())
    }
}

package chat.papo.mobile.platform

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlSchema
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import chat.papo.mobile.core.crypto.toHex
import chat.papo.mobile.data.db.DatabaseFactory
import co.touchlab.sqliter.DatabaseConnection
import co.touchlab.sqliter.DatabaseFileContext
import co.touchlab.sqliter.withStatement
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask

/**
 * Bancos SQLCipher em `Application Support/databases`. O app liga o SQLCipher no lugar do sqlite do sistema (o framework é
 * compilado com `linkSqlite = false`); o driver nativo do SQLDelight fala com quem estiver ligado.
 */
@OptIn(ExperimentalForeignApi::class)
class IosDatabaseFactory(
    /** A pasta dos bancos; os testes usam outra para não tocar na do app. */
    private val directory: String = defaultDirectory(),
) : DatabaseFactory {
    init {
        NSFileManager.defaultManager.createDirectoryAtPath(directory, withIntermediateDirectories = true, attributes = null, error = null)
    }

    override fun open(name: String, key: ByteArray, schema: SqlSchema<QueryResult.Value<Unit>>): SqlDriver {
        // `x'<hex>'` entrega a chave bruta ao SQLCipher, sem passar pelo PBKDF2 (a chave já vem de HKDF sobre a chave mestra),
        // como no Android. Vai pelo `onCreateConnection`, que roda logo depois de abrir o arquivo e antes de qualquer leitura: o
        // `encryptionConfig` do SQLiter poria a chave entre aspas, como senha.
        val pragma = "PRAGMA key = \"x'${key.toHex()}'\";"
        return NativeSqliteDriver(schema = schema, name = name, onConfiguration = { config ->
            config.copy(
                extendedConfig = config.extendedConfig.copy(basePath = directory),
                lifecycleConfig = config.lifecycleConfig.copy(onCreateConnection = { connection -> applyKey(connection, pragma) }),
            )
        })
    }

    /**
     * Abre [name] com [key], lê o esquema e fecha. Para o Swift, que só recebe uma exceção do Kotlin marcada com `@Throws`
     * (sem a marca, ela encerra o processo): confere que o SQLCipher está ligado e que a chave abre o banco.
     */
    @Throws(Exception::class)
    fun probe(name: String, key: ByteArray, schema: SqlSchema<QueryResult.Value<Unit>>) {
        val driver = open(name, key, schema)
        try {
            // O SQLiter só aceita consulta pelo `executeQuery`; o `execute` é para o que não devolve linhas.
            driver.executeQuery(null, "SELECT count(*) FROM sqlite_master", { cursor -> QueryResult.Value(cursor.next().value) }, 0)
        } finally {
            driver.close()
        }
    }

    override fun delete(name: String) {
        DatabaseFileContext.deleteDatabase(name, directory)
        // O que o SQLite deixa ao lado do banco (diário, WAL) sai junto.
        for (suffix in SIDE_FILES) NSFileManager.defaultManager.removeItemAtPath("$directory/$name$suffix", error = null)
    }

    override fun deleteAll() {
        val files = NSFileManager.defaultManager.contentsOfDirectoryAtPath(directory, error = null).orEmpty()
        for (file in files) NSFileManager.defaultManager.removeItemAtPath("$directory/$file", error = null)
    }

    companion object {
        private val SIDE_FILES = listOf("-journal", "-wal", "-shm")

        fun defaultDirectory(): String {
            val base = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).first() as String
            return "$base/databases"
        }

        /**
         * Aplica a chave e confere que quem a recebeu é o SQLCipher. Um sqlite comum ignora `PRAGMA key` em silêncio e gravaria
         * o banco em claro: sem `cipher_version`, a conexão fecha e a abertura falha (regra 8). Uma chave errada aparece já aqui,
         * na primeira leitura, e não no meio de uma migração.
         */
        internal fun applyKey(connection: DatabaseConnection, pragma: String) {
            connection.rawExecSql(pragma)
            val version = connection.withStatement("PRAGMA cipher_version;") {
                val cursor = query()
                if (cursor.next()) cursor.getString(0) else ""
            }
            check(version.isNotEmpty()) { "o SQLCipher não está ligado ao app: o banco ficaria em claro" }
            connection.withStatement("SELECT count(*) FROM sqlite_master;") {
                val cursor = query()
                cursor.next()
            }
        }
    }
}

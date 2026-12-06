package chat.papo.mobile

import app.cash.sqldelight.db.QueryResult
import chat.papo.mobile.core.crypto.toHex
import chat.papo.mobile.data.db.registry.RegistryDb
import chat.papo.mobile.platform.AesGcm
import chat.papo.mobile.platform.Bytes
import chat.papo.mobile.platform.IosCrypto
import chat.papo.mobile.platform.IosDatabaseFactory
import chat.papo.mobile.platform.IosPrefs
import platform.Foundation.NSData
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import platform.Foundation.NSUserDefaults
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** As peças do iOS escritas em Kotlin. O AES-GCM é do Swift e tem seus testes no app (iosApp/PapoTests). */
class IosPlatformTest {
    private val crypto = IosCrypto(NoAesGcm)
    private val suite = "papo.test.${NSUUID().UUIDString}"
    private val directory = "${NSTemporaryDirectory()}papo-test-${NSUUID().UUIDString}"

    @AfterTest
    fun cleanUp() {
        NSUserDefaults.standardUserDefaults.removePersistentDomainForName(suite)
        IosDatabaseFactory(directory).deleteAll()
    }

    @Test
    fun hmacMatchesRfc4231TestCase2() {
        val mac = crypto.hmacSha256("Jefe".encodeToByteArray(), "what do ya want for nothing?".encodeToByteArray())
        assertEquals("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843", mac.toHex())
    }

    @Test
    fun hmacAcceptsEmptyInput() {
        // RFC 4231 não tem este caso; o valor é o HMAC-SHA256 de chave e mensagem vazias.
        assertEquals("b613679a0814d9ec772f95d778c35fc5ff1697c493715653c6c712144292c5ad", crypto.hmacSha256(ByteArray(0), ByteArray(0)).toHex())
    }

    @Test
    fun randomBytesHaveTheSizeAskedAndDiffer() {
        val a = crypto.randomBytes(32)
        val b = crypto.randomBytes(32)
        assertEquals(32, a.size)
        assertFalse(a.contentEquals(b))
        assertEquals(0, crypto.randomBytes(0).size)
    }

    @Test
    fun bytesSurviveTheTripThroughNSData() {
        val bytes = ByteArray(300) { it.toByte() }
        assertContentEquals(bytes, Bytes.fromData(Bytes.toData(bytes)))
        assertEquals(0, Bytes.fromData(Bytes.toData(ByteArray(0))).size)
    }

    @Test
    fun prefsStoreAndRemoveStrings() {
        val prefs = IosPrefs(suite)
        assertNull(prefs.getString("k"))
        prefs.putString("k", "v")
        assertEquals("v", IosPrefs(suite).getString("k"))
        prefs.putString("k", null)
        assertNull(prefs.getString("k"))
    }

    @Test
    fun databaseRefusesSqliteWithoutSqlCipher() {
        // O binário dos testes liga o sqlite do sistema, que ignora `PRAGMA key`: abrir tem de falhar em vez de gravar em claro.
        val factory = IosDatabaseFactory(directory)
        val error = assertFailsWith<IllegalStateException> {
            val driver = factory.open("registry.db", ByteArray(32) { 7 }, RegistryDb.Schema)
            try {
                driver.executeQuery(null, "SELECT 1", { cursor -> QueryResult.Value(cursor.next().value) }, 0)
            } finally {
                driver.close()
            }
        }
        assertEquals("o SQLCipher não está ligado ao app: o banco ficaria em claro", error.message)
    }

    private object NoAesGcm : AesGcm {
        override fun seal(key: NSData, plaintext: NSData, additionalData: NSData): NSData? = null

        override fun open(key: NSData, sealed: NSData, additionalData: NSData): NSData? = null
    }
}

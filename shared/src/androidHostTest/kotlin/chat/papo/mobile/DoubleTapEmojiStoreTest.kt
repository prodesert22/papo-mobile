package chat.papo.mobile

import chat.papo.mobile.chat.DoubleTapEmojiStore
import chat.papo.mobile.chat.EmojiRef
import chat.papo.mobile.chat.EmojiRefCodec
import chat.papo.mobile.data.db.account.AccountDb
import chat.papo.mobile.data.db.account.MetaQueries
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

/** O emoji do toque duplo de uma conta, no banco dela. A leitura e as gravações correm em outra thread: espera-se por estado. */
class DoubleTapEmojiStoreTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun close() = scope.cancel()

    private val custom = EmojiRef.Custom("0b5f6a48-0000-4000-8000-000000000001")
    private val fire = EmojiRef.Unicode("🔥")

    private suspend fun DoubleTapEmojiStore.await(until: (EmojiRef?) -> Boolean): EmojiRef? = withTimeout(10.seconds) { emoji.first(until) }

    private suspend fun waitStored(meta: MetaQueries, value: String?) = withTimeout(10.seconds) {
        while (meta.get(DoubleTapEmojiStore.KEY).executeAsOneOrNull() != value) delay(10)
    }

    @Test
    fun oEmojiDaContaSobreviveAoReinicioEVoltaAoDoAppQuandoTirado() = runBlocking {
        val meta = AccountDb(TestResources.driver()).metaQueries
        val store = DoubleTapEmojiStore(meta, scope, Dispatchers.IO)
        assertNull(store.emoji.value)

        store.set(custom)
        waitStored(meta, EmojiRefCodec.encode(listOf(custom)))
        assertEquals(custom, DoubleTapEmojiStore(meta, scope, Dispatchers.IO).await { it != null })

        store.set(null)
        store.await { it == null }
        waitStored(meta, null)
    }

    @Test
    fun oEmojiDoServidorQueSumiuEEsquecidoEUmUnicodeFica() = runBlocking {
        val meta = AccountDb(TestResources.driver()).metaQueries
        val store = DoubleTapEmojiStore(meta, scope, Dispatchers.IO)
        store.set(custom)
        store.await { it == custom }

        store.keepCustom(setOf(custom.id))
        store.keepCustom(setOf("outro"))
        store.await { it == null }

        store.set(fire)
        store.keepCustom(emptySet())
        assertEquals(fire, store.await { it == fire })
        waitStored(meta, EmojiRefCodec.encode(listOf(fire)))
    }
}

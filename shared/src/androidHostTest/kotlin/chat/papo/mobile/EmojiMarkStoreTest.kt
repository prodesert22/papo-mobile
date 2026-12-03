package chat.papo.mobile

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import chat.papo.mobile.chat.EmojiMarkStore
import chat.papo.mobile.chat.EmojiMarks
import chat.papo.mobile.chat.EmojiRef
import chat.papo.mobile.chat.EmojiRefCodec
import chat.papo.mobile.data.db.account.AccountDb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

/** A leitura e as gravações correm em outra thread: cada teste espera por um estado, nunca por tempo. */
class EmojiMarkStoreTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun close() = scope.cancel()

    private val thumbs = EmojiRef.Unicode("👍")
    private val heart = EmojiRef.Unicode("❤️")
    private val custom = EmojiRef.Custom("0b5f6a48-0000-4000-8000-000000000001")

    private suspend fun EmojiMarkStore.await(until: (EmojiMarks) -> Boolean): EmojiMarks = withTimeout(10.seconds) { marks.first(until) }

    @Test
    fun favoritosEOcultosVaoParaOEstadoNaOrdemPedida() = runBlocking {
        val store = EmojiMarkStore(AccountDb(TestResources.driver()).metaQueries, scope, Dispatchers.IO)
        store.setFavorite(thumbs, true)
        store.setFavorite(custom, true)
        store.setFavorite(heart, true)
        store.setHidden(heart, true)
        store.setHidden(thumbs, true)
        store.setFavorite(custom, false)
        val marks = store.await { it.hidden.size == 2 && it.favorites.size == 2 }
        assertEquals(listOf(thumbs, heart), marks.favorites)
        assertEquals(listOf(heart, thumbs), marks.hidden)
    }

    @Test
    fun sobreviveAoReinicioDaConta() = runBlocking {
        val meta = AccountDb(TestResources.driver()).metaQueries
        val first = EmojiMarkStore(meta, scope, Dispatchers.IO)
        first.setFavorite(thumbs, true)
        first.setFavorite(custom, true)
        first.setHidden(heart, true)
        // A gravação é assíncrona: espera o banco ter os valores finais antes de reabrir.
        withTimeout(10.seconds) {
            while (meta.get(EmojiMarkStore.FAVORITES_KEY).executeAsOneOrNull() != EmojiRefCodec.encode(listOf(thumbs, custom)) ||
                meta.get(EmojiMarkStore.HIDDEN_KEY).executeAsOneOrNull() != EmojiRefCodec.encode(listOf(heart))
            ) {
                delay(10)
            }
        }
        val reopened = EmojiMarkStore(meta, scope, Dispatchers.IO)
        val marks = reopened.await { it.favorites.isNotEmpty() }
        assertEquals(listOf(thumbs, custom), marks.favorites)
        assertEquals(listOf(heart), marks.hidden)
    }

    @Test
    fun cadaContaTemAsSuas() = runBlocking {
        val a = EmojiMarkStore(AccountDb(TestResources.driver()).metaQueries, scope, Dispatchers.IO)
        val b = EmojiMarkStore(AccountDb(TestResources.driver()).metaQueries, scope, Dispatchers.IO)
        a.setFavorite(thumbs, true)
        a.setHidden(heart, true)
        a.await { it.favorites.isNotEmpty() && it.hidden.isNotEmpty() }
        // A fila da conta B já leu o banco vazio dela, e nada passa de uma conta para a outra.
        b.setFavorite(custom, true)
        assertEquals(EmojiMarks(favorites = listOf(custom)), b.await { it.favorites.isNotEmpty() })
    }

    @Test
    fun mudancasPedidasAntesDaLeituraEntramSobreOQueEstavaGravado() = runBlocking {
        val meta = AccountDb(TestResources.driver()).metaQueries
        meta.put(EmojiMarkStore.FAVORITES_KEY, EmojiRefCodec.encode(listOf(thumbs, heart)))
        meta.put(EmojiMarkStore.HIDDEN_KEY, EmojiRefCodec.encode(listOf(custom)))
        val store = EmojiMarkStore(meta, scope, Dispatchers.IO)
        // Nenhum destes pedidos espera a leitura: o que estava gravado não os desfaz nem os embaralha.
        store.setFavorite(thumbs, false)
        store.setFavorite(custom, true)
        store.setHidden(custom, false)
        // Só o estado depois do terceiro pedido tem as duas coisas: os dois primeiros ainda deixam o emoji oculto.
        val marks = store.await { it.favorites == listOf(heart, custom) && it.hidden.isEmpty() }
        assertEquals(listOf(heart, custom), marks.favorites)
    }

    @Test
    fun linhasIlegiveisERepetidasSaoIgnoradasNaLeitura() = runBlocking {
        val meta = AccountDb(TestResources.driver()).metaQueries
        meta.put(EmojiMarkStore.FAVORITES_KEY, "x:abc\nu:\nu:${"a".repeat(80)}\nu:👍\nu:👍\nc:id1")
        val store = EmojiMarkStore(meta, scope, Dispatchers.IO)
        assertEquals(listOf(thumbs, EmojiRef.Custom("id1")), store.await { it.favorites.isNotEmpty() }.favorites)
    }

    @Test
    fun listaVaziaApagaAChaveEmVezDeGuardarTexto() = runBlocking {
        val meta = AccountDb(TestResources.driver()).metaQueries
        val store = EmojiMarkStore(meta, scope, Dispatchers.IO)
        store.setFavorite(thumbs, true)
        store.setFavorite(thumbs, false)
        store.setHidden(heart, true)
        store.await { it.hidden.isNotEmpty() }
        withTimeout(10.seconds) { while (meta.get(EmojiMarkStore.HIDDEN_KEY).executeAsOneOrNull() == null) delay(10) }
        assertNull(meta.get(EmojiMarkStore.FAVORITES_KEY).executeAsOneOrNull())
    }

    @Test
    fun pedirOQueJaEstaFeitoNaoMudaNada() = runBlocking {
        val store = EmojiMarkStore(AccountDb(TestResources.driver()).metaQueries, scope, Dispatchers.IO)
        store.setFavorite(thumbs, false)
        store.setHidden(thumbs, false)
        store.setFavorite(thumbs, true)
        store.setFavorite(thumbs, true)
        assertEquals(EmojiMarks(favorites = listOf(thumbs)), store.await { it.favorites.isNotEmpty() })
    }

    @Test
    fun keepCustomEsqueceOsDoServidorQueSumiramEGrava() = runBlocking {
        val meta = AccountDb(TestResources.driver()).metaQueries
        val store = EmojiMarkStore(meta, scope, Dispatchers.IO)
        store.setFavorite(thumbs, true)
        store.setFavorite(custom, true)
        store.setHidden(custom, true)
        store.await { it.favorites.size == 2 && it.hidden.size == 1 }
        store.keepCustom(emptySet())
        val marks = store.await { it.hidden.isEmpty() }
        assertEquals(listOf(thumbs), marks.favorites)
        withTimeout(10.seconds) {
            while (meta.get(EmojiMarkStore.HIDDEN_KEY).executeAsOneOrNull() != null) delay(10)
        }
        assertEquals(EmojiRefCodec.encode(listOf(thumbs)), meta.get(EmojiMarkStore.FAVORITES_KEY).executeAsOne())
    }

    /** Um banco cujas gravações podem começar a falhar, como um disco cheio. */
    private class FailingWrites(private val inner: SqlDriver) : SqlDriver by inner {
        @Volatile var failing = false
        val failures = AtomicInteger(0)

        override fun execute(identifier: Int?, sql: String, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<Long> {
            if (failing) {
                failures.incrementAndGet()
                throw IllegalStateException("disco cheio")
            }
            return inner.execute(identifier, sql, parameters, binders)
        }
    }

    @Test
    fun falhaAoGravarNaoParaAsMarcasSeguintes() = runBlocking {
        val driver = FailingWrites(TestResources.driver())
        val store = EmojiMarkStore(AccountDb(driver).metaQueries, scope, Dispatchers.IO)
        store.setFavorite(thumbs, true)
        store.await { it.favorites.isNotEmpty() }
        driver.failing = true
        store.setFavorite(heart, true)
        store.setFavorite(custom, true)
        assertEquals(listOf(thumbs, heart, custom), store.await { it.favorites.size == 3 }.favorites)
        // A marca vale na tela antes da gravação; as duas gravações falham e nenhuma derruba a fila.
        withTimeout(10.seconds) { while (driver.failures.get() < 2) delay(10) }
    }

    @Test
    fun contaFechadaNaoAceitaMaisPedidosENemFalha() = runBlocking {
        val store = EmojiMarkStore(AccountDb(TestResources.driver()).metaQueries, scope, Dispatchers.IO)
        store.setFavorite(thumbs, true)
        store.await { it.favorites.isNotEmpty() }
        scope.cancel()
        scope.coroutineContext.job.children.toList().forEach { it.join() }
        // A fila já fechou: o pedido não tem para onde ir, e nada acontece nem é lançado.
        store.setFavorite(heart, true)
        assertEquals(listOf(thumbs), store.marks.value.favorites)
    }
}

package chat.papo.mobile

import chat.papo.mobile.account.ChatBackgroundStore
import chat.papo.mobile.data.db.account.AccountDb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** O fundo das conversas de uma conta: guardado no banco cifrado dela, lido de volta, escurecimento limitado e remoção. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatBackgroundStoreTest {
    private val image = byteArrayOf(1, 2, 3, 4, 5)

    private fun TestScope.store(meta: chat.papo.mobile.data.db.account.MetaQueries): ChatBackgroundStore {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return ChatBackgroundStore(meta, CoroutineScope(dispatcher), dispatcher)
    }

    @Test
    fun guardaELeDeVoltaNaProximaSessao() = runTest {
        val meta = AccountDb(TestResources.driver()).metaQueries
        val first = store(meta)
        advanceUntilIdle()
        assertTrue(first.loaded.value)
        assertNull(first.state.value)

        first.setImage(image)
        first.setDim(0.3f)
        advanceUntilIdle()

        val next = store(meta)
        advanceUntilIdle()
        val read = next.state.value!!
        assertContentEquals(image, read.image)
        assertEquals(0.3f, read.dim)
    }

    @Test
    fun escurecimentoFicaNoLimiteETrocarAImagemOMantem() = runTest {
        val meta = AccountDb(TestResources.driver()).metaQueries
        val s = store(meta)
        advanceUntilIdle()
        s.setDim(0.4f) // sem imagem não muda nada
        assertNull(s.state.value)
        s.setImage(image)
        assertEquals(ChatBackgroundStore.DEFAULT_DIM, s.state.value!!.dim)
        s.setDim(2f)
        assertEquals(ChatBackgroundStore.MAX_DIM, s.state.value!!.dim)
        val version = s.state.value!!.version
        s.setImage(byteArrayOf(9))
        assertEquals(ChatBackgroundStore.MAX_DIM, s.state.value!!.dim)
        assertTrue(s.state.value!!.version != version)
    }

    @Test
    fun removerApagaALinha() = runTest {
        val meta = AccountDb(TestResources.driver()).metaQueries
        val s = store(meta)
        advanceUntilIdle()
        s.setImage(image)
        advanceUntilIdle()
        s.setImage(null)
        advanceUntilIdle()
        assertNull(meta.get(ChatBackgroundStore.KEY).executeAsOneOrNull())
        val next = store(meta)
        advanceUntilIdle()
        assertNull(next.state.value)
    }

    @Test
    fun linhaIlegivelValeComoSemFundo() = runTest {
        val meta = AccountDb(TestResources.driver()).metaQueries
        meta.put(ChatBackgroundStore.KEY, "{não é json")
        val s = store(meta)
        advanceUntilIdle()
        assertTrue(s.loaded.value)
        assertNull(s.state.value)
        assertFalse(ChatBackgroundStore.decode("{\"image\":\"%%%\"}") != null)
    }
}

package chat.papo.mobile

import chat.papo.mobile.media.LocalThumbnails
import chat.papo.mobile.media.MediaCache
import chat.papo.mobile.media.attachmentLocalThumbKey
import chat.papo.mobile.platform.JcaCrypto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** As miniaturas que o app gera para as imagens grandes sem miniatura do servidor: no cache cifrado da conta, uma vez só. */
class LocalThumbnailsTest {
    private val crypto = JcaCrypto()
    private val id = "7a2e2c1b-2222-4222-8222-222222222222"
    private val original = ByteArray(1000) { it.toByte() }

    private fun test(block: suspend (MediaCache, LocalThumbnails, CoroutineScope) -> Unit) = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val media = MediaCache(TestResources.tempDir(), crypto.randomBytes(32), crypto, Dispatchers.IO)
        try {
            block(media, LocalThumbnails(media, scope), scope)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun geraGuardaNoCacheCifradoEAvisa() = test { media, thumbnails, _ ->
        assertNull(thumbnails.get(id))
        thumbnails.generate(id, original) { source -> source.copyOf(10) }
        TestResources.waitUntil { thumbnails.made.value == 1 }

        assertContentEquals(original.copyOf(10), thumbnails.get(id))
        // Fica com a mídia das mensagens, que a retenção apaga com elas, e fica no disco: a próxima abertura do app a encontra.
        assertTrue(attachmentLocalThumbKey(id).startsWith("msg/"))
        media.clearMemory()
        assertContentEquals(original.copyOf(10), thumbnails.get(id))
    }

    @Test
    fun naoGeraDeNovoOQueJaExiste() = test { _, thumbnails, _ ->
        val calls = AtomicInteger()
        thumbnails.generate(id, original) { calls.incrementAndGet(); it.copyOf(10) }
        TestResources.waitUntil { thumbnails.made.value == 1 }
        thumbnails.generate(id, original) { calls.incrementAndGet(); it.copyOf(20) }
        thumbnails.generate("outro", original) { calls.incrementAndGet(); it.copyOf(30) }
        TestResources.waitUntil { thumbnails.made.value == 2 }

        assertEquals(2, calls.get())
        assertEquals(10, thumbnails.get(id)?.size)
    }

    @Test
    fun imagemQueNaoSeLeOuFalhaFicaSemMiniatura() = test { _, thumbnails, _ ->
        val calls = AtomicInteger()
        thumbnails.generate(id, original) { calls.incrementAndGet(); null }
        thumbnails.generate("outro", original) { calls.incrementAndGet(); error("decodificador quebrou") }
        TestResources.waitUntil { calls.get() == 2 }
        // Uma geração depois delas mostra que as duas acabaram sem gravar nada nem derrubar o escopo.
        thumbnails.generate("terceiro", original) { it.copyOf(5) }
        TestResources.waitUntil { thumbnails.made.value == 1 }

        assertNull(thumbnails.get(id))
        assertNull(thumbnails.get("outro"))
    }

    @Test
    fun fecharASessaoCancelaAGeracao() = test { _, thumbnails, scope ->
        val started = AtomicInteger()
        thumbnails.generate(id, original) {
            started.incrementAndGet()
            kotlinx.coroutines.awaitCancellation()
        }
        TestResources.waitUntil { started.get() == 1 }
        scope.cancel()
        TestResources.waitUntil { !scope.coroutineContext[kotlinx.coroutines.Job]!!.isActive }

        assertNull(thumbnails.get(id))
        assertEquals(0, thumbnails.made.value)
    }
}

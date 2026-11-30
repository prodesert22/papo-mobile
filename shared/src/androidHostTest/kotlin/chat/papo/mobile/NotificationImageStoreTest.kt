package chat.papo.mobile

import chat.papo.mobile.chat.MAX_NOTIFICATION_IMAGE_BYTES
import chat.papo.mobile.platform.NotificationImageStore
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** O depósito em memória de que o provedor lê as miniaturas das notificações: aberto e fechado, limites, troca e saída. */
class NotificationImageStoreTest {
    private val released = ArrayList<String>()
    private val photo = byteArrayOf(1, 2, 3, 4)

    private fun store(maxImages: Int = 12, maxBytes: Int = 8 * 1024 * 1024) =
        NotificationImageStore(maxImages, maxBytes, released = { released += it }).also { it.open() }

    @Test
    fun comODepositoFechadoNadaSeGuardaENadaSeServe() {
        val store = NotificationImageStore(released = { released += it })

        assertFalse(store.isServing())
        assertNull(store.put("c", "m1", "image/jpeg", photo))
    }

    @Test
    fun guardaEServeAImagemPeloToken() {
        val store = store()

        val token = assertNotNull(store.put("c", "m1", "image/jpeg", photo))

        assertTrue(NotificationImageStore.isToken(token))
        assertEquals(32, token.length)
        val image = assertNotNull(store.imageOf(token))
        assertEquals("image/jpeg", image.mimeType)
        assertContentEquals(photo, image.bytes)
        assertNull(store.imageOf("0".repeat(32)))
    }

    @Test
    fun soTemFormaDeTokenOQueOStoreGera() {
        assertFalse(NotificationImageStore.isToken(""))
        assertFalse(NotificationImageStore.isToken("../../x"))
        assertFalse(NotificationImageStore.isToken("a".repeat(31)))
        assertFalse(NotificationImageStore.isToken("A".repeat(32)))
        assertTrue(NotificationImageStore.isToken("0123456789abcdef".repeat(2)))
    }

    @Test
    fun aMesmaLinhaComOsMesmosBytesMantemOToken() {
        val store = store()
        val first = store.put("c", "m1", "image/jpeg", photo)

        assertEquals(first, store.put("c", "m1", "image/jpeg", photo.copyOf()))
        assertTrue(released.isEmpty())
    }

    @Test
    fun aMesmaLinhaComOutrosBytesTrocaOTokenESoltaOAntigo() {
        val store = store()
        val first = assertNotNull(store.put("c", "m1", "image/jpeg", photo))

        val second = assertNotNull(store.put("c", "m1", "image/png", byteArrayOf(9, 9)))

        assertNotEquals(first, second)
        assertNull(store.imageOf(first))
        assertEquals("image/png", store.imageOf(second)?.mimeType)
        assertEquals(listOf(first), released)
    }

    @Test
    fun linhasIguaisDeNotificacoesDiferentesNaoSeConfundem() {
        val store = store()

        val a = assertNotNull(store.put("conta-a", "m1", "image/jpeg", photo))
        val b = assertNotNull(store.put("conta-b", "m1", "image/jpeg", photo))

        assertNotEquals(a, b)
        assertNotNull(store.imageOf(a))
        assertNotNull(store.imageOf(b))
    }

    @Test
    fun recusaVazioEImagemMaiorQueOTeto() {
        val store = store()

        assertNull(store.put("c", "m1", "image/jpeg", ByteArray(0)))
        assertNull(store.put("c", "m2", "image/jpeg", ByteArray(MAX_NOTIFICATION_IMAGE_BYTES + 1)))
        assertNotNull(store.put("c", "m3", "image/jpeg", ByteArray(MAX_NOTIFICATION_IMAGE_BYTES)))
        assertNull(store(maxBytes = 3).put("c", "m4", "image/jpeg", photo), "maior que o total que cabe")
    }

    @Test
    fun passandoDaQuantidadeSaiAMaisAntiga() {
        val store = store(maxImages = 2)
        val first = assertNotNull(store.put("c", "m1", "image/jpeg", photo))
        val second = assertNotNull(store.put("c", "m2", "image/jpeg", photo))

        val third = assertNotNull(store.put("c", "m3", "image/jpeg", photo))

        assertNull(store.imageOf(first))
        assertNotNull(store.imageOf(second))
        assertNotNull(store.imageOf(third))
        assertEquals(listOf(first), released)
    }

    @Test
    fun passandoDoTotalDeBytesSaemAsMaisAntigasAteCaber() {
        val store = store(maxBytes = 10)
        val first = assertNotNull(store.put("c", "m1", "image/jpeg", ByteArray(4) { 1 }))
        val second = assertNotNull(store.put("c", "m2", "image/jpeg", ByteArray(4) { 2 }))

        val third = assertNotNull(store.put("c", "m3", "image/jpeg", ByteArray(4) { 3 }))

        assertNull(store.imageOf(first))
        assertNotNull(store.imageOf(second))
        assertNotNull(store.imageOf(third))
    }

    @Test
    fun retainSoltaAsImagensDaNotificacaoQueNaoSaoDasLinhasMostradas() {
        val store = store()
        val m1 = assertNotNull(store.put("c", "m1", "image/jpeg", photo))
        val m2 = assertNotNull(store.put("c", "m2", "image/jpeg", photo))
        val outra = assertNotNull(store.put("outra", "m1", "image/jpeg", photo))

        store.retain("c", listOf("m2"))

        assertNull(store.imageOf(m1))
        assertNotNull(store.imageOf(m2))
        assertNotNull(store.imageOf(outra), "a de outra notificação fica")
        assertEquals(listOf(m1), released)
    }

    @Test
    fun retainSemLinhasEDropTiramTudoDaNotificacao() {
        val store = store()
        val a = assertNotNull(store.put("c", "m1", "image/jpeg", photo))
        val b = assertNotNull(store.put("c", "m2", "image/jpeg", photo))
        val outra = assertNotNull(store.put("outra", "m1", "image/jpeg", photo))

        store.retain("c", emptyList())
        assertNull(store.imageOf(a))
        assertNull(store.imageOf(b))

        store.drop("outra")
        assertNull(store.imageOf(outra))
        assertEquals(setOf(a, b, outra), released.toSet())
        store.drop("nenhuma")
    }

    @Test
    fun dropPrefixTiraAsNotificacoesDeUmaContaSo() {
        val store = store()
        val a1 = assertNotNull(store.put("papo.conta-a/c:1", "m1", "image/jpeg", photo))
        val a2 = assertNotNull(store.put("papo.conta-a/c:2", "m1", "image/jpeg", photo))
        val b = assertNotNull(store.put("papo.conta-b/c:1", "m1", "image/jpeg", photo))

        store.dropPrefix("papo.conta-a/")

        assertNull(store.imageOf(a1))
        assertNull(store.imageOf(a2))
        assertNotNull(store.imageOf(b))
    }

    @Test
    fun fecharEsqueceTudoEParaDeServirEAbrirDeNovoNaoTrazDeVolta() {
        val store = store()
        val token = assertNotNull(store.put("c", "m1", "image/jpeg", photo))

        store.close()

        assertFalse(store.isServing())
        assertNull(store.imageOf(token))
        assertNull(store.put("c", "m2", "image/jpeg", photo))
        assertEquals(listOf(token), released)

        store.open()
        assertTrue(store.isServing())
        assertNull(store.imageOf(token), "o que o app bloqueado esqueceu não volta ao desbloquear")
        assertNotNull(store.put("c", "m2", "image/jpeg", photo))
    }
}

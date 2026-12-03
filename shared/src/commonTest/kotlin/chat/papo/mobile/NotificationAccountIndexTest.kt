package chat.papo.mobile

import chat.papo.mobile.chat.AvatarShrinker
import chat.papo.mobile.chat.IndexedAccountInput
import chat.papo.mobile.chat.NotificationAccountIndex
import chat.papo.mobile.chat.NotificationCacheStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal val CACHE_TEXTS = testTexts(replyFailed = "Não enviada")

/** O arquivo do índice na memória: guarda o que lhe gravam e conta o que lhe fazem. */
internal class FakeCacheStore : NotificationCacheStore {
    var content: ByteArray? = null
    var reads = 0
    var writes = 0
    var deletes = 0
    var readFailure: Exception? = null
    var writeFailure: Exception? = null

    override suspend fun read(): ByteArray? {
        reads++
        readFailure?.let { throw it }
        return content
    }

    override suspend fun write(content: ByteArray) {
        writeFailure?.let { throw it }
        this.content = content.copyOf()
        writes++
    }

    override fun delete() {
        content = null
        deletes++
    }
}

/** Reduz do jeito que o teste mandar; sem mandar, devolve a própria imagem. */
internal class FakeShrinker : AvatarShrinker {
    var calls = 0
    var behavior: (ByteArray) -> ByteArray? = { it }

    override suspend fun shrink(image: ByteArray): ByteArray? {
        calls++
        return behavior(image)
    }
}

/**
 * O índice das contas para as notificações: só servidor, id, `@usuário` e ícone por conta; a busca por servidor e usuário (regra
 * 4), a privacidade, o apagamento e o arquivo de antes (com nomes e fotos), que é apagado.
 */
class NotificationAccountIndexTest {
    private val contaA = "a1111111-1111-4111-8111-111111111111"
    private val contaB = "b2222222-2222-4222-8222-222222222222"
    private val eu = "0b6f1c1a-4444-4444-8444-444444444441"
    private val papo = "https://papo.exemplo.org"
    private val outro = "https://outro.exemplo.org"
    private val icone = byteArrayOf(1, 1, 1)

    private val store = FakeCacheStore()
    private val shrinker = FakeShrinker()
    private var allowed = true

    private fun index(store: NotificationCacheStore = this.store) = NotificationAccountIndex(store, shrinker, Dispatchers.Unconfined, { allowed })

    private fun conta(id: String = contaA, server: String = papo, userId: String = eu, username: String = "eu", icon: ByteArray? = icone) =
        IndexedAccountInput(id, server, userId, username, icon)

    @Test
    fun guardaEAchaPorServidorEUsuario() = runTest {
        val index = index()
        index.sync(listOf(conta()))
        val found = assertNotNull(index.find(papo, eu))
        assertEquals(contaA, found.accountId)
        assertEquals("eu", found.account.username)
        assertContentEquals(icone, found.account.icon?.bytes)
        assertFalse(found.multipleAccounts)
        assertNull(index.find(papo, contaB))
    }

    @Test
    fun persisteEntreInstancias() = runTest {
        index().sync(listOf(conta()))
        val reaberto = index()
        assertEquals(contaA, reaberto.find(papo, eu)?.accountId)
    }

    @Test
    fun mesmoIdEmDoisServidoresSaoContasDiferentes() = runTest {
        val index = index()
        index.sync(listOf(conta(contaA, papo), conta(contaB, outro)))
        assertEquals(contaA, index.find(papo, eu)?.accountId)
        assertEquals(contaB, index.find(outro, eu)?.accountId)
        assertTrue(index.find(papo, eu)!!.multipleAccounts)
        assertNull(index.find("https://terceiro.exemplo.org", eu))
    }

    @Test
    fun syncTrocaAListaInteira() = runTest {
        val index = index()
        index.sync(listOf(conta(contaA, papo), conta(contaB, outro)))
        index.sync(listOf(conta(contaB, outro)))
        assertNull(index.find(papo, eu))
        assertEquals(setOf(contaB), index.snapshot().keys)
    }

    @Test
    fun contaInvalidaOuServidorNaoNormalizadoFicaDeFora() = runTest {
        val index = index()
        index.sync(
            listOf(
                conta(id = "../x"),
                conta(id = contaB, userId = "a/b"),
                conta(id = contaB, server = "HTTPS://Papo.exemplo.org/"),
                conta(id = contaB, server = "ftp://papo.exemplo.org"),
            ),
        )
        assertTrue(index.snapshot().isEmpty())
    }

    @Test
    fun iconeReduzidoUmaVezSo() = runTest {
        shrinker.behavior = { byteArrayOf(9) }
        val index = index()
        index.sync(listOf(conta()))
        index.sync(listOf(conta()))
        assertEquals(1, shrinker.calls)
        assertContentEquals(byteArrayOf(9), index.find(papo, eu)?.account?.icon?.bytes)
        assertEquals(1, store.writes)
    }

    @Test
    fun iconeGrandeDemaisNaoEGuardado() = runTest {
        shrinker.behavior = { ByteArray(NotificationAccountIndex.MAX_IMAGE_BYTES + 1) }
        val index = index()
        index.sync(listOf(conta()))
        assertNull(index.find(papo, eu)?.account?.icon)
        assertNotNull(index.find(papo, eu))
    }

    @Test
    fun iconeTiradoSaiDoIndice() = runTest {
        val index = index()
        index.sync(listOf(conta()))
        index.sync(listOf(conta(icon = null)))
        assertNull(index.find(papo, eu)?.account?.icon)
    }

    @Test
    fun esqueceAConta() = runTest {
        val index = index()
        index.sync(listOf(conta(contaA, papo), conta(contaB, outro)))
        index.forgetAccount(contaA)
        assertNull(index.find(papo, eu))
        assertEquals(contaB, index().find(outro, eu)?.accountId)
        index.forgetAccount(contaB)
        assertNull(store.content)
    }

    @Test
    fun esquecerComArquivoQueNaoAbreApagaTudo() = runTest {
        index().sync(listOf(conta()))
        store.readFailure = IllegalStateException("trancado")
        index().forgetAccount(contaA)
        assertNull(store.content)
    }

    @Test
    fun wipeEWipeNowApagam() = runTest {
        val index = index()
        index.sync(listOf(conta()))
        index.wipe()
        assertNull(store.content)
        assertNull(index.find(papo, eu))
        index.sync(listOf(conta()))
        index.wipeNow()
        assertNull(store.content)
        assertNull(index.find(papo, eu))
    }

    @Test
    fun semPermissaoNaoEncheNemLe() = runTest {
        val index = index()
        allowed = false
        index.sync(listOf(conta()))
        assertNull(store.content)
        allowed = true
        index.sync(listOf(conta()))
        allowed = false
        assertNull(index.find(papo, eu))
        assertFalse(index.knowsServer(papo))
    }

    @Test
    fun sabeQuaisServidoresConhece() = runTest {
        val index = index()
        index.sync(listOf(conta(server = "http://10.0.2.2:8080")))
        assertTrue(index.knowsServer("http://10.0.2.2:8080"))
        assertFalse(index.knowsServer("http://10.0.2.3:8080"))
    }

    @Test
    fun arquivoQueNaoAbreDaNuloSemApagar() = runTest {
        index().sync(listOf(conta()))
        store.readFailure = IllegalStateException("trancado")
        assertNull(index().find(papo, eu))
        assertNotNull(store.content)
    }

    @Test
    fun arquivoDaVersaoAntigaEApagado() = runTest {
        store.content = """{"version":1,"accounts":{"$contaA":{"server":{"name":"Servidor","username":"eu"},"conversations":{},"authors":{}}}}"""
            .encodeToByteArray()
        assertNull(index().find(papo, eu))
        assertNull(store.content)
        assertEquals(1, store.deletes)
    }

    @Test
    fun arquivoSemNomes() = runTest {
        index().sync(listOf(conta(username = "eu")))
        val json = store.content!!.decodeToString()
        assertTrue(papo in json && eu in json && "\"eu\"" in json)
        for (proibido in listOf("\"name\"", "conversations", "authors", "displayName", "pushName")) {
            assertFalse(proibido in json, "o arquivo não deveria ter $proibido: $json")
        }
    }

    @Test
    fun gravacaoQueFalhaTentaDeNovo() = runTest {
        val index = index()
        store.writeFailure = IllegalStateException("disco cheio")
        index.sync(listOf(conta()))
        assertEquals(contaA, index.find(papo, eu)?.accountId)
        store.writeFailure = null
        index.sync(listOf(conta()))
        assertEquals(1, store.writes)
    }
}

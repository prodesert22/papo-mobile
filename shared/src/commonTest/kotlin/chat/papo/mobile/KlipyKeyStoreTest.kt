package chat.papo.mobile

import chat.papo.mobile.account.SettingRows
import chat.papo.mobile.chat.KlipyClient
import chat.papo.mobile.chat.KlipyKeyCheck
import chat.papo.mobile.chat.KlipyKeySave
import chat.papo.mobile.chat.KlipyKeyStore
import chat.papo.mobile.chat.KlipyKind
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A chave da KLIPY da própria pessoa: a conferência com a KLIPY, o que é guardado, o que vale e quando sai da memória. */
class KlipyKeyStoreTest {
    private val buildKey = "BuildKey_1"
    private val ownKey = "Own-Key_2"
    private val page = """{"result":true,"data":{"data":[],"has_next":false}}"""

    /** A KLIPY falsa: [status] responde a cada pedido e [requests] guarda o caminho de cada um (a chave está nele). */
    private class Api(var status: HttpStatusCode = HttpStatusCode.OK, var body: String) {
        val requests = mutableListOf<HttpRequestData>()
        var offline = false
        val engine = MockEngine { request ->
            requests += request
            if (offline) error("sem rede")
            respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
        }
    }

    private class Rows : SettingRows {
        val map = HashMap<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) {
            map[key] = value
        }
        override fun remove(key: String) {
            map.remove(key)
        }
    }

    private fun TestScope.store(rows: SettingRows, client: KlipyClient): KlipyKeyStore {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return KlipyKeyStore(rows, client, CoroutineScope(dispatcher), dispatcher)
    }

    private fun Api.lastKey(): String = requests.last().url.encodedPath.split('/').filter { it.isNotEmpty() }[2]

    @Test
    fun aConferenciaSeparaChaveAceitaRecusadaESemResposta() = runTest {
        val api = Api(body = page)
        val client = KlipyClient(api.engine, "")
        assertEquals(KlipyKeyCheck.Valid, client.check(ownKey))
        assertEquals(ownKey, api.lastKey())
        api.status = HttpStatusCode.Unauthorized
        assertEquals(KlipyKeyCheck.Invalid, client.check(ownKey))
        api.status = HttpStatusCode.TooManyRequests
        assertEquals(KlipyKeyCheck.Unreachable, client.check(ownKey))
        // Um 404 (caminho que mudou) não é recusa da chave.
        api.status = HttpStatusCode.NotFound
        assertEquals(KlipyKeyCheck.Unreachable, client.check(ownKey))
        // 200 com `result: false` é recusa; 200 que não se lê, não dá para saber.
        api.status = HttpStatusCode.OK
        api.body = """{"result":false,"errors":{"message":["chave"]}}"""
        assertEquals(KlipyKeyCheck.Invalid, client.check(ownKey))
        api.body = "<html>"
        assertEquals(KlipyKeyCheck.Unreachable, client.check(ownKey))
        api.body = page
        api.offline = true
        assertEquals(KlipyKeyCheck.Unreachable, client.check(ownKey))
        // Fora do formato não vai à rede.
        val before = api.requests.size
        assertEquals(KlipyKeyCheck.Invalid, client.check("chave com espaço"))
        assertEquals(before, api.requests.size)
        client.close()
    }

    @Test
    fun salvaSoAChaveQueAKlipyAceitaEElaValeNoLugarDaDaCompilacao() = runTest {
        val api = Api(body = page)
        val client = KlipyClient(api.engine, buildKey)
        val rows = Rows()
        val store = store(rows, client)
        advanceUntilIdle()
        assertFalse(store.own.value)

        assertEquals(KlipyKeySave.Malformed, store.save("não é chave"))
        api.status = HttpStatusCode.Forbidden
        assertEquals(KlipyKeySave.Refused, store.save(ownKey))
        assertNull(rows.map[KlipyKeyStore.KEY])
        api.status = HttpStatusCode.OK
        client.page(KlipyKind.Gifs, "", 1, "pt")
        assertEquals(buildKey, api.lastKey())

        assertEquals(KlipyKeySave.Saved, store.save("  $ownKey "))
        assertEquals(ownKey, rows.map[KlipyKeyStore.KEY])
        assertTrue(store.own.value)
        client.page(KlipyKind.Gifs, "", 1, "pt")
        assertEquals(ownKey, api.lastKey())

        store.remove()
        assertNull(rows.map[KlipyKeyStore.KEY])
        assertFalse(store.own.value)
        client.page(KlipyKind.Gifs, "", 1, "pt")
        assertEquals(buildKey, api.lastKey())
        client.close()
    }

    @Test
    fun semChaveNaCompilacaoAChaveGuardadaLigaAsAbasAteASessaoFechar() = runTest {
        val api = Api(body = page)
        val client = KlipyClient(api.engine, "")
        assertFalse(client.available.value)
        val rows = Rows().apply { map[KlipyKeyStore.KEY] = ownKey }
        val store = store(rows, client)
        advanceUntilIdle()
        assertTrue(store.own.value)
        assertTrue(client.available.value)

        // O app bloqueou: a chave sai da memória, e a guardada fica para o próximo desbloqueio.
        store.close()
        assertFalse(client.available.value)
        assertEquals(ownKey, rows.map[KlipyKeyStore.KEY])
        client.close()
    }

    @Test
    fun removerDuranteALeituraInicialNaoTrazAChaveDeVolta() = runTest {
        val api = Api(body = page)
        val client = KlipyClient(api.engine, buildKey)
        val rows = Rows().apply { map[KlipyKeyStore.KEY] = ownKey }
        val store = store(rows, client)
        // A leitura inicial ainda não rodou; a remoção vem antes dela terminar.
        store.remove()
        advanceUntilIdle()
        assertFalse(store.own.value)
        assertNull(rows.map[KlipyKeyStore.KEY])
        client.page(KlipyKind.Gifs, "", 1, "pt")
        assertEquals(buildKey, api.lastKey())
        client.close()
    }

    @Test
    fun bloquearTiraAChaveEDesbloquearTrazDeVolta() = runTest {
        val api = Api(body = page)
        val client = KlipyClient(api.engine, "")
        val rows = Rows().apply { map[KlipyKeyStore.KEY] = ownKey }
        val store = store(rows, client)
        advanceUntilIdle()
        assertTrue(client.available.value)

        store.forget()
        assertFalse(client.available.value)
        assertEquals(ownKey, rows.map[KlipyKeyStore.KEY])

        store.reload()
        advanceUntilIdle()
        assertTrue(client.available.value)
        client.page(KlipyKind.Gifs, "", 1, "pt")
        assertEquals(ownKey, api.lastKey())
        client.close()
    }
}

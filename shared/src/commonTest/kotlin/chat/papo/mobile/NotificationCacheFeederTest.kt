package chat.papo.mobile

import chat.papo.mobile.chat.Channel
import chat.papo.mobile.chat.ChannelType
import chat.papo.mobile.chat.ConversationKind
import chat.papo.mobile.chat.Dm
import chat.papo.mobile.chat.NotificationAccountInfo
import chat.papo.mobile.chat.NotificationAvatar
import chat.papo.mobile.chat.NotificationCacheFeeder
import chat.papo.mobile.chat.NotificationCacheUpdate
import chat.papo.mobile.chat.NotificationMemory
import chat.papo.mobile.chat.User
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/** O que a entrega ao cache recebeu, na ordem. */
internal class RecordingMemory : NotificationMemory {
    val updates = ArrayList<Pair<String, NotificationCacheUpdate>>()
    val forgotten = ArrayList<String>()
    var failure: Exception? = null

    override suspend fun update(accountId: String, update: NotificationCacheUpdate) {
        failure?.let { throw it }
        updates += accountId to update
    }

    override suspend fun forgetAccount(accountId: String) {
        forgotten += accountId
    }
}

/**
 * O que a sessão deixa no cache das notificações sozinha: só depois de as listas pararem de mudar, só com o que há na memória
 * (canais lidos, conversas diretas, as pessoas mais recentes e a imagem que o cache de mídia já tinha), por conta, e sem derrubar
 * a conta se o cache falha.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NotificationCacheFeederTest {
    private val info = NotificationAccountInfo("CYBER DIVERGENTES", NotificationAvatar(byteArrayOf(1)), "eu", multipleAccounts = false)
    private val memory = RecordingMemory()
    private val channels = MutableStateFlow<List<Channel>>(emptyList())
    private val dms = MutableStateFlow<List<Dm>>(emptyList())
    private val users = MutableStateFlow<Map<String, User>>(emptyMap())
    private val avatars = HashMap<String, ByteArray>()
    private val peeked = ArrayList<String>()

    private fun channel(id: String, name: String) = Channel(id, name, ChannelType.Text, 0, null, null, null, null, null, null, null, null)

    private fun dm(id: String, user: String, at: String? = null) = Dm(id, user, null, null, at, 0)

    private fun user(id: String, username: String = "nome-$id", nickname: String? = null, version: Long = 0) =
        User(id, username, nickname, null, null, banned = false, roleColor = null, avatarVersion = version)

    private fun TestScope.feeder() = NotificationCacheFeeder(
        accountId = "conta-a",
        info = { info },
        memory = memory,
        channels = channels,
        dms = dms,
        users = users,
        peekAvatar = { user -> peeked += user.id; avatars[user.id] },
        scope = backgroundScope,
    ).also { it.start() }

    private suspend fun TestScope.settle() {
        advanceTimeBy(NotificationCacheFeeder.SETTLE + 1.milliseconds)
        runCurrent()
    }

    @Test
    fun semCanalNemConversaNadaEEscrito() = runTest {
        feeder()

        settle()

        assertEquals(0, memory.updates.size)
    }

    @Test
    fun depoisDeAsListasPararemEscreveOServidorOsCanaisEAsConversasDiretas() = runTest {
        feeder()
        channels.value = listOf(channel("c1", "geral"), channel("c2", "avisos"))
        dms.value = listOf(dm("d1", "u1"))
        users.value = mapOf("u1" to user("u1", "bia", "Bia Souza"))

        settle()

        assertEquals(1, memory.updates.size)
        val (account, update) = memory.updates.single()
        assertEquals("conta-a", account)
        assertEquals("CYBER DIVERGENTES", update.server?.name)
        assertEquals("eu", update.server?.username)
        assertContentEquals(byteArrayOf(1), update.server?.icon)
        assertTrue(update.replaceConversations)
        assertEquals(listOf("d1", "c1", "c2"), update.conversations.keys.toList())
        assertEquals(ConversationKind.Dm, update.conversations.getValue("d1").kind)
        assertEquals("Bia Souza", update.conversations.getValue("d1").name)
        assertEquals("u1", update.conversations.getValue("d1").peerId)
        assertEquals(ConversationKind.Channel, update.conversations.getValue("c2").kind)
        assertEquals("avisos", update.conversations.getValue("c2").name)
        assertNull(update.conversations.getValue("c2").peerId)
    }

    @Test
    fun mudancasDentroDoTempoViramUmaEscritaSoComOQueSobrou() = runTest {
        feeder()
        channels.value = listOf(channel("c1", "geral"))
        advanceTimeBy(NotificationCacheFeeder.SETTLE - 1.milliseconds)
        channels.value = listOf(channel("c1", "geral"), channel("c2", "avisos"))

        settle()

        assertEquals(1, memory.updates.size)
        assertEquals(listOf("c1", "c2"), memory.updates.single().second.conversations.keys.toList())
    }

    @Test
    fun conversaDiretaDePessoaQueAContaNaoConheceNaoEntra() = runTest {
        feeder()
        channels.value = listOf(channel("c1", "geral"))
        dms.value = listOf(dm("d1", "desconhecida"))

        settle()

        assertEquals(listOf("c1"), memory.updates.single().second.conversations.keys.toList())
        assertEquals(emptyList(), memory.updates.single().second.authors)
    }

    @Test
    fun soAsPessoasDasConversasDiretasMaisRecentesLevamAImagemEOCacheDeMidiaSoELido() = runTest {
        val total = NotificationCacheFeeder.PEERS + 3
        feeder()
        dms.value = (0 until total).map { dm("d$it", "u$it", at = "2027-01-${(it + 1).toString().padStart(2, '0')}T00:00:00Z") }
        users.value = (0 until total).associate { "u$it" to user("u$it", "nome$it") }
        avatars["u${total - 1}"] = byteArrayOf(9)

        settle()

        val update = memory.updates.single().second
        assertEquals(total, update.conversations.size)
        assertEquals(NotificationCacheFeeder.PEERS, update.authors.size)
        val newest = update.authors.first()
        assertEquals("u:u${total - 1}", newest.key)
        assertEquals("nome${total - 1}", newest.pushName)
        assertContentEquals(byteArrayOf(9), newest.image)
        assertNull(update.authors.last().image)
        assertTrue("u0" !in peeked && "u1" !in peeked && "u2" !in peeked)
    }

    @Test
    fun oNomeDeExibicaoEONomeDeUsuarioDaPessoaVaoComoNomeDeExibicaoEDoTitulo() = runTest {
        feeder()
        dms.value = listOf(dm("d1", "u1"))
        users.value = mapOf("u1" to user("u1", "bia", nickname = "Bia Souza"))

        settle()

        val author = memory.updates.single().second.authors.single()
        assertEquals("bia", author.pushName)
        assertEquals("Bia Souza", author.displayName)
    }

    @Test
    fun falhaDoCacheNaoParaOAcompanhamentoENemVaiParaForaDele() = runTest {
        feeder()
        channels.value = listOf(channel("c1", "geral"))
        memory.failure = IllegalStateException("disco cheio")
        settle()
        assertEquals(0, memory.updates.size)

        memory.failure = null
        channels.value = listOf(channel("c1", "geral"), channel("c2", "avisos"))
        settle()

        assertEquals(1, memory.updates.size)
    }

    @Test
    fun cancelamentoDoCacheNaoEEngolido() = runTest {
        feeder()
        channels.value = listOf(channel("c1", "geral"))
        memory.failure = CancellationException("cancelado")

        settle()

        assertEquals(0, memory.updates.size)
        memory.failure = null
        channels.value = listOf(channel("c1", "geral"), channel("c2", "avisos"))
        settle()
        // O escopo da conta foi cancelado junto: o acompanhamento acabou, como deve acontecer quando a conta fecha.
        assertEquals(0, memory.updates.size)
    }
}

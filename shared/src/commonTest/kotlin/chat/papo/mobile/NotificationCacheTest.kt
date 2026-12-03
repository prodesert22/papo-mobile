package chat.papo.mobile

import chat.papo.mobile.chat.AvatarShrinker
import chat.papo.mobile.chat.CachedAuthorInput
import chat.papo.mobile.chat.CachedConversationInput
import chat.papo.mobile.chat.CachedServerInput
import chat.papo.mobile.chat.ConversationKind
import chat.papo.mobile.chat.NotificationAvatar
import chat.papo.mobile.chat.NotificationCache
import chat.papo.mobile.chat.NotificationCacheStore
import chat.papo.mobile.chat.NotificationCacheUpdate
import chat.papo.mobile.chat.NotificationIcon
import chat.papo.mobile.chat.PushNotification
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal val CACHE_TEXTS = testTexts(replyFailed = "Não enviada")

/** O arquivo do cache na memória: guarda o que lhe gravam e conta o que lhe fazem. */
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
 * O cache das notificações: o que guarda por tipo (canal, conversa direta, webhook), a busca pelo canal e pelo nome do título do
 * push, o isolamento das contas (regra 4), os limites, a privacidade, o apagamento e o arquivo ilegível ou que não abre.
 */
class NotificationCacheTest {
    private val canal = "7a2e2c1b-2222-4222-8222-222222222222"
    private val outroCanal = "8b3f3d2c-3333-4333-8333-333333333333"
    private val conversa = "9c4a4e3d-4444-4444-8444-444444444444"
    private val ana = "0b6f1c1a-4444-4444-8444-444444444441"
    private val bia = "9c1d2e3f-5555-4555-8555-555555555552"
    private val servidor = byteArrayOf(1, 1, 1)
    private val fotoDaAna = byteArrayOf(2, 2, 2)
    private val fotoDaBia = byteArrayOf(3, 3, 3)

    private val store = FakeCacheStore()
    private val shrinker = FakeShrinker()
    private var allowed = true
    private var now = 1_800_000_000_000L

    private fun cache(store: NotificationCacheStore = this.store) = NotificationCache(store, shrinker, Dispatchers.Unconfined, { allowed }, { now })

    private fun server(name: String = "CYBER DIVERGENTES", username: String = "eu", icon: ByteArray? = servidor) = CachedServerInput(name, username, icon)

    private fun channel(name: String = "geral") = CachedConversationInput(ConversationKind.Channel, name, null)

    private fun user(id: String, pushName: String, displayName: String, image: ByteArray? = null) = CachedAuthorInput("u:$id", pushName, displayName, image)

    private fun push(channel: String = canal, title: String = "ana", body: String = "ana: oi") =
        PushNotification(channel, "5b1d9e7c-3333-4333-8333-333333333333", title, body, sentAtMillis = 1_800_000_050_000L)

    private suspend fun NotificationCache.fill(account: String = "conta-a", channel: String = canal) = update(
        account,
        NotificationCacheUpdate(
            server = server(),
            conversations = mapOf(channel to channel()),
            authors = listOf(user(ana, "ana", "Ana Souza", fotoDaAna)),
        ),
    )

    // O que se guarda por tipo

    @Test
    fun canalGuardaOServidorONomeEOTipoEAcha() = runTest {
        val cache = cache()
        cache.fill()

        val found = assertNotNull(cache.lookup(canal, "ana"))

        assertEquals("conta-a", found.accountId)
        assertEquals("CYBER DIVERGENTES", found.server.name)
        assertEquals("eu", found.server.username)
        assertContentEquals(servidor, found.server.icon?.bytes)
        assertEquals(ConversationKind.Channel, found.conversation.kind)
        assertEquals("geral", found.conversation.name)
        assertNull(found.conversation.peerId)
        assertFalse(found.multipleAccounts)
    }

    @Test
    fun conversaDiretaGuardaAPessoaDoOutroLadoEOAutorSaiPelaChaveMesmoComOutroNomeNoTitulo() = runTest {
        val cache = cache()
        cache.update(
            "conta-a",
            NotificationCacheUpdate(
                server = server(),
                conversations = mapOf(conversa to CachedConversationInput(ConversationKind.Dm, "Bia", bia)),
                authors = listOf(user(bia, "bia", "Bia", fotoDaBia)),
            ),
        )

        // A pessoa trocou o nome de usuário depois: o título do push traz o novo, mas a conversa direta é dela.
        val found = assertNotNull(cache.lookup(conversa, "bia-nova"))

        assertEquals(ConversationKind.Dm, found.conversation.kind)
        assertEquals(bia, found.conversation.peerId)
        assertEquals("u:$bia", found.authorKey)
        assertEquals("Bia", found.author?.displayName)
        assertContentEquals(fotoDaBia, found.peer?.image?.bytes)
    }

    @Test
    fun conversaDiretaSemAPessoaNoCacheAindaAchaAConversaSemAutor() = runTest {
        val cache = cache()
        cache.update("conta-a", NotificationCacheUpdate(server = server(), conversations = mapOf(conversa to CachedConversationInput(ConversationKind.Dm, "Bia", bia))))

        val found = assertNotNull(cache.lookup(conversa, "bia"))

        assertNull(found.author)
        assertNull(found.peer)
    }

    @Test
    fun webhookGuardaONomeQueOPushMostraENaoSeConfundeComUsuario() = runTest {
        val cache = cache()
        cache.fill()
        cache.update("conta-a", NotificationCacheUpdate(authors = listOf(CachedAuthorInput("w:wh-1/Robô do deploy", "Robô do deploy", "Robô do deploy", fotoDaBia))))

        val found = assertNotNull(cache.lookup(canal, "Robô do deploy"))

        assertEquals("w:wh-1/Robô do deploy", found.authorKey)
        assertContentEquals(fotoDaBia, found.author?.image?.bytes)
        assertEquals("u:$ana", assertNotNull(cache.lookup(canal, "ana")).authorKey)
    }

    @Test
    fun oAutorSaiPeloNomeDoTituloDoPushECadaUmTemOSeuNomeEFoto() = runTest {
        val cache = cache()
        cache.fill()
        cache.update("conta-a", NotificationCacheUpdate(authors = listOf(user(bia, "bia", "Bia", fotoDaBia))))

        val daAna = assertNotNull(cache.lookup(canal, "ana"))
        val daBia = assertNotNull(cache.lookup(canal, "bia"))

        assertEquals("Ana Souza", daAna.author?.displayName)
        assertContentEquals(fotoDaAna, daAna.author?.image?.bytes)
        assertEquals("Bia", daBia.author?.displayName)
        assertContentEquals(fotoDaBia, daBia.author?.image?.bytes)
    }

    @Test
    fun tituloSemAutorNoCacheAchaAConversaSemAutor() = runTest {
        val cache = cache()
        cache.fill()

        val found = assertNotNull(cache.lookup(canal, "desconhecido"))

        assertNull(found.author)
        assertNull(found.authorKey)
    }

    @Test
    fun aMesmaPessoaDaPontePorWebhooksDeCanaisDiferentesEAchadaPeloCanalDoPush() = runTest {
        // A ponte do Discord cria um webhook por pessoa em cada canal, todos com o nome dela.
        val cache = cache()
        cache.update(
            "conta-a",
            NotificationCacheUpdate(
                server = server(),
                conversations = mapOf(canal to channel(), outroCanal to channel("outro")),
                authors = listOf(
                    CachedAuthorInput("w:wh-1/ProDesert22", "ProDesert22", "ProDesert22", fotoDaAna, canal),
                    CachedAuthorInput("w:wh-2/ProDesert22", "ProDesert22", "ProDesert22", fotoDaBia, outroCanal),
                ),
            ),
        )

        assertEquals("w:wh-1/ProDesert22", assertNotNull(cache.lookup(canal, "ProDesert22")).authorKey)
        assertEquals("w:wh-2/ProDesert22", assertNotNull(cache.lookup(outroCanal, "ProDesert22")).authorKey)
    }

    @Test
    fun webhooksDeMesmoNomeSemCanalGuardadoUsamOVistoPorUltimoComFoto() = runTest {
        // Um arquivo de antes do canal: as entradas não dizem onde o webhook escreveu.
        val cache = cache()
        cache.fill()
        cache.update("conta-a", NotificationCacheUpdate(authors = listOf(CachedAuthorInput("w:wh-1/Pro", "Pro", "Pro", fotoDaAna))))
        now += 1_000
        cache.update("conta-a", NotificationCacheUpdate(authors = listOf(CachedAuthorInput("w:wh-2/Pro", "Pro", "Pro", null))))
        now += 1_000
        cache.update("conta-a", NotificationCacheUpdate(authors = listOf(CachedAuthorInput("w:wh-3/Pro", "Pro", "Pro", fotoDaBia))))

        val found = assertNotNull(cache.lookup(canal, "Pro"))

        assertEquals("w:wh-3/Pro", found.authorKey)
        assertNotNull(found.author?.image)
    }

    @Test
    fun oCanalSoFicaGuardadoNumWebhook() = runTest {
        val cache = cache()
        cache.update(
            "conta-a",
            NotificationCacheUpdate(
                server = server(),
                conversations = mapOf(canal to channel()),
                authors = listOf(CachedAuthorInput("u:$ana", "ana", "Ana", null, canal), CachedAuthorInput("w:wh-1/Pro", "Pro", "Pro", null, canal)),
            ),
        )

        val authors = cache.snapshot().getValue("conta-a").authors
        assertNull(authors.getValue("u:$ana").channelId)
        assertEquals(canal, authors.getValue("w:wh-1/Pro").channelId)
    }

    @Test
    fun usuarioEWebhookComOMesmoNomeNaoSaoEscolhidosPeloNome() = runTest {
        val cache = cache()
        cache.fill()
        cache.update("conta-a", NotificationCacheUpdate(authors = listOf(CachedAuthorInput("w:wh-1/ana", "ana", "ana", fotoDaBia))))

        val found = assertNotNull(cache.lookup(canal, "ana"))

        assertNull(found.author)
        assertNull(found.authorKey)
    }

    @Test
    fun usuarioQueTomaOMesmoNomeDeOutroQueTrocouTiraOAntigo() = runTest {
        val cache = cache()
        cache.fill()

        cache.update("conta-a", NotificationCacheUpdate(authors = listOf(user(bia, "ana", "Bia", fotoDaBia))))

        assertEquals("u:$bia", assertNotNull(cache.lookup(canal, "ana")).authorKey)
        assertEquals(setOf("u:$bia"), cache.snapshot().getValue("conta-a").authors.keys)
    }

    @Test
    fun autorSemNomeDeExibicaoOuSemNomeNoPushNaoEntra() = runTest {
        val cache = cache()
        cache.fill()

        cache.update("conta-a", NotificationCacheUpdate(authors = listOf(user(bia, "  ", "Bia"), user("bia-2", "bia2", "\u0007"))))

        assertEquals(setOf("u:$ana"), cache.snapshot().getValue("conta-a").authors.keys)
    }

    @Test
    fun idsForaDoFormatoDoServidorNaoEntram() = runTest {
        val cache = cache()

        cache.update(
            "conta-a",
            NotificationCacheUpdate(
                server = server(),
                conversations = mapOf("../x" to channel(), canal to channel()),
                authors = listOf(
                    CachedAuthorInput("u:../x", "x", "X", null),
                    CachedAuthorInput("w:../x/y", "y", "Y", null),
                    CachedAuthorInput("a:1", "z", "Z", null),
                    CachedAuthorInput("w:wh-1", "sem barra", "Sem barra", null),
                    CachedAuthorInput("w:wh-1/" + "n".repeat(300), "longo", "Longo", null),
                    user(ana, "ana", "Ana"),
                ),
            ),
        )

        val account = cache.snapshot().getValue("conta-a")
        assertEquals(setOf(canal), account.conversations.keys)
        assertEquals(setOf("u:$ana"), account.authors.keys)
    }

    @Test
    fun conversaDiretaSemPessoaDeIdValidoNaoEntra() = runTest {
        val cache = cache()

        cache.update("conta-a", NotificationCacheUpdate(server = server(), conversations = mapOf(conversa to CachedConversationInput(ConversationKind.Dm, "Bia", "../x"))))

        assertTrue(cache.snapshot().getValue("conta-a").conversations.isEmpty())
    }

    @Test
    fun servidorSemNomeNaoSubstituiOQueJaSeSabe() = runTest {
        val cache = cache()
        cache.fill()

        cache.update("conta-a", NotificationCacheUpdate(server = server(name = "\u0007")))

        assertEquals("CYBER DIVERGENTES", assertNotNull(cache.lookup(canal, "ana")).server.name)
    }

    // As imagens

    @Test
    fun aImagemGuardadaEAReduzidaEMantemOSeloDaOriginal() = runTest {
        shrinker.behavior = { it.copyOf(2) }
        val cache = cache()
        cache.fill()

        val image = assertNotNull(cache.lookup(canal, "ana")?.author?.image)

        assertContentEquals(byteArrayOf(2, 2), image.bytes)
    }

    @Test
    fun imagemGrandeDemaisOuIlegivelNaoEGuardadaEOAutorEntraSemFoto() = runTest {
        val cache = cache()
        shrinker.behavior = { ByteArray(NotificationCache.MAX_IMAGE_BYTES + 1) }
        cache.update("conta-a", NotificationCacheUpdate(authors = listOf(user(ana, "ana", "Ana", fotoDaAna))))
        shrinker.behavior = { null }
        cache.update("conta-a", NotificationCacheUpdate(authors = listOf(user(bia, "bia", "Bia", fotoDaBia))))
        cache.update("conta-a", NotificationCacheUpdate(server = server(), conversations = mapOf(canal to channel())))

        assertNull(assertNotNull(cache.lookup(canal, "ana")).author?.image)
        assertEquals("Bia", assertNotNull(cache.lookup(canal, "bia")).author?.displayName)
        assertNull(cache.lookup(canal, "bia")?.author?.image)
    }

    @Test
    fun aMesmaImagemNaoEReduzidaNemGravadaDeNovo() = runTest {
        val cache = cache()
        cache.fill()
        val writes = store.writes
        val calls = shrinker.calls

        cache.fill()

        assertEquals(calls, shrinker.calls)
        assertEquals(writes, store.writes)
    }

    @Test
    fun imagemNovaDoMesmoAutorSubstituiAAntigaEImagemAusenteMantemAQueJaTinha() = runTest {
        val cache = cache()
        cache.fill()

        cache.update("conta-a", NotificationCacheUpdate(authors = listOf(user(ana, "ana", "Ana Souza", null))))
        assertContentEquals(fotoDaAna, cache.lookup(canal, "ana")?.author?.image?.bytes)

        cache.update("conta-a", NotificationCacheUpdate(authors = listOf(user(ana, "ana", "Ana Souza", fotoDaBia))))
        assertContentEquals(fotoDaBia, cache.lookup(canal, "ana")?.author?.image?.bytes)
    }

    // Quando grava

    @Test
    fun entregarDeNovoOMesmoNaoGravaAteQueOVistoPorUltimoPrecisarSerRenovado() = runTest {
        val cache = cache()
        cache.fill()
        val writes = store.writes

        now += NotificationCache.TOUCH_AFTER_MILLIS - 1
        cache.fill()
        assertEquals(writes, store.writes)

        now += 1
        cache.fill()
        assertEquals(writes + 1, store.writes)
    }

    @Test
    fun mudancaGravaNaHoraEUmaEntregaSemNadaNaoGravaNada() = runTest {
        val cache = cache()

        cache.update("conta-a", NotificationCacheUpdate())
        assertEquals(0, store.writes)

        cache.fill()
        assertEquals(1, store.writes)
        cache.update("conta-a", NotificationCacheUpdate(conversations = mapOf(outroCanal to channel("avisos"))))
        assertEquals(2, store.writes)
    }

    @Test
    fun conversasDeUmaListaCompletaTrocamAsAnterioresESemListaSoSeJuntam() = runTest {
        val cache = cache()
        cache.fill()
        cache.update("conta-a", NotificationCacheUpdate(conversations = mapOf(outroCanal to channel("avisos"))))
        assertEquals(setOf(canal, outroCanal), cache.snapshot().getValue("conta-a").conversations.keys)

        cache.update("conta-a", NotificationCacheUpdate(conversations = mapOf(conversa to channel("novo")), replaceConversations = true))

        assertEquals(setOf(conversa), cache.snapshot().getValue("conta-a").conversations.keys)
    }

    // Os limites

    @Test
    fun passandoDoLimiteDeAutoresSaemOsVistosHaMaisTempo() = runTest {
        val cache = cache()
        cache.fill()
        for (index in 0 until NotificationCache.MAX_AUTHORS + 2) {
            now += 1000
            cache.update("conta-a", NotificationCacheUpdate(authors = listOf(user("a$index", "nome$index", "Nome $index"))))
        }

        val authors = cache.snapshot().getValue("conta-a").authors

        assertEquals(NotificationCache.MAX_AUTHORS, authors.size)
        assertFalse("u:$ana" in authors)
        assertFalse("u:a0" in authors)
        assertFalse("u:a1" in authors)
        assertTrue("u:a2" in authors)
        assertTrue("u:a${NotificationCache.MAX_AUTHORS + 1}" in authors)
    }

    @Test
    fun passandoDoLimiteDeConversasSaemAsMaisAntigas() = runTest {
        val cache = cache()
        val ids = (0 until NotificationCache.MAX_CONVERSATIONS + 2).map { "c$it" }

        for (id in ids) cache.update("conta-a", NotificationCacheUpdate(conversations = mapOf(id to channel("canal $id"))))

        val kept = cache.snapshot().getValue("conta-a").conversations.keys
        assertEquals(NotificationCache.MAX_CONVERSATIONS, kept.size)
        assertFalse("c0" in kept)
        assertTrue(ids.last() in kept)
    }

    @Test
    fun listaCompletaMaiorQueOLimiteFicaComAsPrimeiras() = runTest {
        val cache = cache()
        val ids = (0 until NotificationCache.MAX_CONVERSATIONS + 5).map { "c$it" }

        cache.update("conta-a", NotificationCacheUpdate(conversations = ids.associateWith { channel("canal $it") }, replaceConversations = true))

        val kept = cache.snapshot().getValue("conta-a").conversations.keys
        assertEquals(ids.take(NotificationCache.MAX_CONVERSATIONS).toSet(), kept)
    }

    @Test
    fun passandoDoTotalDeImagensSaemOsAutoresVistosHaMaisTempoDeQualquerConta() = runTest {
        val cache = cache()
        val accounts = listOf("conta-a", "conta-b", "conta-c")
        for (account in accounts) {
            now += 1000
            val authors = (0 until NotificationCache.MAX_AUTHORS).map { index ->
                user("$account-$index", "$account$index", "Nome $index", ByteArray(NotificationCache.MAX_IMAGE_BYTES) { (index + 1).toByte() })
            }
            cache.update(account, NotificationCacheUpdate(server = server(), conversations = mapOf(canal to channel()), authors = authors))
        }

        val all = cache.snapshot()
        val bytes = all.values.sumOf { account ->
            (account.server?.icon?.bytes?.size ?: 0) + account.authors.values.sumOf { it.image?.bytes?.size ?: 0 }
        }

        assertTrue(bytes <= NotificationCache.MAX_TOTAL_IMAGE_BYTES, "imagens: $bytes")
        assertTrue(all.getValue("conta-a").authors.size < NotificationCache.MAX_AUTHORS)
        assertEquals(NotificationCache.MAX_AUTHORS, all.getValue("conta-c").authors.size)
    }

    // As contas (regra 4)

    @Test
    fun omesmoIdDeCanalEmDuasContasNaoAchaNenhumaDelas() = runTest {
        val cache = cache()
        cache.fill("conta-a")
        cache.fill("conta-b")

        assertNull(cache.lookup(canal, "ana"))
    }

    @Test
    fun cadaContaAchaOQueELaSabeEOAutorDeUmaNaoVaiParaOutra() = runTest {
        val cache = cache()
        cache.fill("conta-a", canal)
        cache.update(
            "conta-b",
            NotificationCacheUpdate(
                server = server(name = "OUTRO SERVIDOR", username = "ela"),
                conversations = mapOf(outroCanal to channel("avisos")),
                authors = listOf(user(bia, "bia", "Bia")),
            ),
        )

        val daA = assertNotNull(cache.lookup(canal, "bia"))
        val daB = assertNotNull(cache.lookup(outroCanal, "ana"))

        assertEquals("conta-a", daA.accountId)
        assertNull(daA.author)
        assertEquals("conta-b", daB.accountId)
        assertEquals("OUTRO SERVIDOR", daB.server.name)
        assertNull(daB.author)
        assertTrue(daA.multipleAccounts)
        assertTrue(daB.multipleAccounts)
    }

    @Test
    fun contaQueSaiuEsquecidaSoELaEAUltimaApagaOArquivo() = runTest {
        val cache = cache()
        cache.fill("conta-a", canal)
        cache.fill("conta-b", outroCanal)

        cache.forgetAccount("conta-a")

        assertNull(cache.lookup(canal, "ana"))
        assertNotNull(cache.lookup(outroCanal, "ana"))
        assertFalse(assertNotNull(cache.lookup(outroCanal, "ana")).multipleAccounts)
        assertNotNull(store.content)

        cache.forgetAccount("conta-b")

        assertNull(store.content)
        assertNull(cache.lookup(outroCanal, "ana"))
    }

    @Test
    fun esquecerUmaContaQueNaoEstaNoCacheNaoMudaNada() = runTest {
        val cache = cache()
        cache.fill("conta-a")
        val writes = store.writes

        cache.forgetAccount("conta-z")

        assertEquals(writes, store.writes)
        assertNotNull(cache.lookup(canal, "ana"))
    }

    @Test
    fun esquecerUmaContaSemPoderLerOArquivoApagaOArquivoTodo() = runTest {
        cache().fill()
        val locked = cache()
        store.readFailure = IllegalStateException("trancado")

        locked.forgetAccount("conta-a")

        assertNull(store.content)
    }

    @Test
    fun esquecerUmaContaRelancaOCancelamento() = runTest {
        cache().fill()
        store.readFailure = CancellationException("cancelado")

        assertFailsWith<CancellationException> { cache().forgetAccount("conta-a") }

        assertNotNull(store.content)
    }

    // A privacidade e o apagamento

    @Test
    fun comOConteudoEscondidoNadaEntraENadaSai() = runTest {
        val cache = cache()
        cache.fill()
        val writes = store.writes

        allowed = false
        cache.update("conta-b", NotificationCacheUpdate(server = server(), conversations = mapOf(outroCanal to channel())))

        assertEquals(writes, store.writes)
        assertNull(cache.lookup(canal, "ana"))
        assertNull(cache.detailOf(push(), CACHE_TEXTS))
        allowed = true
        assertNull(cache.lookup(outroCanal, "ana"))
        assertNotNull(cache.lookup(canal, "ana"))
    }

    @Test
    fun esconderOConteudoApagaTudoOQueEstavaGuardado() = runTest {
        val cache = cache()
        cache.fill()

        cache.wipe()

        assertNull(store.content)
        assertNull(cache.lookup(canal, "ana"))
        assertNull(cache().lookup(canal, "ana"))
    }

    @Test
    fun apagarOsDadosLocaisLimpaAMemoriaEOArquivoJa() = runTest {
        val cache = cache()
        cache.fill()

        cache.wipeNow()

        assertNull(store.content)
        assertNull(cache.lookup(canal, "ana"))
    }

    // O arquivo

    @Test
    fun oQueFoiGravadoSeLeDeNovoPorOutraInstanciaComAsImagens() = runTest {
        cache().fill()

        val found = assertNotNull(cache().lookup(canal, "ana"))

        assertEquals("Ana Souza", found.author?.displayName)
        assertContentEquals(fotoDaAna, found.author?.image?.bytes)
        assertContentEquals(servidor, found.server.icon?.bytes)
    }

    @Test
    fun arquivoIlegivelOuDeOutraVersaoValeComoVazioEESubstituido() = runTest {
        store.content = "isto não é json".encodeToByteArray()
        assertNull(cache().lookup(canal, "ana"))
        assertNull(store.content)

        store.content = """{"version":9,"accounts":{}}""".encodeToByteArray()
        val cache = cache()
        cache.fill()

        assertEquals(2, store.deletes)
        assertNotNull(cache().lookup(canal, "ana"))
    }

    @Test
    fun arquivoQueNaoSeLePorqueOAparelhoEstaTrancadoNaoESobrescrito() = runTest {
        cache().fill()
        val saved = assertNotNull(store.content).copyOf()
        val locked = cache()
        store.readFailure = IllegalStateException("trancado")

        assertFailsWith<IllegalStateException> { locked.update("conta-b", NotificationCacheUpdate(server = server(), conversations = mapOf(outroCanal to channel()))) }
        assertNull(locked.detailOf(push(), CACHE_TEXTS))

        assertContentEquals(saved, store.content)
        store.readFailure = null
        assertNotNull(locked.lookup(canal, "ana"))
        assertEquals(0, store.deletes)
    }

    @Test
    fun gravacaoQueFalhaDeixaOCacheNaMemoriaETentaDeNovoNaProximaEntrega() = runTest {
        val cache = cache()
        store.writeFailure = IllegalStateException("disco cheio")

        cache.fill()

        assertNull(store.content)
        assertNotNull(cache.lookup(canal, "ana"))

        store.writeFailure = null
        cache.update("conta-a", NotificationCacheUpdate())

        assertNotNull(store.content)
        assertNotNull(cache().lookup(canal, "ana"))
    }

    @Test
    fun gravacaoCancelada() = runTest {
        val cache = cache()
        store.writeFailure = CancellationException("cancelado")

        assertFailsWith<CancellationException> { cache.fill() }

        store.writeFailure = null
        cache.update("conta-a", NotificationCacheUpdate())
        assertNotNull(store.content)
    }

    @Test
    fun oArquivoNaoTemTextoDeMensagemNemOQueNaoFoiEntregue() = runTest {
        val cache = cache()
        cache.fill()

        cache.detailOf(push(body = "ana: segredo-da-mensagem"), CACHE_TEXTS)

        val file = assertNotNull(store.content).decodeToString()
        assertFalse("segredo-da-mensagem" in file)
        assertFalse("5b1d9e7c-3333-4333-8333-333333333333" in file)
        assertTrue("Ana Souza" in file)
    }

    // O push refeito

    @Test
    fun noCanalOTituloEServidorECanalOIconeGrandeOServidorEALinhaTemONomeEAFotoDeQuemEscreveu() = runTest {
        val cache = cache()
        cache.fill()

        val detail = assertNotNull(cache.detailOf(push(), CACHE_TEXTS))

        assertEquals(ConversationKind.Channel, detail.kind)
        assertEquals("CYBER DIVERGENTES #geral", detail.heading)
        assertNull(detail.subText)
        assertEquals(NotificationIcon.Image(NotificationAvatar(servidor)), detail.largeIcon)
        assertEquals("Ana Souza", detail.line.author)
        assertEquals("oi", detail.line.text)
        assertEquals("u:$ana", detail.line.authorKey)
        assertEquals(NotificationAvatar(fotoDaAna), detail.line.avatar)
        assertEquals("Você", detail.selfName)
        assertEquals(1_800_000_050_000L, detail.line.at?.toEpochMilliseconds())
    }

    @Test
    fun comMaisDeUmaContaOUsuarioDaContaEntraNoTextoPequeno() = runTest {
        val cache = cache()
        cache.fill("conta-a", canal)
        cache.fill("conta-b", outroCanal)

        val detail = assertNotNull(cache.detailOf(push(), CACHE_TEXTS))

        assertEquals("@eu", detail.subText)
    }

    @Test
    fun naConversaDiretaOTituloEAPessoaOTextoPequenoOServidorEOIconeGrandeAFotoDela() = runTest {
        val cache = cache()
        cache.update(
            "conta-a",
            NotificationCacheUpdate(
                server = server(),
                conversations = mapOf(conversa to CachedConversationInput(ConversationKind.Dm, "Bia", bia)),
                authors = listOf(user(bia, "bia", "Bia", fotoDaBia)),
            ),
        )

        val detail = assertNotNull(cache.detailOf(push(conversa, "bia", "bia: oi"), CACHE_TEXTS))

        assertEquals(ConversationKind.Dm, detail.kind)
        assertEquals("CYBER DIVERGENTES", detail.heading)
        assertNull(detail.subText)
        assertEquals(NotificationIcon.Image(NotificationAvatar(fotoDaBia)), detail.largeIcon)
        assertEquals("Bia", detail.line.author)
        assertEquals("u:$bia", detail.line.authorKey)
    }

    @Test
    fun naConversaDiretaSemAFotoDaPessoaOIconeSaoAsIniciaisEOAutorOQueAConversaSabe() = runTest {
        val cache = cache()
        cache.update("conta-a", NotificationCacheUpdate(server = server(), conversations = mapOf(conversa to CachedConversationInput(ConversationKind.Dm, "Bia", bia))))

        val detail = assertNotNull(cache.detailOf(push(conversa, "bia", "bia: oi"), CACHE_TEXTS))

        assertEquals(NotificationIcon.Initials("Bia", bia), detail.largeIcon)
        assertEquals("Bia", detail.line.author)
        assertEquals("u:$bia", detail.line.authorKey)
        assertNull(detail.line.avatar)
    }

    @Test
    fun noCanalSemOAutorNoCacheOAutorEONomeDoTituloSemFotoEOIconeNaoMuda() = runTest {
        val cache = cache()
        cache.fill()

        val detail = assertNotNull(cache.detailOf(push(title = "carlos", body = "carlos: oi"), CACHE_TEXTS))

        assertEquals("carlos", detail.line.author)
        assertNull(detail.line.authorKey)
        assertNull(detail.line.avatar)
        assertEquals("CYBER DIVERGENTES #geral", detail.heading)
    }

    @Test
    fun semOServidorOuSemAConversaOPushFicaComoChegou() = runTest {
        val cache = cache()
        cache.update("conta-a", NotificationCacheUpdate(conversations = mapOf(canal to channel()), authors = listOf(user(ana, "ana", "Ana"))))

        assertNull(cache.detailOf(push(), CACHE_TEXTS))
        assertNull(cache.detailOf(push(outroCanal), CACHE_TEXTS))
    }

    @Test
    fun pushSemTextoDizQueVeioAlgoSemTexto() = runTest {
        val cache = cache()
        cache.fill()

        val semTexto = assertNotNull(cache.detailOf(push(body = ""), CACHE_TEXTS))
        val soOAutor = assertNotNull(cache.detailOf(push(body = "ana: "), CACHE_TEXTS))

        assertEquals("Enviou um anexo ou embed", semTexto.line.text)
        assertEquals("Enviou um anexo ou embed", soOAutor.line.text)
    }

    @Test
    fun falhaAoLerOArquivoDeixaOPushComoChegouECancelamentoSobe() = runTest {
        val cache = cache()
        cache.fill()
        val other = cache()
        store.readFailure = IllegalStateException("trancado")
        assertNull(other.detailOf(push(), CACHE_TEXTS))

        store.readFailure = CancellationException("cancelado")
        assertFailsWith<CancellationException> { other.detailOf(push(), CACHE_TEXTS) }
    }
}

package chat.papo.mobile

import chat.papo.mobile.chat.NotificationAction
import chat.papo.mobile.chat.NotificationOpen
import chat.papo.mobile.chat.NotificationTarget
import chat.papo.mobile.chat.PushNotification
import chat.papo.mobile.chat.PushPlacement
import chat.papo.mobile.chat.RecentPushes
import chat.papo.mobile.chat.PushText
import chat.papo.mobile.chat.carryPushLines
import chat.papo.mobile.chat.conversationTag
import chat.papo.mobile.chat.hasNewMessage
import chat.papo.mobile.chat.isConversationTagOf
import chat.papo.mobile.chat.isPushTagOf
import chat.papo.mobile.chat.mergePushLines
import chat.papo.mobile.chat.placePush
import chat.papo.mobile.chat.pushTag
import chat.papo.mobile.chat.pushTagPrefix
import chat.papo.mobile.chat.readPush
import chat.papo.mobile.chat.AvatarSource
import chat.papo.mobile.chat.refinedLineTime
import chat.papo.mobile.chat.splitPush
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * O push de mensagem que o app mostra ele mesmo: o que dá para ler do que o FCM entrega (e o que não é do app e fica para o
 * Android), a marca que o cancela quando a conversa é lida, o alvo de "Marcar como lida" e a conferência de duplicata.
 */
class PushNotificationTest {
    private val canal = "7a2e2c1b-2222-4222-8222-222222222222"
    private val mensagem = "5b1d9e7c-3333-4333-8333-333333333333"
    private val dados = mapOf("type" to "message", "channel_id" to canal, "message_id" to mensagem)

    // 2027-01-15T08:00:00Z, o "agora" dos testes; o push de um minuto antes.
    private val agora = 1_800_000_000_000L
    private val enviadoHa1Min = agora - 60_000L

    // Leitura do que o FCM entrega

    @Test
    fun pushComTextoECanalEMensagemVira() {
        val push = readPush("Ana", "Ana: oi", dados, enviadoHa1Min)

        assertEquals(PushNotification(canal, mensagem, "Ana", "Ana: oi", enviadoHa1Min), push)
    }

    @Test
    fun pushDeUsuarioTrazQuemEscreveu() {
        val ana = "0b6f1c1a-4444-4444-8444-444444444441"
        val push = assertNotNull(readPush("ana", "ana: oi", dados + ("author_id" to ana), null))

        assertEquals(ana, push.authorId)
        assertNull(push.webhookId)
        assertEquals(AvatarSource.User(ana), push.authorSource)
        assertEquals("u:$ana", push.authorKey)
    }

    @Test
    fun pushDeWebhookTrazOWebhookEOAvatarEGanhaDoUsuario() {
        val webhook = "1a2b3c4d-6666-4666-8666-666666666663"
        val push = assertNotNull(
            readPush(
                "Bot", "Bot: saiu", dados + mapOf("webhook_id" to webhook, "author_avatar_url" to "/webhooks/$webhook/avatar", "author_id" to "0b6f1c1a-4444-4444-8444-444444444441"),
                null,
            ),
        )

        assertNull(push.authorId)
        assertEquals(AvatarSource.Webhook(webhook), push.authorSource)
        assertEquals("w:$webhook/Bot", push.authorKey)
    }

    @Test
    fun quemEscreveuForaDoFormatoNaoVale() {
        val push = assertNotNull(readPush("ana", "ana: oi", dados + mapOf("author_id" to "../x", "author_avatar_url" to "/webhooks/x/avatar"), null))

        assertNull(push.authorId)
        assertNull(push.authorAvatarUrl)
        assertNull(push.authorSource)
        assertNull(push.authorKey)

        // Um avatar que não é o do próprio webhook nem de uma CDN da lista não dá de onde buscar, mas o autor continua conhecido.
        val webhook = "1a2b3c4d-6666-4666-8666-666666666663"
        val outro = assertNotNull(readPush("Bot", "Bot: x", dados + mapOf("webhook_id" to webhook, "author_avatar_url" to "https://rastreador.exemplo/a.png"), null))
        assertNull(outro.authorSource)
        assertEquals("w:$webhook/Bot", outro.authorKey)
    }

    @Test
    fun pushSoComTituloOuSoComCorpoAindaVira() {
        assertNotNull(readPush("Ana", null, dados, null))
        assertNotNull(readPush(null, "Nova mensagem", dados, null))
    }

    @Test
    fun pushSemTextoNenhumNaoEDoApp() {
        assertNull(readPush(null, null, dados, enviadoHa1Min))
        assertNull(readPush("", "   ", dados, enviadoHa1Min))
    }

    @Test
    fun semOCanalNaoEDoApp() {
        assertNull(readPush("Ana", "oi", dados - "channel_id", null))
    }

    @Test
    fun semAMensagemNaoEDoApp() {
        assertNull(readPush("Ana", "oi", dados - "message_id", null))
    }

    @Test
    fun idsForaDoFormatoDoServidorNaoSaoDoApp() {
        assertNull(readPush("Ana", "oi", dados + ("channel_id" to "../../x"), null))
        assertNull(readPush("Ana", "oi", dados + ("message_id" to "a b"), null))
        assertNull(readPush("Ana", "oi", dados + ("channel_id" to "a".repeat(65)), null))
    }

    @Test
    fun mensagemSoDeDadosSemTextoNaoTemOQueMostrar() {
        // O que o servidor mandaria sem bloco de notificação: só os ids.
        assertNull(readPush(null, null, dados, enviadoHa1Min))
    }

    @Test
    fun horaDeEnvioZeradaOuNegativaFicaSemHora() {
        assertNull(readPush("Ana", "oi", dados, 0L)?.sentAtMillis)
        assertNull(readPush("Ana", "oi", dados, -5L)?.sentAtMillis)
    }

    // A marca

    @Test
    fun aMarcaVemSoDoCanalPoisUmaNotificacaoValePorConversa() {
        val push = readPush("Ana", "oi", dados, null)

        assertEquals("papo:$canal", push?.tag)
        assertEquals(pushTag(canal), push?.tag)
        // Dois pushes da mesma conversa têm a mesma marca, e por isso a mesma notificação.
        assertEquals(push?.tag, readPush("Ana", "outra", dados + ("message_id" to "m-2"), null)?.tag)
        assertTrue(push?.tag != readPush("Ana", "oi", dados + ("channel_id" to "outro-canal"), null)?.tag)
    }

    @Test
    fun aMarcaDeAgoraEAMarcaPorMensagemDoAndroidSaoDaConversa() {
        // É o que `cancelPushes` procura: sem isso o push de um servidor que não marca nunca sairia ao ler.
        assertTrue(isPushTagOf(pushTag(canal), canal))
        assertTrue(isPushTagOf("papo:$canal:$mensagem", canal))
        assertTrue("papo:$canal:$mensagem".startsWith(pushTagPrefix(canal)))
    }

    @Test
    fun aMarcaDeOutraConversaOuDeNotificacaoDoAppNaoEDaConversa() {
        assertFalse(isPushTagOf(pushTag("outro-canal"), canal))
        // Um id que só começa igual não é a mesma conversa.
        assertFalse(isPushTagOf(pushTag("${canal}x"), canal))
        assertFalse(isPushTagOf("papo.conta/c:$canal", canal))
        assertFalse(isPushTagOf(null, canal))
    }

    // O autor e o texto, como o papo-push monta (full, generic e hidden)

    @Test
    fun naPreviaFullOAutorSaiDoTextoParaNaoSerRepetido() {
        assertEquals(PushText("ProDesert22", "Teste"), splitPush("ProDesert22", "ProDesert22: Teste"))
        assertEquals(PushText("ProDesert22", "oi: tudo bem"), splitPush("ProDesert22", "ProDesert22: oi: tudo bem"))
    }

    @Test
    fun naPreviaGenericOTextoEOQueSobraDoAutor() {
        assertEquals(PushText("Ana", "enviou uma mensagem"), splitPush("Ana", "Ana enviou uma mensagem"))
    }

    @Test
    fun naPreviaHiddenOTextoEOCorpoInteiro() {
        assertEquals(PushText("Ana", "Nova mensagem"), splitPush("Ana", "Nova mensagem"))
    }

    @Test
    fun mensagemSemTextoChegaComOTextoVazio() {
        // Só anexo ou embed: a prévia vazia deixa `autor: `, e o espaço do fim pode se perder no caminho.
        assertEquals(PushText("Ana", ""), splitPush("Ana", "Ana: "))
        assertEquals(PushText("Ana", ""), splitPush("Ana", "Ana:"))
        assertEquals(PushText("Ana", ""), splitPush("Ana", "Ana:  \n"))
        assertEquals(PushText("Ana", "Ana:x"), splitPush("Ana", "Ana:x"))
    }

    @Test
    fun semTituloOuComOutroAutorOCorpoFicaInteiro() {
        assertEquals(PushText("", "Ana: "), splitPush("", "Ana: "))
        assertEquals(PushText("Bia", "Ana: "), splitPush("Bia", "Ana: "))
        assertEquals(PushText("", "Ana: oi"), splitPush("", "Ana: oi"))
        assertEquals(PushText("", "  : oi"), splitPush("  ", "  : oi"))
    }

    @Test
    fun oPushLeSeparadoOAutorEOTexto() {
        assertEquals(PushText("Ana", "oi"), readPush("Ana", "Ana: oi", dados, null)?.text)
    }

    // O id da linha da caixa

    @Test
    fun oIdDaLinhaDaCaixaSoVemQuandoOServidorOMandouEEValido() {
        assertNull(readPush("Ana", "oi", dados, null)?.notificationId)
        assertEquals("n-1", readPush("Ana", "oi", dados + ("notification_id" to "n-1"), null)?.notificationId)
        assertNull(readPush("Ana", "oi", dados + ("notification_id" to "../x"), null)?.notificationId)
    }

    // As linhas da notificação da conversa

    private fun merge(existing: List<String>, added: String, max: Int = 5) =
        mergePushLines(existing, added, max) { it.substringBefore('=') }

    @Test
    fun doisPushesDoMesmoCanalViramUmaNotificacaoComDuasLinhas() {
        val lines = merge(merge(emptyList(), "m1=oi"), "m2=tudo bem")

        assertEquals(listOf("m1=oi", "m2=tudo bem"), lines)
    }

    @Test
    fun aLinhaDeUmaMensagemJaMostradaSeTrocaNoLugar() {
        val lines = merge(listOf("m1=oi", "m2=tudo bem"), "m1=oi (com foto)")

        assertEquals(listOf("m1=oi (com foto)", "m2=tudo bem"), lines)
    }

    @Test
    fun aLinhaRefeitaComAFotoMudaDeHorarioParaOAndroidRedesenhar() {
        // Mesmo horário da linha que está na barra e uma foto nova: um milissegundo adiante.
        assertEquals(1_001L, refinedLineTime(1_000L, shownAt = 1_000L, gainsPicture = true))
        // Sem foto nova a linha fica como está.
        assertEquals(1_000L, refinedLineTime(1_000L, shownAt = 1_000L, gainsPicture = false))
        // O horário já é outro (ou não há linha na barra): o Android redesenha de qualquer jeito.
        assertEquals(1_000L, refinedLineTime(1_000L, shownAt = 900L, gainsPicture = true))
        assertEquals(1_000L, refinedLineTime(1_000L, shownAt = null, gainsPicture = true))
    }

    @Test
    fun passadoOTetoSaiemAsLinhasMaisAntigas() {
        val cheias = (1..5).map { "m$it=x" }

        assertEquals(listOf("m2=x", "m3=x", "m4=x", "m5=x", "m6=x"), merge(cheias, "m6=x"))
        assertEquals(5, merge(cheias, "m5=y").size)
    }

    @Test
    fun linhasSemIdNuncaSeTrocam() {
        val lines = mergePushLines(listOf("a", "b"), "c", 5) { null }

        assertEquals(listOf("a", "b", "c"), lines)
    }

    // A notificação que o app monta e o push da mesma conversa

    @Test
    fun aMarcaDaNotificacaoDoAppEDeQualquerContaMasSoDaConversa() {
        assertTrue(isConversationTagOf(conversationTag("conta-1", canal), canal))
        assertTrue(isConversationTagOf(conversationTag("conta-2", canal), canal))
        assertEquals("papo.conta-1/c:$canal", conversationTag("conta-1", canal))
    }

    @Test
    fun aMarcaDoResumoDoPushDeOutraConversaOuNulaNaoEDaConversa() {
        assertFalse(isConversationTagOf("papo.conta-1/summary", canal))
        assertFalse(isConversationTagOf(pushTag(canal), canal))
        assertFalse(isConversationTagOf("papo:$canal:$mensagem", canal))
        assertFalse(isConversationTagOf(conversationTag("conta-1", "outro-canal"), canal))
        // Um id que só termina igual não é a mesma conversa.
        assertFalse(isConversationTagOf(conversationTag("conta-1", "x$canal"), canal))
        assertFalse(isConversationTagOf(null, canal))
    }

    private fun place(vararg shown: List<String>) = placePush(shown.toList(), "m-2") { it }

    @Test
    fun semNotificacaoDoAppOPushFicaComANotificacaoDele() {
        assertEquals(PushPlacement.Own, place())
    }

    @Test
    fun comUmaNotificacaoDoAppQueJaTemAMensagemOPushNaoMostraNada() {
        assertEquals(PushPlacement.AlreadyShown, place(listOf("m-1", "m-2")))
    }

    @Test
    fun comUmaNotificacaoDoAppSemAMensagemOPushEntraNela() {
        val app = listOf("m-1", "m-3")

        assertEquals(PushPlacement.Join(app), place(app))
        // A comparação é pelo id inteiro, não por prefixo.
        assertEquals(PushPlacement.Join(listOf("m-20")), place(listOf("m-20")))
        assertEquals(PushPlacement.Join(emptyList<String>()), place(emptyList()))
    }

    @Test
    fun comMaisDeUmaNotificacaoDoAppOPushNaoSabeDeQueContaEFicaComANotificacaoDele() {
        assertEquals(PushPlacement.Own, place(listOf("m-1"), listOf("m-3")))
        assertEquals(PushPlacement.Own, place(listOf("m-1", "m-2"), listOf("m-3")))
    }

    @Test
    fun aTrocaSemMensagemNovaNaoToca() {
        assertFalse(hasNewMessage(listOf("m-1", "m-2"), setOf("m-1", "m-2", "m-0")))
    }

    @Test
    fun aTrocaComMensagemNovaSemNotificacaoAnteriorOuSemIdToca() {
        assertTrue(hasNewMessage(listOf("m-1", "m-3"), setOf("m-1", "m-2")))
        assertTrue(hasNewMessage(listOf("m-1"), emptySet()))
        assertTrue(hasNewMessage(listOf("m-1", null), setOf("m-1")))
    }

    /** Uma linha de teste: `id@hora`; sem id antes do `@` a linha não tem id. */
    private fun carry(fresh: List<String>, previous: List<String>, joined: Set<String>, max: Int = 5) =
        carryPushLines(fresh, previous, joined, max, { it.substringBefore('@').ifEmpty { null } }, { it.substringAfter('@').toLong() })

    @Test
    fun semLinhasDePushNaNotificacaoQueSaiAsLinhasDoAppFicamComoEstao() {
        // Fora de ordem de propósito: a resposta do usuário usa o relógio do aparelho, e a ordem é a do despachante.
        val fresh = listOf("a@500", "reply:1@100")

        assertEquals(fresh, carry(fresh, previous = emptyList(), joined = emptySet()))
        // Sem linha de push em `previous` (só as do app, que o despachante refaz) também nada é trazido.
        assertEquals(fresh, carry(fresh, previous = listOf("a@500", "z@50"), joined = emptySet()))
    }

    @Test
    fun oPushQueChegouPrimeiroTrazAsLinhasQueOAppAindaNaoTemNoLugarDaHora() {
        val push = listOf("m-1@100", "m-2@300")
        val fresh = listOf("m-3@400")

        val lines = carry(fresh, previous = push, joined = setOf("m-1", "m-2"))

        assertEquals(listOf("m-1@100", "m-2@300", "m-3@400"), lines)
    }

    @Test
    fun aLinhaDoPushQueOAppTambemTemNaoEntraDuasVezes() {
        val lines = carry(fresh = listOf("m-2@301", "m-3@400"), previous = listOf("m-1@100", "m-2@300"), joined = setOf("m-1", "m-2"))

        assertEquals(listOf("m-1@100", "m-2@301", "m-3@400"), lines)
    }

    @Test
    fun aLinhaDePushMaisNovaQueTodasFicaNoFim() {
        val lines = carry(fresh = listOf("m-1@100", "m-2@200"), previous = listOf("m-3@900"), joined = setOf("m-3"))

        assertEquals(listOf("m-1@100", "m-2@200", "m-3@900"), lines)
    }

    @Test
    fun comAsLinhasDePushOTetoTiraAsMaisAntigas() {
        val fresh = (1..5).map { "m-$it@${it * 100}" }

        val lines = carry(fresh, previous = listOf("p-1@50", "p-2@250"), joined = setOf("p-1", "p-2"))

        assertEquals(listOf("m-2@200", "p-2@250", "m-3@300", "m-4@400", "m-5@500"), lines)
    }

    @Test
    fun oQueOAppJaTiraDaNotificacaoLevaAsLinhasDePushMaisAntigas() {
        // A leitura foi até b (200): a linha de push das 150 foi lida junto; a das 300 não.
        val previous = listOf("a@100", "p-1@150", "b@200", "p-2@300", "c@400")

        val lines = carry(fresh = listOf("c@400"), previous = previous, joined = setOf("p-1", "p-2"))

        assertEquals(listOf("p-2@300", "c@400"), lines)
    }

    @Test
    fun semNadaQueTenhaSaidoAsLinhasDePushFicam() {
        // O app só soma uma mensagem: nada saiu, e a linha de push continua.
        val previous = listOf("a@100", "p-1@150")

        val lines = carry(fresh = listOf("a@100", "b@200"), previous = previous, joined = setOf("p-1"))

        assertEquals(listOf("a@100", "p-1@150", "b@200"), lines)
    }

    @Test
    fun linhaSemIdNaoPassaDeUmaNotificacaoParaOutra() {
        val lines = carry(fresh = listOf("m-3@400"), previous = listOf("@100", "m-2@300"), joined = setOf("", "m-2"))

        assertEquals(listOf("m-2@300", "m-3@400"), lines)
    }

    // O alvo de "Marcar como lida"

    @Test
    fun oAlvoUsaAHoraDeEnvioDoFcmComAFolgaDoToque() {
        val push = PushNotification(canal, mensagem, "Ana", "oi", enviadoHa1Min)

        val target = push.target(agora)

        assertEquals(NotificationOpen.fromPush(canal, mensagem, enviadoHa1Min, agora)?.target, target)
        assertEquals(mensagem, target.messageId)
        assertTrue(target.approximate)
    }

    @Test
    fun semHoraDeEnvioPlausivelOAlvoUsaAHoraEmQueChegou() {
        val sem = PushNotification(canal, mensagem, "Ana", "oi", null)
        val longe = PushNotification(canal, mensagem, "Ana", "oi", 1_000L)
        val futuro = PushNotification(canal, mensagem, "Ana", "oi", agora + 3_600_000L)

        listOf(sem, longe, futuro).forEach { push ->
            val target = push.target(agora)

            assertEquals(mensagem, target.messageId, "a leitura só precisa do id da mensagem")
            assertEquals(NotificationTarget(mensagem, "2027-01-15T08:00:00Z", approximate = true), target)
        }
    }

    @Test
    fun comDoisPushesDaMesmaConversaMarcarComoLidaVaiAteOMaisNovo() {
        val primeiro = PushNotification(canal, "m-1", "Ana", "Ana: oi", enviadoHa1Min)
        val segundo = PushNotification(canal, "m-2", "Ana", "Ana: e aí?", enviadoHa1Min + 5_000L)

        // A notificação é a mesma (a marca); a que fica na barra leva as ações do último push.
        assertEquals(primeiro.tag, segundo.tag)
        assertEquals("m-2", segundo.actionSpec(agora).target?.messageId)
        assertEquals("m-2", segundo.target(agora).messageId)
    }

    @Test
    fun asAcoesDoPushNaoTemContaEOferecemResponder() {
        val spec = PushNotification(canal, mensagem, "Ana", "oi", enviadoHa1Min).actionSpec(agora)

        assertNull(spec.accountId)
        assertEquals(canal, spec.conversationId)
        assertTrue(spec.canReply)
        assertEquals(mensagem, spec.target?.messageId)
    }

    @Test
    fun oAlvoDoPushPassaPelaConferenciaDeMarcarComoLida() {
        val target = PushNotification(canal, mensagem, "Ana", "oi", enviadoHa1Min).target(agora)

        val action = NotificationAction.markReadOfPush(canal, mensagem, target.createdAt, target.approximate)

        assertEquals(NotificationAction.MarkRead(null, canal, target), action)
    }

    // Duplicata

    @Test
    fun aMesmaChaveSoValeUmaVez() {
        val recentes = RecentPushes()

        assertTrue(recentes.firstSight("m1"))
        assertFalse(recentes.firstSight("m1"))
        assertTrue(recentes.firstSight("m2"))
        assertFalse(recentes.firstSight("m2"))
    }

    @Test
    fun aMaisAntigaSaiQuandoPassaDoLimiteEPodeVoltar() {
        val recentes = RecentPushes(capacity = 2)
        recentes.firstSight("m1")
        recentes.firstSight("m2")

        assertTrue(recentes.firstSight("m3"), "uma terceira cabe: a mais antiga (m1) sai")
        assertTrue(recentes.firstSight("m1"), "m1 já saiu da lista e conta como nova")
        assertFalse(recentes.firstSight("m3"), "m3 ainda está entre as duas últimas")
    }

    @Test
    fun umaRepeticaoNaoGastaLugarNemExpulsaOutra() {
        val recentes = RecentPushes(capacity = 2)
        recentes.firstSight("m1")
        recentes.firstSight("m2")

        assertFalse(recentes.firstSight("m1"))
        assertFalse(recentes.firstSight("m2"), "as duas ainda estão lá")
    }

    // O contexto de exibição (servidor com PUBLIC_URL)

    private val papo = "https://papo.exemplo.org"
    private val eu = "9e8d7c6b-7777-4777-8777-777777777777"
    private val ana2 = "0b6f1c1a-4444-4444-8444-444444444441"
    private val contexto = dados + mapOf(
        "author_id" to ana2,
        "server_url" to papo,
        "recipient_id" to eu,
        "server_name" to "Servidor Teste",
        "channel_type" to "text",
        "channel_name" to "geral",
        "author_name" to "Ana Souza",
        "author_avatar_url" to "$papo/users/$ana2/avatar?v=abc",
    )

    @Test
    fun oContextoDeExibicaoVemLido() {
        val push = assertNotNull(readPush("ana", "ana: oi", contexto, null))

        assertEquals(papo, push.serverUrl)
        assertEquals(eu, push.recipientId)
        assertEquals("Servidor Teste", push.serverName)
        assertEquals(chat.papo.mobile.chat.ConversationKind.Channel, push.kind)
        assertEquals("geral", push.channelName)
        assertEquals("Ana Souza", push.authorName)
        assertEquals("$papo/users/$ana2/avatar?v=abc", push.authorAvatarUrl, "a imagem vale também para um usuário")
        assertEquals(AvatarSource.User(ana2), push.authorSource)
    }

    @Test
    fun oTipoDeConversaConhecidoOuNada() {
        fun kind(type: String) = readPush("ana", "ana: oi", contexto + ("channel_type" to type), null)?.kind
        assertEquals(chat.papo.mobile.chat.ConversationKind.Channel, kind("voice"))
        assertEquals(chat.papo.mobile.chat.ConversationKind.Dm, kind("dm"))
        assertNull(kind("category"))
        assertNull(readPush("ana", "ana: oi", contexto - "channel_type", null)?.kind)
    }

    @Test
    fun numaConversaDiretaONomeDoCanalSai() {
        val push = assertNotNull(readPush("ana", "ana: oi", contexto + mapOf("channel_type" to "dm", "channel_name" to "dm:$eu"), null))

        assertNull(push.channelName)
    }

    @Test
    fun oEnderecoDoServidorSoVemComQuemRecebe() {
        val semQuem = assertNotNull(readPush("ana", "ana: oi", contexto - "recipient_id", null))
        assertNull(semQuem.serverUrl)
        assertNull(semQuem.recipientId)

        val semServidor = assertNotNull(readPush("ana", "ana: oi", contexto - "server_url", null))
        assertNull(semServidor.serverUrl)
        assertNull(semServidor.recipientId)

        val quemForaDoFormato = assertNotNull(readPush("ana", "ana: oi", contexto + ("recipient_id" to "../x"), null))
        assertNull(quemForaDoFormato.serverUrl)
        assertNull(quemForaDoFormato.recipientId)
    }

    @Test
    fun enderecoDoServidorNaoNormalizadoNaoVale() {
        for (raw in listOf("HTTPS://Papo.exemplo.org", "$papo/", "papo.exemplo.org", "https://papo.exemplo.org:443", "ftp://papo.exemplo.org", "https://eu@papo.exemplo.org")) {
            val push = assertNotNull(readPush("ana", "ana: oi", contexto + ("server_url" to raw), null))
            assertNull(push.serverUrl, raw)
            assertNull(push.recipientId, raw)
        }
        assertEquals("http://10.0.2.2:8080", readPush("ana", "ana: oi", contexto + ("server_url" to "http://10.0.2.2:8080"), null)?.serverUrl)
    }

    @Test
    fun osNomesSaoLimposEOsGrandesDemaisNaoValem() {
        val push = assertNotNull(
            readPush(
                "ana", "ana: oi",
                contexto + mapOf("server_name" to "  Servidor‮\nTeste ", "channel_name" to "   ", "author_name" to "x".repeat(513)),
                null,
            ),
        )

        assertEquals("Servidor Teste", push.serverName)
        assertNull(push.channelName)
        assertNull(push.authorName)
        assertNotNull(readPush("ana", "ana: oi", contexto + ("author_name" to "x".repeat(512)), null)?.authorName)
    }

    @Test
    fun aImagemDoProprioWebhookPeloEnderecoCompletoEOWebhook() {
        val webhook = "1a2b3c4d-6666-4666-8666-666666666663"
        val push = assertNotNull(
            readPush("Bot", "Bot: oi", contexto + mapOf("webhook_id" to webhook, "author_avatar_url" to "$papo/webhooks/$webhook/avatar"), null),
        )

        assertEquals(AvatarSource.Webhook(webhook), push.authorSource)

        // De outro servidor não é o caminho do webhook.
        val outro = assertNotNull(
            readPush("Bot", "Bot: oi", contexto + mapOf("webhook_id" to webhook, "author_avatar_url" to "https://outro.exemplo.org/webhooks/$webhook/avatar"), null),
        )
        assertNull(outro.authorSource)
    }
}

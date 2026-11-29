package chat.papo.mobile

import chat.papo.mobile.chat.NotificationAction
import chat.papo.mobile.chat.NotificationOpen
import chat.papo.mobile.chat.NotificationTarget
import chat.papo.mobile.chat.PushNotification
import chat.papo.mobile.chat.RecentPushes
import chat.papo.mobile.chat.PushText
import chat.papo.mobile.chat.isPushTagOf
import chat.papo.mobile.chat.mergePushLines
import chat.papo.mobile.chat.pushTag
import chat.papo.mobile.chat.pushTagPrefix
import chat.papo.mobile.chat.readPush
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
    fun corpoQueSoTemOAutorOuSemTituloFicaInteiro() {
        assertEquals(PushText("Ana", "Ana: "), splitPush("Ana", "Ana: "))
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
}

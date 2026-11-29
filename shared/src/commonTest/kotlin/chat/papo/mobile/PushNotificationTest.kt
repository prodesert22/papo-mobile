package chat.papo.mobile

import chat.papo.mobile.chat.NotificationAction
import chat.papo.mobile.chat.NotificationOpen
import chat.papo.mobile.chat.NotificationTarget
import chat.papo.mobile.chat.PushNotification
import chat.papo.mobile.chat.RecentPushes
import chat.papo.mobile.chat.pushTag
import chat.papo.mobile.chat.pushTagPrefix
import chat.papo.mobile.chat.readPush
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
    fun aMarcaVemDoCanalEDaMensagemDosDados() {
        val push = readPush("Ana", "oi", dados, null)

        assertEquals("papo:$canal:$mensagem", push?.tag)
        assertEquals(pushTag(canal, mensagem), push?.tag)
    }

    @Test
    fun aMarcaEAlcancadaPeloComecoDaConversa() {
        // É o que `cancelPushes` procura: sem isso o push de um servidor que não marca nunca sairia ao ler.
        assertTrue(pushTag(canal, mensagem).startsWith(pushTagPrefix(canal)))
        assertFalse(pushTag(canal, mensagem).startsWith(pushTagPrefix("outro-canal")))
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

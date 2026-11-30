package chat.papo.mobile

import chat.papo.mobile.chat.AccountNotificationActions
import chat.papo.mobile.chat.ChannelGrant
import chat.papo.mobile.chat.ConversationKind
import chat.papo.mobile.chat.NotificationAccountInfo
import chat.papo.mobile.chat.NotificationAction
import chat.papo.mobile.chat.NotificationActionOutcome
import chat.papo.mobile.chat.NotificationActionSpec
import chat.papo.mobile.chat.NotificationAvatar
import chat.papo.mobile.chat.NotificationHeading
import chat.papo.mobile.chat.NotificationIcon
import chat.papo.mobile.chat.NotificationTarget
import chat.papo.mobile.chat.PendingMessage
import chat.papo.mobile.chat.PendingStatus
import chat.papo.mobile.chat.PermissionSnapshot
import chat.papo.mobile.chat.SendFailure
import chat.papo.mobile.chat.fitsMessage
import chat.papo.mobile.chat.largeIconFor
import chat.papo.mobile.chat.notificationHeading
import chat.papo.mobile.chat.offersReply
import chat.papo.mobile.chat.replyDelivered
import chat.papo.mobile.chat.routeNotificationAction
import chat.papo.mobile.chat.sendAllowed
import chat.papo.mobile.security.NotificationContent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * As decisões das notificações que o app monta que não dependem de plataforma: o título e o ícone por tipo de conversa e
 * número de contas, a conferência do que um botão traz, o caminho de uma ação até a conta (ou até "abrir o app"), a
 * permissão certa de enviar e o tamanho de uma mensagem.
 */
class NotificationActionsTest {
    private val account = "conta-a"
    private val conversation = "abcdef01-1111-4111-8111-111111111111"
    private val image = NotificationAvatar(byteArrayOf(1, 2, 3))
    private val server = NotificationAccountInfo("Papo", serverIcon = null, username = "eu", multipleAccounts = false)

    // Título e texto pequeno

    @Test
    fun canalTemServidorECanalNoTituloESemTextoPequenoComUmaConta() {
        assertEquals(NotificationHeading("Papo #geral", null), notificationHeading(ConversationKind.Channel, "geral", server))
    }

    @Test
    fun canalComMaisDeUmaContaTemOUsuarioNoTextoPequeno() {
        val heading = notificationHeading(ConversationKind.Channel, "geral", server.copy(multipleAccounts = true))

        assertEquals(NotificationHeading("Papo #geral", "@eu"), heading)
    }

    @Test
    fun conversaDiretaTemONomeDaPessoaNoTituloEOServidorNoTextoPequeno() {
        assertEquals(NotificationHeading("Ana", "Papo"), notificationHeading(ConversationKind.Dm, "Ana", server))
    }

    @Test
    fun conversaDiretaComMaisDeUmaContaJuntaServidorEUsuarioNoTextoPequeno() {
        val heading = notificationHeading(ConversationKind.Dm, "Ana", server.copy(multipleAccounts = true))

        assertEquals(NotificationHeading("Ana", "Papo · @eu"), heading)
    }

    // Ícone grande

    @Test
    fun iconeDoCanalEOIconeDoServidor() {
        val icon = largeIconFor(ConversationKind.Channel, account, server.copy(serverIcon = image), "geral", personId = null, personAvatar = null)

        assertEquals(NotificationIcon.Image(image), icon)
    }

    @Test
    fun iconeDoCanalSemImagemSaoAsIniciaisDoServidorNaCorDaConta() {
        val icon = largeIconFor(ConversationKind.Channel, account, server, "geral", personId = null, personAvatar = null)

        assertEquals(NotificationIcon.Initials("Papo", account), icon)
    }

    @Test
    fun iconeDoCanalNaoUsaAFotoDeQuemEscreveu() {
        val icon = largeIconFor(ConversationKind.Channel, account, server, "geral", personId = "u1", personAvatar = image)

        assertEquals(NotificationIcon.Initials("Papo", account), icon)
    }

    @Test
    fun iconeDaConversaDiretaEAFotoDaPessoa() {
        val icon = largeIconFor(ConversationKind.Dm, account, server.copy(serverIcon = NotificationAvatar(byteArrayOf(9))), "Ana", personId = "u1", personAvatar = image)

        assertEquals(NotificationIcon.Image(image), icon)
    }

    @Test
    fun iconeDaConversaDiretaSemFotoSaoAsIniciaisDaPessoaNaCorDela() {
        val icon = largeIconFor(ConversationKind.Dm, account, server, "Ana", personId = "u1", personAvatar = null)

        assertEquals(NotificationIcon.Initials("Ana", "u1"), icon)
    }

    @Test
    fun iconeDaConversaDiretaSemFotoNemIdUsaONomeParaACor() {
        val icon = largeIconFor(ConversationKind.Dm, account, server, "Ana", personId = null, personAvatar = null)

        assertEquals(NotificationIcon.Initials("Ana", "Ana"), icon)
    }

    // "Responder" oferecida

    @Test
    fun responderSoComPermissaoDeEnviarEConteudoVisivel() {
        assertTrue(offersReply(canSend = true, NotificationContent.Show))
        assertTrue(offersReply(canSend = true, NotificationContent.HideOnLockScreen), "na barra o conteúdo aparece; o bloqueio pede desbloqueio")
        assertFalse(offersReply(canSend = true, NotificationContent.HideAlways))
        assertFalse(offersReply(canSend = false, NotificationContent.Show))
        assertFalse(offersReply(canSend = false, NotificationContent.HideAlways))
    }

    // O que o botão traz

    @Test
    fun marcarComoLidaLeOsIdsEAMensagemQueABotaoTrouxe() {
        val action = NotificationAction.markRead(account, conversation, "m-1", "2026-01-01T10:00:00Z", approximate = true)

        assertEquals(
            NotificationAction.MarkRead(account, conversation, NotificationTarget("m-1", "2026-01-01T10:00:00Z", approximate = true)),
            action,
        )
    }

    @Test
    fun marcarComoLidaSemMensagemValidaVaiSemAlvo() {
        assertNull(NotificationAction.markRead(account, conversation, null, null, false)?.target)
        assertNull(NotificationAction.markRead(account, conversation, "m-1", "não é data", false)?.target)
        assertNull(NotificationAction.markRead(account, conversation, "m 1;", "2026-01-01T10:00:00Z", false)?.target)
    }

    @Test
    fun marcarComoLidaComIdForaDoFormatoOuAusenteNaoValeNada() {
        assertNull(NotificationAction.markRead(null, conversation, null, null, false))
        assertNull(NotificationAction.markRead(account, null, null, null, false))
        assertNull(NotificationAction.markRead("conta/../x", conversation, null, null, false))
        assertNull(NotificationAction.markRead(account, "c 1", null, null, false))
        assertNull(NotificationAction.markRead(account, "c".repeat(65), null, null, false))
    }

    @Test
    fun responderApanhaOTextoEJuntaComAContaEAConversa() {
        assertEquals(NotificationAction.Reply(account, conversation, "oi, tudo bem?"), NotificationAction.reply(account, conversation, "  oi, tudo bem?\n"))
    }

    @Test
    fun responderSemTextoOuSoComEspacosNaoValeNada() {
        assertNull(NotificationAction.reply(account, conversation, null))
        assertNull(NotificationAction.reply(account, conversation, ""))
        assertNull(NotificationAction.reply(account, conversation, " \n\t "))
    }

    @Test
    fun responderComIdForaDoFormatoOuAusenteNaoValeNada() {
        assertNull(NotificationAction.reply(null, conversation, "oi"))
        assertNull(NotificationAction.reply(account, null, "oi"))
        assertNull(NotificationAction.reply("a b", conversation, "oi"))
        assertNull(NotificationAction.reply(account, "../c", "oi"))
    }

    // O que o botão de um push traz: sem conta, que o push não diz

    @Test
    fun marcarComoLidaDePushLeACoversaEAMensagemSemConta() {
        val action = NotificationAction.markReadOfPush(conversation, "m-1", "2027-01-15T08:00:00Z", approximate = true)

        assertEquals(
            NotificationAction.MarkRead(null, conversation, NotificationTarget("m-1", "2027-01-15T08:00:00Z", approximate = true)),
            action,
        )
        assertNull(action?.accountId)
    }

    @Test
    fun marcarComoLidaDePushSemMensagemValidaVaiSemAlvo() {
        assertNull(NotificationAction.markReadOfPush(conversation, null, null, true)?.target)
        assertNull(NotificationAction.markReadOfPush(conversation, "m-1", "não é data", true)?.target)
        assertNull(NotificationAction.markReadOfPush(conversation, "m 1;", "2027-01-15T08:00:00Z", true)?.target)
    }

    @Test
    fun marcarComoLidaDePushComConversaForaDoFormatoOuAusenteNaoValeNada() {
        assertNull(NotificationAction.markReadOfPush(null, "m-1", "2027-01-15T08:00:00Z", true))
        assertNull(NotificationAction.markReadOfPush("../c", "m-1", "2027-01-15T08:00:00Z", true))
        assertNull(NotificationAction.markReadOfPush("c".repeat(65), "m-1", "2027-01-15T08:00:00Z", true))
    }

    @Test
    fun responderDePushApanhaOTextoSemConta() {
        assertEquals(NotificationAction.Reply(null, conversation, "oi"), NotificationAction.replyOfPush(conversation, "  oi \n"))
    }

    @Test
    fun responderDePushSemTextoOuComConversaForaDoFormatoNaoValeNada() {
        assertNull(NotificationAction.replyOfPush(conversation, null))
        assertNull(NotificationAction.replyOfPush(conversation, "  "))
        assertNull(NotificationAction.replyOfPush(null, "oi"))
        assertNull(NotificationAction.replyOfPush("a b", "oi"))
    }

    @Test
    fun aMesmaAcaoPassaAContaQueAAtendeSemMudarOResto() {
        val read = NotificationAction.MarkRead(null, conversation, null)
        val reply = NotificationAction.Reply(null, conversation, "oi")

        assertEquals(NotificationAction.MarkRead("conta-b", conversation, null), read.forAccount("conta-b"))
        assertEquals(NotificationAction.Reply("conta-b", conversation, "oi"), reply.forAccount("conta-b"))
    }

    @Test
    fun asAcoesDaNotificacaoDoAppLevamAContaEOAlvo() {
        val target = NotificationTarget("m-1", "2026-01-01T10:00:00Z", approximate = false)

        val spec = NotificationActionSpec(account, conversation, target, canReply = true)

        assertEquals(account, spec.accountId)
        assertEquals(target, spec.target)
        assertTrue(spec.canReply)
    }

    // Da notificação até a conta

    private class FakeAccount(val outcome: NotificationActionOutcome) : AccountNotificationActions {
        val received = ArrayList<NotificationAction>()

        override suspend fun perform(action: NotificationAction): NotificationActionOutcome {
            received += action
            return outcome
        }
    }

    private val markRead = NotificationAction.MarkRead(account, conversation, null)

    @Test
    fun comOAppBloqueadoAAcaoNaoAgeEPedeParaAbrirOApp() = runTest {
        val outcome = routeNotificationAction(markRead, accounts = null)

        assertEquals(NotificationActionOutcome.OpenApp, outcome)
    }

    @Test
    fun comOAppBloqueadoARespostaTambemNaoAge() = runTest {
        val reply = NotificationAction.Reply(account, conversation, "oi")

        assertEquals(NotificationActionOutcome.OpenApp, routeNotificationAction(reply, accounts = null))
    }

    @Test
    fun aAcaoVaiSoParaAContaDela() = runTest {
        val a = FakeAccount(NotificationActionOutcome.Done)
        val b = FakeAccount(NotificationActionOutcome.Done)
        val accounts = mapOf("conta-a" to a, "conta-b" to b)

        val outcome = routeNotificationAction(markRead, accounts::get)

        assertEquals(NotificationActionOutcome.Done, outcome)
        assertEquals(listOf<NotificationAction>(markRead), a.received)
        assertTrue(b.received.isEmpty())
    }

    @Test
    fun acaoDePushQueAindaNaoTemContaNaoVaiParaContaNenhumaEPedeParaAbrirOApp() = runTest {
        val a = FakeAccount(NotificationActionOutcome.Done)
        val pushAction = NotificationAction.MarkRead(null, conversation, null)

        val outcome = routeNotificationAction(pushAction, mapOf("conta-a" to a)::get)

        assertEquals(NotificationActionOutcome.OpenApp, outcome)
        assertTrue(a.received.isEmpty())
    }

    @Test
    fun contaSemSessaoNaoFazNada() = runTest {
        val other = FakeAccount(NotificationActionOutcome.Done)
        val accounts = mapOf("conta-b" to other)

        val outcome = routeNotificationAction(markRead, accounts::get)

        assertEquals(NotificationActionOutcome.Ignored, outcome)
        assertTrue(other.received.isEmpty())
    }

    @Test
    fun oResultadoDaContaSobeComoEstaParaQuemRecebeuABotaoAgir() = runTest {
        val accounts = mapOf(account to FakeAccount(NotificationActionOutcome.Failed))

        assertEquals(NotificationActionOutcome.Failed, routeNotificationAction(markRead, accounts::get))
    }

    // Fim do envio da resposta

    private fun pending(status: PendingStatus) =
        PendingMessage("local-1", conversation, "oi", null, emptyList(), Instant.fromEpochMilliseconds(0), status)

    @Test
    fun envioQueJaNaoEstaNaFilaFoiEntregue() {
        assertEquals(true, replyDelivered(emptyList(), "local-1"))
        assertEquals(true, replyDelivered(listOf(pending(PendingStatus.Queued).copy(localId = "local-2")), "local-1"))
    }

    @Test
    fun envioNaFilaOuSaindoAindaNaoTerminou() {
        assertNull(replyDelivered(listOf(pending(PendingStatus.Queued)), "local-1"))
        assertNull(replyDelivered(listOf(pending(PendingStatus.Sending)), "local-1"))
    }

    @Test
    fun envioQueFalhouOuFicouIncertoNaoFoiEntregue() {
        assertEquals(false, replyDelivered(listOf(pending(PendingStatus.Failed(SendFailure.Rejected, "sem permissão"))), "local-1"))
        assertEquals(false, replyDelivered(listOf(pending(PendingStatus.Uncertain)), "local-1"))
    }

    // Permissão certa de enviar

    private fun snapshot(grants: Map<String, List<ChannelGrant>>, mine: Set<String> = setOf("r1")) = PermissionSnapshot(
        ownerId = "boss",
        ownerKnown = true,
        roles = emptyMap(),
        userRoles = mapOf("me" to mine),
        usersComplete = true,
        grants = grants,
    )

    @Test
    fun conversaDiretaSempreOfereceEnviar() {
        assertTrue(sendAllowed(PermissionSnapshot.EMPTY, "me", "d1", isDm = true))
    }

    @Test
    fun canalComPermissoesDesconhecidasNaoOfereceEnviar() {
        assertFalse(sendAllowed(PermissionSnapshot.EMPTY, "me", "c1", isDm = false))
        assertFalse(sendAllowed(snapshot(grants = mapOf("c2" to emptyList())), "me", "c1", isDm = false), "canal que não veio da lista")
    }

    @Test
    fun canalAbertoOuComCargoQuePodeEnviarOfereceEnviar() {
        assertTrue(sendAllowed(snapshot(mapOf("c1" to emptyList())), "me", "c1", isDm = false))
        val grant = ChannelGrant("r1", read = true, send = true, delete = false, voice = false)
        assertTrue(sendAllowed(snapshot(mapOf("c1" to listOf(grant))), "me", "c1", isDm = false))
    }

    @Test
    fun canalOndeOCargoNaoPodeEnviarNaoOfereceEnviar() {
        val grant = ChannelGrant("r1", read = true, send = false, delete = false, voice = false)

        assertFalse(sendAllowed(snapshot(mapOf("c1" to listOf(grant))), "me", "c1", isDm = false))
    }

    @Test
    fun donoDoServidorPodeEnviarEmQualquerCanalConhecido() {
        val grant = ChannelGrant("r9", read = true, send = false, delete = false, voice = false)

        assertTrue(sendAllowed(snapshot(mapOf("c1" to listOf(grant))), "boss", "c1", isDm = false))
    }

    // Tamanho da mensagem

    @Test
    fun mensagemVaziaECheiaAteOLimiteCabem() {
        assertTrue(fitsMessage(""))
        assertTrue(fitsMessage("a".repeat(8192)))
    }

    @Test
    fun mensagemUmCaractereAcimaDoLimiteNaoCabe() {
        assertFalse(fitsMessage("a".repeat(8193)))
    }

    @Test
    fun oLimiteContaPontosDeCodigoComoOServidorENaoUnidadesUtf16() {
        assertTrue(fitsMessage("😀".repeat(8192)), "8192 pontos de código, 16384 unidades")
        assertFalse(fitsMessage("😀".repeat(8192) + "a"))
    }
}

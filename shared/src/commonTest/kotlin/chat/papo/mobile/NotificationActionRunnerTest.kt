package chat.papo.mobile

import chat.papo.mobile.chat.AccountNotificationActions
import chat.papo.mobile.chat.ActionAccess
import chat.papo.mobile.chat.ActionAccounts
import chat.papo.mobile.chat.ActionEnvironment
import chat.papo.mobile.chat.ActionVariant
import chat.papo.mobile.chat.NotificationAction
import chat.papo.mobile.chat.NotificationActionOutcome
import chat.papo.mobile.chat.NotificationActionRunner
import chat.papo.mobile.chat.NotificationTarget
import chat.papo.mobile.chat.PendingMessage
import chat.papo.mobile.chat.PendingStatus
import chat.papo.mobile.chat.SendFailure
import chat.papo.mobile.chat.actionAccess
import chat.papo.mobile.chat.actionVariant
import chat.papo.mobile.chat.hasOutgoing
import chat.papo.mobile.security.AuthPrompt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Como uma ação de notificação chega a uma sessão e o que ela faz: o caminho de cada situação (sessão aberta, bloqueio
 * desligado, digital), a escolha da conta de um push (a regra 4), o que segura o bloqueio e quando solta, e o botão que o
 * Android recebe (receptor ou activity).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NotificationActionRunnerTest {
    private val canal = "7a2e2c1b-2222-4222-8222-222222222222"
    private val mensagem = "5b1d9e7c-3333-4333-8333-333333333333"
    private val alvo = NotificationTarget(mensagem, "2027-01-15T08:00:00Z", approximate = true)
    private val prompt = AuthPrompt("Marcar como lida", "Confirme que é você para continuar")

    /** Uma conta de mentira: guarda o que lhe pediram e responde o que o teste mandar. */
    private class FakeAccount(var outcome: NotificationActionOutcome = NotificationActionOutcome.Done) : AccountNotificationActions {
        val received = ArrayList<NotificationAction>()
        var failure: Exception? = null

        override suspend fun perform(action: NotificationAction): NotificationActionOutcome {
            received += action
            failure?.let { throw it }
            return outcome
        }
    }

    /** As contas de uma sessão aberta: quem tem cada conversa, as ações de cada conta e a fila de envio, que o teste solta. */
    private class FakeAccounts(
        val holders: Map<String, List<String>> = emptyMap(),
        val actions: Map<String, FakeAccount> = emptyMap(),
    ) : ActionAccounts {
        val lookups = ArrayList<String>()
        val awaited = ArrayList<Pair<String, String>>()
        val sent = CompletableDeferred<Unit>()

        override suspend fun accountsWith(conversationId: String): List<String> {
            lookups += conversationId
            return holders[conversationId].orEmpty()
        }

        override fun actionsOf(accountId: String): AccountNotificationActions? = actions[accountId]

        override suspend fun awaitSent(accountId: String, conversationId: String) {
            awaited += accountId to conversationId
            sent.await()
        }

        /** As conversas cuja conta foi esperada antes de uma resposta. */
        val readied = mutableListOf<Pair<String, String>>()

        override suspend fun awaitReady(accountId: String, conversationId: String) {
            readied += accountId to conversationId
        }
    }

    /** O app de mentira: o que há agora (sessão, bloqueio) e o que cada passo devolve; registra o que foi pedido, na ordem. */
    private class FakeEnv(
        override var lockEnabled: Boolean,
        var serving: ActionAccounts? = null,
        var opensWithoutUser: ActionAccounts? = null,
        var unlocks: ActionAccounts? = null,
    ) : ActionEnvironment {
        val log = ArrayList<String>()
        var holds = 0
        val prompts = ArrayList<AuthPrompt>()

        override fun serving(): ActionAccounts? = serving

        override suspend fun openWithoutUser(): ActionAccounts? {
            log += "openWithoutUser"
            return opensWithoutUser
        }

        override suspend fun unlock(prompt: AuthPrompt): ActionAccounts? {
            log += "unlock"
            prompts += prompt
            return unlocks
        }

        override fun holdLock(): () -> Unit {
            log += "hold"
            holds++
            var released = false
            return {
                if (!released) {
                    released = true
                    holds--
                    log += "release"
                }
            }
        }

        override fun abandoned(action: NotificationAction) {
            log += "abandoned:${action.conversationId}"
        }
    }

    private val markRead = NotificationAction.MarkRead("conta-a", canal, null)
    private val pushMarkRead = NotificationAction.MarkRead(null, canal, alvo)
    private val pushReply = NotificationAction.Reply(null, canal, "tudo bem?")

    // Como a ação chega a uma sessão

    @Test
    fun comSessaoAbertaOAcessoEUsarASessaoQualquerQueSejaOBloqueio() {
        assertEquals(ActionAccess.UseSession, actionAccess(sessionOpen = true, lockEnabled = true, canPrompt = true))
        assertEquals(ActionAccess.UseSession, actionAccess(sessionOpen = true, lockEnabled = false, canPrompt = false))
    }

    @Test
    fun semSessaoENoBloqueioDesligadoAbreSemAPessoaTenhaOuNaoTela() {
        assertEquals(ActionAccess.OpenWithoutUser, actionAccess(sessionOpen = false, lockEnabled = false, canPrompt = false))
        assertEquals(ActionAccess.OpenWithoutUser, actionAccess(sessionOpen = false, lockEnabled = false, canPrompt = true))
    }

    @Test
    fun semSessaoEComBloqueioSoComTelaPedeADigital() {
        assertEquals(ActionAccess.Unlock, actionAccess(sessionOpen = false, lockEnabled = true, canPrompt = true))
        assertEquals(ActionAccess.OpenApp, actionAccess(sessionOpen = false, lockEnabled = true, canPrompt = false))
    }

    // Por onde o botão chega ao app, decidido quando a notificação é montada

    @Test
    fun comSessaoAbertaOBotaoVaiPeloReceptorComOuSemBloqueio() {
        assertEquals(ActionVariant.Receiver, actionVariant(sessionOpen = true, lockEnabled = true))
        assertEquals(ActionVariant.Receiver, actionVariant(sessionOpen = true, lockEnabled = false))
    }

    @Test
    fun semSessaoEBloqueioDesligadoOBotaoVaiPeloReceptorQueAbreASessao() {
        assertEquals(ActionVariant.Receiver, actionVariant(sessionOpen = false, lockEnabled = false))
    }

    @Test
    fun semSessaoEComBloqueioLigadoOBotaoVaiPelaActivityQuePedeADigital() {
        assertEquals(ActionVariant.Activity, actionVariant(sessionOpen = false, lockEnabled = true))
    }

    // Fila de envio

    private fun pending(status: PendingStatus, channel: String = canal) =
        PendingMessage("l1", channel, "oi", null, emptyList(), Instant.fromEpochMilliseconds(0), status)

    @Test
    fun mensagemNaFilaOuSaindoDaConversaAindaEstaSaindo() {
        assertTrue(hasOutgoing(listOf(pending(PendingStatus.Queued)), canal))
        assertTrue(hasOutgoing(listOf(pending(PendingStatus.Sending)), canal))
    }

    @Test
    fun mensagemFalhadaIncertaOuDeOutraConversaNaoEstaSaindo() {
        assertEquals(false, hasOutgoing(listOf(pending(PendingStatus.Failed(SendFailure.NotSent))), canal))
        assertEquals(false, hasOutgoing(listOf(pending(PendingStatus.Uncertain)), canal))
        assertEquals(false, hasOutgoing(listOf(pending(PendingStatus.Sending, channel = "outro")), canal))
        assertEquals(false, hasOutgoing(emptyList(), canal))
    }

    // Sessão aberta

    @Test
    fun comSessaoAbertaAAcaoRodaNaHoraSemAbrirNadaNemPedirADigital() = runTest {
        val conta = FakeAccount()
        val env = FakeEnv(lockEnabled = true, serving = FakeAccounts(actions = mapOf("conta-a" to conta)))

        val outcome = NotificationActionRunner(env, backgroundScope).run(markRead, prompt)

        assertEquals(NotificationActionOutcome.Done, outcome)
        assertEquals(listOf<NotificationAction>(markRead), conta.received)
        assertTrue(env.log.isEmpty(), "nada abre, nada pede, nada segura")
    }

    @Test
    fun comSessaoMantidaAtrasDoBloqueioOReceptorTambemAge() = runTest {
        // O serviço do segundo plano deixa a sessão aberta com a tela trancada; o receptor não tem tela e não precisa dela.
        val conta = FakeAccount()
        val env = FakeEnv(lockEnabled = true, serving = FakeAccounts(actions = mapOf("conta-a" to conta)))

        val outcome = NotificationActionRunner(env, backgroundScope).run(markRead)

        assertEquals(NotificationActionOutcome.Done, outcome)
        assertEquals(1, conta.received.size)
    }

    @Test
    fun oResultadoDaContaSobeComoEstaMasASessaoAbertaNuncaLargaANotificacao() = runTest {
        val conta = FakeAccount(NotificationActionOutcome.Failed)
        val env = FakeEnv(lockEnabled = false, serving = FakeAccounts(actions = mapOf("conta-a" to conta)))

        assertEquals(NotificationActionOutcome.Failed, NotificationActionRunner(env, backgroundScope).run(markRead))
        assertTrue(env.log.none { it.startsWith("abandoned") })
    }

    @Test
    fun contaSemSessaoAquiNaoFazNada() = runTest {
        val env = FakeEnv(lockEnabled = false, serving = FakeAccounts())

        assertEquals(NotificationActionOutcome.Ignored, NotificationActionRunner(env, backgroundScope).run(markRead))
    }

    // Sem sessão e sem bloqueio

    @Test
    fun semSessaoENoBloqueioDesligadoAbreASessaoSemAPessoaEAge() = runTest {
        val conta = FakeAccount()
        val env = FakeEnv(lockEnabled = false, opensWithoutUser = FakeAccounts(actions = mapOf("conta-a" to conta)))

        val outcome = NotificationActionRunner(env, backgroundScope).run(markRead)

        assertEquals(NotificationActionOutcome.Done, outcome)
        assertEquals(listOf("openWithoutUser"), env.log)
        assertEquals(1, conta.received.size)
    }

    @Test
    fun seASessaoNaoAbreAAcaoPedeParaAbrirOAppEORepoeANotificacao() = runTest {
        val env = FakeEnv(lockEnabled = false, opensWithoutUser = null)

        val outcome = NotificationActionRunner(env, backgroundScope).run(markRead)

        assertEquals(NotificationActionOutcome.OpenApp, outcome)
        assertEquals(listOf("openWithoutUser", "abandoned:$canal"), env.log)
    }

    // Sem sessão e com bloqueio

    @Test
    fun semTelaParaADigitalONadaAbreEAcaoPedeParaAbrirOApp() = runTest {
        val conta = FakeAccount()
        val env = FakeEnv(lockEnabled = true, unlocks = FakeAccounts(actions = mapOf("conta-a" to conta)))

        val outcome = NotificationActionRunner(env, backgroundScope).run(markRead, prompt = null)

        assertEquals(NotificationActionOutcome.OpenApp, outcome)
        assertEquals(listOf("abandoned:$canal"), env.log, "nem abre a sessão sem a pessoa nem pede a digital")
        assertTrue(conta.received.isEmpty())
    }

    @Test
    fun comTelaPedeADigitalEAgeSoDepoisDelaEOBloqueioFicaSegurado() = runTest {
        val conta = FakeAccount()
        val env = FakeEnv(lockEnabled = true, unlocks = FakeAccounts(actions = mapOf("conta-a" to conta)))

        val outcome = NotificationActionRunner(env, backgroundScope).run(markRead, prompt)

        assertEquals(NotificationActionOutcome.Done, outcome)
        assertEquals(listOf(prompt), env.prompts)
        assertEquals(listOf("unlock", "hold", "release"), env.log, "segura depois da digital e solta ao acabar")
        assertEquals(0, env.holds)
        assertEquals(1, conta.received.size)
    }

    @Test
    fun digitalCanceladaNaoFazNadaNaoSeguraOBloqueioERepoeANotificacao() = runTest {
        val conta = FakeAccount()
        val env = FakeEnv(lockEnabled = true, unlocks = null)
        env.serving = null

        val outcome = NotificationActionRunner(env, backgroundScope).run(NotificationAction.Reply("conta-a", canal, "oi"), prompt)

        assertEquals(NotificationActionOutcome.Cancelled, outcome)
        assertEquals(listOf("unlock", "abandoned:$canal"), env.log)
        assertEquals(0, env.holds)
        assertTrue(conta.received.isEmpty())
    }

    @Test
    fun marcarComoLidaQueFalhaSoltaOBloqueioNaHoraEOResultadoSobe() = runTest {
        val conta = FakeAccount(NotificationActionOutcome.Failed)
        val env = FakeEnv(lockEnabled = true, unlocks = FakeAccounts(actions = mapOf("conta-a" to conta)))

        val outcome = NotificationActionRunner(env, backgroundScope).run(markRead, prompt)

        assertEquals(NotificationActionOutcome.Failed, outcome)
        assertEquals(0, env.holds)
    }

    @Test
    fun respostaPelaDigitalSeguraOBloqueioAteSairDaFila() = runTest {
        val conta = FakeAccount()
        val contas = FakeAccounts(actions = mapOf("conta-a" to conta))
        val env = FakeEnv(lockEnabled = true, unlocks = contas)

        val outcome = NotificationActionRunner(env, backgroundScope).run(NotificationAction.Reply("conta-a", canal, "oi"), prompt)
        runCurrent()

        assertEquals(NotificationActionOutcome.Done, outcome, "a activity não espera o envio para fechar")
        assertEquals(1, env.holds, "o bloqueio segue segurado enquanto a resposta sai")
        assertEquals(listOf("conta-a" to canal), contas.awaited)

        contas.sent.complete(Unit)
        runCurrent()

        assertEquals(0, env.holds)
        assertEquals(listOf("unlock", "hold", "release"), env.log)
    }

    @Test
    fun respostaQueNaoSaiNoPrazoSoltaOBloqueioMesmoAssim() = runTest {
        val contas = FakeAccounts(actions = mapOf("conta-a" to FakeAccount()))
        val env = FakeEnv(lockEnabled = true, unlocks = contas)

        NotificationActionRunner(env, backgroundScope, settleLimit = 5.seconds).run(NotificationAction.Reply("conta-a", canal, "oi"), prompt)
        runCurrent()
        assertEquals(1, env.holds)

        advanceTimeBy(5.seconds + 1.seconds)
        runCurrent()

        assertEquals(0, env.holds, "passado o prazo o bloqueio volta a contar")
    }

    @Test
    fun respostaRecusadaPelaContaNaoEsperaEnvioNenhum() = runTest {
        val contas = FakeAccounts(actions = mapOf("conta-a" to FakeAccount(NotificationActionOutcome.Rejected)))
        val env = FakeEnv(lockEnabled = true, unlocks = contas)

        val outcome = NotificationActionRunner(env, backgroundScope).run(NotificationAction.Reply("conta-a", canal, "oi"), prompt)
        runCurrent()

        assertEquals(NotificationActionOutcome.Rejected, outcome)
        assertEquals(0, env.holds)
        assertTrue(contas.awaited.isEmpty())
    }

    @Test
    fun respostaPelaSessaoJaAbertaNaoSeguraBloqueioAlgum() = runTest {
        // Só a sessão que a digital abriu para a ação fica segurada; a que já estava aberta segue a política de sempre.
        val contas = FakeAccounts(actions = mapOf("conta-a" to FakeAccount()))
        val env = FakeEnv(lockEnabled = true, serving = contas)

        // A fila de mentira nunca solta: a ação espera por ela só até o teto curto e devolve assim mesmo.
        val outcome = NotificationActionRunner(env, backgroundScope).run(NotificationAction.Reply("conta-a", canal, "oi"), prompt)
        runCurrent()

        assertEquals(NotificationActionOutcome.Done, outcome)
        // Espera a resposta sair (o processo pode ser congelado quando a ação devolve), mas sem segurar o bloqueio.
        assertEquals(listOf("conta-a" to canal), contas.awaited)
        assertTrue(env.log.isEmpty())
    }

    @Test
    fun marcarComoLidaPelaSessaoAbertaNaoEsperaFilaNenhuma() = runTest {
        val contas = FakeAccounts(actions = mapOf("conta-a" to FakeAccount()))
        val env = FakeEnv(lockEnabled = false, serving = contas)

        NotificationActionRunner(env, backgroundScope).run(markRead)

        assertTrue(contas.awaited.isEmpty())
    }

    @Test
    fun acaoQueLancaSoltaOBloqueioEAExcecaoSobe() = runTest {
        val conta = FakeAccount().apply { failure = IllegalStateException("falha de mentira") }
        val env = FakeEnv(lockEnabled = true, unlocks = FakeAccounts(actions = mapOf("conta-a" to conta)))

        // Um escopo comum: o `backgroundScope` do teste dá a falha de um filho como falha do teste, e ela aqui é o esperado.
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        assertFailsWith<IllegalStateException> { NotificationActionRunner(env, scope).run(markRead, prompt) }

        assertEquals(0, env.holds, "uma falha não deixa a sessão aberta sem fim")
    }

    // Push: a conta se escolhe ao agir

    @Test
    fun pushVaiParaAUnicaContaQueTemAConversaJaComAContaNaAcao() = runTest {
        val a = FakeAccount()
        val b = FakeAccount()
        val contas = FakeAccounts(holders = mapOf(canal to listOf("conta-b")), actions = mapOf("conta-a" to a, "conta-b" to b))
        val env = FakeEnv(lockEnabled = false, serving = contas)

        val outcome = NotificationActionRunner(env, backgroundScope).run(pushMarkRead)

        assertEquals(NotificationActionOutcome.Done, outcome)
        assertEquals(listOf<NotificationAction>(pushMarkRead.copy(accountId = "conta-b")), b.received)
        assertTrue(a.received.isEmpty())
    }

    @Test
    fun respostaDePushVaiParaAContaQueTemAConversa() = runTest {
        val a = FakeAccount()
        val contas = FakeAccounts(holders = mapOf(canal to listOf("conta-a")), actions = mapOf("conta-a" to a))
        val env = FakeEnv(lockEnabled = false, serving = contas)

        NotificationActionRunner(env, backgroundScope).run(pushReply)

        assertEquals(listOf<NotificationAction>(pushReply.copy(accountId = "conta-a")), a.received)
        // A resposta consulta a conversa e as permissões da conta: numa sessão recém-aberta, espera a conta lê-las do banco.
        assertEquals(listOf("conta-a" to canal), contas.readied)
    }

    @Test
    fun marcarComoLidaDePushNaoEsperaAContaFicarPronta() = runTest {
        val a = FakeAccount()
        val contas = FakeAccounts(holders = mapOf(canal to listOf("conta-a")), actions = mapOf("conta-a" to a))
        val env = FakeEnv(lockEnabled = false, serving = contas)

        NotificationActionRunner(env, backgroundScope).run(pushMarkRead)

        assertEquals(1, a.received.size)
        assertTrue(contas.readied.isEmpty())
    }

    @Test
    fun pushDeConversaQueNenhumaContaConheceNaoAgeEPedeParaAbrirOApp() = runTest {
        val a = FakeAccount()
        val contas = FakeAccounts(holders = emptyMap(), actions = mapOf("conta-a" to a))
        val env = FakeEnv(lockEnabled = false, serving = contas)

        val outcome = NotificationActionRunner(env, backgroundScope).run(pushMarkRead)

        assertEquals(NotificationActionOutcome.OpenApp, outcome)
        assertTrue(a.received.isEmpty())
        assertEquals(listOf("abandoned:$canal"), env.log)
    }

    @Test
    fun mesmoIdDeCanalEmDuasContasNaoAgeEmNenhumaPelaRegra4() = runTest {
        val a = FakeAccount()
        val b = FakeAccount()
        val contas = FakeAccounts(holders = mapOf(canal to listOf("conta-a", "conta-b")), actions = mapOf("conta-a" to a, "conta-b" to b))
        val env = FakeEnv(lockEnabled = false, serving = contas)

        val outcome = NotificationActionRunner(env, backgroundScope).run(pushReply)

        assertEquals(NotificationActionOutcome.OpenApp, outcome)
        assertTrue(a.received.isEmpty() && b.received.isEmpty())
    }

    @Test
    fun amesmaContaListadaDuasVezesContaComoUmaSo() = runTest {
        val a = FakeAccount()
        val contas = FakeAccounts(holders = mapOf(canal to listOf("conta-a", "conta-a")), actions = mapOf("conta-a" to a))
        val env = FakeEnv(lockEnabled = false, serving = contas)

        assertEquals(NotificationActionOutcome.Done, NotificationActionRunner(env, backgroundScope).run(pushMarkRead))
        assertEquals(1, a.received.size)
    }

    @Test
    fun acaoComContaNaoPerguntaAoBancoQuemTemAConversa() = runTest {
        val contas = FakeAccounts(actions = mapOf("conta-a" to FakeAccount()))
        val env = FakeEnv(lockEnabled = false, serving = contas)

        NotificationActionRunner(env, backgroundScope).run(markRead)

        assertTrue(contas.lookups.isEmpty())
    }

    @Test
    fun pushPelaDigitalEscolheAContaDepoisDeDesbloquearEAgeNela() = runTest {
        val a = FakeAccount()
        val contas = FakeAccounts(holders = mapOf(canal to listOf("conta-a")), actions = mapOf("conta-a" to a))
        val env = FakeEnv(lockEnabled = true, unlocks = contas)

        val outcome = NotificationActionRunner(env, backgroundScope).run(pushReply, prompt)
        runCurrent()

        assertEquals(NotificationActionOutcome.Done, outcome)
        assertEquals(listOf("unlock", "hold"), env.log, "ainda segura: a resposta sai pela conta que se escolheu")
        assertEquals(listOf("conta-a" to canal), contas.awaited)
        assertNull(pushReply.accountId, "a ação original não muda; o que age leva a conta")
        contas.sent.complete(Unit)
    }

    @Test
    fun pushPelaDigitalSemContaCertaPedeParaAbrirOAppJaDesbloqueadoESoltaOBloqueio() = runTest {
        val contas = FakeAccounts(holders = mapOf(canal to listOf("conta-a", "conta-b")))
        val env = FakeEnv(lockEnabled = true, unlocks = contas)

        val outcome = NotificationActionRunner(env, backgroundScope).run(pushMarkRead, prompt)

        assertEquals(NotificationActionOutcome.OpenApp, outcome)
        assertEquals(0, env.holds)
        assertEquals(listOf("unlock", "hold", "release", "abandoned:$canal"), env.log)
    }
}

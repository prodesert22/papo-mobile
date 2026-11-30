package chat.papo.mobile

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.app.RemoteInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import chat.papo.mobile.chat.ActionVariant
import chat.papo.mobile.chat.NotificationAction
import chat.papo.mobile.chat.NotificationActionSpec
import chat.papo.mobile.chat.NotificationTarget
import chat.papo.mobile.platform.NotificationActionActivity
import chat.papo.mobile.platform.NotificationActionReceiver
import chat.papo.mobile.platform.NotificationIntents
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Os botões das notificações no Android de verdade (`Intent`, `Uri` e `RemoteInput` reais, que os testes de unidade da JVM
 * não têm): por onde cada caminho chega ao app (receptor ou activity), o que a leitura da ação aceita e recusa, o que a
 * notificação guarda de si para montar os botões de novo e o toque que abre o app. Só monta e lê `Intent`: não posta
 * notificação nem toca nos dados do app instalado.
 */
@RunWith(AndroidJUnit4::class)
class NotificationIntentsTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val conta = "conta-a"
    private val canal = "7a2e2c1b-2222-4222-8222-222222222222"
    private val mensagem = "5b1d9e7c-3333-4333-8333-333333333333"

    // Um minuto atrás, em milissegundos exatos: o toque no push só aceita hora de envio perto do relógio do aparelho.
    private val alvo = NotificationTarget(mensagem, Instant.fromEpochMilliseconds(System.currentTimeMillis() - 60_000L).toString(), approximate = true)
    private val deConta = NotificationActionSpec(conta, canal, alvo, canReply = true)
    private val deConta2 = NotificationActionSpec("conta-b", canal, alvo, canReply = true)
    private val dePush = NotificationActionSpec(null, canal, alvo, canReply = true)

    private fun withReply(intent: Intent, text: String?): Intent {
        val input = RemoteInput.Builder(NotificationIntents.REPLY_KEY).build()
        val results = Bundle().apply { if (text != null) putCharSequence(NotificationIntents.REPLY_KEY, text) }
        RemoteInput.addResultsToIntent(arrayOf(input), intent, results)
        return intent
    }

    // Por onde chega

    @Test
    fun aVarianteDoReceptorVaiAoReceptorSemAbrirTarefaNova() {
        val intent = NotificationIntents.markReadIntent(context, deConta, ActionVariant.Receiver)

        assertEquals(NotificationActionReceiver::class.java.name, intent.component?.className)
        assertEquals(0, intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    @Test
    fun aVarianteDaActivityVaiAActivityDasAcoesEmTarefaPropria() {
        val intent = NotificationIntents.markReadIntent(context, deConta, ActionVariant.Activity)

        assertEquals(NotificationActionActivity::class.java.name, intent.component?.className)
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test
    fun osDoisCaminhosSaoDoProprioApp() {
        for (variant in ActionVariant.entries) {
            assertEquals(context.packageName, NotificationIntents.markReadIntent(context, deConta, variant).component?.packageName)
            assertEquals(context.packageName, NotificationIntents.replyIntent(context, dePush, variant).component?.packageName)
        }
    }

    @Test
    fun oEnderecoDistingueContaConversaEAcao() {
        val a = NotificationIntents.markReadIntent(context, deConta, ActionVariant.Receiver).data
        val b = NotificationIntents.markReadIntent(context, deConta2, ActionVariant.Receiver).data
        val c = NotificationIntents.replyIntent(context, deConta, ActionVariant.Receiver).data

        assertEquals(3, setOf(a, b, c).size, "duas contas ou duas ações nunca dividem um PendingIntent")
    }

    // Leitura da ação, nas duas variantes

    @Test
    fun marcarComoLidaDeContaVoltaIgualEmQualquerCaminho() {
        for (variant in ActionVariant.entries) {
            val action = NotificationIntents.parseAction(NotificationIntents.markReadIntent(context, deConta, variant))

            assertEquals(NotificationAction.MarkRead(conta, canal, alvo), action)
        }
    }

    @Test
    fun responderDeContaLeOTextoDoCampoEmQualquerCaminho() {
        for (variant in ActionVariant.entries) {
            val intent = withReply(NotificationIntents.replyIntent(context, deConta, variant), "  tudo bem?  ")

            assertEquals(NotificationAction.Reply(conta, canal, "tudo bem?"), NotificationIntents.parseAction(intent))
        }
    }

    @Test
    fun marcarComoLidaDePushVoltaSemContaComOAlvoDoPush() {
        for (variant in ActionVariant.entries) {
            val action = NotificationIntents.parseAction(NotificationIntents.markReadIntent(context, dePush, variant))

            assertEquals(NotificationAction.MarkRead(null, canal, alvo), action)
        }
    }

    @Test
    fun responderDePushLeOTextoSemConta() {
        for (variant in ActionVariant.entries) {
            val intent = withReply(NotificationIntents.replyIntent(context, dePush, variant), "oi")

            assertEquals(NotificationAction.Reply(null, canal, "oi"), NotificationIntents.parseAction(intent))
        }
    }

    @Test
    fun respostaSemTextoOuSoComEspacosNaoValeNada() {
        val intent = NotificationIntents.replyIntent(context, deConta, ActionVariant.Receiver)

        assertNull(NotificationIntents.parseAction(withReply(Intent(intent), null)))
        assertNull(NotificationIntents.parseAction(withReply(Intent(intent), "   ")))
        assertNull(NotificationIntents.parseAction(Intent(intent)), "sem o campo de resposta nem se lê")
    }

    @Test
    fun intentQueNaoEDeUmBotaoNaoValeNada() {
        assertNull(NotificationIntents.parseAction(null))
        assertNull(NotificationIntents.parseAction(Intent(Intent.ACTION_VIEW)))
        assertNull(NotificationIntents.parseAction(Intent("chat.papo.mobile.action.OPEN_CONVERSATION")))
    }

    // O que quem preenche o PendingIntent mutável não pode trocar

    @Test
    fun conversaDosExtrasDiferenteDaDoEnderecoNaoValeNada() {
        val intent = withReply(NotificationIntents.replyIntent(context, deConta, ActionVariant.Receiver), "oi")
            .putExtra("chat.papo.mobile.extra.CONVERSATION_ID", "outra-conversa")

        assertNull(NotificationIntents.parseAction(intent))
    }

    @Test
    fun contaDosExtrasDiferenteDaDoEnderecoNaoValeNada() {
        val intent = NotificationIntents.markReadIntent(context, deConta, ActionVariant.Receiver)
            .putExtra("chat.papo.mobile.extra.ACCOUNT_ID", "conta-b")

        assertNull(NotificationIntents.parseAction(intent))
    }

    @Test
    fun tirarAContaDosExtrasNaoTransformaAcaoDeContaEmAcaoDePush() {
        val intent = NotificationIntents.markReadIntent(context, deConta, ActionVariant.Receiver)
        intent.removeExtra("chat.papo.mobile.extra.ACCOUNT_ID")

        assertNull(NotificationIntents.parseAction(intent), "o endereço é o de uma conta, e o de push tem outro esquema")
    }

    @Test
    fun enderecoDeOutroEsquemaNaoValeNada() {
        val intent = NotificationIntents.markReadIntent(context, dePush, ActionVariant.Receiver)
            .setData(Uri.parse("https://exemplo.test/$canal/$mensagem/MARK_READ"))

        assertNull(NotificationIntents.parseAction(intent))
    }

    @Test
    fun mensagemDosExtrasDiferenteDaDoEnderecoDePushNaoValeNada() {
        val intent = NotificationIntents.markReadIntent(context, dePush, ActionVariant.Receiver)
            .putExtra("chat.papo.mobile.extra.MESSAGE_ID", "outra-mensagem")

        assertNull(NotificationIntents.parseAction(intent))
    }

    @Test
    fun acaoDoEnderecoDiferenteDaDoIntentNaoValeNada() {
        val intent = NotificationIntents.markReadIntent(context, deConta, ActionVariant.Receiver)
            .setAction("chat.papo.mobile.action.REPLY")

        assertNull(NotificationIntents.parseAction(withReply(intent, "oi")))
    }

    @Test
    fun idsForaDoFormatoNaoValem() {
        val ruim = deConta.copy(conversationId = "../x")

        assertNull(NotificationIntents.parseAction(NotificationIntents.markReadIntent(context, ruim, ActionVariant.Receiver)))
        assertNull(NotificationIntents.parseAction(NotificationIntents.markReadIntent(context, dePush.copy(conversationId = "a b"), ActionVariant.Receiver)))
    }

    // O que a notificação guarda de si

    @Test
    fun osExtrasGuardamAsAcoesDeContaEAVariante() {
        val extras = NotificationIntents.specExtras(deConta, ActionVariant.Receiver)

        assertEquals(deConta, NotificationIntents.specOf(extras))
        assertEquals(ActionVariant.Receiver, NotificationIntents.variantOf(extras))
    }

    @Test
    fun osExtrasGuardamAsAcoesDePushSemConta() {
        val extras = NotificationIntents.specExtras(dePush, ActionVariant.Activity)

        val spec = NotificationIntents.specOf(extras)

        assertEquals(dePush, spec)
        assertNull(spec?.accountId)
        assertEquals(ActionVariant.Activity, NotificationIntents.variantOf(extras))
    }

    @Test
    fun osExtrasSemAlvoVoltamSemAlvoEOSemResponderTambem() {
        val spec = NotificationActionSpec(conta, canal, target = null, canReply = false)

        assertEquals(spec, NotificationIntents.specOf(NotificationIntents.specExtras(spec, ActionVariant.Receiver)))
    }

    @Test
    fun notificacaoQueNaoGuardouNadaNaoTemAcoesParaMontar() {
        assertNull(NotificationIntents.specOf(null))
        assertNull(NotificationIntents.specOf(Bundle()))
        assertNull(NotificationIntents.variantOf(null))
        assertNull(NotificationIntents.variantOf(Bundle()))
        assertNull(NotificationIntents.variantOf(Bundle().apply { putString("chat.papo.mobile.spec.VARIANT", "outra") }))
    }

    @Test
    @Suppress("DEPRECATION") // `Bundle.get` sem tipo: o que importa é ler cada valor, de qualquer tipo
    fun osExtrasNaoLevamNadaDaMensagem() {
        val extras = NotificationIntents.specExtras(deConta, ActionVariant.Receiver)

        val values = extras.keySet().mapNotNull { extras.get(it)?.toString() }

        assertTrue(values.all { it in setOf(conta, canal, mensagem, alvo.createdAt, "true", "Receiver") }, values.toString())
    }

    // O app abre

    @Test
    fun abrirOAppPelaAcaoDeContaEOToqueDaNotificacaoDaConta() {
        val action = NotificationAction.MarkRead(conta, canal, alvo)

        val intent = NotificationIntents.openApp(context, action)

        assertNotNull(intent)
        val open = NotificationIntents.parse(intent)
        assertEquals(conta, open?.accountId)
        assertEquals(canal, open?.conversationId)
        assertNull(NotificationIntents.parsePush(intent), "o toque de uma conta não é o de um push")
    }

    @Test
    fun abrirOAppPelaAcaoDePushEOToqueNoPushComCanalMensagemEHora() {
        val action = NotificationAction.MarkRead(null, canal, alvo)

        val intent = NotificationIntents.openApp(context, action)

        assertNotNull(intent)
        val open = NotificationIntents.parsePush(intent)
        assertNull(open?.accountId, "a conta se escolhe depois do desbloqueio")
        assertEquals(canal, open?.conversationId)
        assertEquals(mensagem, open?.target?.messageId)
        assertEquals(alvo.createdAt, open?.target?.createdAt, "a hora de envio volta como estava, e a folga é somada uma vez só")
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test
    fun abrirOAppPelaRespostaDePushAbreSoACoversa() {
        val intent = NotificationIntents.openApp(context, NotificationAction.Reply(null, canal, "oi"))

        val open = NotificationIntents.parsePush(intent)

        assertEquals(canal, open?.conversationId)
        assertNull(open?.target)
    }

    @Test
    fun oToqueDoPushNaoEOToqueDeUmaNotificacaoDeConta() {
        val intent = NotificationIntents.openApp(context, NotificationAction.MarkRead(null, canal, alvo))

        assertFalse(NotificationIntents.parse(intent) != null)
    }
}

package chat.papo.mobile.chat

import chat.papo.mobile.core.parseInstant
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Clock
import kotlin.time.Instant

/** Uma conversa é um canal ou uma conversa direta; muda o canal do Android em que a notificação sai e o título dela. */
enum class ConversationKind { Channel, Dm }

/**
 * A imagem de quem escreveu, como o servidor da conta a entregou (PNG, JPEG, etc., sem reduzir): quem mostra a decodifica
 * e a reduz. Só vive na memória; nunca vai para o disco (regra 8). Compara pelo conteúdo.
 */
class NotificationAvatar(val image: ByteArray) {
    override fun equals(other: Any?): Boolean = other is NotificationAvatar && image.contentEquals(other.image)

    override fun hashCode(): Int = image.contentHashCode()
}

/** Uma mensagem na notificação: quem a enviou, o texto simples (sem marcação) e quando. */
data class NotificationLine(
    val author: String,
    val text: String,
    /** O instante da mensagem; sem ele (data ilegível) quem mostra usa a hora de agora. */
    val at: Instant?,
    /**
     * Quem escreveu, de um jeito que não muda de uma mensagem para outra (usuário, ou webhook e nome); duas linhas com a
     * mesma chave são da mesma pessoa. Nulo quando o autor é desconhecido.
     */
    val authorKey: String? = null,
    /** A imagem do autor, se o app a tinha a tempo; sem ela quem mostra usa a inicial do nome. */
    val avatar: NotificationAvatar? = null,
    /** É uma resposta do próprio usuário, dada pela notificação: quem mostra a põe como "Você", sem imagem. */
    val fromMe: Boolean = false,
    /**
     * O id da mensagem desta linha (na resposta do próprio usuário, o id local dela); quem mostra o guarda na notificação para
     * saber, quando um push da mesma conversa chega, se a mensagem já está nela. Nulo onde a linha não vem de uma mensagem.
     */
    val messageId: String? = null,
    /**
     * A miniatura do anexo (foto, GIF ou capa de vídeo) que a notificação mostra. Só se a mensagem tem um anexo que pode aparecer e a
     * miniatura chegou a tempo; quem mostra só a usa se [SystemNotifier.imagesAllowed]. O Android troca o texto de uma linha pela
     * imagem: sem [imageLabel] o [text] é só o rótulo do anexo ("📷 Foto") e a imagem fica no lugar dele; com [imageLabel] o [text] é a
     * legenda, e a imagem vai numa linha só dela, logo antes, como no Discord (recolhida, o Android a mostra pequena à direita).
     */
    val image: NotificationImage? = null,
    /**
     * O rótulo da linha só da [image] ("📷 Foto"), quando a mensagem tem texto ([captionImageLabel]): o que o Android mostra onde a
     * imagem não aparece. Nulo quando o [text] já é o rótulo (mensagem sem texto) ou sem [image].
     */
    val imageLabel: String? = null,
)

/**
 * De onde vem o ícone grande da notificação (a versão recolhida): a imagem, ou, sem ela, as iniciais de [text] numa cor
 * que só depende de [colorSeed], como no resto do app. Quem mostra decodifica e desenha; nada disso vai para o disco.
 */
sealed interface NotificationIcon {
    data class Image(val avatar: NotificationAvatar) : NotificationIcon

    data class Initials(val text: String, val colorSeed: String) : NotificationIcon
}

/**
 * O que a notificação diz da conta, lido a cada troca porque o usuário pode mudar o rótulo e o servidor, o nome e o ícone.
 * [serverName] é o nome da conta como o app a mostra (o rótulo que o usuário deu, ou o nome do servidor).
 */
data class NotificationAccountInfo(
    val serverName: String,
    val serverIcon: NotificationAvatar?,
    val username: String,
    /** Há mais de uma conta no aparelho: só então o `@usuário` entra na notificação. */
    val multipleAccounts: Boolean,
)

/**
 * O que abrir quando se toca na notificação: a mensagem mais nova da conversa. [createdAt] é um instante ISO 8601.
 * Com [approximate], ele é o da linha da caixa, um pouco depois da mensagem (ver `ChatStore.locate`); sem ele, é o da
 * própria mensagem.
 */
data class NotificationTarget(val messageId: String, val createdAt: String, val approximate: Boolean)

/**
 * A notificação de uma conversa de uma conta, inteira: quem a recebe a mostra no lugar da anterior da mesma conversa.
 * Nada aqui vale para outra conta: o par ([accountId], [conversationId]) a identifica, e o mesmo id de conversa em outra
 * conta é outra notificação.
 */
data class ConversationNotification(
    val accountId: String,
    /** O nome da conta para quem lê (servidor e `@usuário`); é o título do grupo de notificações dela. */
    val accountLabel: String,
    val conversationId: String,
    val kind: ConversationKind,
    /** Nome do canal (sem o `#`) ou da pessoa da conversa direta. */
    val title: String,
    /** As últimas mensagens, da mais antiga à mais nova; nunca vazia. */
    val messages: List<NotificationLine>,
    /** Menções não lidas da conversa (em conversa direta, as mensagens não lidas). Com 1 ou mais, a notificação conta no selo. */
    val mentionCount: Int,
    val target: NotificationTarget,
    /** O título da conversa: `Servidor #canal`, ou o servidor numa conversa direta (ver [notificationHeading]). */
    val heading: String,
    /** O texto pequeno: o `@usuário` (só com mais de uma conta); nulo se não há. */
    val subText: String?,
    /** O ícone grande da versão recolhida: o do servidor num canal, a foto da pessoa numa conversa direta. */
    val largeIcon: NotificationIcon,
    /** Como o próprio usuário aparece nas respostas dadas pela notificação ("Você"). */
    val selfName: String,
    /** A conta pode, com certeza, enviar nesta conversa: só então a notificação oferece "Responder" (ver [offersReply]). */
    val canReply: Boolean,
    /**
     * Toca e vibra. Falso numa troca que só atualiza o que já está na barra (a foto que chegou depois, uma resposta
     * dada ou a notificação que voltou depois de uma falha): o canal já avisou da mensagem.
     */
    val alert: Boolean,
    /** A foto da própria conta, para as respostas dadas pela notificação; sem ela o sistema desenha a inicial de [selfName]. */
    val selfAvatar: NotificationAvatar? = null,
    /** Sem som nem vibração: a conta desligou o som das notificações nas preferências que o servidor guarda. */
    val silent: Boolean = false,
    /**
     * Só o aviso genérico, sem autor, texto nem foto: a conta desligou a prévia das mensagens nas preferências que o servidor
     * guarda. Soma-se ao "Conteúdo nas notificações" do app, que vale para todas as contas.
     */
    val hideContent: Boolean = false,
)

/**
 * O começo da marca (`tag`) que o servidor põe na notificação de push de cada mensagem da conversa [conversationId], quando o
 * Android mostra o push sozinho: `papo:<canal>:<mensagem>`. Cada mensagem tem a sua. A notificação que o app monta de um push
 * é uma por conversa ([pushTag]); [isPushTagOf] acha as duas.
 */
fun pushTagPrefix(conversationId: String): String = "papo:$conversationId:"

/**
 * Notificações do sistema (a área de notificações do aparelho). A implementação mora na plataforma, e quem decide se
 * uma mensagem notifica é o [NotificationDispatcher]; aqui só se mostra e se tira. Todas as operações têm como chave a
 * conta, nunca só a conversa.
 */
interface SystemNotifier {
    /** O sistema deixa o app notificar? Falso sem a permissão ou com as notificações do app desligadas no aparelho. */
    fun isPermissionGranted(): Boolean

    /**
     * A notificação pode levar a miniatura de um anexo ([NotificationLine.image])? Falso onde a plataforma não a mostra, com o
     * conteúdo das notificações escondido e com o app bloqueado (a plataforma deixa de servir as imagens, que só vivem na memória):
     * quem decide não busca a miniatura. Ler de novo a cada notificação: muda com o bloqueio.
     */
    fun imagesAllowed(): Boolean = false

    /** Mostra a notificação da conversa, ou troca a que já estava. Sem permissão, não faz nada. */
    suspend fun post(notification: ConversationNotification)

    /** Tira a notificação da conversa [conversationId] da conta [accountId], se existe. */
    fun cancelConversation(accountId: String, conversationId: String)

    /**
     * Tira as notificações de push da conversa [conversationId], a que o app montou ([postPush], marcada com [pushTag]) e as
     * que o Android mostrou sozinho ([pushTagPrefix]). O push não diz de que conta é: vale para a conversa com esse id, e o
     * mesmo id em outra conta só existiria no mesmo servidor, onde é a mesma conversa.
     */
    fun cancelPushes(accountId: String, conversationId: String)

    /**
     * Mostra a notificação de um push de mensagem, no lugar do aviso que o Android mostraria sozinho, com "Marcar como
     * lida" e "Responder". Uma notificação por conversa ([pushTag]): se a conversa já tem a notificação na barra, a mensagem
     * entra nela como mais uma linha (até [NotificationDispatcher.MAX_LINES]) e toca de novo. Roda sem sessão e até com o app
     * bloqueado: só lê o que o push traz, o que a própria notificação já mostra e as escolhas de privacidade que não são dados
     * de conta (nada é guardado fora da notificação). [variant] diz por onde os botões chegam ao app. Sem permissão, não faz nada.
     *
     * Uma conversa que o app já avisou ([post]) não ganha uma segunda notificação: com uma só notificação do app para a conversa
     * (uma conta) a mensagem do push entra nela, ou, se ela já tem a mensagem, nada acontece; com mais de uma (duas contas do
     * mesmo servidor no mesmo canal) o push não sabe de que conta é e mostra a dele ([placePush]). Quando [post] vem depois, a
     * notificação do app substitui a do push e traz as linhas dela que o app ainda não tem ([carryPushLines]).
     */
    suspend fun postPush(push: PushNotification, variant: ActionVariant)

    /**
     * Refaz, sem tocar de novo, a linha que [postPush] acabou de pôr e o cabeçalho da notificação com o que uma sessão sabe da
     * conversa ([detail]): título "Servidor #canal", foto do servidor e a foto e o nome de quem escreveu. Só troca a
     * notificação que ainda está na barra e cuja linha mais nova é a deste push: se a pessoa já a tocou ou a dispensou, ou outro
     * push a trocou, não faz nada. Se o push entrou na notificação do app, refaz só a linha dele ali. Com o conteúdo das
     * notificações escondido não muda nada.
     */
    suspend fun refinePush(push: PushNotification, detail: PushDetail)

    /**
     * O app bloqueou e a sessão vai fechar: troca, nas notificações que estão na barra, o caminho de "Marcar como lida" e
     * de "Responder" para [ActionVariant.Activity], sem tocar de novo. Sem sessão o botão não age sozinho: ele pede a
     * digital e só então age. As notificações que já usam esse caminho ficam como estão.
     */
    fun moveActionsToUnlock()

    /**
     * Repõe, sem tocar, as notificações da conversa [conversationId] (a do app da conta [accountId], se informada, e as de
     * push) como estão: depois de uma resposta que não saiu o campo de resposta do Android fica "enviando" até a
     * notificação ser trocada. Com [failure], as notificações de push passam a mostrar esse texto no lugar da mensagem.
     */
    fun restoreConversation(accountId: String?, conversationId: String, failure: String? = null)

    /** Tira todas as notificações da conta [accountId]; os canais dela continuam. */
    fun cancelAccount(accountId: String)

    /** A conta saiu do app: tira as notificações dela e apaga o grupo, os canais e os atalhos de conversa que ela tinha no sistema. */
    fun removeAccount(accountId: String)

    /**
     * Apaga os atalhos de conversa de todas as contas, que o sistema guarda fora da cifra do app para mostrar as notificações como
     * conversas: ao esconder sempre o conteúdo das notificações e ao apagar os dados locais. Não lança.
     */
    fun forgetConversations() {}
}

/**
 * A permissão de notificar, para a interface pedi-la. No Android 13 ou mais ela se pede em tempo de execução; antes
 * disso só o desligar nas configurações do aparelho tira o direito de notificar.
 */
interface NotificationPermission {
    /** O app pode notificar agora. Muda quando a pessoa responde ao pedido e [refresh] relê. */
    val granted: StateFlow<Boolean>

    /** A plataforma tem um pedido de permissão a mostrar (no Android, a partir da versão 13) e o app ainda não a tem. */
    val canRequest: Boolean

    /** Mostra o pedido do sistema e devolve se o app pode notificar depois dele. Sem tela para o pedido, devolve o que já era. */
    suspend fun request(): Boolean

    /** Abre as configurações de notificação do app no sistema. */
    fun openSettings()

    /** Relê o estado (a pessoa pode ter mudado nas configurações do sistema). */
    fun refresh()
}

/** O que uma conta precisa para notificar o sistema: quem mostra e os textos que a decisão escreve. */
class SystemNotifications(val notifier: SystemNotifier, val texts: NotificationTexts)

/** Os textos que a decisão de notificar escreve sozinha; vêm do arquivo de strings (regra 10), não do código. */
data class NotificationTexts(
    /** No lugar do texto de um anexo que o servidor marcou como sensível ou bloqueou (não se diz o que ele é). */
    val attachment: String,
    /** Quem enviou ou foi mencionado e o app não conhece. */
    val unknownUser: String,
    /** Quem aparece como autor da resposta dada pela notificação. */
    val you: String,
    /** No lugar do texto de uma resposta que não saiu; não repete o que a pessoa escreveu. */
    val replyFailed: String,
    /** O que a linha de uma mensagem sem texto diz: o tipo do anexo, ou o embed. */
    val labels: AttachmentLabels,
)

/**
 * Um pedido para abrir uma conversa, vindo de tocar numa notificação. Os campos já passaram por [NotificationOpen.parse]
 * ou por [NotificationOpen.fromPush].
 *
 * [accountId] é nulo no toque numa notificação de push que o Android mostrou sozinho: o que o servidor manda diz o canal
 * e a mensagem, mas não de que servidor nem de que usuário, e o app escolhe a conta ([chat.papo.mobile.push.accountForPush]).
 */
data class NotificationOpen(
    val accountId: String?,
    val conversationId: String,
    val target: NotificationTarget?,
) {
    companion object {
        private const val MAX_ID = 64
        private const val MAX_INSTANT = 40
        private val safeId = Regex("[0-9A-Za-z_-]+")

        /**
         * Lê o que a notificação levou no pedido. O que vem de fora do app não é confiável: sem conta ou conversa, ou com
         * id fora do formato dos ids do servidor, o pedido não vale (null); mensagem sem instante legível (ou o
         * contrário) abre só a conversa. Não confere se a conta existe: isso é de quem a abre.
         */
        fun parse(
            accountId: String?,
            conversationId: String?,
            messageId: String?,
            createdAt: String?,
            approximate: Boolean,
        ): NotificationOpen? {
            if (accountId == null || !isSafeId(accountId)) return null
            return parseConversation(accountId, conversationId, messageId, createdAt, approximate)
        }

        /**
         * Como [parse], para o que o botão de um push traz: sem conta (o push não diz de que servidor nem de que usuário é),
         * que se escolhe quando a ação roda. Os ids e o instante passam pela mesma conferência.
         */
        fun parseOfPush(conversationId: String?, messageId: String?, createdAt: String?, approximate: Boolean): NotificationOpen? =
            parseConversation(null, conversationId, messageId, createdAt, approximate)

        private fun parseConversation(
            accountId: String?,
            conversationId: String?,
            messageId: String?,
            createdAt: String?,
            approximate: Boolean,
        ): NotificationOpen? {
            if (conversationId == null || !isSafeId(conversationId)) return null
            val instant = createdAt?.takeIf { it.length <= MAX_INSTANT && parseInstant(it) != null }
            val target = if (messageId != null && isSafeId(messageId) && instant != null) {
                NotificationTarget(messageId, instant, approximate)
            } else {
                null
            }
            return NotificationOpen(accountId, conversationId, target)
        }

        /**
         * Lê o toque numa notificação de push, que traz o id do canal ou da conversa direta (`channel_id`) e, se o servidor
         * o mandou, o da mensagem (`message_id`). O que vem de fora não é confiável: um canal fora do formato dos ids do
         * servidor invalida o pedido (null).
         *
         * O push não diz quando a mensagem foi criada, e abrir uma mensagem pede o instante. O que ele tem é a hora em que o
         * FCM o enviou ([sentAtMillis], `google.sent_time`), um pouco depois da mensagem: serve de instante aproximado,
         * como o da linha da caixa de notificações (ver `ChatStore.locate`). Sem mensagem de id válido, ou sem hora
         * plausível (depois de [PLAUSIBLE_FROM_MILLIS] e, no máximo, [MAX_AHEAD_MILLIS] à frente de [nowMillis]), abre só
         * a conversa. A hora ganha [SKEW_MILLIS] de folga, para um relógio do servidor um pouco adiantado não deixar a
         * mensagem fora da página que a procura.
         */
        fun fromPush(
            channelId: String?,
            messageId: String? = null,
            sentAtMillis: Long? = null,
            nowMillis: Long = Clock.System.now().toEpochMilliseconds(),
        ): NotificationOpen? {
            val conversation = channelId?.takeIf(::isSafeId) ?: return null
            val sent = sentAtMillis?.takeIf { it in PLAUSIBLE_FROM_MILLIS..(nowMillis + MAX_AHEAD_MILLIS) }
            val target = if (messageId != null && isSafeId(messageId) && sent != null) {
                NotificationTarget(messageId, Instant.fromEpochMilliseconds(sent + SKEW_MILLIS).toString(), approximate = true)
            } else {
                null
            }
            return NotificationOpen(accountId = null, conversationId = conversation, target = target)
        }

        /** 2020-01-01: antes disso não havia este app nem este servidor, então uma hora menor é lixo, não um envio. */
        private const val PLAUSIBLE_FROM_MILLIS = 1_577_836_800_000L

        /** Quanto uma hora de envio pode estar à frente do relógio do aparelho (relógios diferentes) sem deixar de valer. */
        private const val MAX_AHEAD_MILLIS = 5 * 60 * 1000L

        internal const val SKEW_MILLIS = 2_000L

        /** [value] tem o formato dos ids do servidor (sem isso, nada que vem de fora vira endereço, marca ou extra). */
        internal fun isSafeId(value: String?): Boolean = value != null && value.length <= MAX_ID && safeId.matches(value)
    }
}

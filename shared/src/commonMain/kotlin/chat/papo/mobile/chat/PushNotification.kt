package chat.papo.mobile.chat

import kotlin.time.Instant

/** A chave do dado do push com o id do canal ou da conversa direta (`Data.channel_id` do papo-push). */
const val PUSH_DATA_CHANNEL = "channel_id"

/** A chave do dado do push com o id da mensagem. */
const val PUSH_DATA_MESSAGE = "message_id"

/**
 * A marca (`tag`) da notificação de push da mensagem [messageId] do canal [channelId]: `papo:<canal>:<mensagem>`, que o
 * [pushTagPrefix] do canal alcança. É sempre montada daqui, dos dados do push, e não lida do que o servidor mandar: só
 * assim [SystemNotifier.cancelPushes] acha a notificação também com um servidor que não marca os pushes.
 */
fun pushTag(channelId: String, messageId: String): String = pushTagPrefix(channelId) + messageId

/**
 * Um push de mensagem que o app mostra ele mesmo ([SystemNotifier.postPush]), já conferido por [readPush]. [title] e [body]
 * são o que o servidor mandou (a prévia que ele escolheu) e vão como texto, nunca como marcação.
 */
data class PushNotification(
    val channelId: String,
    val messageId: String,
    val title: String,
    val body: String,
    /** A hora em que o FCM enviou o push (`google.sent_time`), em milissegundos; nula se não veio. */
    val sentAtMillis: Long?,
) {
    val tag: String get() = pushTag(channelId, messageId)

    /**
     * A mensagem que "Marcar como lida" leva: a que o push anuncia, com o instante aproximado do toque no push
     * ([NotificationOpen.fromPush]). Sem hora de envio plausível, vale a hora em que o push chegou ([nowMillis]): a leitura
     * só usa o id da mensagem, e o instante aproximado nunca vai na marca de leitura.
     */
    fun target(nowMillis: Long): NotificationTarget =
        NotificationOpen.fromPush(channelId, messageId, sentAtMillis, nowMillis)?.target
            ?: NotificationTarget(messageId, Instant.fromEpochMilliseconds(nowMillis).toString(), approximate = true)

    /** As ações desta notificação: sem conta (o push não diz de que conta é) e com "Responder" (a permissão se vê ao agir). */
    fun actionSpec(nowMillis: Long): NotificationActionSpec = NotificationActionSpec(null, channelId, target(nowMillis), canReply = true)
}

/**
 * Lê um push de mensagem que dá para mostrar: tem algum texto ([title] ou [body], do bloco de notificação) e os ids do canal
 * e da mensagem em [data], no formato dos ids do servidor. O que vem de fora não é confiável: sem isso o push não é do app
 * (nulo) e quem chamou o deixa para o Android mostrar, como sempre. Uma mensagem só de dados, sem texto, também não tem o
 * que mostrar.
 */
fun readPush(title: String?, body: String?, data: Map<String, String>, sentAtMillis: Long?): PushNotification? {
    if (title.isNullOrBlank() && body.isNullOrBlank()) return null
    val channel = data[PUSH_DATA_CHANNEL]?.takeIf { NotificationOpen.isSafeId(it) } ?: return null
    val message = data[PUSH_DATA_MESSAGE]?.takeIf { NotificationOpen.isSafeId(it) } ?: return null
    return PushNotification(channel, message, title.orEmpty(), body.orEmpty(), sentAtMillis?.takeIf { it > 0L })
}

/**
 * Os últimos pushes já mostrados, para o mesmo push entregue duas vezes não tocar de novo. O Firebase faz isso pelo
 * `google.message_id` (os dez últimos) no caminho que o app deixa de usar; este é o substituto, com [capacity] chaves.
 * Não é seguro entre threads: o serviço do FCM entrega as mensagens numa só (e quem chamar sincroniza, se mudar isso).
 */
class RecentPushes(private val capacity: Int = 32) {
    private val keys = ArrayDeque<String>()

    /** Verdadeiro na primeira vez que [key] aparece; falso se ela ainda está entre as últimas [capacity]. */
    fun firstSight(key: String): Boolean {
        if (key in keys) return false
        if (keys.size >= capacity) keys.removeFirst()
        keys.addLast(key)
        return true
    }
}

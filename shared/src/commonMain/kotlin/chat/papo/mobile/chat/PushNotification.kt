package chat.papo.mobile.chat

import kotlin.time.Instant

/** A chave do dado do push com o id do canal ou da conversa direta (`Data.channel_id` do papo-push). */
const val PUSH_DATA_CHANNEL = "channel_id"

/** A chave do dado do push com o id da mensagem. */
const val PUSH_DATA_MESSAGE = "message_id"

/** A chave do dado do push com o id da linha da caixa de notificações; só vem quando o servidor criou a linha. */
const val PUSH_DATA_NOTIFICATION = "notification_id"

/**
 * Quem escreveu e o que escreveu, como o app separa o que o servidor monta do push. O papo-push manda, no título, o nome do
 * autor e, no corpo, conforme `PUSH_PREVIEW`: `full` = `autor: prévia`, `generic` = `autor enviou uma mensagem`, `hidden` =
 * `Nova mensagem`. Reconhece só estes formatos: o que não casa fica inteiro no [text], com o [title] como autor.
 */
data class PushText(val author: String, val text: String)

/** Separa o autor do texto, para a linha da notificação mostrar o nome em destaque sem repeti-lo no texto. */
fun splitPush(title: String, body: String): PushText {
    if (title.isBlank()) return PushText("", body)
    for (separator in listOf(": ", " ")) {
        val prefix = title + separator
        if (body.startsWith(prefix) && body.length > prefix.length) return PushText(title, body.removePrefix(prefix))
    }
    return PushText(title, body)
}

/**
 * A marca (`tag`) da notificação de push da conversa [conversationId]: `papo:<canal>`. Uma notificação por conversa: as
 * mensagens entram nela como linhas. É sempre montada daqui, dos dados do push, e não lida do que o servidor mandar: só
 * assim [SystemNotifier.cancelPushes] acha a notificação também com um servidor que não marca os pushes.
 */
fun pushTag(conversationId: String): String = "papo:$conversationId"

/**
 * [tag] é a marca de um push da conversa [conversationId]: a de agora ([pushTag]) ou a de uma notificação por mensagem
 * (`papo:<canal>:<mensagem>`, [pushTagPrefix]), que o servidor marca quando o Android mostra o push sozinho.
 */
fun isPushTagOf(tag: String?, conversationId: String): Boolean =
    tag != null && (tag == pushTag(conversationId) || tag.startsWith(pushTagPrefix(conversationId)))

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
    /** O id da linha da caixa de notificações desta mensagem; nulo quando o servidor não criou linha (ver [PUSH_DATA_NOTIFICATION]). */
    val notificationId: String? = null,
) {
    val tag: String get() = pushTag(channelId)

    /** O autor e o texto do push, separados ([splitPush]). */
    val text: PushText get() = splitPush(title, body)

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
    val notification = data[PUSH_DATA_NOTIFICATION]?.takeIf { NotificationOpen.isSafeId(it) }
    return PushNotification(channel, message, title.orEmpty(), body.orEmpty(), sentAtMillis?.takeIf { it > 0L }, notification)
}

/**
 * As linhas da notificação de uma conversa depois de [added]: a linha de mesmo id de [existing] é trocada no lugar (o mesmo
 * push entregue de novo, ou a linha refeita com a foto), senão [added] entra no fim; no máximo [max] ficam, as mais novas.
 * [idOf] dá o id da mensagem de uma linha; linhas sem id nunca se trocam.
 */
fun <T> mergePushLines(existing: List<T>, added: T, max: Int, idOf: (T) -> String?): List<T> {
    val id = idOf(added)
    val at = if (id == null) -1 else existing.indexOfFirst { idOf(it) == id }
    val merged = if (at >= 0) existing.toMutableList().also { it[at] = added } else existing + added
    return merged.takeLast(max)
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

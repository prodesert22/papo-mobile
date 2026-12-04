package chat.papo.mobile.chat

import chat.papo.mobile.account.ServerUrl
import kotlin.time.Instant

/** A chave do dado do push com o id do canal ou da conversa direta (`Data.channel_id` do papo-push). */
const val PUSH_DATA_CHANNEL = "channel_id"

/** A chave do dado do push com o id da mensagem. */
const val PUSH_DATA_MESSAGE = "message_id"

/** A chave do dado do push com o id da linha da caixa de notificações; só vem quando o servidor criou a linha. */
const val PUSH_DATA_NOTIFICATION = "notification_id"

/** A chave do dado do push com o id do usuário que escreveu; só numa mensagem de usuário, de um servidor que a manda. */
const val PUSH_DATA_AUTHOR = "author_id"

/** A chave do dado do push com o id do webhook que escreveu; só numa mensagem de webhook, de um servidor que a manda. */
const val PUSH_DATA_WEBHOOK = "webhook_id"

/**
 * A chave do dado do push com a imagem de quem escreveu: num servidor com `PUBLIC_URL`, o endereço completo (usuário ou webhook);
 * antes, só num webhook, o `avatar_url` do autor externo (o caminho `/webhooks/<id>/avatar` ou o endereço de fora).
 */
const val PUSH_DATA_AUTHOR_AVATAR = "author_avatar_url"

/** A chave do endereço público do servidor ([ServerUrl.value]); vem sempre com [PUSH_DATA_RECIPIENT], de um servidor com `PUBLIC_URL`. */
const val PUSH_DATA_SERVER_URL = "server_url"

/** A chave do id do usuário que recebe o push: com [PUSH_DATA_SERVER_URL], diz de que conta do aparelho ele é. */
const val PUSH_DATA_RECIPIENT = "recipient_id"

/** A chave do nome do servidor (até 128 bytes, cortado pelo servidor). */
const val PUSH_DATA_SERVER_NAME = "server_name"

/** A chave do tipo da conversa: `dm`, ou o tipo do canal (`text`, `voice`). */
const val PUSH_DATA_CHANNEL_TYPE = "channel_type"

/** A chave do nome do canal (até 128 bytes); não vem numa conversa direta. */
const val PUSH_DATA_CHANNEL_NAME = "channel_name"

/** A chave do nome de exibição de quem escreveu (apelido ou nome; num webhook, o do autor externo; até 256 bytes). */
const val PUSH_DATA_AUTHOR_NAME = "author_name"

/** O tamanho de um nome que o push traz; o servidor corta em 256 bytes, e mais que isto não é de um servidor que segue a regra. */
private const val MAX_PUSH_NAME = 512

/** O tamanho que o `avatar_url` de um push pode ter; passou disso, não vale (as regras de [avatarSourceOf] decidem o resto). */
private const val MAX_PUSH_AVATAR_URL = 2048

/**
 * Quem escreveu e o que escreveu, como o app separa o que o servidor monta do push. O papo-push manda, no título, o nome do
 * autor e, no corpo, conforme `PUSH_PREVIEW`: `full` = `autor: prévia`, `generic` = `autor enviou uma mensagem`, `hidden` =
 * `Nova mensagem`. Reconhece só estes formatos: o que não casa fica inteiro no [text], com o [title] como autor. Uma
 * mensagem sem texto (só anexo ou embed) chega como `autor: ` e fica com o [text] vazio.
 */
data class PushText(val author: String, val text: String)

/** Separa o autor do texto, para a linha da notificação mostrar o nome em destaque sem repeti-lo no texto. */
fun splitPush(title: String, body: String): PushText {
    if (title.isBlank()) return PushText("", body)
    // `autor: ` e a prévia vazia: o espaço do fim pode se perder no caminho, e sem esta conferência sobraria só os dois pontos.
    if (body.startsWith("$title:") && body.substring(title.length + 1).isBlank()) return PushText(title, "")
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
    /** Quem escreveu, numa mensagem de usuário ([PUSH_DATA_AUTHOR]); nulo num webhook ou num servidor que não o manda. */
    val authorId: String? = null,
    /** O webhook que escreveu ([PUSH_DATA_WEBHOOK]); nulo numa mensagem de usuário ou num servidor que não o manda. */
    val webhookId: String? = null,
    /** A imagem de quem escreveu ([PUSH_DATA_AUTHOR_AVATAR]), ainda não conferida: quem a pede passa por [pushAvatarRequest]. */
    val authorAvatarUrl: String? = null,
    /** O endereço do servidor ([PUSH_DATA_SERVER_URL]), já normalizado; vem sempre com [recipientId]. */
    val serverUrl: String? = null,
    /** Quem recebe ([PUSH_DATA_RECIPIENT]); com [serverUrl], acha a conta do aparelho. */
    val recipientId: String? = null,
    /** O nome do servidor ([PUSH_DATA_SERVER_NAME]), já limpo; nulo se não veio. */
    val serverName: String? = null,
    /** O tipo da conversa ([PUSH_DATA_CHANNEL_TYPE]); nulo se não veio ou não é conhecido. */
    val kind: ConversationKind? = null,
    /** O nome do canal ([PUSH_DATA_CHANNEL_NAME]), já limpo; nulo numa conversa direta ou se não veio. */
    val channelName: String? = null,
    /** O nome de exibição de quem escreveu ([PUSH_DATA_AUTHOR_NAME]), já limpo; nulo se não veio. */
    val authorName: String? = null,
) {
    val tag: String get() = pushTag(channelId)

    /** O autor e o texto do push, separados ([splitPush]). */
    val text: PushText get() = splitPush(title, body)

    /**
     * De onde a conta de uma sessão pega a imagem de quem escreveu, pela regra de sempre ([avatarSourceOf]); nulo se o push não diz
     * quem escreveu. O endereço completo da imagem do próprio webhook ([serverUrl] + `/webhooks/<id>/avatar`) vale como o caminho
     * dele: a sessão a pede ao servidor da conta, pelo id, e não ao endereço que o push traz.
     */
    val authorSource: AvatarSource? get() {
        if (authorId == null && webhookId == null) return null
        val url = authorAvatarUrl
        val relative = if (url != null && serverUrl != null && url.startsWith("$serverUrl/")) url.substring(serverUrl.length) else url
        return avatarSourceOf(authorId, webhookId, relative)
    }

    /**
     * A chave de quem escreveu ([authorKeyOf]), a mesma que o app dá ao autor da mensagem: num webhook vai com o nome do título,
     * que é o nome do autor externo. Nula se o push não diz quem escreveu.
     */
    val authorKey: String? get() = if (authorId == null && webhookId == null) null else authorKeyOf(authorId, webhookId, title)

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
 * que mostrar. Quem escreveu (usuário ou webhook) só vale com o id no formato dos do servidor, e o webhook ganha do usuário.
 *
 * O contexto de exibição (servidor com `PUBLIC_URL`) também é conferido: o endereço do servidor só vale normalizado como o app
 * guarda os seus ([ServerUrl.parse]) e junto com o id de quem recebe (um sem o outro sai); os nomes são limpos como o texto das
 * notificações; o nome do canal sai numa conversa direta. O endereço da imagem só é conferido por quem a pede ([pushAvatarRequest]).
 */
fun readPush(title: String?, body: String?, data: Map<String, String>, sentAtMillis: Long?): PushNotification? {
    if (title.isNullOrBlank() && body.isNullOrBlank()) return null
    val channel = data[PUSH_DATA_CHANNEL]?.takeIf { NotificationOpen.isSafeId(it) } ?: return null
    val message = data[PUSH_DATA_MESSAGE]?.takeIf { NotificationOpen.isSafeId(it) } ?: return null
    val notification = data[PUSH_DATA_NOTIFICATION]?.takeIf { NotificationOpen.isSafeId(it) }
    val webhook = data[PUSH_DATA_WEBHOOK]?.takeIf { NotificationOpen.isSafeId(it) }
    val author = data[PUSH_DATA_AUTHOR]?.takeIf { webhook == null && NotificationOpen.isSafeId(it) }
    val avatarUrl = data[PUSH_DATA_AUTHOR_AVATAR]?.takeIf { (webhook != null || author != null) && it.isNotEmpty() && it.length <= MAX_PUSH_AVATAR_URL }
    val server = data[PUSH_DATA_SERVER_URL]?.takeIf { it.length <= MAX_PUSH_AVATAR_URL }
        ?.let { (ServerUrl.parse(it) as? ServerUrl.Parsed.Ok)?.url?.value?.takeIf { normalized -> normalized == it } }
    val recipient = data[PUSH_DATA_RECIPIENT]?.takeIf { NotificationOpen.isSafeId(it) }
    val paired = server != null && recipient != null
    val kind = when (data[PUSH_DATA_CHANNEL_TYPE]) {
        "dm" -> ConversationKind.Dm
        "text", "voice" -> ConversationKind.Channel
        else -> null
    }
    return PushNotification(
        channel, message, title.orEmpty(), body.orEmpty(), sentAtMillis?.takeIf { it > 0L }, notification,
        authorId = author, webhookId = webhook, authorAvatarUrl = avatarUrl,
        serverUrl = server.takeIf { paired },
        recipientId = recipient.takeIf { paired },
        serverName = pushName(data[PUSH_DATA_SERVER_NAME]),
        kind = kind,
        channelName = pushName(data[PUSH_DATA_CHANNEL_NAME]).takeIf { kind != ConversationKind.Dm },
        authorName = pushName(data[PUSH_DATA_AUTHOR_NAME]),
    )
}

/** Um nome do push, limpo como os das notificações; nulo se não veio, é grande demais ou não sobra nada. */
private fun pushName(raw: String?): String? = raw?.takeIf { it.length <= MAX_PUSH_NAME }?.let { notificationName(it, "") }?.ifEmpty { null }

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
 * O horário da linha de um push refeita com a foto de quem escreveu ([gainsPicture]). O Android não redesenha o avatar de uma
 * linha trocada por outra com o mesmo texto, o mesmo horário e o mesmo nome: reaproveita o desenho de antes, com a inicial, e a
 * foto nunca aparece. Um milissegundo de diferença basta para ele desenhar a linha de novo, sem tocar nem piscar. Sem foto
 * nova, ou se o horário já é outro que o da linha na barra ([shownAt]), fica [at].
 */
fun refinedLineTime(at: Long, shownAt: Long?, gainsPicture: Boolean): Long = if (gainsPicture && shownAt == at) at + 1 else at

/**
 * A marca (`tag`) da notificação que o app monta, com o tempo real, para a conversa [conversationId] da conta [accountId]:
 * `papo.<conta>/c:<conversa>`. É a que o push procura para não abrir uma segunda notificação da mesma conversa.
 */
fun conversationTag(accountId: String, conversationId: String): String = "papo.$accountId/c:$conversationId"

/**
 * [tag] é a marca da notificação que o app monta para a conversa [conversationId], de qualquer conta ([conversationTag]). O fim
 * `/c:<conversa>` exato distingue a conversa; o resumo do grupo (`papo.<conta>/summary`) e os pushes (`papo:`) não casam.
 */
fun isConversationTagOf(tag: String?, conversationId: String): Boolean =
    tag != null && tag.startsWith("papo.") && tag.endsWith("/c:$conversationId")

/** O que um push de mensagem faz diante das notificações que o app já montou para a mesma conversa ([placePush]). */
sealed interface PushPlacement<out T> {
    /** O push tem a notificação dele: nenhuma do app para a conversa, ou mais de uma (não dá para saber de que conta o push é). */
    data object Own : PushPlacement<Nothing>

    /** A notificação do app já tem a mensagem do push: não há o que mostrar nem tocar. */
    data object AlreadyShown : PushPlacement<Nothing>

    /** Uma só notificação do app, sem a mensagem: o push entra nela como mais uma linha, sem criar outra. */
    data class Join<T>(val notification: T) : PushPlacement<T>
}

/**
 * Onde o push da mensagem [messageId] vai, dado o que o app já tem na barra para a conversa ([candidates], uma por conta; [idsOf]
 * dá os ids das mensagens de cada uma). Com duas ou mais o push não sabe de que conta é (regra 4: duas contas do mesmo servidor
 * no mesmo canal) e fica com a notificação dele, como sempre.
 */
fun <T> placePush(candidates: List<T>, messageId: String, idsOf: (T) -> Collection<String>): PushPlacement<T> {
    val only = candidates.singleOrNull() ?: return PushPlacement.Own
    return if (messageId in idsOf(only)) PushPlacement.AlreadyShown else PushPlacement.Join(only)
}

/**
 * A notificação com as mensagens [ids] traz alguma que a [known] (a que ela troca, na barra) não tem? Sem a notificação anterior
 * ([known] vazio) ou com uma linha sem id, sim. Senão a troca não anuncia nada (a mensagem que um push já pôs na notificação e o
 * WebSocket traz depois), e não toca de novo.
 */
fun hasNewMessage(ids: List<String?>, known: Set<String>): Boolean = known.isEmpty() || ids.any { it == null || it !in known }

/**
 * As linhas da notificação do app de uma conversa quando ela substitui outra: as [fresh] (o que o app sabe agora) mais as
 * linhas de [previous] que vieram de um push ([joined], ids) e que as [fresh] ainda não têm (pelo id: a mesma mensagem nunca
 * entra duas vezes), cada uma no lugar da sua hora ([atOf]), no máximo [max] (as mais novas). Uma linha de push mais velha que alguma linha
 * do app que saiu desde [previous] (lida, apagada) sai junto: a leitura vai até uma posição, e o que é mais velho que ela foi lido.
 * Linhas sem id ([idOf] nulo) não se comparam e não passam.
 */
fun <T> carryPushLines(fresh: List<T>, previous: List<T>, joined: Set<String>, max: Int, idOf: (T) -> String?, atOf: (T) -> Long): List<T> {
    val freshIds = fresh.mapNotNullTo(HashSet(), idOf)
    val goneAt = previous
        .filter { line -> idOf(line).let { it != null && it !in joined && it !in freshIds } }
        .maxOfOrNull(atOf)
    val carried = previous
        .filter { line -> idOf(line).let { it != null && it in joined && it !in freshIds } && (goneAt == null || atOf(line) > goneAt) }
        .distinctBy(idOf)
    // Cada linha de push entra antes da primeira do app que é mais nova; as do app ficam na ordem em que o despachante as deu.
    val merged = fresh.toMutableList()
    for (line in carried.sortedBy(atOf)) {
        val at = merged.indexOfFirst { atOf(it) > atOf(line) }
        merged.add(if (at < 0) merged.size else at, line)
    }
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

package chat.papo.mobile.chat

import kotlin.time.Instant

/**
 * Como uma linha da lista de conversas se mostra. [emphasized]: nome e ícone em destaque (branco, em negrito).
 * [dimmed]: nome e ícone esmaecidos, de uma conversa silenciada. [showDot]: o círculo de mensagem nova. [badge]: o
 * texto do número vermelho de menções, no lugar do círculo.
 */
data class RowStyle(val emphasized: Boolean, val dimmed: Boolean, val showDot: Boolean, val badge: String?)

/**
 * A regra visual de uma linha: lida fica comum; com mensagem nova e sem silêncio ganha destaque e o círculo; com
 * menções o destaque é o mesmo e o número vermelho toma o lugar do círculo; silenciada esmaece, perde destaque e
 * círculo, e o número de menções continua ([mentions] não depende do silêncio, [capped] diz que a contagem é parcial).
 */
fun rowStyle(unread: Boolean, mentions: Int, capped: Boolean, muted: Boolean): RowStyle {
    val badge = badgeText(mentions, capped)
    return RowStyle(
        emphasized = (unread || badge != null) && !muted,
        dimmed = muted,
        showDot = unread && !muted && badge == null,
        badge = badge,
    )
}

/** Quem aparece embaixo de um canal de voz na lista: [shown] em ordem, e quantas pessoas a mais estão na chamada. */
data class VoiceRoster(val shown: List<String>, val more: Int)

/** Quantas pessoas de um canal de voz a lista mostra; as outras viram "+ N na chamada". */
const val VOICE_ROSTER_LIMIT = 5

/**
 * As pessoas de um canal de voz para a lista: até [limit], em ordem do nome (sem diferenciar maiúsculas), e o número das
 * que não couberam. Quem o app ainda não conhece (o perfil não chegou) vai para o fim, na ordem do id.
 */
fun voiceRoster(memberIds: Collection<String>, users: Map<String, User>, limit: Int = VOICE_ROSTER_LIMIT): VoiceRoster {
    val sorted = memberIds.sortedWith(
        compareBy<String>({ users[it] == null }, { users[it]?.displayName?.lowercase().orEmpty() }, { it }),
    )
    return VoiceRoster(sorted.take(limit), (sorted.size - limit).coerceAtLeast(0))
}

/**
 * Onde quem usa a conta está numa linha da lista: [InCall] no canal de voz da chamada, [Open] na conversa que o painel
 * mostra (aberta, ou à espera fora da tela com a lista à vista), [None] em nenhum dos dois.
 */
enum class RowPlace { None, Open, InCall }

/**
 * Onde quem usa a conta está na conversa [id]. [openId] é a conversa do painel e [callId] o canal de voz da chamada,
 * os dois da mesma conta da lista. A chamada vence: o chat de um canal de voz pode estar no painel enquanto se fala nele.
 */
fun rowPlace(id: String, openId: String?, callId: String?): RowPlace = when (id) {
    callId -> RowPlace.InCall
    openId -> RowPlace.Open
    else -> RowPlace.None
}

/**
 * A conta tem algo a destacar no ícone dela (o ponto de mensagem nova)? Algum canal que ela lê tem mensagem não lida
 * e não está silenciado (nem ele, nem o servidor), ou alguma conversa direta tem mensagem não lida e não está
 * silenciada. Silenciar o servidor não cala as conversas diretas. [channels] são os canais que a conta lê.
 */
fun hasUnreadDot(
    channels: List<Channel>,
    dms: List<Dm>,
    server: ServerNotificationSettings,
    channelSettings: Map<String, ChannelNotificationSettings>,
    dmSettings: Map<String, DmNotificationSettings>,
    now: Instant,
): Boolean =
    channels.any { it.unread && showsUnreadDot(effective(server, channelSettings[it.id] ?: ChannelNotificationSettings(), now)) } ||
        dms.any { it.unreadCount > 0 && showsUnreadDot(effectiveDm(server, dmSettings[it.id] ?: DmNotificationSettings(), now)) }

/**
 * O que o "Marcar como lido" do servidor marca: os canais que a conta lê ([channels]) com mensagem não lida ou com menção
 * contada, e as conversas diretas com mensagem não lida ou menção. Silenciados também entram: marcar como lido não depende
 * de avisar. Os canais vêm antes, na ordem da lista.
 */
fun unreadConversations(channels: List<Channel>, dms: List<Dm>, mentions: MentionCounts): List<String> =
    channels.filter { it.type != ChannelType.Category && (it.unread || (mentions.perChannel[it.id] ?: 0) > 0) }.map { it.id } +
        dms.filter { it.unreadCount > 0 || (mentions.perDm[it.id] ?: 0) > 0 }.map { it.id }

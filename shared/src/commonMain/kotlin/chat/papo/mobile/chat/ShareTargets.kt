package chat.papo.mobile.chat

import chat.papo.mobile.core.parseInstant

/**
 * O que uma conta já tem carregado para escolher o destino de um compartilhamento. Cada fonte vem de uma única sessão (regra 4):
 * tudo o que sai dela carrega o [accountId] de volta, e o mesmo id de canal em outra conta é outra conversa.
 */
class ShareSource(
    val accountId: String,
    /** O nome da conta como o usuário a vê (apelido ou nome do servidor). */
    val label: String,
    /** `usuário @ servidor`: separa duas contas do mesmo servidor. */
    val handle: String,
    val myUserId: String,
    /** Os canais como a sessão os guarda, categorias inclusive (só para a ordem da lista). */
    val channels: List<Channel>,
    val permissions: PermissionSnapshot,
    val dms: List<Dm>,
    val users: Map<String, User>,
)

/** Uma conversa que pode receber o compartilhamento. */
data class ShareTarget(
    val accountId: String,
    /** O id que abre a conversa: o do canal, ou o da conversa direta. */
    val channelId: String,
    val kind: SwitchKind,
    val name: String,
    /** `@usuário` de uma conversa direta, para achá-la também por ele; nulo nos canais. */
    val username: String?,
) {
    /** Chave única na lista: o mesmo id em dois servidores são duas conversas. */
    val key: String get() = "$accountId/$channelId"
}

/** As conversas de uma conta que podem receber o compartilhamento: os canais do servidor e as conversas diretas. */
data class ShareGroup(
    val accountId: String,
    val label: String,
    val handle: String,
    val channels: List<ShareTarget>,
    val dms: List<ShareTarget>,
) {
    val isEmpty: Boolean get() = channels.isEmpty() && dms.isEmpty()
}

/**
 * Os destinos possíveis, um grupo por conta e na ordem de [sources]. Os canais vêm na ordem da lista de canais (os soltos antes
 * das categorias) e entram só os que a conta pode ler e onde o envio não foi negado; com [withFiles], também é preciso que o
 * anexo não tenha sido negado. As conversas diretas vêm da mais recente para a mais antiga. A permissão desconhecida oferece a
 * conversa, como no compositor: quem decide é o servidor. Conta sem nenhum destino não aparece.
 */
fun shareGroups(sources: List<ShareSource>, withFiles: Boolean): List<ShareGroup> = sources.mapNotNull { source ->
    val readable = readableChannels(source.channels, source.permissions, source.myUserId).mapTo(HashSet()) { it.id }
    val channels = groupChannels(source.channels)
        .flatMap { it.channels }
        .filter { it.id in readable && source.accepts(it.id, withFiles) }
        .map { channel ->
            val kind = if (channel.type == ChannelType.Voice) SwitchKind.Voice else SwitchKind.Text
            ShareTarget(source.accountId, channel.id, kind, channel.name, username = null)
        }
    val dms = source.dms
        .sortedWith(compareByDescending<Dm> { parseInstant(it.lastMessageAt) }.thenBy { it.id })
        .map { dm ->
            val user = source.users[dm.userId]
            ShareTarget(source.accountId, dm.id, SwitchKind.Dm, user?.displayName ?: UNKNOWN_USER, user?.username)
        }
    ShareGroup(source.accountId, source.label, source.handle, channels, dms).takeUnless { it.isEmpty }
}

/**
 * [groups] filtrados para a tela: só a conta [accountId] (todas, se nulo) e só o que casa com [query], sem diferenciar acento nem
 * maiúsculas. Uma conta cujo nome casa aparece inteira; nas outras ficam os canais pelo nome e as conversas diretas pelo nome ou
 * pelo `@usuário`, os que casam melhor primeiro. Consulta vazia devolve tudo.
 */
fun filterShareGroups(groups: List<ShareGroup>, query: String, accountId: String? = null): List<ShareGroup> =
    groups
        .filter { accountId == null || it.accountId == accountId }
        .mapNotNull { group ->
            if (query.isBlank() || searchByName(query, listOf(group), fuzzy = false) { listOf(it.label, it.handle) }.isNotEmpty()) {
                group
            } else {
                group.copy(
                    channels = searchByName(query, group.channels) { listOf(it.name) },
                    dms = searchByName(query, group.dms) { listOfNotNull(it.name, it.username) },
                ).takeUnless { it.isEmpty }
            }
        }

/** A conta pode mandar para o canal [channelId]: o envio (e o anexo, com [withFiles]) não foi negado com certeza. */
private fun ShareSource.accepts(channelId: String, withFiles: Boolean): Boolean {
    val access = conversationAccess(permissions, myUserId, channelId, isDm = false)
    return access.send && (!withFiles || access.attach)
}

/** Mesmo valor que a lista de conversas mostra quando o usuário da conversa direta não está carregado. */
private const val UNKNOWN_USER = "?"

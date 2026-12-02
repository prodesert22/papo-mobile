package chat.papo.mobile.chat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Enche o [NotificationCache] de uma conta com o que a sessão já tem na memória, sem pedir nada ao servidor: os canais que a conta
 * lê e as conversas diretas (para o título "Servidor #canal" e o da pessoa), e as pessoas das [PEERS] conversas diretas mais
 * recentes, com a imagem que o cache de mídia da conta já tinha ([peekAvatar] não busca nada). Quem escreve nos canais entra pelas
 * notificações que o app monta ([NotificationDispatcher]) e pelos pushes que uma sessão refaz ([PushSenderResolver]).
 *
 * Escreve só depois de as listas pararem de mudar por [settle], e o cache não regrava o que não mudou; uma conta sem canal nem
 * conversa lidos (as listas ainda não saíram do banco) não escreve nada. Vive no [scope] da conta, que o fecha.
 */
class NotificationCacheFeeder(
    private val accountId: String,
    /** O que a notificação diz da conta, lido a cada escrita. */
    private val info: () -> NotificationAccountInfo,
    private val memory: NotificationMemory,
    /** Os canais que a conta lê (sem categorias). */
    private val channels: Flow<List<Channel>>,
    private val dms: Flow<List<Dm>>,
    private val users: Flow<Map<String, User>>,
    /** A imagem do usuário que o cache de mídia já tem; nunca busca. */
    private val peekAvatar: suspend (User) -> ByteArray?,
    private val scope: CoroutineScope,
    private val settle: Duration = SETTLE,
) {
    private class Snapshot(val channels: List<Channel>, val dms: List<Dm>, val users: Map<String, User>)

    @OptIn(FlowPreview::class)
    fun start() {
        scope.launch {
            combine(channels, dms, users, ::Snapshot).debounce(settle).collect { feed(it) }
        }
    }

    private suspend fun feed(snapshot: Snapshot) {
        try {
            val update = updateOf(snapshot) ?: return
            memory.update(accountId, update)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // O cache é um extra e a plataforma pode falhar; nada disto vai para o registro (regra 5).
        }
    }

    private suspend fun updateOf(snapshot: Snapshot): NotificationCacheUpdate? {
        // As conversas diretas primeiro: se a conta tem mais conversas que o cache guarda, são as que ficam.
        val conversations = LinkedHashMap<String, CachedConversationInput>()
        for (dm in snapshot.dms) {
            val peer = snapshot.users[dm.userId] ?: continue
            conversations[dm.id] = CachedConversationInput(ConversationKind.Dm, peer.displayName, dm.userId)
        }
        for (channel in snapshot.channels) conversations[channel.id] = CachedConversationInput(ConversationKind.Channel, channel.name, null)
        if (conversations.isEmpty()) return null
        val recent = snapshot.dms.sortedByDescending { it.lastMessageAt.orEmpty() }.take(PEERS)
        val authors = recent.mapNotNull { dm ->
            val user = snapshot.users[dm.userId] ?: return@mapNotNull null
            // O cache de mídia guarda na memória o que lê, e o [NotificationCache] não reduz nem grava de novo a imagem que não mudou.
            CachedAuthorInput("u:${user.id}", user.username, user.displayName, peekAvatar(user))
        }
        val now = info()
        return NotificationCacheUpdate(
            server = CachedServerInput(now.serverName, now.username, now.serverIcon?.image, now.serverUrl),
            conversations = conversations,
            replaceConversations = true,
            authors = authors,
        )
    }

    companion object {
        /** Quanto as listas ficam quietas antes de o cache ser atualizado (na abertura elas mudam várias vezes seguidas). */
        val SETTLE = 5.seconds

        /** Quantas conversas diretas, as mais recentes, levam a pessoa (e a imagem dela) para o cache. */
        const val PEERS = 16
    }
}

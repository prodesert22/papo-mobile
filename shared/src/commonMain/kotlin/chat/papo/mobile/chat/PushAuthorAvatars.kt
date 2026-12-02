package chat.papo.mobile.chat

import chat.papo.mobile.account.ServerUrl
import chat.papo.mobile.data.api.ServerRequestPacer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * A imagem pública de quem escreveu, para um push sem sessão ([NotificationCache.detailOf]): só com o app bloqueado, quando o cache
 * das notificações não a tem. Pede a [fetch] (o [ExternalAvatarClient], sem cookie) e:
 *  - espaça os pedidos a cada servidor com um [ServerRequestPacer] próprio (regra 15): sem sessão não há outro pedido do app a esse
 *    servidor, e o ritmo é o mesmo que a sessão usaria. As CDNs da lista fixa não contam no limite do servidor;
 *  - lembra, por [MISS_HOLD], quem não tem imagem (o servidor respondeu sem ela) e, por [FAILURE_HOLD], a busca que falhou (rede,
 *    429, erro do servidor), para pushes seguidos da mesma pessoa não virarem um pedido cada um. Nunca repete sozinho.
 *
 * Só guarda na memória o endereço do servidor, a origem da imagem e quando ela pode ser pedida de novo; a imagem em si fica no cache
 * das notificações. Um por app (o grafo), sem estado de conta: a mesma pessoa em dois servidores são duas entradas (regra 4).
 */
class PushAuthorAvatars(
    private val fetch: suspend (ServerUrl, AvatarSource) -> ByteArray?,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) : PushAvatarSource {
    private val mutex = Mutex()
    private val pacers = HashMap<String, ServerRequestPacer>()

    /** Até quando cada busca não se repete; a mais antiga sai quando passa de [MAX_HELD]. */
    private val held = LinkedHashMap<String, TimeMark>()

    override suspend fun of(server: ServerUrl, source: AvatarSource): ByteArray? {
        val key = "${server.value} $source"
        val pacer = mutex.withLock {
            val until = held[key]
            if (until != null && until.hasNotPassedNow()) return null
            held.remove(key)
            if (source is AvatarSource.External) null else pacers.getOrPut(server.value) { ServerRequestPacer() }
        }
        pacer?.acquire()
        val image = try {
            fetch(server, source)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            hold(key, FAILURE_HOLD)
            throw e
        }
        if (image == null) hold(key, MISS_HOLD)
        return image
    }

    private suspend fun hold(key: String, duration: Duration) = mutex.withLock {
        held.remove(key)
        held[key] = timeSource.markNow() + duration
        while (held.size > MAX_HELD) held.remove(held.keys.first())
    }

    companion object {
        /** Quem não tem imagem pode pôr uma; o servidor guarda a imagem pública por uma hora (`max-age=3600`). */
        val MISS_HOLD = 1.hours

        /** Depois de uma falha, quanto esperar antes de pedir a mesma imagem de novo. */
        val FAILURE_HOLD = 5.minutes

        /** Quantas buscas lembradas no máximo. */
        const val MAX_HELD = 256
    }
}

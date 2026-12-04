package chat.papo.mobile.chat

import chat.papo.mobile.data.api.ServerRequestPacer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * A imagem pública de quem escreveu, para um push sem sessão ([PushWithoutSession]): só com o app bloqueado. Pede a [fetch] (o
 * [ExternalAvatarClient], sem cookie) o endereço que [pushAvatarRequest] conferiu e:
 *  - espaça os pedidos a cada servidor com um [ServerRequestPacer] próprio (regra 15): sem sessão não há outro pedido do app a esse
 *    servidor, e o ritmo é o mesmo que a sessão usaria. As CDNs da lista fixa não contam no limite do servidor;
 *  - lembra, por [MISS_HOLD], o endereço sem imagem (o servidor respondeu sem ela) e, por [FAILURE_HOLD], a busca que falhou (rede,
 *    429, erro do servidor, mais de [WAIT]), para pushes seguidos da mesma pessoa não virarem um pedido cada um. Nunca repete sozinho;
 *  - guarda na memória, reduzidas por [shrink], as [MAX_IMAGES] imagens trazidas por último, para os pushes seguidos no mesmo
 *    processo não pedirem de novo. Nada vai para o disco: com o processo, elas se vão.
 *
 * Um por app (o grafo), sem estado de conta: a mesma pessoa em dois servidores são dois endereços (regra 4).
 */
class PushAuthorAvatars(
    private val fetch: suspend (PushAvatarRequest) -> ByteArray?,
    /** Reduz a imagem trazida (lado de uns 128 px); nulo se ela não é legível. */
    private val shrink: suspend (ByteArray) -> ByteArray?,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {
    private val mutex = Mutex()
    private val pacers = HashMap<String, ServerRequestPacer>()

    /** Até quando cada busca não se repete; a mais antiga sai quando passa de [MAX_HELD]. */
    private val held = LinkedHashMap<String, TimeMark>()

    /** As imagens trazidas por último, reduzidas, na ordem de uso (a mais antiga sai primeiro). */
    private val images = LinkedHashMap<String, ByteArray>()

    /** A imagem de [request], reduzida, ou nulo (sem imagem, ilegível, falha, tempo esgotado, esperando depois de uma falha). */
    suspend fun of(request: PushAvatarRequest): ByteArray? {
        val key = request.url
        val pacer = mutex.withLock {
            images.remove(key)?.let { cached ->
                images[key] = cached
                return cached
            }
            val until = held[key]
            if (until != null && until.hasNotPassedNow()) return null
            held.remove(key)
            (request as? PushAvatarRequest.Own)?.let { pacers.getOrPut(it.server.value) { ServerRequestPacer() } }
        }
        val image = try {
            withTimeoutOrNull(WAIT) {
                pacer?.acquire()
                Fetched(fetch(request))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (image == null) {
            hold(key, FAILURE_HOLD)
            return null
        }
        val small = image.bytes?.takeIf { it.isNotEmpty() }?.let { shrink(it) }?.takeIf { it.isNotEmpty() }
        if (small == null) {
            hold(key, MISS_HOLD)
            return null
        }
        mutex.withLock {
            images[key] = small
            while (images.size > MAX_IMAGES) images.remove(images.keys.first())
        }
        return small
    }

    private class Fetched(val bytes: ByteArray?)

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

        /** O tempo de uma busca, a espera do ritmo incluída: a foto não pode levar o resto do push junto. */
        val WAIT = 5.seconds

        /** Quantas buscas lembradas no máximo. */
        const val MAX_HELD = 256

        /** Quantas imagens reduzidas ficam na memória. */
        const val MAX_IMAGES = 32
    }
}

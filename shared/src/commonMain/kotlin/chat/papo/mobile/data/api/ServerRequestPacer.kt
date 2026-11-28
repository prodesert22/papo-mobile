package chat.papo.mobile.data.api

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/**
 * O ritmo dos pedidos a um servidor. O servidor limita os pedidos por endereço e responde 429 a quem passa do limite
 * (regra 15): em vez de contar com isso, o app segura os próprios pedidos. Sai uma rajada de até [burst] de uma vez e,
 * daí em diante, [perSecond] por segundo; o que não cabe espera a vez, na ordem em que chegou.
 *
 * Um só para todas as contas do mesmo servidor, porque o limite de lá é por endereço e não por conta. Não guarda nada
 * dos pedidos: só conta. Não é o `media.RequestPacer`, que espaça só os pedidos das capas de vídeo e fica dentro deste.
 */
class ServerRequestPacer(
    private val burst: Int = BURST,
    private val perSecond: Int = PER_SECOND,
    private val clock: TimeSource.WithComparableMarks = TimeSource.Monotonic,
) {
    init {
        require(burst > 0 && perSecond > 0) { "burst e perSecond precisam ser positivos: $burst, $perSecond" }
    }

    /** A fila: quem espera segura a trava, e os outros entram atrás na ordem de chegada. */
    private val turn = Mutex()
    private var tokens = burst.toDouble()
    private var refilledAt = clock.markNow()

    /** Espera a vez de um pedido. Cancelar quem espera não gasta a vez. */
    suspend fun acquire() = turn.withLock {
        refill()
        if (tokens < 1.0) {
            delay(((1.0 - tokens) * 1000.0 / perSecond).milliseconds)
            refill()
        }
        // Depois da espera a ficha está inteira, a menos de um arredondamento do relógio: não deixa a conta ficar negativa.
        tokens = (tokens - 1.0).coerceAtLeast(0.0)
    }

    private fun refill() {
        val now = clock.markNow()
        val elapsed = now - refilledAt
        refilledAt = now
        tokens = (tokens + elapsed.inWholeMicroseconds / 1_000_000.0 * perSecond).coerceAtMost(burst.toDouble())
    }

    companion object {
        /** Quantos pedidos saem de uma vez depois de um tempo parado. */
        const val BURST = 25

        /** Quantos pedidos por segundo saem com a rajada gasta. */
        const val PER_SECOND = 10
    }
}

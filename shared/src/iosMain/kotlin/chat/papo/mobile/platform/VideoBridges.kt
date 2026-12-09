package chat.papo.mobile.platform

import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.data.api.ApiException
import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.data.api.EmbedDto
import chat.papo.mobile.data.api.PapoClient
import chat.papo.mobile.data.api.toApiException
import chat.papo.mobile.media.ByteBudgetExceeded
import chat.papo.mobile.media.POSTER_BUDGET_BYTES
import chat.papo.mobile.media.POSTER_EXTRACT_TIMEOUT_MS
import chat.papo.mobile.media.POSTER_MAX_PX
import chat.papo.mobile.media.POSTER_PARALLEL
import chat.papo.mobile.media.POSTER_SETTLE_MS
import chat.papo.mobile.media.PlaybackErrorKind
import chat.papo.mobile.media.PlaybackFailure
import chat.papo.mobile.media.PosterSource
import chat.papo.mobile.media.RangeReadFailed
import chat.papo.mobile.media.classifyPlayback
import chat.papo.mobile.media.isNearlyBlack
import chat.papo.mobile.media.playableAttachment
import chat.papo.mobile.media.posterKey
import chat.papo.mobile.media.posterRetryTimeUs
import chat.papo.mobile.media.posterSource
import chat.papo.mobile.media.relayVideo
import chat.papo.mobile.media.retryDelay
import chat.papo.mobile.media.videoCardAspect
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import platform.Foundation.NSData

/**
 * Um vídeo do servidor da conta que o player do iOS sabe abrir: um anexo ou o vídeo de um embed (pelo relay do servidor,
 * `GET /embeds/{id}/video`). O [url] é sempre do servidor da conta dona da mensagem; quem o lê é o [VideoStream], pelo
 * `PapoClient` dela: o cookie nunca sai de lá (regras 4, 5 e 16), nem para o AVFoundation.
 */
class VideoSource internal constructor(
    val key: String,
    val url: String,
    val mimeType: String,
    val title: String,
    /** O tamanho em bytes que a mensagem declara; -1 quando não se sabe (o vídeo de um embed). */
    val size: Long,
    /** As medidas do vídeo; 0 quando o servidor não as deu. */
    val width: Int,
    val height: Int,
    val isEmbed: Boolean,
)

/** Uma leitura em curso que o player pode cancelar. */
class StreamHandle internal constructor(private val job: Job) {
    fun cancel() = job.cancel()
}

/** O que sobra do pedido do trecho `Range` até a leitura terminar: abre o pedido e entrega o corpo, em pedaços, a [sink]. */
internal typealias RangeOpen = suspend (from: Long, to: Long, sink: (ByteArray) -> Unit) -> Unit

/**
 * A leitura, em trechos e sem passar pelo disco, de um vídeo do servidor para o `AVAssetResourceLoader` do iOS: cada pedido do
 * AVFoundation vira uma leitura ([read]) que entrega o corpo conforme chega, então o vídeo toca enquanto baixa. Cada conta
 * tem o seu cliente (regra 4); o dono do fluxo o fecha ao sair ([close], regra 7).
 *
 * Com [budget] positivo, o total entregue por todas as leituras não passa dele: a capa de um vídeo só lê o começo e o `moov`, e
 * um vídeo que pede mais fica sem capa em vez de ser baixado. Uma falha de rede ou do servidor ([retryDelay]) é repetida no
 * ponto em que parou, até duas vezes; 4xx não se repete (um 429 nunca, regra 15).
 */
class VideoStream internal constructor(
    val source: VideoSource,
    private val budget: Long,
    private val opener: RangeOpen,
    private val measure: suspend () -> Long,
    private val scope: CoroutineScope,
    private val delayFor: (PlaybackFailure, Int) -> Long?,
) {
    /** Só as coroutines deste fluxo mexem nisto, uma de cada vez (o escopo tem paralelismo 1). */
    private var delivered = 0L

    /** O tamanho do vídeo, para quem não o sabe ([VideoSource.size] -1): [onDone] recebe o tamanho e, se falhou, o texto (chave). */
    fun probe(onDone: (Long, String?) -> Unit): StreamHandle {
        val job = scope.launch {
            var length = -1L
            var problem: String? = null
            try {
                length = measure()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                problem = failureKey(classify(e), source.isEmbed)
            }
            onDone(length, problem)
        }
        return StreamHandle(job)
    }

    /**
     * Lê os bytes de [start] a [endInclusive] (até o fim, se negativo), entregando cada pedaço a [onChunk]. [onDone] recebe null
     * quando leu tudo, ou a chave do texto da falha ([failureKey]) quando desistiu.
     */
    fun read(start: Long, endInclusive: Long, onChunk: (NSData) -> Unit, onDone: (String?) -> Unit): StreamHandle {
        val job = scope.launch {
            var next = start
            var attempt = 0
            var problem: String? = null
            while (true) {
                try {
                    opener(next, endInclusive) { bytes ->
                        charge(bytes.size)
                        next += bytes.size
                        onChunk(bytes.toNSData())
                    }
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ByteBudgetExceeded) {
                    problem = BUDGET
                    break
                } catch (e: Throwable) {
                    val failure = classify(e)
                    val wait = delayFor(failure, attempt)
                    if (wait == null) {
                        problem = failureKey(failure, source.isEmbed)
                        break
                    }
                    attempt++
                    delay(wait)
                }
            }
            onDone(problem)
        }
        return StreamHandle(job)
    }

    fun close() = scope.cancel()

    private fun charge(bytes: Int) {
        delivered += bytes
        if (budget > 0 && delivered > budget) throw ByteBudgetExceeded(budget)
    }

    companion object {
        /** O texto de [onDone] quando a leitura passou do orçamento de bytes (a capa desiste, sem aviso). */
        const val BUDGET = "budget"
    }
}

/** O motivo de a leitura de [error] ter falhado, como o Android o classifica para o player. */
internal fun classify(error: Throwable): PlaybackFailure = when (error) {
    is ApiException -> classifyPlayback(error.status, PlaybackErrorKind.Io)
    is RangeReadFailed -> PlaybackFailure.Unavailable
    else -> PlaybackFailure.Network
}

/** A chave (`strings.xml`) do texto de [failure]; no vídeo de embed o servidor é quem o busca na origem. */
internal fun failureKey(failure: PlaybackFailure, embed: Boolean): String = when (failure) {
    PlaybackFailure.SessionEnded -> "video_failed_session_ended"
    PlaybackFailure.Forbidden -> "video_failed_forbidden"
    PlaybackFailure.NotFound -> if (embed) "video_embed_failed_not_found" else "video_failed_not_found"
    PlaybackFailure.Gone -> "video_failed_gone"
    PlaybackFailure.RateLimited -> "video_failed_rate_limited"
    PlaybackFailure.Unavailable -> if (embed) "video_embed_failed_unavailable" else "video_failed_unavailable"
    PlaybackFailure.Unsupported -> "video_failed_unsupported"
    PlaybackFailure.Network -> "video_failed_network"
}

/** O tamanho total que um `Content-Range` (`bytes 0-0/1234`) anuncia; null sem ele ou com `*`. */
internal fun parseContentRangeTotal(header: String?): Long? {
    val total = header?.substringAfterLast('/', "")?.trim() ?: return null
    return total.toLongOrNull()?.takeIf { it > 0 }
}

/** Lê o corpo de `bytes=[from]-[to]` de [url] pelo cliente da conta, em pedaços de [CHUNK_BYTES]. */
internal suspend fun streamRange(client: PapoClient, url: String, size: Long, from: Long, to: Long, sink: (ByteArray) -> Unit) {
    client.http.prepareGet(url) {
        header(HttpHeaders.Range, if (to >= 0) "bytes=$from-$to" else "bytes=$from-")
        // O Range conta bytes do arquivo, não de um corpo comprimido.
        header(HttpHeaders.AcceptEncoding, "identity")
    }.execute { response ->
        if (!response.status.isSuccess()) throw response.toApiException()
        // Sem suporte a Range o servidor manda o arquivo inteiro (200): só serve para quem começa no início.
        if (response.status != HttpStatusCode.PartialContent && from != 0L) throw RangeReadFailed("O servidor ignorou o Range")
        val last = if (to >= 0) to else if (size > 0) size - 1 else -1L
        var remaining = if (last >= 0) last - from + 1 else Long.MAX_VALUE
        val channel = response.bodyAsChannel()
        val buffer = ByteArray(CHUNK_BYTES)
        while (remaining > 0) {
            val read = channel.readAvailable(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) break
            if (read == 0) continue
            sink(buffer.copyOf(read))
            remaining -= read
        }
        // A conexão caiu antes do fim do trecho: quem lê repete dali.
        if (last >= 0 && remaining > 0) throw RangeReadFailed("O trecho veio incompleto")
    }
}

/** Mede o vídeo com um pedido de um byte: o `Content-Range` diz o tamanho total, ou o `Content-Length` se o servidor ignora o Range. */
internal suspend fun measureRange(client: PapoClient, url: String): Long =
    client.http.prepareGet(url) {
        header(HttpHeaders.Range, "bytes=0-0")
        header(HttpHeaders.AcceptEncoding, "identity")
    }.execute { response ->
        if (!response.status.isSuccess()) throw response.toApiException()
        parseContentRangeTotal(response.headers[HttpHeaders.ContentRange]) ?: response.contentLength()?.takeIf { it > 0 } ?: -1L
    }

private const val CHUNK_BYTES = 64 * 1024

/** Os vídeos das conversas para o Swift: as fontes, a leitura em trechos e as capas. */
object IosVideo {
    /** O vídeo de um anexo, se o player o abre (tipo `video/` e não bloqueado pela moderação). */
    fun attachment(session: AccountSession, attachment: AttachmentDto): VideoSource? =
        playableAttachment(session.client.server, attachment)?.let { media ->
            VideoSource(
                media.key, media.url, media.mimeType, media.title,
                attachment.sizeBytes.takeIf { it > 0 } ?: -1L,
                media.width ?: 0, media.height ?: 0, isEmbed = false,
            )
        }

    /** O vídeo direto de um embed, que o relay do servidor serve; nunca a URL de origem. */
    fun embed(session: AccountSession, embed: EmbedDto): VideoSource? =
        relayVideo(session.client.server, embed)?.let { media ->
            VideoSource(
                media.key, media.url, media.mimeType, media.title,
                embed.video?.sizeBytes?.takeIf { it > 0 } ?: -1L,
                media.width ?: 0, media.height ?: 0, isEmbed = true,
            )
        }

    /**
     * Abre a leitura de [source] pelo cliente de [session]. Com [budgetBytes] positivo, as leituras juntas não passam dele
     * (a capa). Quem abre o fecha ([VideoStream.close]).
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun open(session: AccountSession, source: VideoSource, budgetBytes: Long): VideoStream {
        val client = session.client
        // Paralelismo 1: as leituras de um vídeo se alternam nas esperas de rede, sem disputar o contador de bytes.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
        return VideoStream(
            source = source,
            budget = budgetBytes,
            opener = { from, to, sink -> streamRange(client, source.url, source.size, from, to, sink) },
            measure = { measureRange(client, source.url) },
            scope = scope,
            delayFor = ::retryDelay,
        )
    }

    /** A leitura parou por passar do orçamento de bytes ([VideoStream.read] recebeu esta chave): a capa desiste, sem aviso de falha. */
    fun isBudget(key: String): Boolean = key == VideoStream.BUDGET

    /** A proporção da caixa do cartão do vídeo: a do vídeo, a da miniatura do servidor ou 16:9. */
    fun aspect(attachment: AttachmentDto): Float =
        videoCardAspect(attachment.width, attachment.height, attachment.thumbnailWidth, attachment.thumbnailHeight)

    /** De onde vem a capa de [attachment]: 0 sem capa, 1 a miniatura do servidor, 2 um quadro tirado do próprio vídeo. */
    fun posterKind(attachment: AttachmentDto, revealed: Boolean): Int = when (posterSource(attachment, revealed)) {
        PosterSource.None -> 0
        PosterSource.Server -> 1
        PosterSource.Extract -> 2
    }

    /** A capa que já está no cache cifrado da conta (nunca é tirada duas vezes). */
    @Throws(CancellationException::class)
    suspend fun cachedPoster(session: AccountSession, attachmentId: String): NSData? = try {
        session.media.peek(posterKey(attachmentId))?.toNSData()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }

    /** Guarda a capa [jpeg] de [attachmentId] no cache cifrado da conta. */
    @Throws(CancellationException::class)
    suspend fun storePoster(session: AccountSession, attachmentId: String, jpeg: NSData) {
        try {
            session.media.put(posterKey(attachmentId), jpeg.toByteArray())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // sem lugar no cache a capa só será tirada de novo
        }
    }

    /** Os pontos amostrados do quadro ([rgba], quatro bytes por ponto) são quase pretos, como a abertura de um vídeo em fade. */
    fun looksBlack(rgba: NSData): Boolean {
        val bytes = rgba.toByteArray()
        val points = IntArray(bytes.size / 4) { i ->
            val at = i * 4
            ((bytes[at + 3].toInt() and 0xFF) shl 24) or ((bytes[at].toInt() and 0xFF) shl 16) or
                ((bytes[at + 1].toInt() and 0xFF) shl 8) or (bytes[at + 2].toInt() and 0xFF)
        }
        return isNearlyBlack(points)
    }

    /** O instante do segundo quadro da capa, em segundos, quando o primeiro é preto; 0 sem a duração. */
    fun retryTimeSeconds(durationSeconds: Double): Double =
        posterRetryTimeUs((durationSeconds * 1000).toLong()) / 1_000_000.0

    /** O maior lado da capa, em pixels. */
    val posterMaxPx: Int get() = POSTER_MAX_PX

    /** Os bytes que a extração da capa pode ler do vídeo, no máximo. */
    val posterBudgetBytes: Long get() = POSTER_BUDGET_BYTES

    /** Quantas capas uma conta tira ao mesmo tempo. */
    val posterParallel: Int get() = POSTER_PARALLEL

    /** Quanto o cartão espera antes de começar a capa: quem só passou pela tela numa rolagem rápida não gasta pedidos. */
    val posterSettleMillis: Long get() = POSTER_SETTLE_MS

    /** O tempo máximo da extração de uma capa. */
    val posterTimeoutMillis: Long get() = POSTER_EXTRACT_TIMEOUT_MS
}

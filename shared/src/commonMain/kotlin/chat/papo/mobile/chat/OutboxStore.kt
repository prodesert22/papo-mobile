package chat.papo.mobile.chat

import chat.papo.mobile.data.api.OutgoingEmbed
import chat.papo.mobile.data.api.decodeEmbeds
import chat.papo.mobile.data.api.encodeEmbeds
import chat.papo.mobile.data.db.account.MetaQueries
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.time.Instant

/**
 * A fila de envio de uma conta no disco: as mensagens **sem anexos** que o usuário mandou e o servidor ainda não
 * confirmou, como uma lista em JSON na chave `outbox` da tabela `meta` do banco cifrado da conta. Anexos não
 * entram (o arquivo pode não existir mais ao reabrir): uma mensagem com anexo fica toda de fora, nunca só o texto. O
 * mesmo vale para o embed que cita um arquivo escolhido na galeria; o embed só com URLs entra, junto do texto.
 *
 * Cada mudança da fila vai para o banco assim que o escritor fica livre, sempre o valor mais novo (um escritor por
 * vez, o que chegou no meio da gravação toma o lugar do que esperava). Não há atraso: a fila muda poucas vezes por
 * mensagem, e quem a perdesse no bloqueio perderia uma mensagem. [flush] espera a gravação terminar.
 * Use de uma thread só, como o [Outbox] que o dono.
 */
class OutboxStore(
    private val meta: MetaQueries,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
) {
    /** O valor mais novo que ainda não chegou ao banco; null quer dizer que não há nada esperando. */
    private val waiting = MutableStateFlow<List<PendingMessage>?>(null)

    /** O último valor entregue a [save]: se o próximo for igual (o progresso de um envio, por exemplo) não há o que gravar. */
    private var latest: List<PendingMessage>? = null

    private val writeLock = Mutex()

    /** O que está guardado, como foi gravado (um [PendingStatus.Sending] continua [PendingStatus.Sending]). Vazio se o valor está estragado. */
    suspend fun load(): List<PendingMessage> = decode(withContext(io) { meta.get(KEY).executeAsOneOrNull() })

    /** Guarda a fila inteira, sem as mensagens com arquivo (anexo ou de embed) e só as [MAX_STORED] mais novas. */
    fun save(messages: List<PendingMessage>) {
        val storable = messages.filter { it.uploads.isEmpty() }.takeLast(MAX_STORED)
        if (storable == latest) return
        latest = storable
        waiting.value = storable
        scope.launch { flush() }
    }

    /** Grava já o que está esperando e só volta quando o banco tem o valor mais novo (ou falhou: a próxima gravação tenta de novo). */
    suspend fun flush() {
        writeLock.withLock {
            val messages = waiting.value ?: return@withLock
            try {
                withContext(io) { if (messages.isEmpty()) meta.remove(KEY) else meta.put(KEY, encode(messages)) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // O banco falhou: o valor segue esperando e vai na próxima gravação. Sem texto de mensagem no erro (regra 5).
                return@withLock
            }
            // Se mudou enquanto gravava, o valor novo continua esperando a vez dele.
            waiting.update { if (it == messages) null else it }
        }
    }

    internal companion object {
        const val KEY = "outbox"

        /** Mais que isso a linha da `meta` ficaria grande demais: ficam as mais novas. */
        const val MAX_STORED = 100

        /** O servidor aceita até [MAX_MESSAGE_CONTENT] pontos de código; cada um ocupa até dois `Char`. */
        private const val MAX_CONTENT_CHARS = 2 * MAX_MESSAGE_CONTENT
        private const val MAX_ID = 128
        private const val MAX_DETAIL = 1000

        private const val QUEUED = "queued"
        private const val SENDING = "sending"
        private const val FAILED = "failed"
        private const val UNCERTAIN = "uncertain"

        /** Estrito de propósito: só este código escreve o valor, então o que foge do formato é lixo, não variação. */
        private val json = Json { ignoreUnknownKeys = true }

        private val serializer = ListSerializer(Stored.serializer())

        fun encode(messages: List<PendingMessage>): String = json.encodeToString(serializer, messages.map(::stored))

        /**
         * As mensagens guardadas em [value]. Valor ausente ou que não é uma lista deste formato dá lista vazia;
         * uma entrada estragada (estado ou hora que não existem, texto vazio ou grande demais) é descartada sozinha.
         * Um [FAILED] com motivo desconhecido volta como [PendingStatus.Uncertain]: nunca vira um reenvio.
         */
        fun decode(value: String?): List<PendingMessage> {
            if (value == null) return emptyList()
            val list = try {
                json.decodeFromString(serializer, value)
            } catch (_: IllegalArgumentException) {
                return emptyList() // valor estragado (ou de outra versão): começa com a fila vazia
            }
            val seen = HashSet<String>()
            return list.mapNotNull { it.toPending() }.filter { seen.add(it.localId) }
        }

        private fun stored(message: PendingMessage): Stored {
            val failure = message.status as? PendingStatus.Failed
            return Stored(
                id = message.localId,
                channel = message.channelId,
                content = message.content,
                replyTo = message.replyToId,
                at = message.enqueuedAt.toString(),
                state = when (message.status) {
                    PendingStatus.Queued -> QUEUED
                    PendingStatus.Sending -> SENDING
                    is PendingStatus.Failed -> FAILED
                    PendingStatus.Uncertain -> UNCERTAIN
                },
                reason = failure?.reason?.name,
                detail = failure?.detail?.take(MAX_DETAIL),
                embeds = message.embeds.takeIf { it.isNotEmpty() }?.let { list -> encodeEmbeds(list.map { it.input }) },
            )
        }

        private fun Stored.toPending(): PendingMessage? {
            if (id.isEmpty() || id.length > MAX_ID || channel.isEmpty() || channel.length > MAX_ID) return null
            if (replyTo != null && (replyTo.isEmpty() || replyTo.length > MAX_ID)) return null
            val embedInputs = if (embeds == null) {
                emptyList()
            } else {
                try {
                    decodeEmbeds(embeds)
                } catch (_: IllegalArgumentException) {
                    return null
                }
            }
            // Nada guardado cita um arquivo: o que citava ficou de fora ao gravar, então isto é lixo.
            if (embedInputs.size > MAX_EMBEDS_PER_MESSAGE || embedInputs.any { it.referencesFile }) return null
            // Sem anexos nem embeds, uma mensagem sem texto não existe.
            if ((content.isBlank() && embedInputs.isEmpty()) || content.length > MAX_CONTENT_CHARS) return null
            val enqueuedAt = try {
                Instant.parse(at)
            } catch (_: IllegalArgumentException) {
                return null
            }
            val status = when (state) {
                QUEUED -> PendingStatus.Queued
                SENDING -> PendingStatus.Sending
                UNCERTAIN -> PendingStatus.Uncertain
                FAILED -> SendFailure.entries.firstOrNull { it.name == reason }?.let { PendingStatus.Failed(it, detail) } ?: PendingStatus.Uncertain
                else -> return null
            }
            return PendingMessage(id, channel, content, replyTo, emptyList(), enqueuedAt, status, embeds = embedInputs.map { OutgoingEmbed(it) })
        }
    }

    @Serializable
    private class Stored(
        val id: String,
        val channel: String,
        val content: String,
        val replyTo: String? = null,
        /** A hora do envio, no formato ISO 8601. */
        val at: String,
        val state: String,
        val reason: String? = null,
        val detail: String? = null,
        /** Os embeds como o campo `embeds` do envio ([encodeEmbeds]); ausente numa fila gravada antes dos embeds existirem. */
        val embeds: String? = null,
    )
}

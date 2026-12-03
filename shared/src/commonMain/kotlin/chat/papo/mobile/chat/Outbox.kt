package chat.papo.mobile.chat

import chat.papo.mobile.data.api.ApiException
import chat.papo.mobile.data.api.FileUnavailableException
import chat.papo.mobile.data.api.OutgoingEmbed
import chat.papo.mobile.data.api.OutgoingFile
import io.ktor.client.network.sockets.ConnectTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** Por que uma mensagem não saiu: o servidor recusou ou ela nem chegou até ele. */
enum class SendFailure {
    /** O servidor limitou a taxa de envio (429). */
    RateLimited,

    /** O servidor entendeu o pedido e o recusou: permissão, tamanho, tipo de arquivo, canal que não existe mais. */
    Rejected,

    /** Não chegou ao servidor: sem conexão, ou o envio parou antes de o corpo inteiro sair. */
    NotSent,

    /** A sessão não vale mais, nem depois de renovada uma vez. */
    Unauthorized,

    /** O corpo passou do limite do servidor (413): são arquivos demais para uma mensagem só. */
    TooLarge,

    /** Um arquivo anexado não abriu ou deixou de ser lido: o provedor o perdeu ou revogou o acesso. */
    FileUnavailable,
}

/** Em que ponto está uma mensagem que o usuário mandou e o servidor ainda não confirmou. */
sealed interface PendingStatus {
    /** Espera a vez: há outra mensagem do mesmo canal saindo. */
    data object Queued : PendingStatus

    data object Sending : PendingStatus

    /**
     * Sabidamente não criada no servidor. Reenviar não duplica. [detail] é o texto do servidor em
     * [SendFailure.Rejected] e o nome do arquivo em [SendFailure.FileUnavailable]; nos outros motivos é null.
     */
    data class Failed(val reason: SendFailure, val detail: String? = null) : PendingStatus

    /** O servidor pode ter criado a mensagem: não houve resposta que diga o contrário. Reenviar pode duplicar. */
    data object Uncertain : PendingStatus
}

/**
 * Uma mensagem em saída. [content] já vem aparado e com as menções no formato do servidor.
 * [progress] vai de 0 a 1 enquanto ela sai com anexos; null quando não há o que medir (sem anexos,
 * ou com algum de tamanho desconhecido: a tela mostra uma barra indeterminada). [embeds] são os embeds customizados
 * que saem com ela; uma mensagem só de embed tem [content] vazio. [spoilers] são as posições de [files] que o remetente marcou como
 * spoiler. Só a memória as guarda: os arquivos não vão para o disco ([OutboxStore]), então nem o que os marca.
 */
data class PendingMessage(
    val localId: String,
    val channelId: String,
    val content: String,
    val replyToId: String?,
    val files: List<OutgoingFile>,
    val enqueuedAt: Instant,
    val status: PendingStatus = PendingStatus.Queued,
    val progress: Float? = null,
    val embeds: List<OutgoingEmbed> = emptyList(),
    val spoilers: Set<Int> = emptySet(),
) {
    /** Pode já existir no servidor sem o app saber: é a única que uma mensagem recebida pode confirmar. */
    internal val mayExist: Boolean get() = status == PendingStatus.Sending || status == PendingStatus.Uncertain

    /** Tudo o que sobe no corpo do envio: os anexos e os arquivos que os embeds citam. */
    val uploads: List<OutgoingFile> get() = if (embeds.isEmpty()) files else files + embeds.flatMap { it.files }
}

/**
 * Decide o que uma falha de envio significa. [bodyDelivered] diz se o corpo inteiro já tinha
 * sido entregue ao motor HTTP: sem isso o servidor não pode ter criado a mensagem, então uma
 * falha de rede vira [SendFailure.NotSent]; com isso, ou sem saber, ela fica [PendingStatus.Uncertain].
 * Relança o cancelamento.
 */
fun classifySendFailure(error: Throwable, bodyDelivered: Boolean = true): PendingStatus = when {
    error is CancellationException -> throw error
    // O corpo parou no meio porque o arquivo falhou: o servidor não recebeu a mensagem inteira, então não a criou.
    error is FileUnavailableException -> PendingStatus.Failed(SendFailure.FileUnavailable, error.fileName)
    error is ApiException -> when (error.status) {
        401 -> PendingStatus.Failed(SendFailure.Unauthorized)
        413 -> PendingStatus.Failed(SendFailure.TooLarge)
        429 -> PendingStatus.Failed(SendFailure.RateLimited)
        in 400..499 -> PendingStatus.Failed(SendFailure.Rejected, error.detail ?: error.title)
        // 5xx: o servidor pode ter criado a mensagem antes de falhar. O que não é erro HTTP de verdade também.
        else -> PendingStatus.Uncertain
    }
    error is ConnectTimeoutException -> PendingStatus.Failed(SendFailure.NotSent)
    bodyDelivered -> PendingStatus.Uncertain
    else -> PendingStatus.Failed(SendFailure.NotSent)
}

/** Tolerância entre o relógio do aparelho e o do servidor ao comparar quando uma mensagem foi criada. */
private val CLOCK_SKEW = 5.minutes

/**
 * A entrada em saída mais antiga que uma mensagem recebida do servidor representa: mesmo canal, mesmo
 * conteúdo aparado, mesma resposta e mesmo número de anexos. Só conta quem pode já existir no servidor
 * (enviando ou incerta). [createdAt], quando dado, descarta mensagens criadas antes do envio: serve a
 * páginas lidas do histórico, onde há mensagens antigas iguais; no evento de tempo real fica null.
 * [pending] está na ordem em que as mensagens foram enfileiradas. Os embeds não entram na comparação: os do servidor
 * incluem os de link que ele extrai do texto, e os arquivos que um embed cita não voltam como anexo da mensagem
 * (`it.files` conta só os anexos de verdade), então a mensagem só de embed casa pelo canal, pelo texto vazio e pela hora.
 */
fun matchPending(
    pending: List<PendingMessage>,
    channelId: String,
    content: String?,
    replyTo: String?,
    attachmentCount: Int,
    createdAt: Instant? = null,
): PendingMessage? {
    val trimmed = content.orEmpty().trim()
    return pending.firstOrNull {
        it.mayExist && it.channelId == channelId && it.content == trimmed && it.replyToId == replyTo &&
            it.files.size == attachmentCount && (createdAt == null || createdAt >= it.enqueuedAt - CLOCK_SKEW)
    }
}

/**
 * Fila de envio de uma sessão. A tela mostra as mensagens daqui no mesmo instante em que o usuário as
 * manda e o envio segue no escopo da sessão, então sair da conversa não o cancela.
 *
 * Regras:
 *  - uma mensagem por vez em cada canal, na ordem em que foram mandadas;
 *  - qualquer falha, ou resposta que não se sabe se criou a mensagem, pausa a fila daquele canal;
 *  - nada é reenviado sozinho (o POST não tem chave de idempotência, e um 429 pede calma): só [retry].
 *
 * Com um [store], as mensagens sem anexos sobrevivem ao fim da sessão: [restore] as devolve à fila na abertura
 * da próxima. O que estava na fila ([PendingStatus.Queued]) nunca saiu e segue; o que estava saindo
 * ([PendingStatus.Sending]) pode ter chegado e vira [PendingStatus.Uncertain]; o resto fica como estava. Para um
 * [PendingStatus.Queued] guardado nunca ter saído de fato, o disco já diz "saindo" antes de o primeiro byte
 * de uma mensagem sair (ver [send]). Nada sai antes de [restore] terminar, para a ordem dos canais valer.
 *
 * A fila é a dona dos arquivos das mensagens dela: solta a memória de cada um ([OutgoingFile.release]) quando a mensagem sai
 * da fila, ou quando a sessão acaba. Se ela sai com o envio ainda lendo os arquivos, espera o envio terminar.
 *
 * Use da thread da sessão, como o resto do [ChatStore]; só o progresso do envio chega de outra.
 */
class Outbox(
    private val scope: CoroutineScope,
    private val now: () -> Instant = { Clock.System.now() },
    /** Onde a fila fica guardada entre sessões; nulo, ela vive só na memória. */
    private val store: OutboxStore? = null,
    /** Envia a mensagem e guarda o resultado. Chama o segundo argumento a cada avanço do envio dos bytes. */
    private val deliver: suspend (PendingMessage, (sent: Long, total: Long?) -> Unit) -> Unit,
) {
    private val _pending = MutableStateFlow<List<PendingMessage>>(emptyList())

    /** Em ordem de envio, de todos os canais. */
    val pending: StateFlow<List<PendingMessage>> = _pending.asStateFlow()

    private val pumping = HashSet<String>()
    private val flights = HashMap<String, Flight>()

    /** Vale quando a fila do disco já foi lida; sem [store] não há o que esperar. */
    private val restored = CompletableDeferred<Unit>().also { if (store == null) it.complete(Unit) }

    init {
        // Roda depois que todo envio do escopo terminou: ninguém mais lê os arquivos do que ficou na fila.
        scope.coroutineContext[Job]?.invokeOnCompletion { _pending.value.forEach { it.releaseFiles() } }
    }

    /**
     * Devolve à fila as mensagens que a sessão anterior deixou no disco, antes das que o usuário já mandou nesta,
     * e põe a fila para andar. Chame uma vez por sessão; sem [store] não faz nada.
     */
    suspend fun restore() {
        val store = store ?: return
        try {
            val stored = try {
                store.load()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return // o banco não leu: segue só com a memória, sem gravar por cima do que ficou lá
            }
            val saved = stored.map { if (it.status == PendingStatus.Sending) it.copy(status = PendingStatus.Uncertain) else it }
            _pending.update { current ->
                val known = current.mapTo(HashSet()) { it.localId }
                saved.filter { it.localId !in known } + current
            }
            // Direto, sem [persist]: ainda não vale. Leva ao disco o que era Sending (agora Uncertain) e o que foi mandado durante a leitura.
            store.save(_pending.value)
        } finally {
            restored.complete(Unit)
        }
        _pending.value.map { it.channelId }.distinct().forEach(::pump)
    }

    /**
     * Grava já o que ainda espera o disco e só volta quando ele tem o estado mais novo. Quem fecha a sessão chama
     * antes de fechar o banco: as gravações do [store] rodam no escopo da sessão e o fechamento as cancela, então
     * uma mensagem mandada instantes antes do bloqueio ainda não estaria no disco e se perderia.
     */
    suspend fun flush() {
        store?.flush()
    }

    /** Põe a mensagem no fim da fila do canal; ela sai assim que chegar a vez. Devolve o id local dela. */
    fun enqueue(
        channelId: String,
        content: String,
        replyToId: String?,
        files: List<OutgoingFile>,
        embeds: List<OutgoingEmbed> = emptyList(),
        spoilers: Set<Int> = emptySet(),
    ): String {
        // Aleatório: o id também vai para o disco, e um contador que recomeça a cada sessão repetiria os de antes.
        val entry = PendingMessage("local-${Uuid.random()}", channelId, content.trim(), replyToId, files, now(), embeds = embeds, spoilers = spoilers)
        _pending.update { it + entry }
        persist()
        pump(channelId)
        return entry.localId
    }

    /**
     * Manda de novo uma mensagem que falhou. Uma [PendingStatus.Uncertain] só vai se [confirmed]: ela
     * pode já estar no servidor e sair duplicada. Devolve false se nada mudou.
     */
    fun retry(localId: String, confirmed: Boolean = false): Boolean {
        val entry = find(localId) ?: return false
        val allowed = entry.status is PendingStatus.Failed || (entry.status == PendingStatus.Uncertain && confirmed)
        if (!allowed) return false
        update(localId) { it.copy(status = PendingStatus.Queued, progress = null) }
        pump(entry.channelId)
        return true
    }

    /**
     * Tira a mensagem da fila. Se ela está saindo, o envio é cancelado: antes de o corpo inteiro sair
     * o servidor não pode tê-la criado e ela some; depois, fica [PendingStatus.Uncertain].
     */
    fun withdraw(localId: String) {
        val entry = find(localId) ?: return
        val flight = flights[localId]
        if (flight != null) {
            flight.cancelledByUser = true
            flight.job.cancel()
            return // quem enviava resolve o destino dela
        }
        remove(localId)
        pump(entry.channelId) // a fila que esperava por ela segue
    }

    /**
     * Uma mensagem minha acabou de chegar do servidor por outro caminho que não a resposta do POST (o
     * evento de tempo real chega antes dela, ou uma página do histórico traz a que ficou incerta): tira
     * a entrada correspondente para a mensagem não aparecer duas vezes. Devolve se havia uma.
     */
    fun confirm(channelId: String, content: String?, replyTo: String?, attachmentCount: Int, createdAt: Instant? = null): Boolean {
        val match = matchPending(_pending.value, channelId, content, replyTo, attachmentCount, createdAt) ?: return false
        remove(match.localId)
        pump(channelId) // se ela era a incerta que segurava a fila, a fila segue
        return true
    }

    private fun find(localId: String) = _pending.value.firstOrNull { it.localId == localId }

    private fun update(localId: String, change: (PendingMessage) -> PendingMessage) {
        _pending.update { list -> list.map { if (it.localId == localId) change(it) else it } }
        persist()
    }

    private fun remove(localId: String) {
        val entry = find(localId) ?: return
        _pending.update { list -> list.filterNot { it.localId == localId } }
        persist()
        // Saindo ainda (o tempo real a confirmou antes da resposta): o envio pode estar lendo os arquivos, e [send] os solta no fim.
        if (localId !in flights) entry.releaseFiles()
    }

    private fun PendingMessage.releaseFiles() = uploads.forEach { it.release() }

    /** Entrega a fila ao disco. Só depois de [restore]: antes, ela não tem o que o disco guarda e o apagaria. */
    private fun persist() {
        if (restored.isCompleted) store?.save(_pending.value)
    }

    /** Garante que há quem envie a fila do canal. A fila só anda enquanto a primeira do canal espera a vez. */
    private fun pump(channelId: String) {
        if (!pumping.add(channelId)) return
        scope.launch {
            try {
                restored.await()
                while (true) {
                    val next = _pending.value.firstOrNull { it.channelId == channelId }
                    if (next == null || next.status != PendingStatus.Queued) break
                    send(next)
                }
            } finally {
                pumping.remove(channelId)
            }
        }
    }

    private suspend fun send(entry: PendingMessage) {
        val id = entry.localId
        val upload = UploadProgress()
        // Com todos os tamanhos conhecidos o corpo tem total e a barra começa em zero; senão ela fica indeterminada (null).
        update(id) { it.copy(status = PendingStatus.Sending, progress = if (it.uploads.isEmpty() || it.uploads.any { f -> f.size == null }) null else 0f) }
        // O disco precisa dizer "saindo" antes de o primeiro byte sair: se o processo morrer no meio do envio, a próxima
        // sessão não pode achar a mensagem ainda na fila e mandá-la de novo. Com arquivos (anexos ou de embed) nada vai ao disco.
        if (entry.uploads.isEmpty()) store?.flush()
        // Enquanto o disco gravava, o usuário pode ter retirado a mensagem, ou o tempo real a ter confirmado: não há mais o que mandar.
        if (find(id)?.status != PendingStatus.Sending) return
        try {
            supervisorScope {
                // O envio roda à parte para ser cancelado sozinho, sem levar a fila junto.
                val job = async(start = CoroutineStart.LAZY) {
                    deliver(entry) { sent, total ->
                        upload.record(sent, total)
                        if (entry.uploads.isNotEmpty()) publishProgress(id, upload)
                    }
                }
                flights[id] = Flight(job)
                job.await()
            }
            remove(id)
        } catch (e: CancellationException) {
            // Cancelada a fila inteira (sessão encerrada): propaga. Só o envio: decide o destino da entrada.
            currentCoroutineContext().ensureActive()
            val byUser = flights[id]?.cancelledByUser == true
            when {
                byUser && !upload.bodyDelivered -> remove(id)
                upload.bodyDelivered -> update(id) { it.copy(status = PendingStatus.Uncertain, progress = null) }
                else -> update(id) { it.copy(status = PendingStatus.Failed(SendFailure.NotSent), progress = null) }
            }
        } catch (e: Throwable) {
            val status = classifySendFailure(e, upload.bodyDelivered)
            update(id) { it.copy(status = status, progress = null) }
        } finally {
            flights.remove(id)
            if (find(id) == null) entry.releaseFiles()
        }
    }

    /** O progresso só vira estado a cada 1%, para um arquivo grande não refazer a tela milhares de vezes. */
    private fun publishProgress(localId: String, upload: UploadProgress) {
        val fraction = upload.fraction ?: return
        // Sem [update]: o progresso só existe com anexos, que não vão ao disco, e esta chamada vem de outra thread.
        _pending.update { list ->
            list.map {
                if (it.localId != localId) return@map it
                val shown = it.progress ?: 0f
                val advance = fraction - shown >= PROGRESS_STEP || (fraction >= 1f && shown < 1f)
                if (it.status == PendingStatus.Sending && advance) it.copy(progress = fraction) else it
            }
        }
    }

    private class Flight(val job: Deferred<Unit>) {
        var cancelledByUser = false
    }

    /** Quanto do corpo já foi entregue ao motor HTTP. Escrito pela thread do envio, lido pela da sessão. */
    private class UploadProgress {
        @Volatile private var sent = 0L

        @Volatile private var total: Long? = null

        fun record(sent: Long, total: Long?) {
            this.sent = sent
            this.total = total
        }

        val fraction: Float? get() = total?.takeIf { it > 0 }?.let { (sent.toFloat() / it).coerceIn(0f, 1f) }

        /** Sem o total, qualquer byte entregue já conta: o servidor pode ter recebido tudo. */
        val bodyDelivered: Boolean get() = total?.let { sent >= it } ?: (sent > 0)
    }

    private companion object {
        const val PROGRESS_STEP = 0.01f
    }
}

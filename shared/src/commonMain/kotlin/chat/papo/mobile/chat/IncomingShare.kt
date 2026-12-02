package chat.papo.mobile.chat

import chat.papo.mobile.data.api.OutgoingFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** O maior texto compartilhado que o app guarda: o resto é cortado. O compositor ainda confere o limite de uma mensagem. */
const val MAX_SHARED_TEXT = 64 * 1024

/**
 * O que outro aplicativo mandou para o Papo pelo "Compartilhar" do sistema: um texto (um link do Spotify, por exemplo), arquivos
 * ou os dois. É de fora do app (regra 6): o texto vai para o compositor como texto, e a pessoa revisa tudo antes de enviar.
 */
class IncomingShare(
    /** O texto compartilhado, sem espaços nas pontas; null quando não veio nenhum. */
    val text: String?,
    /** Quantos arquivos vieram. A tela de destino mostra a conta sem ler nada deles. */
    val fileCount: Int,
    /**
     * Descreve os arquivos como [OutgoingFile], na ordem em que vieram, sem copiar o conteúdo (ele só é lido no envio). Faz
     * leitura do provedor e roda fora da thread principal; pode ser chamada mais de uma vez.
     */
    val files: suspend () -> List<OutgoingFile>,
) {
    val hasFiles: Boolean get() = fileCount > 0
}

/** O texto compartilhado como o app o guarda: sem espaços nas pontas, até [MAX_SHARED_TEXT], e null se não sobra nada. */
fun sharedText(raw: String?): String? = raw?.trim()?.take(MAX_SHARED_TEXT)?.trim()?.takeIf { it.isNotEmpty() }

/** Um compartilhamento cujo destino já foi escolhido: a conversa [channelId] da conta [accountId]. */
class ShareDelivery(val accountId: String, val channelId: String, val share: IncomingShare)

/**
 * Os compartilhamentos que chegam ao app. Há no máximo um à espera de destino ([pending]): ele fica aqui até a tela principal
 * poder atendê-lo (o app destravado, alguma conta), então um compartilhamento com o app bloqueado passa pelo bloqueio antes. Um
 * novo toma o lugar do que ainda não teve destino. Escolhido o destino, ele passa a [delivered] até a conversa dele o pegar.
 */
class ShareRequests {
    private val _pending = MutableStateFlow<IncomingShare?>(null)
    val pending: StateFlow<IncomingShare?> = _pending.asStateFlow()

    private val _delivered = MutableStateFlow<ShareDelivery?>(null)
    val delivered: StateFlow<ShareDelivery?> = _delivered.asStateFlow()

    fun submit(share: IncomingShare) {
        _pending.value = share
    }

    /** A pessoa desistiu de [share]; se já chegou outro no lugar dele, o outro fica. */
    fun discard(share: IncomingShare) {
        _pending.compareAndSet(share, null)
    }

    /** [share] vai para a conversa [channelId] da conta [accountId]. Não faz nada se ele já não é o que espera destino. */
    fun deliver(share: IncomingShare, accountId: String, channelId: String) {
        if (_pending.compareAndSet(share, null)) _delivered.value = ShareDelivery(accountId, channelId, share)
    }

    /** O compartilhamento entregue à conversa [channelId] da conta [accountId], que sai daqui; null se não há um para ela. */
    fun take(accountId: String, channelId: String): IncomingShare? {
        while (true) {
            val delivery = _delivered.value ?: return null
            if (delivery.accountId != accountId || delivery.channelId != channelId) return null
            if (_delivered.compareAndSet(delivery, null)) return delivery.share
        }
    }
}

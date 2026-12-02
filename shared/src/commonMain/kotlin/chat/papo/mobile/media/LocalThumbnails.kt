package chat.papo.mobile.media

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** O lado maior das miniaturas que o app gera: o mesmo em que a conversa decodifica as do servidor. */
const val LOCAL_THUMBNAIL_PX = 640

/**
 * Miniaturas que o próprio app gera, no aparelho, para as imagens que o servidor deixou sem miniatura (ele desiste acima de 50
 * megapixels, de 5 s ou com 4 em curso) e que a conversa, por serem grandes, mostra só como um quadro. A geração parte do
 * original que já foi baixado por outro motivo (a tela cheia): nada é pedido ao servidor por causa dela. Ficam no cache cifrado
 * da conta, junto com a mídia das mensagens, e a retenção as apaga com a mensagem ([messageMediaKeys], regra 8).
 *
 * As gerações rodam em [scope], o da sessão da conta, que é a dona delas: fechar a sessão as cancela.
 */
class LocalThumbnails(private val media: MediaCache, private val scope: CoroutineScope) {
    private val _made = MutableStateFlow(0)

    /** Sobe a cada miniatura gerada: quem mostra uma imagem sem miniatura relê o cache quando muda. */
    val made: StateFlow<Int> = _made.asStateFlow()

    /**
     * Gera a miniatura de [attachmentId] a partir de [original], com [shrink], se ela ainda não existe. Volta na hora: o
     * trabalho segue em [scope], e uma imagem que [shrink] não lê fica sem miniatura, como antes.
     */
    fun generate(attachmentId: String, original: ByteArray, shrink: suspend (ByteArray) -> ByteArray?) {
        val name = attachmentLocalThumbKey(attachmentId)
        scope.launch {
            try {
                if (media.has(name)) return@launch
                val thumbnail = shrink(original) ?: return@launch
                media.put(name, thumbnail)
                _made.update { it + 1 }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Sem miniatura: a conversa segue mostrando o quadro, e a próxima abertura tenta de novo.
            }
        }
    }

    /** A miniatura gerada de [attachmentId], se existe; não busca nada. */
    suspend fun get(attachmentId: String): ByteArray? = media.peek(attachmentLocalThumbKey(attachmentId))
}

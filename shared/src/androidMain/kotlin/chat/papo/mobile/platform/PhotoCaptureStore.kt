package chat.papo.mobile.platform

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * O teto de uma foto tirada pela câmera, em bytes: o mesmo da mídia que o teclado entrega (`RECEIVED_MEDIA_MAX_BYTES`), a outra
 * que o app guarda inteira na memória até o envio. Uma foto comum de 12 a 50 megapixels em JPEG fica abaixo disto; o que passar
 * é recusado, e a galeria (que envia o arquivo sem copiá-lo) segue servindo para as fotos maiores.
 */
const val PHOTO_CAPTURE_MAX_BYTES = 20 * 1024 * 1024

/** O que o provedor responde à escrita de um bloco da foto. */
enum class PhotoWrite {
    Done,

    /** A captura já terminou, foi cancelada ou o app travou: nada mais se escreve. */
    Closed,

    /** O bloco levaria a foto além de [PHOTO_CAPTURE_MAX_BYTES]. */
    TooBig,
}

/**
 * O arquivo da foto em memória, onde o aplicativo de câmera escreve. Cresce até [maxBytes] e nunca passa disso; aceita escrita
 * fora de ordem (o aplicativo pode buscar uma posição) e leitura do que foi escrito. Fechar ou levar o conteúdo apaga os
 * bytes. Seguro entre threads: quem escreve é a thread do descritor, e quem fecha é a principal.
 */
class PhotoBuffer internal constructor(private val maxBytes: Int) {
    private var bytes = ByteArray(0)
    private var length = 0
    private var open = true

    /** Alguma escrita passou do teto: a captura não serve mesmo que o aplicativo de câmera diga que deu certo. */
    var overflowed = false
        private set

    @get:Synchronized
    val size: Int get() = length

    @get:Synchronized
    val isOpen: Boolean get() = open

    @Synchronized
    fun write(offset: Long, source: ByteArray, count: Int): PhotoWrite {
        if (!open) return PhotoWrite.Closed
        // `offset > maxBytes - count` e não `offset + count > maxBytes`: a soma de um offset enorme estouraria o Long.
        if (offset < 0 || count < 0 || offset > maxBytes - count) {
            overflowed = true
            return PhotoWrite.TooBig
        }
        val end = offset.toInt() + count
        if (end > bytes.size) bytes = bytes.copyOf(grownTo(end))
        source.copyInto(bytes, offset.toInt(), 0, count)
        length = maxOf(length, end)
        return PhotoWrite.Done
    }

    /** Copia até [count] bytes a partir de [offset] para [target]; devolve quantos copiou (0 no fim ou com a captura fechada). */
    @Synchronized
    fun read(offset: Long, target: ByteArray, count: Int): Int {
        if (!open || offset < 0 || offset >= length) return 0
        val copied = minOf(count.toLong(), length - offset).toInt()
        bytes.copyInto(target, 0, offset.toInt(), offset.toInt() + copied)
        return copied
    }

    /** Esvazia a foto para o aplicativo escrever de novo (abrir com o modo `t`). */
    @Synchronized
    fun truncate() {
        if (!open) return
        bytes.fill(0, 0, length)
        length = 0
    }

    /** Fecha e devolve os bytes escritos, apagando os da memória interna. */
    @Synchronized
    internal fun take(): ByteArray {
        val taken = bytes.copyOf(length)
        close()
        return taken
    }

    /** Fecha e apaga: depois disto toda escrita e leitura é recusada. */
    @Synchronized
    internal fun close() {
        open = false
        bytes.fill(0)
        bytes = ByteArray(0)
        length = 0
    }

    // Dobra até o teto: uma foto de poucos MB não passa por dezenas de cópias, e uma de 20 MB não reserva mais que o teto.
    private fun grownTo(needed: Int): Int = maxOf(needed, minOf(maxBytes, maxOf(bytes.size * 2, FIRST_CHUNK)))

    private companion object {
        const val FIRST_CHUNK = 256 * 1024
    }
}

/** Como terminou a captura que o app aguardava. */
sealed interface PhotoFinish {
    /** A pessoa desistiu, ou não havia captura: nada a anexar e nada a avisar. */
    data object Cancelled : PhotoFinish

    /** O aplicativo de câmera disse que tirou a foto, mas não há bytes dela (o app foi recriado, travou ou o aplicativo não escreveu). */
    data object Lost : PhotoFinish

    /** A foto passou de [PHOTO_CAPTURE_MAX_BYTES]. */
    data object TooLarge : PhotoFinish

    /** A foto, na memória; quem a recebe é o dono dos bytes. */
    class Taken(val bytes: ByteArray) : PhotoFinish
}

/**
 * A captura de foto em curso, no processo: no máximo uma, e só o endereço dela ([begin]) vale para escrita. Os bytes vivem só na
 * memória (regra 8) e saem daqui em três casos: [finish] os entrega (ou os apaga, se a captura não serve), [cancel] os apaga e
 * [begin] apaga os de uma captura esquecida. Quem a usa é o provedor (que escreve pelo [bufferOf]) e a tela (que a abre e a fecha).
 */
class PhotoCaptureStore(
    private val maxBytes: Int = PHOTO_CAPTURE_MAX_BYTES,
    private val newToken: () -> String,
) {
    private class Capture(val token: String, val buffer: PhotoBuffer)

    private var active: Capture? = null

    /** O token da captura em curso, ou null. */
    val activeToken: String? @Synchronized get() = active?.token

    /** Abre uma captura nova e devolve o token do endereço dela; uma captura anterior que ficou aberta é apagada. */
    @Synchronized
    fun begin(): String {
        active?.buffer?.close()
        val capture = Capture(newToken(), PhotoBuffer(maxBytes))
        active = capture
        _inFlight.value = true
        return capture.token
    }

    /**
     * Uma gravação de vídeo começou. A câmera do sistema grava na galeria e devolve só o endereço do vídeo, então nada fica na
     * memória do app: só [inFlight] sobe, para o serviço e a espera do bloqueio valerem também para o vídeo (o resultado
     * precisa voltar para a atividade). Uma captura de foto que ficou aberta é apagada. [cancel] encerra a espera.
     */
    @Synchronized
    fun beginVideo() {
        active?.buffer?.close()
        active = null
        _inFlight.value = true
    }

    private val _inFlight = MutableStateFlow(false)

    /** Há uma captura em curso: a câmera do sistema está (ou esteve há pouco) na frente do app, a pedido dele. */
    val inFlight: StateFlow<Boolean> = _inFlight.asStateFlow()

    /** Onde escrever a foto de [token]; null se esse não é o token da captura em curso, ou ela já fechou. */
    @Synchronized
    fun bufferOf(token: String): PhotoBuffer? = active?.takeIf { it.token == token }?.buffer?.takeIf { it.isOpen }

    /**
     * Encerra a captura em curso. [completed] é o que o aplicativo de câmera respondeu (`RESULT_OK`). Depois disto o endereço
     * não aceita mais escrita, e os bytes só existem na [PhotoFinish.Taken] devolvida.
     */
    @Synchronized
    fun finish(completed: Boolean): PhotoFinish {
        val capture = active ?: return if (completed) PhotoFinish.Lost else PhotoFinish.Cancelled
        active = null
        _inFlight.value = false
        val buffer = capture.buffer
        if (buffer.overflowed) {
            buffer.close()
            return PhotoFinish.TooLarge
        }
        if (!completed) {
            buffer.close()
            return PhotoFinish.Cancelled
        }
        if (buffer.size == 0) {
            buffer.close()
            return PhotoFinish.Lost
        }
        return PhotoFinish.Taken(buffer.take())
    }

    /**
     * Descarta a captura em curso e os bytes dela: a pessoa desistiu, o app travou ou os dados locais foram apagados. Também
     * encerra a espera de um vídeo ([beginVideo]), que não tem bytes aqui.
     */
    @Synchronized
    fun cancel() {
        active?.buffer?.close()
        active = null
        _inFlight.value = false
    }
}

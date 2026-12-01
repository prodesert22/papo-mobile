package chat.papo.mobile.platform

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.IOException
import java.io.InputStream

/** Um teto de memória dividido entre vários donos. Vale de qualquer thread. */
internal class MemoryBudget(private val limit: Long) {
    private var used = 0L

    /** Separa [bytes], ou devolve false se não cabem. */
    @Synchronized
    fun reserve(bytes: Long): Boolean {
        if (used + bytes > limit) return false
        used += bytes
        return true
    }

    @Synchronized
    fun free(bytes: Long) {
        used = (used - bytes).coerceAtLeast(0L)
    }

    @get:Synchronized
    val inUse: Long get() = used
}

/**
 * Um vídeo num arquivo anônimo da memória (`memfd_create`, API 30), como a gravação de voz: o disco do aparelho nunca o vê
 * (regra 8), e ele some quando o último descritor fecha. Vale de qualquer thread. As leituras passam pelo mesmo cadeado que
 * [close], então uma leitura depois dele falha, em vez de ler outro arquivo que tenha ganhado o mesmo número.
 */
internal class MemoryVideo private constructor(
    private val file: ParcelFileDescriptor,
    private val memory: MemoryBudget,
    private var reserved: Long,
) {
    private var open = true

    /** Um descritor novo para o muxer escrever; quem o recebe o fecha. */
    @Synchronized
    fun writer(): ParcelFileDescriptor {
        checkOpen()
        return file.dup()
    }

    @Synchronized
    fun size(): Long {
        checkOpen()
        return Os.fstat(file.fileDescriptor).st_size
    }

    /** Joga fora o que foi escrito, para escrever de novo do começo. */
    @Synchronized
    fun clear() {
        checkOpen()
        Os.ftruncate(file.fileDescriptor, 0L)
        Os.lseek(file.fileDescriptor, 0L, OsConstants.SEEK_SET)
    }

    /** A escrita terminou: daqui em diante só conta na memória o que o vídeo ocupa, e não o que tinha sido separado para ele. */
    @Synchronized
    fun settle() {
        val actual = size().coerceAtMost(reserved)
        memory.free(reserved - actual)
        reserved = actual
    }

    /** O conteúdo desde o começo. Cada fluxo tem a própria posição: um envio repetido abre outro. */
    fun stream(): InputStream = object : InputStream() {
        private var position = 0L

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            val count = readAt(position, buffer, offset, length)
            if (count <= 0) return -1
            position += count
            return count
        }
    }

    @Synchronized
    private fun readAt(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        checkOpen()
        // `pread`: os descritores duplicados dividem a posição do arquivo, e esta leitura não mexe nela.
        return try {
            Os.pread(file.fileDescriptor, buffer, offset, length, position)
        } catch (e: ErrnoException) {
            throw IOException("o vídeo em memória não pôde ser lido", e)
        }
    }

    @Synchronized
    fun close() {
        if (!open) return
        open = false
        memory.free(reserved)
        try {
            file.close()
        } catch (_: IOException) {
            // Já fechado: nada a soltar.
        }
    }

    private fun checkOpen() {
        if (!open) throw IOException("o vídeo em memória já foi solto")
    }

    companion object {
        /** Cria o arquivo vazio. [reserved] já foi separado em [memory], e o arquivo passa a ser o dono dele: devolve ao fechar. */
        fun create(memory: MemoryBudget, reserved: Long): MemoryVideo {
            val raw = Os.memfd_create("papo-video", OsConstants.MFD_CLOEXEC)
            val file = try {
                ParcelFileDescriptor.dup(raw)
            } finally {
                Os.close(raw)
            }
            return MemoryVideo(file, memory, reserved)
        }
    }
}

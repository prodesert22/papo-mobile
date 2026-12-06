package chat.papo.mobile.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.create
import platform.posix.memcpy

/** Cópia em bloco de [ByteArray] para [NSData] (o Swift só vê `KotlinByteArray`, que se percorre byte a byte). */
@OptIn(ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)
fun ByteArray.toNSData(): NSData {
    if (isEmpty()) return NSData()
    return usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }
}

/** Cópia em bloco de [NSData] para [ByteArray]. */
@OptIn(ExperimentalForeignApi::class)
fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    if (size == 0) return ByteArray(0)
    val out = ByteArray(size)
    out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return out
}

/** As mesmas conversões, com nomes que o Swift alcança (as extensões viram funções de um objeto `BytesKt`). */
object Bytes {
    fun toData(bytes: ByteArray): NSData = bytes.toNSData()

    fun fromData(data: NSData): ByteArray = data.toByteArray()

    /** Zera [bytes] no lugar: material de chave não fica na memória depois de usado (regra 7). */
    fun wipe(bytes: ByteArray) = bytes.fill(0)
}

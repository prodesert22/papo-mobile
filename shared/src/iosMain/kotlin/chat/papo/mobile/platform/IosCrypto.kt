package chat.papo.mobile.platform

import chat.papo.mobile.core.crypto.Crypto
import chat.papo.mobile.core.crypto.CryptoException
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CCHmac
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.CoreCrypto.kCCHmacAlgSHA256
import platform.Foundation.NSData
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecSuccess
import platform.Security.kSecRandomDefault

/**
 * O AES-GCM do CryptoKit, implementado em Swift: o CommonCrypto não expõe o GCM em cabeçalho público, e o CryptoKit só existe
 * em Swift. Devolve null em vez de lançar, porque um erro do Swift não atravessa uma interface Kotlin.
 *
 * O formato é o `combined` do CryptoKit, o mesmo do [JcaCrypto] do Android: `nonce (12) | cifrado | tag (16)`.
 */
interface AesGcm {
    fun seal(key: NSData, plaintext: NSData, additionalData: NSData): NSData?

    fun open(key: NSData, sealed: NSData, additionalData: NSData): NSData?
}

/** As primitivas do app no iOS: aleatórios do `Security`, HMAC do CommonCrypto e AES-GCM do [AesGcm]. */
@OptIn(ExperimentalForeignApi::class)
class IosCrypto(private val aesGcm: AesGcm) : Crypto {
    override fun randomBytes(size: Int): ByteArray {
        val out = ByteArray(size)
        if (size == 0) return out
        val status = out.usePinned { SecRandomCopyBytes(kSecRandomDefault, size.toULong(), it.addressOf(0)) }
        if (status != errSecSuccess) throw CryptoException("o gerador de aleatórios do sistema falhou ($status)")
        return out
    }

    override fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val out = ByteArray(CC_SHA256_DIGEST_LENGTH)
        // Um array vazio não tem endereço: o CommonCrypto aceita um ponteiro qualquer com tamanho zero.
        val keyBytes = if (key.isEmpty()) ByteArray(1) else key
        val dataBytes = if (data.isEmpty()) ByteArray(1) else data
        keyBytes.usePinned { k ->
            dataBytes.usePinned { d ->
                out.usePinned { o ->
                    CCHmac(kCCHmacAlgSHA256, k.addressOf(0), key.size.toULong(), d.addressOf(0), data.size.toULong(), o.addressOf(0))
                }
            }
        }
        return out
    }

    override fun seal(key: ByteArray, plaintext: ByteArray, aad: ByteArray): ByteArray {
        if (key.size != Crypto.KEY_SIZE) throw CryptoException("chave com tamanho inválido")
        val sealed = aesGcm.seal(key.toNSData(), plaintext.toNSData(), aad.toNSData())
            ?: throw CryptoException("falha ao cifrar")
        return sealed.toByteArray()
    }

    override fun open(key: ByteArray, sealed: ByteArray, aad: ByteArray): ByteArray {
        if (sealed.size < Crypto.NONCE_SIZE + Crypto.TAG_SIZE) throw CryptoException("dado cifrado truncado")
        if (key.size != Crypto.KEY_SIZE) throw CryptoException("chave com tamanho inválido")
        val opened = aesGcm.open(key.toNSData(), sealed.toNSData(), aad.toNSData())
            ?: throw CryptoException("falha ao abrir dado cifrado")
        return opened.toByteArray()
    }
}

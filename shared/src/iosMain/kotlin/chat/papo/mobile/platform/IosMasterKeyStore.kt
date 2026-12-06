package chat.papo.mobile.platform

import chat.papo.mobile.core.crypto.Crypto
import chat.papo.mobile.security.AuthPrompt
import chat.papo.mobile.security.KeyProtection
import chat.papo.mobile.security.KeyResult
import chat.papo.mobile.security.MasterKeyStore
import chat.papo.mobile.security.UserAuthAvailability
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSData
import platform.Foundation.NSMakeRange
import platform.Foundation.NSMutableData
import platform.Foundation.appendBytes
import platform.Foundation.resetBytesInRange
import kotlin.coroutines.resume

/** O desfecho de uma operação do [KeyVault]. */
enum class VaultStatus {
    Ok,

    /** A pessoa fechou o pedido do Face ID ou da senha. */
    Cancelled,

    /** A chave existia e não abre mais (o aparelho ficou sem senha, e o sistema apagou o item); os dados locais estão perdidos. */
    Invalidated,

    /** Não há chave guardada. */
    Missing,
    Failed,
}

class VaultResult(val status: VaultStatus, val key: NSData? = null, val message: String? = null)

/**
 * O Keychain do iOS, implementado em Swift (as APIs do Keychain e do LocalAuthentication são de Swift/Objective-C e ficam mais
 * simples lá). As operações que pedem Face ID terminam pelo [completion], em qualquer thread: uma função `suspend` do Kotlin não
 * pode ser implementada em Swift, e o [IosMasterKeyStore] as transforma em `suspend`.
 *
 * Com o bloqueio desligado a chave mestra é um item `WhenUnlockedThisDeviceOnly` (cifrado pelo Secure Enclave, fora de backups e
 * de outros aparelhos). Com ele ligado, o item leva um `SecAccessControl` com `userPresence`: o próprio sistema exige o Face ID
 * ou a senha a cada leitura, como a chave do Keystore com autenticação a cada uso no Android.
 */
interface KeyVault {
    fun protection(): KeyProtection

    fun userAuthAvailability(): UserAuthAvailability

    /** Grava [key] no lugar da chave atual. Com [userAuth], confirma antes que a pessoa consegue se autenticar ([reason] no pedido). */
    fun store(key: NSData, userAuth: Boolean, reason: String, completion: (VaultResult) -> Unit)

    /** Lê a chave; com a proteção [KeyProtection.UserAuth] o sistema mostra o pedido com [reason]. */
    fun read(reason: String, completion: (VaultResult) -> Unit)

    /** Interrompe um pedido de autenticação em curso; quem esperava recebe [VaultStatus.Cancelled]. */
    fun cancelPending()

    fun wipe()
}

/** [MasterKeyStore] sobre o [KeyVault] do Swift. */
@OptIn(ExperimentalForeignApi::class)
class IosMasterKeyStore(private val vault: KeyVault, private val crypto: Crypto) : MasterKeyStore {
    override fun protection(): KeyProtection = vault.protection()

    override fun userAuthAvailability(): UserAuthAvailability = vault.userAuthAvailability()

    override suspend fun create(): KeyResult {
        val master = crypto.randomBytes(Crypto.KEY_SIZE)
        vault.wipe()
        return when (val result = store(master, userAuth = false, reason = "")) {
            is KeyResult.Success -> result
            else -> {
                master.fill(0)
                result
            }
        }
    }

    override suspend fun unlock(prompt: AuthPrompt): KeyResult {
        val result = suspendCancellableCoroutine { continuation ->
            vault.read(prompt.subtitle.ifEmpty { prompt.title }) { if (continuation.isActive) continuation.resume(it) }
            continuation.invokeOnCancellation { vault.cancelPending() }
        }
        return when (result.status) {
            VaultStatus.Ok -> result.key?.let { KeyResult.Success(it.toByteArray()) } ?: KeyResult.Failed("Chave do aparelho vazia")
            VaultStatus.Cancelled -> KeyResult.Cancelled
            VaultStatus.Invalidated -> KeyResult.Invalidated
            VaultStatus.Missing -> KeyResult.Failed("Chave do aparelho ausente")
            VaultStatus.Failed -> KeyResult.Failed(result.message ?: "Falha ao abrir a chave do aparelho")
        }
    }

    override suspend fun protect(masterKey: ByteArray, userAuth: Boolean, prompt: AuthPrompt): KeyResult =
        store(masterKey, userAuth, prompt.subtitle.ifEmpty { prompt.title })

    override fun wipe() = vault.wipe()

    private suspend fun store(masterKey: ByteArray, userAuth: Boolean, reason: String): KeyResult {
        // Uma cópia mutável, para zerar depois: o Keychain guarda a sua, e esta não fica para trás na memória.
        val copy = NSMutableData()
        masterKey.usePinned { copy.appendBytes(it.addressOf(0), masterKey.size.toULong()) }
        val result = try {
            suspendCancellableCoroutine { continuation ->
                vault.store(copy, userAuth, reason) { if (continuation.isActive) continuation.resume(it) }
                continuation.invokeOnCancellation { vault.cancelPending() }
            }
        } finally {
            copy.resetBytesInRange(NSMakeRange(0u, copy.length))
        }
        return when (result.status) {
            VaultStatus.Ok -> KeyResult.Success(masterKey)
            VaultStatus.Cancelled -> KeyResult.Cancelled
            VaultStatus.Invalidated -> KeyResult.Invalidated
            VaultStatus.Missing, VaultStatus.Failed -> KeyResult.Failed(result.message ?: "Falha ao guardar a chave do aparelho")
        }
    }
}

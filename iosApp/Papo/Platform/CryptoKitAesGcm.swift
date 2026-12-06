import CryptoKit
import Foundation
import Shared

/// O AES-GCM do CryptoKit para o `IosCrypto` do Kotlin. O formato é o `combined` (`nonce (12) | cifrado | tag (16)`), o mesmo
/// do `JcaCrypto` do Android. Devolve nil em vez de lançar: um erro do Swift não atravessa uma interface do Kotlin.
final class CryptoKitAesGcm: NSObject, AesGcm {
    func seal(key: Data, plaintext: Data, additionalData aad: Data) -> Data? {
        guard key.count == 32 else { return nil }
        return try? AES.GCM.seal(plaintext, using: SymmetricKey(data: key), authenticating: aad).combined
    }

    func open(key: Data, sealed: Data, additionalData aad: Data) -> Data? {
        guard key.count == 32, let box = try? AES.GCM.SealedBox(combined: sealed) else { return nil }
        return try? AES.GCM.open(box, using: SymmetricKey(data: key), authenticating: aad)
    }
}

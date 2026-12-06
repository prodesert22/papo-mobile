import Foundation
import LocalAuthentication
import Security
import Shared

/// A chave mestra no Keychain, para o `IosMasterKeyStore` do Kotlin.
///
/// Dois lugares, como os dois aliases do Keystore no Android: `device`, um item `WhenUnlockedThisDeviceOnly`, e `userauth`, um
/// item com `SecAccessControl(.userPresence)` que o próprio sistema só entrega depois do Face ID ou da senha. Um terceiro item,
/// `mode`, diz qual vale. A troca grava o lugar novo, depois o `mode`, e só então apaga o antigo: uma falha no meio deixa a
/// chave anterior em uso. Os itens são `ThisDeviceOnly`: não vão para backups nem para outro aparelho.
final class KeychainVault: NSObject, KeyVault {
    private enum Slot: String {
        case device
        case userAuth = "userauth"
    }

    private let service: String
    private let queue = DispatchQueue(label: "chat.papo.mobile.vault")
    private let lock = NSLock()
    private var pending: LAContext?
    private var cancelRequested = false

    /// [name] separa o cofre do app (`master`) do que os testes usam.
    init(name: String = "master") {
        service = "chat.papo.mobile.vault.\(name)"
    }

    func protection() -> KeyProtection {
        switch readMode() {
        case Slot.device.rawValue: return KeyProtection.device
        case Slot.userAuth.rawValue: return KeyProtection.userauth
        default: return KeyProtection.none
        }
    }

    func userAuthAvailability() -> UserAuthAvailability {
        var error: NSError?
        if LAContext().canEvaluatePolicy(.deviceOwnerAuthentication, error: &error) { return UserAuthAvailability.available }
        if error?.code == LAError.passcodeNotSet.rawValue { return UserAuthAvailability.notenrolled }
        return UserAuthAvailability.unsupported
    }

    func store(key: Data, userAuth: Bool, reason: String, completion: @escaping (VaultResult) -> Void) {
        let copy = Data(key)
        Task.detached { [self] in
            completion(await storeNow(key: copy, userAuth: userAuth, reason: reason))
        }
    }

    func read(reason: String, completion: @escaping (VaultResult) -> Void) {
        // O SecItemCopyMatching de um item com controle de acesso bloqueia a thread enquanto o pedido está na tela.
        queue.async { [self] in completion(readNow(reason: reason)) }
    }

    func cancelPending() {
        lock.lock()
        cancelRequested = true
        let context = pending
        lock.unlock()
        context?.invalidate()
    }

    func wipe() {
        delete(account: Slot.device.rawValue)
        delete(account: Slot.userAuth.rawValue)
        delete(account: Self.modeAccount)
    }

    // MARK: - Operações

    private func storeNow(key: Data, userAuth: Bool, reason: String) async -> VaultResult {
        let target: Slot = userAuth ? .userAuth : .device
        let other: Slot = userAuth ? .device : .userAuth
        var query = base(account: target.rawValue)
        query[kSecValueData as String] = key
        if userAuth {
            // Ligar o bloqueio confirma que a pessoa consegue se autenticar, como o BiometricPrompt no Android.
            let context = begin(reason: reason)
            defer { end() }
            do {
                try await context.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: reason)
            } catch {
                return outcome(of: error)
            }
            guard let access = SecAccessControlCreateWithFlags(
                nil, kSecAttrAccessibleWhenPasscodeSetThisDeviceOnly, .userPresence, nil
            ) else {
                return VaultResult(status: VaultStatus.failed, key: nil, message: "Não foi possível criar o controle de acesso")
            }
            query[kSecAttrAccessControl as String] = access
            query[kSecUseAuthenticationContext as String] = context
        } else {
            query[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        }
        delete(account: target.rawValue)
        let added = SecItemAdd(query as CFDictionary, nil)
        guard added == errSecSuccess else { return failure(added, "Falha ao guardar a chave do aparelho") }
        guard writeMode(target.rawValue) else {
            delete(account: target.rawValue)
            return VaultResult(status: VaultStatus.failed, key: nil, message: "Falha ao guardar a chave do aparelho")
        }
        delete(account: other.rawValue)
        return VaultResult(status: VaultStatus.ok, key: nil, message: nil)
    }

    private func readNow(reason: String) -> VaultResult {
        guard let mode = readMode(), let slot = Slot(rawValue: mode) else {
            return VaultResult(status: VaultStatus.missing, key: nil, message: nil)
        }
        var query = base(account: slot.rawValue)
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        let context = begin(reason: reason)
        defer { end() }
        context.localizedReason = reason
        query[kSecUseAuthenticationContext as String] = context
        var item: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &item)
        switch status {
        case errSecSuccess:
            guard let data = item as? Data, data.count == 32 else {
                return VaultResult(status: VaultStatus.failed, key: nil, message: "Chave do aparelho com tamanho errado")
            }
            return VaultResult(status: VaultStatus.ok, key: data, message: nil)
        case errSecItemNotFound:
            // O `mode` existe e a chave não: o sistema a apagou (o aparelho ficou sem senha). Os dados locais não abrem mais.
            return VaultResult(status: VaultStatus.invalidated, key: nil, message: nil)
        case errSecUserCanceled:
            return VaultResult(status: VaultStatus.cancelled, key: nil, message: nil)
        default:
            if wasCancelled() { return VaultResult(status: VaultStatus.cancelled, key: nil, message: nil) }
            return failure(status, "Falha ao abrir a chave do aparelho")
        }
    }

    // MARK: - Pedido em curso

    private func begin(reason: String) -> LAContext {
        let context = LAContext()
        context.localizedReason = reason
        lock.lock()
        pending = context
        cancelRequested = false
        lock.unlock()
        return context
    }

    private func end() {
        lock.lock()
        pending = nil
        lock.unlock()
    }

    private func wasCancelled() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return cancelRequested
    }

    private func outcome(of error: Error) -> VaultResult {
        if let code = (error as? LAError)?.code, [.userCancel, .appCancel, .systemCancel].contains(code) || wasCancelled() {
            return VaultResult(status: VaultStatus.cancelled, key: nil, message: nil)
        }
        return VaultResult(status: VaultStatus.failed, key: nil, message: error.localizedDescription)
    }

    private func failure(_ status: OSStatus, _ message: String) -> VaultResult {
        // Só o código: a descrição do sistema não traz nada sigiloso, mas o código basta para o diagnóstico.
        VaultResult(status: VaultStatus.failed, key: nil, message: "\(message) (\(status))")
    }

    // MARK: - Itens do Keychain

    private static let modeAccount = "mode"

    private func base(account: String) -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
    }

    private func readMode() -> String? {
        var query = base(account: Self.modeAccount)
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var item: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &item) == errSecSuccess, let data = item as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    private func writeMode(_ mode: String) -> Bool {
        delete(account: Self.modeAccount)
        var query = base(account: Self.modeAccount)
        query[kSecValueData as String] = Data(mode.utf8)
        query[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        return SecItemAdd(query as CFDictionary, nil) == errSecSuccess
    }

    private func delete(account: String) {
        SecItemDelete(base(account: account) as CFDictionary)
    }
}

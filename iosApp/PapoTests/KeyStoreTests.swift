import Shared
import XCTest

@testable import Papo

/// A chave mestra no Keychain, por um cofre de nome próprio (não toca no do app). O simulador não tem senha: o modo com Face ID
/// só pode ser conferido num iPhone.
@MainActor
final class KeyStoreTests: XCTestCase {
    private var vault: KeychainVault!
    private var store: IosMasterKeyStore!

    override func setUp() async throws {
        vault = KeychainVault(name: "test-\(UUID().uuidString)")
        store = IosMasterKeyStore(vault: vault, crypto: IosCrypto(aesGcm: CryptoKitAesGcm()))
    }

    override func tearDown() async throws {
        vault.wipe()
    }

    private let prompt = AuthPrompt(title: "Teste", subtitle: "Teste")

    func testCreateUnlockAndWipe() async throws {
        XCTAssertEqual(KeyProtection.none, store.protection())

        let created = try await store.create()
        let key = try XCTUnwrap(created as? KeyResultSuccess).masterKey
        XCTAssertEqual(32, key.size)
        XCTAssertEqual(KeyProtection.device, store.protection())

        let opened = try await store.unlock(prompt: prompt)
        let again = try XCTUnwrap(opened as? KeyResultSuccess).masterKey
        XCTAssertEqual(Bytes.shared.toData(bytes: key), Bytes.shared.toData(bytes: again))

        store.wipe()
        XCTAssertEqual(KeyProtection.none, store.protection())
        let missing = try await store.unlock(prompt: prompt)
        XCTAssertTrue(missing is KeyResultFailed)
    }

    func testProtectWithoutUserAuthKeepsTheSameKey() async throws {
        let created = try await store.create()
        let key = try XCTUnwrap(created as? KeyResultSuccess).masterKey
        let changed = try await store.protect(masterKey: key, userAuth: false, prompt: prompt)
        XCTAssertTrue(changed is KeyResultSuccess)
        XCTAssertEqual(KeyProtection.device, store.protection())
        let opened = try await store.unlock(prompt: prompt)
        XCTAssertEqual(
            Bytes.shared.toData(bytes: key),
            Bytes.shared.toData(bytes: try XCTUnwrap(opened as? KeyResultSuccess).masterKey)
        )
    }

    func testCreateReplacesAnOldKey() async throws {
        let firstResult = try await store.create()
        let first = try XCTUnwrap(firstResult as? KeyResultSuccess).masterKey
        let secondResult = try await store.create()
        let second = try XCTUnwrap(secondResult as? KeyResultSuccess).masterKey
        XCTAssertNotEqual(Bytes.shared.toData(bytes: first), Bytes.shared.toData(bytes: second))
        let openedResult = try await store.unlock(prompt: prompt)
        let opened = try XCTUnwrap(openedResult as? KeyResultSuccess).masterKey
        XCTAssertEqual(Bytes.shared.toData(bytes: second), Bytes.shared.toData(bytes: opened))
    }
}

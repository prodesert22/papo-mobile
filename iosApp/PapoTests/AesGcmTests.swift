import Shared
import XCTest

@testable import Papo

/// O AES-GCM do CryptoKit e o formato que o Kotlin espera (`nonce | cifrado | tag`, o mesmo do Android).
final class AesGcmTests: XCTestCase {
    private let gcm = CryptoKitAesGcm()

    // Caso 16 da especificação do GCM (McGrew e Viega): AES-256, nonce de 12 bytes, com dados associados.
    private let key = Data(hex: "feffe9928665731c6d6a8f9467308308feffe9928665731c6d6a8f9467308308")
    private let nonce = Data(hex: "cafebabefacedbaddecaf888")
    private let plaintext = Data(hex: "d9313225f88406e5a55909c5aff5269a86a7a9531534f7da2e4c303d8a318a721c3c0c95956809532fcf0e2449a6b525b16aedf5aa0de657ba637b39")
    private let aad = Data(hex: "feedfacedeadbeeffeedfacedeadbeefabaddad2")
    private let ciphertext = Data(hex: "522dc1f099567d07f47f37a32a84427d643a8cdcbfe5c0c97598a2bd2555d1aa8cb08e48590dbb3da7b08b1056828838c5f61e6393ba7a0abcc9f662")
    private let tag = Data(hex: "76fc6ece0f4e1768cddf8853bb2d551b")

    func testOpensTheReferenceVector() {
        XCTAssertEqual(plaintext, gcm.open(key: key, sealed: nonce + ciphertext + tag, additionalData: aad))
    }

    func testSealsWithAFreshNonceInTheCombinedFormat() throws {
        let sealed = try XCTUnwrap(gcm.seal(key: key, plaintext: plaintext, additionalData: aad))
        XCTAssertEqual(12 + plaintext.count + 16, sealed.count)
        XCTAssertEqual(plaintext, gcm.open(key: key, sealed: sealed, additionalData: aad))
        let again = try XCTUnwrap(gcm.seal(key: key, plaintext: plaintext, additionalData: aad))
        XCTAssertNotEqual(sealed.prefix(12), again.prefix(12))
    }

    func testRefusesTamperingAWrongAadOrAWrongKey() {
        var tampered = nonce + ciphertext + tag
        tampered[20] ^= 0x01
        XCTAssertNil(gcm.open(key: key, sealed: tampered, additionalData: aad))
        XCTAssertNil(gcm.open(key: key, sealed: nonce + ciphertext + tag, additionalData: Data()))
        XCTAssertNil(gcm.open(key: Data(count: 32), sealed: nonce + ciphertext + tag, additionalData: aad))
        XCTAssertNil(gcm.open(key: Data(count: 16), sealed: nonce + ciphertext + tag, additionalData: aad))
        XCTAssertNil(gcm.seal(key: Data(count: 16), plaintext: plaintext, additionalData: aad))
    }

    func testKotlinCryptoRoundTripsThroughCryptoKit() {
        let crypto = IosCrypto(aesGcm: gcm)
        let key = crypto.randomBytes(size: 32)
        let message = Bytes.shared.fromData(data: Data("olá, papo".utf8))
        let associated = Bytes.shared.fromData(data: Data("conta".utf8))
        let sealed = crypto.seal(key: key, plaintext: message, aad: associated)
        XCTAssertEqual(Data("olá, papo".utf8), Bytes.shared.toData(bytes: crypto.open(key: key, sealed: sealed, aad: associated)))
    }
}

extension Data {
    init(hex: String) {
        var bytes = [UInt8]()
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2)
            bytes.append(UInt8(hex[index..<next], radix: 16)!)
            index = next
        }
        self.init(bytes)
    }
}

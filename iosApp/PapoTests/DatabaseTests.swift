import Shared
import XCTest

@testable import Papo

/// O banco do app é SQLCipher de verdade: o app liga o SQLCipher, o arquivo não tem nada em claro e outra chave não o abre.
final class DatabaseTests: XCTestCase {
    private var directory: String!
    private var factory: IosDatabaseFactory!

    override func setUp() {
        directory = NSTemporaryDirectory() + "papo-db-\(UUID().uuidString)"
        factory = IosDatabaseFactory(directory: directory)
    }

    override func tearDown() {
        factory.deleteAll()
        try? FileManager.default.removeItem(atPath: directory)
    }

    func testDatabaseIsEncryptedAndOnlyItsKeyOpensIt() throws {
        let key = Bytes.shared.fromData(data: Data((0..<32).map { UInt8($0) }))
        let schema = RegistryDbCompanion.shared.Schema
        let marker = "papo-marcador-em-claro"

        let driver = factory.open(name: "registry.db", key: key, schema: schema)
        _ = driver.execute(identifier: nil, sql: "CREATE TABLE marcador(texto TEXT)", parameters: 0, binders: nil)
        _ = driver.execute(identifier: nil, sql: "INSERT INTO marcador VALUES ('\(marker)')", parameters: 0, binders: nil)
        driver.close()

        let bytes = try Data(contentsOf: URL(fileURLWithPath: directory + "/registry.db"))
        XCTAssertGreaterThan(bytes.count, 0)
        XCTAssertFalse(bytes.starts(with: Data("SQLite format 3".utf8)), "o arquivo tem o cabeçalho de um sqlite em claro")
        XCTAssertNil(bytes.range(of: Data(marker.utf8)), "o texto gravado aparece no arquivo")

        XCTAssertNoThrow(try factory.probe(name: "registry.db", key: key, schema: schema))
        let other = Bytes.shared.fromData(data: Data(repeating: 9, count: 32))
        XCTAssertThrowsError(try factory.probe(name: "registry.db", key: other, schema: schema))
    }

    func testDeleteRemovesTheFile() throws {
        let key = Bytes.shared.fromData(data: Data(repeating: 3, count: 32))
        try factory.probe(name: "account-x.db", key: key, schema: AccountDbCompanion.shared.Schema)
        XCTAssertTrue(FileManager.default.fileExists(atPath: directory + "/account-x.db"))
        factory.delete(name: "account-x.db")
        XCTAssertFalse(FileManager.default.fileExists(atPath: directory + "/account-x.db"))
    }
}

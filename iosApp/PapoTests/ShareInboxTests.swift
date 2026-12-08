import Shared
import XCTest

@testable import Papo

/// A pasta do "Compartilhar com o Papo": o que a extensão escreve (`ShareDrop`), o que o app lê e apaga (`ShareInbox`) e as sobras.
/// Cada teste usa uma pasta temporária própria no lugar do container do App Group.
final class ShareInboxTests: XCTestCase {
    private var root: URL!

    override func setUpWithError() throws {
        root = FileManager.default.temporaryDirectory.appendingPathComponent("share-test-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
    }

    override func tearDownWithError() throws {
        try? FileManager.default.removeItem(at: root)
    }

    /// Um arquivo de [size] bytes (esparso: não ocupa disco até ser copiado).
    private func source(named name: String = "origem.bin", size: Int64 = 3) throws -> URL {
        let url = root.appendingPathComponent(name)
        XCTAssertTrue(FileManager.default.createFile(atPath: url.path, contents: nil))
        let handle = try FileHandle(forWritingTo: url)
        try handle.truncate(atOffset: UInt64(size))
        try handle.close()
        return url
    }

    private func drop() throws -> ShareDrop {
        try XCTUnwrap(ShareDrop(root: root))
    }

    private func manifest(of drop: ShareDrop) throws -> ShareManifest {
        let entry = try XCTUnwrap(ShareFolders.entries(in: root).first { $0.id == drop.id })
        return try XCTUnwrap(entry.manifest)
    }

    // MARK: A extensão escreve, o app lê

    func testWhatTheExtensionLeavesTheAppReadsAndDeletes() throws {
        let drop = try drop()
        drop.add(file: try source(), name: "foto.png", mimeType: "image/png")
        drop.addMissing(name: "outro.pdf", mimeType: "application/pdf")
        XCTAssertTrue(drop.finish(text: "  https://example.test/x \n"))

        let share = try XCTUnwrap(ShareInbox.take(from: root))

        XCTAssertEqual("https://example.test/x", share.text)
        XCTAssertEqual(2, share.fileCount)
        XCTAssertTrue(share.hasFiles)
        XCTAssertTrue(ShareFolders.entries(in: root).isEmpty, "a pasta some logo depois da leitura")
    }

    func testOnlyTextIsAShareWithoutFiles() throws {
        let drop = try drop()
        XCTAssertTrue(drop.finish(text: "oi"))
        let share = try XCTUnwrap(ShareInbox.take(from: root))
        XCTAssertEqual("oi", share.text)
        XCTAssertFalse(share.hasFiles)
    }

    func testAnEmptyRequestIsNotDeliveredAndLeavesNothing() throws {
        let drop = try drop()
        XCTAssertFalse(drop.finish(text: nil))
        XCTAssertTrue(ShareFolders.entries(in: root).isEmpty)
        XCTAssertNil(ShareInbox.take(from: root))
    }

    func testATextOfOnlySpacesDeliversNothingAndLeavesNothing() throws {
        let drop = try drop()
        XCTAssertTrue(drop.finish(text: "   "))
        XCTAssertNil(ShareInbox.take(from: root))
        XCTAssertTrue(ShareFolders.entries(in: root).isEmpty)
    }

    func testTheFileIsCopiedWithItsNameTypeAndSize() throws {
        let drop = try drop()
        drop.add(file: try source(size: 5), name: "a.png", mimeType: "image/png")
        XCTAssertTrue(drop.finish(text: nil))
        let item = try XCTUnwrap(manifest(of: drop).items.first)
        XCTAssertEqual("0", item.file)
        XCTAssertEqual("a.png", item.name)
        XCTAssertEqual("image/png", item.mimeType)
        XCTAssertEqual(5, item.size)
        let entry = try XCTUnwrap(ShareFolders.entries(in: root).first)
        XCTAssertEqual(5, try Data(contentsOf: entry.folder.appendingPathComponent("0")).count)
    }

    func testTheFilesAreCreatedWithTheCompleteProtection() throws {
        let drop = try drop()
        drop.add(file: try source(), name: "a.png", mimeType: "image/png")
        XCTAssertTrue(drop.finish(text: nil))
        let entry = try XCTUnwrap(ShareFolders.entries(in: root).first)
        let attributes = try FileManager.default.attributesOfItem(atPath: entry.folder.appendingPathComponent("0").path)
        // O simulador não aplica a proteção de dados: ali o atributo pode vir vazio; onde ele existe, é a completa.
        if let protection = attributes[.protectionKey] as? FileProtectionType {
            XCTAssertEqual(FileProtectionType.complete, protection)
        }
    }

    // MARK: Limites

    func testAFileOverTheLimitIsNotCopiedButKeepsItsRealSize() throws {
        let drop = try drop()
        let big = ShareLimits.maxFileBytes + 1
        drop.add(file: try source(size: big), name: "filme.mov", mimeType: "video/quicktime")
        XCTAssertTrue(drop.finish(text: nil))
        let item = try XCTUnwrap(manifest(of: drop).items.first)
        XCTAssertNil(item.file)
        XCTAssertEqual(big, item.size)
        let entry = try XCTUnwrap(ShareFolders.entries(in: root).first)
        XCTAssertEqual(["manifest.json"], try FileManager.default.contentsOfDirectory(atPath: entry.folder.path))
    }

    func testTheFilesTogetherStayUnderTheLimitOfAMessage() throws {
        let drop = try drop()
        let first = ShareLimits.maxTotalBytes - 10 * 1024 * 1024
        drop.add(file: try source(named: "um.bin", size: first), name: "um.bin", mimeType: "application/octet-stream")
        drop.add(file: try source(named: "dois.bin", size: 20 * 1024 * 1024), name: "dois.bin", mimeType: "application/octet-stream")
        drop.add(file: try source(named: "tres.bin", size: 1024), name: "tres.bin", mimeType: "application/octet-stream")
        XCTAssertTrue(drop.finish(text: nil))
        let items = try manifest(of: drop).items
        XCTAssertEqual(["0", nil, "2"], items.map { $0.file })
        XCTAssertEqual(20 * 1024 * 1024, items[1].size)
    }

    func testMoreFilesThanAMessageTakesAreCountedButOnlyOneMoreIsKept() throws {
        let drop = try drop()
        let file = try source()
        for index in 0..<(ShareLimits.maxFiles + 2) {
            drop.add(file: file, name: "f\(index).bin", mimeType: "application/octet-stream")
        }
        XCTAssertTrue(drop.finish(text: nil))
        let saved = try manifest(of: drop)
        XCTAssertEqual(ShareLimits.maxFiles, saved.items.count)
        XCTAssertEqual(2, saved.omitted)
        XCTAssertEqual(ShareLimits.maxFiles + 2, Int(try XCTUnwrap(ShareInbox.take(from: root)).fileCount))
    }

    func testTheTextIsCutAtTheLimitOfTheApp() throws {
        let drop = try drop()
        XCTAssertTrue(drop.finish(text: String(repeating: "a", count: ShareLimits.maxTextCharacters + 50)))
        XCTAssertEqual(ShareLimits.maxTextCharacters, try manifest(of: drop).text?.count)
    }

    func testTheLimitsAreTheOnesOfTheAndroidRules() {
        XCTAssertEqual(Int(OutgoingRulesKt.MAX_ATTACHMENTS) + 1, ShareLimits.maxFiles)
        XCTAssertEqual(OutgoingRulesKt.MAX_ATTACHMENT_BYTES, ShareLimits.maxFileBytes)
        XCTAssertEqual(OutgoingRulesKt.MAX_ATTACHMENTS_TOTAL_BYTES, ShareLimits.maxTotalBytes)
        XCTAssertEqual(Int(IncomingShareKt.MAX_SHARED_TEXT), ShareLimits.maxTextCharacters)
    }

    // MARK: Qual pedido vale

    func testTheNewestRequestWinsAndTheOlderOnesAreDropped() throws {
        let now = Date()
        let older = try drop()
        XCTAssertTrue(older.finish(text: "antigo", now: now.addingTimeInterval(-30)))
        let newer = try drop()
        XCTAssertTrue(newer.finish(text: "novo", now: now.addingTimeInterval(-10)))

        XCTAssertEqual("novo", try XCTUnwrap(ShareInbox.take(from: root, now: now)).text)
        XCTAssertTrue(ShareFolders.entries(in: root).isEmpty)
    }

    func testTheRequestOfTheAddressIsPreferred() throws {
        let now = Date()
        let wanted = try drop()
        XCTAssertTrue(wanted.finish(text: "pedido", now: now.addingTimeInterval(-30)))
        let other = try drop()
        XCTAssertTrue(other.finish(text: "outro", now: now.addingTimeInterval(-10)))

        XCTAssertEqual("pedido", try XCTUnwrap(ShareInbox.take(from: root, wanted: wanted.id, now: now)).text)
        XCTAssertTrue(ShareFolders.entries(in: root).isEmpty)
    }

    func testAnAddressForARequestThatIsGoneFallsBackToTheNewest() throws {
        let drop = try drop()
        XCTAssertTrue(drop.finish(text: "ainda aqui"))
        XCTAssertEqual("ainda aqui", try XCTUnwrap(ShareInbox.take(from: root, wanted: UUID().uuidString)).text)
    }

    func testAStaleRequestIsNotDeliveredAndIsDeleted() throws {
        let now = Date()
        let drop = try drop()
        XCTAssertTrue(drop.finish(text: "velho", now: now.addingTimeInterval(-ShareLimits.lifetime - 5)))
        XCTAssertNil(ShareInbox.take(from: root, now: now))
        XCTAssertTrue(ShareFolders.entries(in: root).isEmpty)
    }

    func testARequestThatIsStillBeingFilledIsNotRead() throws {
        let drop = try drop()
        drop.add(file: try source(), name: "a.bin", mimeType: "application/octet-stream")
        XCTAssertNil(ShareInbox.take(from: root))
        XCTAssertEqual(1, ShareFolders.entries(in: root).count, "ainda recente: a extensão pode estar terminando")
    }

    func testAManifestFromAnotherVersionIsIgnored() throws {
        let drop = try drop()
        XCTAssertTrue(drop.finish(text: "oi"))
        let entry = try XCTUnwrap(ShareFolders.entries(in: root).first)
        let file = entry.folder.appendingPathComponent(ShareFolders.manifestName)
        var saved = try XCTUnwrap(try? JSONDecoder().decode(ShareManifest.self, from: Data(contentsOf: file)))
        saved.version = ShareManifest.currentVersion + 1
        try JSONEncoder().encode(saved).write(to: file)
        XCTAssertNil(ShareFolders.manifest(in: entry.folder))
        XCTAssertNil(ShareInbox.take(from: root))
    }

    func testAManifestThatPointsOutsideTheFolderReadsNothing() throws {
        let outside = root.appendingPathComponent("segredo.txt")
        try Data("segredo".utf8).write(to: outside)
        let drop = try drop()
        XCTAssertTrue(drop.finish(text: "oi"))
        let entry = try XCTUnwrap(ShareFolders.entries(in: root).first)
        var saved = try XCTUnwrap(entry.manifest)
        saved.items = [.init(file: "../../segredo.txt", name: "x.txt", mimeType: "text/plain", size: 7)]
        let file = entry.folder.appendingPathComponent(ShareFolders.manifestName)
        try JSONEncoder().encode(saved).write(to: file)

        // O caminho do manifesto não é um nome de arquivo da pasta: vira o lugar do arquivo, e nada fora dela é lido.
        let share = try XCTUnwrap(ShareInbox.take(from: root))
        XCTAssertEqual(1, share.fileCount)
        XCTAssertTrue(FileManager.default.fileExists(atPath: outside.path))
    }

    // MARK: Sobras

    func testLeftoversKeepARecentRequestAndDropTheStaleAndTheStrayOnes() throws {
        let now = Date()
        let recent = try drop()
        XCTAssertTrue(recent.finish(text: "recente", now: now.addingTimeInterval(-10)))
        let stale = try drop()
        XCTAssertTrue(stale.finish(text: "velho", now: now.addingTimeInterval(-ShareLimits.lifetime - 5)))
        let filling = try drop()
        let abandoned = try drop()
        let inbox = ShareFolders.inbox(in: root)
        let abandonedFolder = inbox.appendingPathComponent(abandoned.id)
        try FileManager.default.setAttributes([.creationDate: now.addingTimeInterval(-ShareLimits.lifetime - 60)], ofItemAtPath: abandonedFolder.path)
        let stray = inbox.appendingPathComponent("solto.txt")
        try Data("x".utf8).write(to: stray)

        ShareFolders.removeLeftovers(in: root, now: now)

        XCTAssertEqual(Set([recent.id, filling.id]), Set(ShareFolders.entries(in: root).map { $0.id }))
        XCTAssertFalse(FileManager.default.fileExists(atPath: stray.path))
    }

    func testRemovingEverythingTakesTheRecentRequestToo() throws {
        let drop = try drop()
        XCTAssertTrue(drop.finish(text: "oi"))
        ShareFolders.removeAll(in: root)
        XCTAssertTrue(ShareFolders.entries(in: root).isEmpty)
        XCTAssertFalse(FileManager.default.fileExists(atPath: ShareFolders.inbox(in: root).path))
    }

    func testDiscardingADropRemovesItsFolder() throws {
        let drop = try drop()
        drop.add(file: try source(), name: "a.bin", mimeType: "application/octet-stream")
        drop.discard()
        XCTAssertTrue(ShareFolders.entries(in: root).isEmpty)
    }

    // MARK: Endereço e grupo

    func testTheAddressCarriesOnlyAnUppercaseUUID() {
        let id = UUID()
        XCTAssertEqual(id.uuidString, ShareFolders.id(from: URL(string: "papo-share://\(id.uuidString.lowercased())")!))
        XCTAssertEqual(id.uuidString, ShareFolders.id(from: ShareFolders.url(for: id.uuidString)!))
        XCTAssertNil(ShareFolders.id(from: URL(string: "papo-share://../etc")!))
        XCTAssertNil(ShareFolders.id(from: URL(string: "papo-share://")!))
        XCTAssertNil(ShareFolders.id(from: URL(string: "https://\(id.uuidString)")!))
        XCTAssertTrue(ShareInbox.handles(URL(string: "papo-share://\(id.uuidString)")!))
        XCTAssertFalse(ShareInbox.handles(URL(string: "papo-share://nao-e-uuid")!))
    }

    func testTheGroupNameComesFromTheInstallerThenFromTheBundleIdentifier() {
        // O que o instalador gravou vem primeiro, e o nome derivado do identificador não repete o que já está na lista.
        let info: [String: Any] = ["ALTAppGroups": ["group.chat.papo.mobile.ABCDE"]]
        XCTAssertEqual(
            ["group.chat.papo.mobile.ABCDE"],
            AppGroup.candidates(info: info, bundleIdentifier: "chat.papo.mobile.ABCDE", isExtension: false)
        )
        // Sem ALTAppGroups: `group.` mais o identificador do app, e a extensão perde o último pedaço.
        XCTAssertEqual(["group.chat.papo.mobile"], AppGroup.candidates(info: [:], bundleIdentifier: "chat.papo.mobile", isExtension: false))
        XCTAssertEqual(["group.chat.papo.mobile"], AppGroup.candidates(info: [:], bundleIdentifier: "chat.papo.mobile.share", isExtension: true))
        XCTAssertEqual(
            ["group.a", "group.chat.papo.mobile"],
            AppGroup.candidates(info: ["ALTAppGroups": ["group.a"]], bundleIdentifier: "chat.papo.mobile.broadcast", isExtension: true)
        )
        XCTAssertEqual(["group.a"], AppGroup.candidates(info: ["ALTAppGroups": ["group.a"]], bundleIdentifier: nil, isExtension: false))
        XCTAssertTrue(AppGroup.candidates(info: [:], bundleIdentifier: nil, isExtension: false).isEmpty)
    }
}

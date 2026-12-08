import Foundation

/// A pasta de um pedido de compartilhamento, do lado de quem a escreve (a extensão): `share-inbox/<uuid>/` no App Group, com um
/// arquivo por item (nomeado por um número) e o manifesto por último. Tudo é criado com `NSFileProtectionComplete`: o arquivo não
/// abre com o aparelho bloqueado. O app o lê para a memória e apaga a pasta logo em seguida (`ShareInbox`).
///
/// Os arquivos são copiados em pedaços, sem passar inteiros pela memória: a extensão tem pouca (algumas dezenas de MB).
final class ShareDrop {
    let id: String
    private let folder: URL
    private var items: [ShareManifest.Item] = []
    private var copiedBytes: Int64 = 0
    private var omitted = 0

    /// Cria a pasta de um pedido novo dentro de [root] (o container do App Group); nil se não foi possível.
    init?(root: URL) {
        let inbox = ShareFolders.inbox(in: root)
        let id = UUID().uuidString
        let folder = inbox.appendingPathComponent(id, isDirectory: true)
        guard Self.makeDirectory(inbox), Self.makeDirectory(folder) else { return nil }
        self.id = id
        self.folder = folder
    }

    /// Quantos arquivos já estão no pedido.
    var fileCount: Int { items.count }

    /// Mais um arquivo é aceito: o pedido leva até [ShareLimits.maxFiles]; os outros só entram na contagem do resumo.
    var hasRoom: Bool { items.count < ShareLimits.maxFiles }

    /// Copia [source] (um arquivo que só existe enquanto a extensão o carrega) para o pedido. Um arquivo que passa dos limites de
    /// uma mensagem, sozinho ou somado aos anteriores, não é copiado: fica o lugar dele, com o tamanho de verdade.
    func add(file source: URL, name: String, mimeType: String) {
        guard hasRoom else {
            omitted += 1
            return
        }
        guard let size = Self.size(of: source) else {
            items.append(.init(file: nil, name: name, mimeType: mimeType, size: 0))
            return
        }
        let fits = size <= ShareLimits.maxFileBytes && copiedBytes + size <= ShareLimits.maxTotalBytes
        let stored = "\(items.count)"
        if fits, Self.copy(source, to: folder.appendingPathComponent(stored)) {
            copiedBytes += size
            items.append(.init(file: stored, name: name, mimeType: mimeType, size: size))
        } else {
            items.append(.init(file: nil, name: name, mimeType: mimeType, size: size))
        }
    }

    /// Um item que não pôde ser carregado: o lugar dele no pedido, para o resumo contar certo.
    func addMissing(name: String, mimeType: String) {
        guard hasRoom else {
            omitted += 1
            return
        }
        items.append(.init(file: nil, name: name, mimeType: mimeType, size: 0))
    }

    /// Escreve o manifesto, o que torna o pedido visível ao app. Falso se não há nada a entregar ou a escrita falhou; aí a pasta
    /// é apagada.
    @discardableResult
    func finish(text: String?, now: Date = Date()) -> Bool {
        let kept = text.map { String($0.prefix(ShareLimits.maxTextCharacters)) }?.nilIfEmpty
        let manifest = ShareManifest(
            version: ShareManifest.currentVersion,
            createdAt: now.timeIntervalSince1970,
            text: kept,
            items: items,
            omitted: omitted
        )
        guard !manifest.isEmpty, let data = try? JSONEncoder().encode(manifest) else {
            discard()
            return false
        }
        do {
            try data.write(to: folder.appendingPathComponent(ShareFolders.manifestName), options: [.atomic, .completeFileProtection])
            return true
        } catch {
            discard()
            return false
        }
    }

    /// Apaga a pasta: a extensão desistiu, ou nada pôde ser preparado.
    func discard() {
        ShareFolders.remove(folder)
    }

    // MARK: - Arquivos

    private static func makeDirectory(_ url: URL) -> Bool {
        do {
            try FileManager.default.createDirectory(
                at: url,
                withIntermediateDirectories: true,
                attributes: [.protectionKey: FileProtectionType.complete]
            )
            return true
        } catch {
            return false
        }
    }

    private static func size(of url: URL) -> Int64? {
        guard let bytes = (try? url.resourceValues(forKeys: [.fileSizeKey]))?.fileSize else { return nil }
        return Int64(bytes)
    }

    /// Copia em pedaços de 1 MiB, com o destino já criado na proteção completa. O `autoreleasepool` solta cada pedaço na hora:
    /// sem ele a cópia de um vídeo grande acumularia o arquivo todo na memória da extensão.
    private static func copy(_ source: URL, to target: URL) -> Bool {
        guard FileManager.default.createFile(atPath: target.path, contents: nil, attributes: [.protectionKey: FileProtectionType.complete]),
              let input = try? FileHandle(forReadingFrom: source),
              let output = try? FileHandle(forWritingTo: target) else { return false }
        defer {
            try? input.close()
            try? output.close()
        }
        do {
            var finished = false
            while !finished {
                try autoreleasepool {
                    let chunk = try input.read(upToCount: 1 << 20) ?? Data()
                    if chunk.isEmpty {
                        finished = true
                    } else {
                        try output.write(contentsOf: chunk)
                    }
                }
            }
            return true
        } catch {
            try? FileManager.default.removeItem(at: target)
            return false
        }
    }
}

private extension String {
    var nilIfEmpty: String? { isEmpty ? nil : self }
}

// MARK: - A pasta de pedidos, do lado de quem a lê e a limpa

extension ShareFolders {
    /// Uma pasta de pedido: [manifest] é nil enquanto a extensão ainda a preenche (ou foi interrompida).
    struct Entry {
        let id: String
        let folder: URL
        let manifest: ShareManifest?
    }

    /// Os pedidos em [root], cada um numa pasta de nome UUID.
    static func entries(in root: URL) -> [Entry] {
        contents(of: inbox(in: root)).compactMap { url in
            guard UUID(uuidString: url.lastPathComponent) != nil, isDirectory(url) else { return nil }
            return Entry(id: url.lastPathComponent.uppercased(), folder: url, manifest: manifest(in: url))
        }
    }

    /// O manifesto de uma pasta; nil se não existe, é grande demais ou não é da versão que o app entende.
    static func manifest(in folder: URL) -> ShareManifest? {
        let file = folder.appendingPathComponent(manifestName)
        guard let bytes = (try? file.resourceValues(forKeys: [.fileSizeKey]))?.fileSize, bytes <= ShareLimits.maxManifestBytes,
              let data = try? Data(contentsOf: file),
              let manifest = try? JSONDecoder().decode(ShareManifest.self, from: data),
              manifest.version == ShareManifest.currentVersion else { return nil }
        return manifest
    }

    /// O pedido ainda vale: pronto há menos de [ShareLimits.lifetime]. Um relógio que andou para trás também o invalida.
    static func isFresh(_ manifest: ShareManifest, now: Date = Date()) -> Bool {
        abs(now.timeIntervalSince1970 - manifest.createdAt) <= ShareLimits.lifetime
    }

    static func remove(_ url: URL) {
        try? FileManager.default.removeItem(at: url)
    }

    /// Apaga o que sobrou: pastas sem manifesto mais velhas que [ShareLimits.lifetime], pedidos prontos que passaram dela e o que
    /// não é uma pasta de pedido. Um pedido recente fica, porque o app pode estar abrindo por causa dele.
    static func removeLeftovers(in root: URL, now: Date = Date()) {
        for url in contents(of: inbox(in: root)) {
            if UUID(uuidString: url.lastPathComponent) != nil, isDirectory(url) {
                if let manifest = manifest(in: url) {
                    if !isFresh(manifest, now: now) { remove(url) }
                } else if !isRecentlyCreated(url, now: now) {
                    remove(url)
                }
            } else {
                remove(url)
            }
        }
    }

    /// Apaga tudo, sem poupar nada: os dados locais foram apagados.
    static func removeAll(in root: URL) {
        remove(inbox(in: root))
    }

    private static func contents(of directory: URL) -> [URL] {
        (try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)) ?? []
    }

    private static func isDirectory(_ url: URL) -> Bool {
        (try? url.resourceValues(forKeys: [.isDirectoryKey]))?.isDirectory ?? false
    }

    private static func isRecentlyCreated(_ url: URL, now: Date) -> Bool {
        guard let created = (try? FileManager.default.attributesOfItem(atPath: url.path))?[.creationDate] as? Date else { return false }
        return abs(now.timeIntervalSince(created)) <= ShareLimits.lifetime
    }
}

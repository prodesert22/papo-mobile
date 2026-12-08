import Foundation
import UniformTypeIdentifiers

/// Lê o que outro app compartilhou (`NSExtensionItem`) e o deixa na pasta de um pedido (`ShareDrop`). Roda dentro da extensão, que
/// tem pouca memória: os arquivos são copiados em pedaços, e nada daqui sabe de conta, servidor ou chave.
enum ShareCollector {
    /// Prepara o pedido e devolve o id dele; nil se o App Group não abre ou não havia nada que o Papo possa enviar.
    static func collect(_ items: [NSExtensionItem]) async -> String? {
        guard let root = AppGroup.containerURL, let drop = ShareDrop(root: root) else { return nil }
        var texts: [String] = []
        let providers = items.flatMap { $0.attachments ?? [] }.prefix(ShareLimits.maxProviders)
        for provider in providers {
            switch await load(provider, into: drop) {
            case let .text(text): texts.append(text)
            case .stored, .nothing: break
            }
        }
        // Alguns apps põem o texto no próprio item, sem anexo.
        if providers.isEmpty {
            texts += items.compactMap { $0.attributedContentText?.string }
        }
        let text = texts.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }.joined(separator: "\n")
        return drop.finish(text: text) ? drop.id : nil
    }

    private enum Loaded {
        case text(String)
        case stored
        case nothing
    }

    /// Um item do pedido: arquivo (cópia na pasta), link ou texto. Um item de arquivo que o sistema não entrega ocupa o lugar dele
    /// no pedido, para o resumo contar certo.
    private static func load(_ provider: NSItemProvider, into drop: ShareDrop) async -> Loaded {
        let types = provider.registeredTypeIdentifiers.compactMap { UTType($0) }
        if provider.hasItemConformingToTypeIdentifier(UTType.fileURL.identifier) {
            return await loadFileURL(provider, into: drop)
        }
        if let type = types.first(where: { isFile($0, among: types) }) {
            return await loadRepresentation(provider, type: type, into: drop)
        }
        if provider.hasItemConformingToTypeIdentifier(UTType.url.identifier) {
            let item = try? await provider.loadItem(forTypeIdentifier: UTType.url.identifier)
            if let url = item as? URL { return .text(url.absoluteString) }
            if let text = item as? String { return .text(text) }
            return .nothing
        }
        if provider.hasItemConformingToTypeIdentifier(UTType.plainText.identifier) {
            let item = try? await provider.loadItem(forTypeIdentifier: UTType.plainText.identifier)
            if let text = item as? String { return .text(text) }
            if let text = item as? NSAttributedString { return .text(text.string) }
            if let data = item as? Data, let text = String(data: data, encoding: .utf8) { return .text(text) }
        }
        return .nothing
    }

    /// Imagem, vídeo, áudio ou qualquer dado que não seja link nem texto; um link ou um texto vão pelos outros ramos.
    private static func isFile(_ type: UTType, among all: [UTType]) -> Bool {
        if type.conforms(to: .url) || type.conforms(to: .text) || type.conforms(to: .propertyList) { return false }
        if type.conforms(to: .image) || type.conforms(to: .movie) || type.conforms(to: .audio) { return true }
        // Um dado qualquer só é arquivo quando o item não é também um link ou um texto (o Safari manda a página assim).
        return type.conforms(to: .data) && !all.contains { $0.conforms(to: .url) || $0.conforms(to: .text) }
    }

    /// O arquivo que o provedor guarda em [type], copiado enquanto o sistema o mantém (ele some quando a chamada volta).
    private static func loadRepresentation(_ provider: NSItemProvider, type: UTType, into drop: ShareDrop) async -> Loaded {
        let mime = type.preferredMIMEType ?? "application/octet-stream"
        return await withCheckedContinuation { continuation in
            _ = provider.loadFileRepresentation(forTypeIdentifier: type.identifier) { url, _ in
                if let url {
                    drop.add(file: url, name: displayName(of: url, type: type, suggested: provider.suggestedName), mimeType: mime)
                    continuation.resume(returning: .stored)
                } else {
                    drop.addMissing(name: provider.suggestedName ?? "", mimeType: mime)
                    continuation.resume(returning: .stored)
                }
            }
        }
    }

    /// Um arquivo que o Files (ou outro app) entrega como endereço de arquivo: a extensão pode lê-lo enquanto roda.
    private static func loadFileURL(_ provider: NSItemProvider, into drop: ShareDrop) async -> Loaded {
        let item = try? await provider.loadItem(forTypeIdentifier: UTType.fileURL.identifier)
        let url = (item as? URL) ?? (item as? Data).flatMap { URL(dataRepresentation: $0, relativeTo: nil) }
        guard let url, url.isFileURL else {
            drop.addMissing(name: provider.suggestedName ?? "", mimeType: "application/octet-stream")
            return .stored
        }
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        let type = UTType(filenameExtension: url.pathExtension)
        drop.add(
            file: url,
            name: url.lastPathComponent,
            mimeType: type?.preferredMIMEType ?? "application/octet-stream"
        )
        return .stored
    }

    /// O nome do arquivo: o do arquivo temporário (o sistema o nomeia como o original), ou o nome sugerido com a extensão do tipo.
    private static func displayName(of url: URL, type: UTType, suggested: String?) -> String {
        if !url.pathExtension.isEmpty { return url.lastPathComponent }
        let base = (suggested?.isEmpty == false ? suggested : nil) ?? url.lastPathComponent
        guard let ext = type.preferredFilenameExtension, !base.lowercased().hasSuffix(".\(ext)") else { return base }
        return "\(base).\(ext)"
    }
}

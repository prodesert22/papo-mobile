import Foundation
import Shared
import UIKit

/// O lado do app do "Compartilhar com o Papo": lê o pedido que a extensão deixou no App Group (`share-inbox/<uuid>/`), o põe na
/// memória como um `IncomingShare` do código comum (o mesmo do Android, que o `ShareRequests` guarda até a pessoa escolher a
/// conversa e o compositor receber) e apaga a pasta logo em seguida. Nada fica no disco, e o envio sai pelo compositor, como
/// qualquer outro: não há caminho de rede novo aqui.
///
/// Sem App Group (o instalador o tirou) nada disto faz efeito, e o resto do app segue.
enum ShareInbox {
    private static let queue = DispatchQueue(label: "chat.papo.mobile.share-inbox", qos: .userInitiated)

    /// O endereço que a extensão abre, `papo-share://<uuid>`, é de um pedido de compartilhamento.
    static func handles(_ url: URL) -> Bool {
        ShareFolders.id(from: url) != nil
    }

    /// Pega o pedido que a extensão deixou e o entrega a `graph.shares`, onde a tela de destino o espera. [url] é o endereço que
    /// abriu o app (o pedido dele tem preferência); sem ele, e quando o app volta à frente, pega o mais novo que ainda vale, que
    /// cobre a extensão que não conseguiu abrir o app. A leitura roda fora da thread principal.
    static func receive(into graph: AppGraph, url: URL? = nil) {
        let wanted = url.flatMap(ShareFolders.id(from:))
        queue.async {
            guard let root = AppGroup.containerURL, let share = take(from: root, wanted: wanted) else { return }
            DispatchQueue.main.async { graph.shares.submit(share: share) }
        }
    }

    /// Apaga as sobras: ao abrir o app e ao bloquear. Um pedido recém-deixado fica (o app pode estar abrindo por causa dele; veja
    /// `ShareLimits.lifetime`).
    static func removeLeftovers() {
        queue.async {
            if let root = AppGroup.containerURL { ShareFolders.removeLeftovers(in: root) }
        }
    }

    /// Os dados locais foram apagados: some tudo, o pedido recente também, e o que esperava na memória.
    static func reset(graph: AppGraph) {
        ShareScreens.shared.discardAll(requests: graph.shares)
        removeAll()
    }

    /// Só a pasta, sem poupar nenhum pedido (o que esperava na memória é de `reset`).
    static func removeAll() {
        queue.async {
            if let root = AppGroup.containerURL { ShareFolders.removeAll(in: root) }
        }
    }

    /// Lê e apaga o pedido de [root]: o de [wanted], se ele ainda vale, ou o mais novo. Os pedidos mais velhos que ele já não têm
    /// para onde ir (só um espera destino, como no Android) e saem junto com as sobras. Nil se não há pedido pronto.
    static func take(from root: URL, wanted: String? = nil, now: Date = Date()) -> IncomingShare? {
        let ready = ShareFolders.entries(in: root)
            .compactMap { entry -> (entry: ShareFolders.Entry, manifest: ShareManifest)? in
                guard let manifest = entry.manifest, ShareFolders.isFresh(manifest, now: now) else { return nil }
                return (entry, manifest)
            }
            .sorted { $0.manifest.createdAt > $1.manifest.createdAt }
        let chosen = ready.first { $0.entry.id == wanted } ?? ready.first
        for other in ready where other.entry.id != chosen?.entry.id {
            ShareFolders.remove(other.entry.folder)
        }
        ShareFolders.removeLeftovers(in: root, now: now)
        guard let chosen else { return nil }
        let share = share(from: chosen.manifest, in: chosen.entry.folder)
        ShareFolders.remove(chosen.entry.folder)
        return share
    }

    private static func share(from manifest: ShareManifest, in folder: URL) -> IncomingShare? {
        let files = manifest.items.map { outgoing($0, in: folder) }
        return ShareScreens.shared.incoming(text: manifest.text, files: files, extra: Int32(clamping: manifest.omitted))
    }

    /// O arquivo na memória; um que a extensão não copiou, ou que não se lê, vira o lugar dele, com o tamanho de verdade.
    private static func outgoing(_ item: ShareManifest.Item, in folder: URL) -> OutgoingFile {
        let mime = item.mimeType.isEmpty ? "application/octet-stream" : item.mimeType
        guard let stored = item.file, isStoredName(stored),
              let data = try? Data(contentsOf: folder.appendingPathComponent(stored), options: .mappedIfSafe),
              Int64(data.count) <= ShareLimits.maxFileBytes else {
            return ShareScreens.shared.placeholder(name: item.name, mimeType: mime, size: item.size)
        }
        // A foto HEIC do iPhone vira JPEG, o formato que todos os clientes Papo mostram, como no compositor; ao ser redesenhada
        // ela também deixa para trás os metadados, a localização incluída.
        let lower = mime.lowercased()
        if lower == "image/heic" || lower == "image/heif", let image = UIImage(data: data), let jpeg = image.jpegData(compressionQuality: 0.9) {
            let base = (item.name as NSString).deletingPathExtension
            return ShareScreens.shared.file(data: jpeg, name: (base.isEmpty ? "foto" : base) + ".jpg", mimeType: "image/jpeg")
        }
        return ShareScreens.shared.file(data: data, name: item.name, mimeType: mime)
    }

    /// O nome de um arquivo da pasta é um número de até três algarismos (o que a extensão escreve): nada de caminho vindo do manifesto.
    private static func isStoredName(_ name: String) -> Bool {
        (1...3).contains(name.count) && name.allSatisfy { ("0"..."9").contains($0) }
    }
}

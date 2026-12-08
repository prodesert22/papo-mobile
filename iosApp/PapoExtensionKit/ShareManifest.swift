import Foundation

/// O que a extensão de compartilhamento deixa na pasta de cada pedido (`share-inbox/<uuid>/manifest.json`), ao lado dos arquivos.
/// Só o que a pessoa mandou compartilhar: texto, nomes e tipos. Nada de conta, servidor, cookie ou chave (AGENTS.md, regra 8): a
/// extensão nem consegue abrir os bancos cifrados do app.
///
/// O manifesto é escrito por último: uma pasta sem ele ainda está sendo preenchida (ou foi interrompida) e o app a ignora.
struct ShareManifest: Codable, Equatable {
    struct Item: Codable, Equatable {
        /// O arquivo dentro da pasta, um número (nunca um caminho: o nome de verdade vem de [name] e é só texto). Nil quando a
        /// extensão não o copiou: passaria dos limites de uma mensagem, ou não pôde ser lido. O app mostra o lugar dele, com o
        /// [size] de verdade, para o compositor recusá-lo com o aviso certo.
        var file: String?
        var name: String
        var mimeType: String
        var size: Int64
    }

    var version: Int
    /// Segundos desde 1970 de quando a extensão terminou de preencher a pasta.
    var createdAt: Double
    var text: String?
    var items: [Item]
    /// Quantos arquivos além dos listados a extensão deixou de olhar (passaram do limite por mensagem); só entram na contagem.
    var omitted: Int

    static let currentVersion = 1

    var isEmpty: Bool { (text?.isEmpty ?? true) && items.isEmpty && omitted == 0 }
}

/// Os limites do compartilhamento. Os de arquivo são os do Android (`chat/OutgoingRules.kt`: `MAX_ATTACHMENTS`, `MAX_ATTACHMENT_BYTES`
/// e `MAX_ATTACHMENTS_TOTAL_BYTES`), e o compositor confere de novo; um teste do app compara os dois. A extensão não liga o
/// framework Kotlin, por isso o número é repetido aqui.
enum ShareLimits {
    /// Os arquivos que a extensão copia: o limite de uma mensagem mais um, para o compositor avisar que nem todos entraram.
    static let maxFiles = 11
    /// Quantos itens do pedido a extensão olha (`MAX_URIS` do Android); o resto não entra nem na contagem.
    static let maxProviders = 100
    static let maxFileBytes: Int64 = 100 * 1024 * 1024
    static let maxTotalBytes: Int64 = 105 * 1024 * 1024
    /// O maior texto: `MAX_SHARED_TEXT` do Android, em caracteres.
    static let maxTextCharacters = 64 * 1024
    /// O maior manifesto que o app lê.
    static let maxManifestBytes = 1024 * 1024
    /// Até quando uma pasta vale: a extensão a deixa pronta e abre o app em segundos; passada esta idade ela é uma sobra, que o
    /// app apaga ao abrir, ao bloquear e ao apagar os dados locais. Uma pasta mais nova que isto não é sobra, porque o app
    /// pode estar abrindo justo por causa dela (o bloqueio automático e o endereço que a extensão abre chegam juntos).
    static let lifetime: TimeInterval = 5 * 60
}

/// Os nomes da pasta de pedidos e do endereço que a extensão abre.
enum ShareFolders {
    static let directoryName = "share-inbox"
    static let manifestName = "manifest.json"
    static let scheme = "papo-share"

    static func inbox(in root: URL) -> URL {
        root.appendingPathComponent(directoryName, isDirectory: true)
    }

    /// `papo-share://<id>`: o pedido que a extensão acabou de deixar.
    static func url(for id: String) -> URL? {
        URL(string: "\(scheme)://\(id)")
    }

    /// O id de um endereço `papo-share://<id>`; nil se não é um UUID (o que vem do endereço nunca é caminho).
    static func id(from url: URL) -> String? {
        guard url.scheme?.lowercased() == scheme, let host = url.host, UUID(uuidString: host) != nil else { return nil }
        return host.uppercased()
    }
}

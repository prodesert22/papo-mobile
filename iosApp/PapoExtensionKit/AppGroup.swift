import Foundation

/// O App Group que o app e as duas extensões (compartilhar e transmitir a tela) dividem: a única ponte entre os processos. Nada
/// de conta, cookie ou chave passa por ele (AGENTS.md, regra 8); só o que a pessoa mandou compartilhar, por pouco tempo, e o
/// socket dos quadros da tela (que nunca vão para o disco).
///
/// Este arquivo entra no app e nas duas extensões, e só usa o Foundation.
enum AppGroup {
    /// O container do grupo, ou nil se o sistema não o abre: o instalador (AltStore, SideStore ou outro) tirou o App Group ao
    /// assinar. Quem o usa trata o nil como "sem compartilhamento", e o resto do app segue.
    static var containerURL: URL? { resolved?.url }

    /// O nome do grupo que abriu, para os testes e o diagnóstico.
    static var identifier: String? { resolved?.identifier }

    private static let resolved: (identifier: String, url: URL)? = {
        for name in candidates(info: Bundle.main.infoDictionary ?? [:], bundleIdentifier: Bundle.main.bundleIdentifier, isExtension: Bundle.main.bundleURL.pathExtension == "appex") {
            if let url = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: name) {
                return (name, url)
            }
        }
        return nil
    }()

    /// Os nomes que valem a pena tentar, na ordem. O AltStore e o SideStore trocam o nome do grupo ao assinar com o Apple ID de
    /// quem instala e o gravam em `ALTAppGroups`, no Info.plist: é o primeiro. Se o instalador só trocou o identificador do app
    /// (o Sideloadly, por exemplo), `group.` mais o identificador do app, de que a extensão tira o último pedaço, é o seguinte.
    static func candidates(info: [String: Any], bundleIdentifier: String?, isExtension: Bool) -> [String] {
        var names = (info["ALTAppGroups"] as? [String]) ?? []
        if let bundleIdentifier {
            var parts = bundleIdentifier.split(separator: ".").map(String.init)
            if isExtension, parts.count > 1 { parts.removeLast() }
            let derived = "group." + parts.joined(separator: ".")
            if !names.contains(derived) { names.append(derived) }
        }
        return names
    }
}

import Foundation
import Shared
import SwiftUI

/// As licenças de terceiros: as bibliotecas que o build listou (o JSON do AboutLibraries que o `:shared:exportLibraryDefinitions`
/// gera e o build copia para o pacote) e os recursos que vêm com o código compartilhado, como na tela do Android.
struct LicensesView: View {
    @State private var catalog: LicenseCatalog?
    @State private var failed = false

    var body: some View {
        List {
            Section(L("licenses_resources")) {
                resource(L("licenses_resource_font"), L("licenses_resource_font_license"))
                resource(L("licenses_resource_emoji"), L("licenses_resource_emoji_license"))
                resource(L("licenses_resource_unicode"), L("licenses_resource_unicode_license"))
            }
            Section(L("licenses_libraries")) {
                if let catalog {
                    ForEach(catalog.libraries) { library in
                        NavigationLink {
                            LicenseText(library: library, catalog: catalog)
                        } label: {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(library.name)
                                Text(L("licenses_version_and_licenses", library.version, catalog.names(of: library)))
                                    .font(.caption)
                                    .foregroundStyle(Brand.muted)
                            }
                        }
                    }
                } else if failed {
                    Text(L("licenses_unavailable")).foregroundStyle(Brand.muted)
                } else {
                    ProgressView()
                }
            }
        }
        .navigationTitle(L("licenses_title"))
        .navigationBarTitleDisplayMode(.inline)
        .task {
            catalog = LicenseCatalog.bundled()
            failed = catalog == nil
        }
    }

    private func resource(_ name: String, _ license: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(name)
            Text(license).font(.caption).foregroundStyle(Brand.muted)
        }
    }
}

private struct LicenseText: View {
    let library: LicenseCatalog.Library
    let catalog: LicenseCatalog

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                if let website = library.website.flatMap(URL.init(string:)), MessageLinks.allowed(website) {
                    Link(L("licenses_open_page"), destination: website)
                }
                ForEach(library.licenses, id: \.self) { id in
                    let license = catalog.licenses[id]
                    Text(license?.name ?? id).font(.headline)
                    Text(license?.content ?? L("licenses_text_missing"))
                        .font(.system(.footnote, design: .monospaced))
                        .textSelection(.enabled)
                }
                if library.licenses.isEmpty {
                    Text(L("licenses_unknown")).foregroundStyle(Brand.muted)
                }
            }
            .padding()
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .navigationTitle(library.name)
        .navigationBarTitleDisplayMode(.inline)
    }
}

/// O JSON do AboutLibraries, lido só com o que a tela mostra. Nada dele é interpretado como marcação (regra 6).
struct LicenseCatalog {
    struct Library: Identifiable {
        let id: String
        let name: String
        let version: String
        let website: String?
        let licenses: [String]
    }

    struct License {
        let name: String
        let content: String?
    }

    let libraries: [Library]
    let licenses: [String: License]

    func names(of library: Library) -> String {
        let names = library.licenses.map { licenses[$0]?.name ?? $0 }
        return names.isEmpty ? L("licenses_unknown") : names.joined(separator: ", ")
    }

    /// O JSON que o build pôs no pacote do app; nil se ele não estiver lá ou não se ler.
    static func bundled() -> LicenseCatalog? {
        guard let url = Bundle.main.url(forResource: "aboutlibraries", withExtension: "json"),
              let data = try? Data(contentsOf: url) else { return nil }
        return parse(data)
    }

    static func parse(_ data: Data) -> LicenseCatalog? {
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let rawLibraries = root["libraries"] as? [[String: Any]] else { return nil }
        let rawLicenses = root["licenses"] as? [String: [String: Any]] ?? [:]
        let libraries = rawLibraries.compactMap { item -> Library? in
            guard let id = item["uniqueId"] as? String else { return nil }
            return Library(
                id: id,
                name: (item["name"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? id,
                version: item["artifactVersion"] as? String ?? "",
                website: item["website"] as? String,
                licenses: item["licenses"] as? [String] ?? []
            )
        }
        .sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
        let licenses = rawLicenses.mapValues { License(name: $0["name"] as? String ?? "", content: $0["content"] as? String) }
        return LicenseCatalog(libraries: libraries, licenses: licenses)
    }
}

/// O texto da licença do app (a GNU AGPL v3.0, o arquivo `LICENSE` da raiz do repositório, que o build põe no pacote como
/// `LICENSE.txt`), rolável e selecionável, como a folha "Ler a licença" do Android. O texto é lido ao abrir e só existe enquanto a
/// tela está aberta.
struct LicenseTextView: View {
    @State private var text: String?
    @State private var failed = false

    var body: some View {
        ScrollView {
            Group {
                if let text {
                    Text(verbatim: text).font(.footnote).textSelection(.enabled)
                } else if failed {
                    Text(L("about_license_failed")).foregroundStyle(Brand.error)
                } else {
                    ProgressView().frame(maxWidth: .infinity)
                }
            }
            .padding()
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .navigationTitle(L("about_license_title"))
        .navigationBarTitleDisplayMode(.inline)
        .task {
            // Cada parágrafo numa linha só, para a tela estreita refluir (o `readableLicense` do Android).
            if let loaded = Self.bundled() {
                text = AboutInfoKt.readableLicense(license: loaded)
            } else {
                failed = true
            }
        }
    }

    /// O `LICENSE.txt` do pacote do app; nil se não está lá ou não se lê.
    static func bundled() -> String? {
        guard let url = Bundle.main.url(forResource: "LICENSE", withExtension: "txt"),
              let data = try? Data(contentsOf: url) else { return nil }
        return String(data: data, encoding: .utf8)
    }
}

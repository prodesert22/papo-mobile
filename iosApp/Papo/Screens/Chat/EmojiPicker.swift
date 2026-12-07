import Shared
import SwiftUI

/// O emoji escolhido: um Unicode ou um do servidor (que vai no texto como `:nome:` e na reação pelo id).
enum EmojiChoice {
    case unicode(String)
    case server(id: String, name: String)
}

/// O seletor de emoji, para o compositor e para as reações: busca, os emojis do servidor e os grupos do catálogo Unicode
/// que o app traz (o mesmo do Android).
struct EmojiPicker: View {
    let emojiNames: [String: String]
    @ObservedObject var emojis: EmojiImages
    let onPick: (EmojiChoice) -> Void
    let onClose: () -> Void

    @State private var catalog: UnicodeEmojiCatalog?
    @State private var query = ""

    private static let groupTitles = [
        "emoji_group_smileys", "emoji_group_people", "emoji_group_animals", "emoji_group_food", "emoji_group_travel",
        "emoji_group_activities", "emoji_group_objects", "emoji_group_symbols", "emoji_group_flags",
    ]
    private let columns = [GridItem(.adaptive(minimum: 40), spacing: 4)]

    var body: some View {
        NavigationStack {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 12, pinnedViews: [.sectionHeaders]) {
                    let server = serverEmojis
                    if !server.isEmpty {
                        section(query.isEmpty ? L("emoji_section_server") : L("emoji_section_results_server")) {
                            ForEach(server) { emoji in
                                Button { onPick(.server(id: emoji.id, name: emoji.name)) } label: {
                                    serverCell(emoji)
                                }
                                .accessibilityLabel(":\(emoji.name):")
                            }
                        }
                    }
                    if let catalog {
                        if query.isEmpty {
                            ForEach(Array(catalog.groups.enumerated()), id: \.offset) { index, group in
                                if !group.isEmpty {
                                    section(L(Self.groupTitles[min(index, Self.groupTitles.count - 1)])) {
                                        unicodeCells(group)
                                    }
                                }
                            }
                        } else {
                            let found = catalog.search(query: query, limit: 200)
                            if found.isEmpty && server.isEmpty {
                                Text(L("emoji_none")).foregroundStyle(Brand.muted).padding()
                            } else if !found.isEmpty {
                                section(L("emoji_section_results")) { unicodeCells(found) }
                            }
                        }
                    } else {
                        ProgressView().frame(maxWidth: .infinity).padding()
                    }
                }
                .padding(.horizontal, 12)
            }
            .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: L("emoji_search"))
            .navigationTitle(L("chat_emoji"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("action_close"), action: onClose) }
            }
        }
        .presentationDetents([.medium, .large])
        .task {
            if catalog == nil { catalog = try? await IosEmoji.shared.catalog() }
        }
    }

    private var serverEmojis: [ServerEmojiItem] {
        let all = emojiNames.map { ServerEmojiItem(id: $0.value, name: $0.key) }.sorted { $0.name < $1.name }
        let trimmed = query.trimmingCharacters(in: .whitespaces).lowercased()
        return trimmed.isEmpty ? all : all.filter { $0.name.lowercased().contains(trimmed) }
    }

    private func section<Content: View>(_ title: String, @ViewBuilder content: () -> Content) -> some View {
        Section {
            LazyVGrid(columns: columns, spacing: 4, content: content)
        } header: {
            Text(title)
                .font(.footnote.weight(.semibold))
                .foregroundStyle(Brand.muted)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.vertical, 4)
                .background(.bar)
        }
    }

    @ViewBuilder
    private func unicodeCells(_ list: [UnicodeEmoji]) -> some View {
        ForEach(list, id: \.char_) { emoji in
            Button { onPick(.unicode(emoji.char_)) } label: {
                Text(emoji.char_).font(.system(size: 30)).frame(width: 40, height: 40)
            }
            .accessibilityLabel(emoji.name)
        }
    }

    @ViewBuilder
    private func serverCell(_ emoji: ServerEmojiItem) -> some View {
        if let image = emojis.image(emoji.id) {
            Image(uiImage: image).resizable().scaledToFit().frame(width: 32, height: 32).frame(width: 40, height: 40)
        } else {
            Text(":\(emoji.name):").font(.caption2).lineLimit(1).frame(width: 40, height: 40)
        }
    }
}

/// Um emoji do servidor no seletor.
private struct ServerEmojiItem: Identifiable {
    let id: String
    let name: String
}

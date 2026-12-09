import Combine
import Shared
import SwiftUI

/// O emoji escolhido: um Unicode ou um do servidor (que vai no texto como `:nome:` e na reação pelo id).
enum EmojiChoice {
    case unicode(String)
    case server(id: String, name: String)

    /// O mesmo emoji como o código comum o guarda (reações, recentes, o emoji do toque duplo de uma conta).
    var ref: EmojiRef {
        switch self {
        case let .unicode(char): return EmojiRefUnicode(char: char)
        case let .server(id, _): return EmojiRefCustom(id: id)
        }
    }
}

/// O seletor de emoji do app, o mesmo do Android (`EmojiPickerContent`): busca, os favoritos, os usados recentemente, os emojis
/// do servidor, os grupos do catálogo Unicode e, no fim, os ocultos. Segurar um emoji mostra o nome dele e deixa favoritá-lo ou
/// ocultá-lo. Favoritos, ocultos e recentes são da conta e ficam no banco cifrado dela (regra 8).
///
/// Sem [session] (a escolha do app inteiro, que vale para todos os servidores) só há os emojis Unicode e, se há, os do servidor
/// que [emojiNames] (nome para id) traz: sem recentes, favoritos nem ocultos e sem o menu de segurar.
struct EmojiPicker: View {
    let images: EmojiImages?
    let onPick: (EmojiChoice) -> Void
    let onClose: () -> Void

    @StateObject private var model: EmojiPickerState
    @State private var query = ""

    private static let top = "emoji-picker-top"
    private let columns = [GridItem(.adaptive(minimum: 40), spacing: 4)]

    init(
        session: AccountSession? = nil,
        emojiNames: [String: String],
        emojis: EmojiImages?,
        onPick: @escaping (EmojiChoice) -> Void,
        onClose: @escaping () -> Void
    ) {
        images = emojis
        self.onPick = onPick
        self.onClose = onClose
        _model = StateObject(wrappedValue: EmojiPickerState(session: session, names: emojiNames))
    }

    var body: some View {
        NavigationStack {
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 12, pinnedViews: [.sectionHeaders]) {
                        Color.clear.frame(height: 0).id(Self.top)
                        if model.serverFailed.value && model.source.canMark { failedBanner }
                        if let blocks = model.blocks {
                            if blocks.isEmpty {
                                Text(L("emoji_none")).foregroundStyle(Brand.muted).padding()
                            }
                            ForEach(blocks) { block in
                                Section {
                                    LazyVGrid(columns: columns, spacing: 4) {
                                        ForEach(block.cells) { item in cellView(item.cell) }
                                    }
                                } header: {
                                    Text(Self.title(block.section))
                                        .font(.footnote.weight(.semibold))
                                        .foregroundStyle(Brand.muted)
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                        .padding(.vertical, 4)
                                        .background(.bar)
                                }
                            }
                        } else {
                            ProgressView().frame(maxWidth: .infinity).padding()
                        }
                    }
                    .padding(.horizontal, 12)
                }
                .onChange(of: query) { _, _ in proxy.scrollTo(Self.top, anchor: .top) }
            }
            .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: L("emoji_search"))
            .onChange(of: query) { _, text in model.source.search(text: text) }
            .navigationTitle(L("chat_emoji"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("action_close"), action: onClose) }
            }
        }
        .presentationDetents([.medium, .large])
    }

    /// A leitura dos emojis do servidor falhou: o aviso e o botão para tentar de novo, como no Android.
    private var failedBanner: some View {
        HStack {
            Text(L("emoji_server_failed")).font(.footnote).foregroundStyle(Brand.muted)
            Spacer()
            Button(L("action_retry")) { model.source.retryServer() }.font(.footnote)
        }
    }

    // MARK: - Células

    @ViewBuilder
    private func cellView(_ cell: PickerCell) -> some View {
        switch cell {
        case let unicode as PickerCellUnicode:
            unicodeButton(unicode)
        case let server as PickerCellServer:
            serverButton(server)
        default:
            // O lugar reservado enquanto a primeira leitura dos emojis do servidor não termina.
            Circle().fill(Brand.surfaceVariant).frame(width: 24, height: 24).frame(width: 40, height: 40)
        }
    }

    private func unicodeButton(_ cell: PickerCellUnicode) -> some View {
        Button { pick(cell, .unicode(cell.emoji.char_)) } label: {
            Text(cell.emoji.char_)
                .font(.system(size: 30))
                .frame(width: 40, height: 40)
                .opacity(Self.dimmed(hidden: cell.hidden, section: cell.section) ? 0.4 : 1)
                .overlay(alignment: .topTrailing) { star(cell.favorite) }
        }
        .accessibilityLabel(cell.emoji.name)
        .accessibilityValue(cell.favorite ? L("emoji_favorite_state") : "")
        .modifier(emojiMenu(cell, favorite: cell.favorite, hidden: cell.hidden))
    }

    private func serverButton(_ cell: PickerCellServer) -> some View {
        let emoji = cell.emoji
        return Button { pick(cell, .server(id: emoji.id, name: emoji.name)) } label: {
            ServerEmojiCell(images: images, emoji: emoji)
                .frame(width: 40, height: 40)
                .opacity(Self.dimmed(hidden: cell.hidden, section: cell.section) ? 0.4 : 1)
                .overlay(alignment: .topTrailing) { star(cell.favorite) }
        }
        .accessibilityLabel(":\(emoji.name):")
        .accessibilityValue(cell.favorite ? L("emoji_favorite_state") : "")
        .modifier(emojiMenu(cell, favorite: cell.favorite, hidden: cell.hidden))
    }

    /// O menu de segurar: o nome do emoji como se digita no campo e favoritar ou ocultar. Sem conta não há onde guardar as marcas.
    private func emojiMenu(_ cell: PickerCell, favorite: Bool, hidden: Bool) -> EmojiMarkMenu {
        EmojiMarkMenu(
            enabled: model.source.canMark,
            title: EmojiPickers.shared.title(cell: cell),
            favorite: favorite,
            hidden: hidden,
            onFavorite: { model.source.favorite(cell: cell, on: !favorite) },
            onHidden: { model.source.hidden(cell: cell, on: !hidden) }
        )
    }

    /// Um emoji oculto que a busca achou aparece apagado, fora da seção dos ocultos.
    private static func dimmed(hidden: Bool, section: PickerSection) -> Bool {
        hidden && section != PickerSection.hidden
    }

    @ViewBuilder
    private func star(_ on: Bool) -> some View {
        if on {
            // Amarela nos dois temas, no canto da célula, como no Android.
            Image(systemName: "star.fill")
                .font(.system(size: 10))
                .foregroundStyle(Color(red: 1, green: 0.757, blue: 0.027))
                .padding(2)
                .accessibilityHidden(true)
        }
    }

    private func pick(_ cell: PickerCell, _ choice: EmojiChoice) {
        model.source.used(cell: cell)
        onPick(choice)
    }

    private static func title(_ section: PickerSection) -> String {
        switch section {
        case PickerSection.favorites: return L("emoji_section_favorites")
        case PickerSection.recent: return L("emoji_section_recent")
        case PickerSection.server: return L("emoji_section_server")
        case PickerSection.serverresults: return L("emoji_section_results_server")
        case PickerSection.unicoderesults: return L("emoji_section_results")
        case PickerSection.smileys: return L("emoji_group_smileys")
        case PickerSection.people: return L("emoji_group_people")
        case PickerSection.animals: return L("emoji_group_animals")
        case PickerSection.food: return L("emoji_group_food")
        case PickerSection.travel: return L("emoji_group_travel")
        case PickerSection.activities: return L("emoji_group_activities")
        case PickerSection.objects: return L("emoji_group_objects")
        case PickerSection.symbols: return L("emoji_group_symbols")
        case PickerSection.flags: return L("emoji_group_flags")
        default: return L("emoji_section_hidden")
        }
    }
}

/// O menu de segurar de um emoji do seletor: o nome em cima, favoritar ou desfavoritar, ocultar ou mostrar.
private struct EmojiMarkMenu: ViewModifier {
    let enabled: Bool
    let title: String
    let favorite: Bool
    let hidden: Bool
    let onFavorite: () -> Void
    let onHidden: () -> Void

    func body(content: Content) -> some View {
        if enabled {
            content.contextMenu {
                Section(title) {
                    Button(action: onFavorite) {
                        Label(
                            favorite ? L("emoji_favorite_remove") : L("emoji_favorite_add"),
                            systemImage: favorite ? "star.slash" : "star"
                        )
                    }
                    Button(action: onHidden) {
                        Label(hidden ? L("emoji_unhide") : L("emoji_hide"), systemImage: hidden ? "eye" : "eye.slash")
                    }
                }
            }
        } else {
            content
        }
    }
}

/// O emoji do servidor na célula: a imagem quando já carregou, senão o `:nome:`.
private struct ServerEmojiCell: View {
    let images: EmojiImages?
    let emoji: ServerEmoji

    var body: some View {
        if let images {
            Loaded(images: images, emoji: emoji)
        } else {
            Text(":\(emoji.name):").font(.caption2).lineLimit(1)
        }
    }

    /// Observa as imagens: a célula se refaz quando uma chega.
    private struct Loaded: View {
        @ObservedObject var images: EmojiImages
        let emoji: ServerEmoji

        var body: some View {
            if let image = images.image(emoji.id) {
                Image(uiImage: image).resizable().scaledToFit().frame(width: 32, height: 32)
            } else {
                Text(":\(emoji.name):").font(.caption2).lineLimit(1)
            }
        }
    }
}

/// Um grupo do seletor: o cabeçalho e as células até o próximo.
struct EmojiBlock: Identifiable {
    let id: String
    let section: PickerSection
    var cells: [EmojiCellItem]
}

/// Uma célula do seletor (que não é cabeçalho), com a chave única que o código comum dá a ela.
struct EmojiCellItem: Identifiable {
    let id: String
    let cell: PickerCell
}

/// O conteúdo do seletor, vindo do código comum (`EmojiPickerSource`): as células já montadas fora da thread da tela, agrupadas
/// por seção. A tela é dona do estado e o fecha ao sair (regra 7).
@MainActor
final class EmojiPickerState: ObservableObject {
    let source: EmojiPickerSource
    let cells: FlowValue<[PickerCell]?>
    let serverFailed: FlowValue<Bool>
    @Published private(set) var blocks: [EmojiBlock]?
    private var watching: [AnyCancellable] = []

    init(session: AccountSession?, names: [String: String]) {
        let opened: EmojiPickerSource
        if let session {
            opened = EmojiPickers.shared.open(session: session)
        } else {
            opened = EmojiPickers.shared.openWithoutAccount(names: names)
        }
        source = opened
        cells = FlowValue(opened.cells) { (value: Any?) -> [PickerCell]? in
            (value as? [Any])?.compactMap { $0 as? PickerCell }
        }
        serverFailed = FlowValue(opened.serverFailed, Kt.bool)
        blocks = nil
        watching = [
            cells.$value.sink { [weak self] list in self?.blocks = list.map { EmojiPickerState.group($0) } },
            serverFailed.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() },
        ]
    }

    deinit {
        source.close()
    }

    /// As células em seções: cada cabeçalho abre uma, e as que vêm antes do primeiro cabeçalho (não há) ficariam de fora.
    nonisolated static func group(_ cells: [PickerCell]) -> [EmojiBlock] {
        var blocks: [EmojiBlock] = []
        for cell in cells {
            if let header = cell as? PickerCellHeader {
                blocks.append(EmojiBlock(id: header.key, section: header.section, cells: []))
            } else if !blocks.isEmpty {
                blocks[blocks.count - 1].cells.append(EmojiCellItem(id: cell.key, cell: cell))
            }
        }
        return blocks
    }
}

/// O seletor de emoji para quem só precisa de uma escolha (o emoji do toque duplo de um servidor, por exemplo): devolve um
/// emoji Unicode ou um do servidor ([EmojiChoice]) para a conta de [session]. Com [session] nulo (a escolha do app inteiro,
/// que vale para todos os servidores) só há os emojis Unicode. A escolha entra nos recentes da conta antes de chegar a [onPick].
/// Mostre-o numa folha: `.sheet(isPresented:) { EmojiChooser(session: session, onPick: …, onClose: …) }`.
struct EmojiChooser: View {
    let session: AccountSession?
    let onPick: (EmojiChoice) -> Void
    let onClose: () -> Void

    var body: some View {
        if let session {
            AccountEmojiChooser(session: session, onPick: onPick, onClose: onClose)
        } else {
            EmojiPicker(emojiNames: [:], emojis: nil, onPick: onPick, onClose: onClose)
        }
    }
}

private struct AccountEmojiChooser: View {
    let session: AccountSession
    let onPick: (EmojiChoice) -> Void
    let onClose: () -> Void
    @StateObject private var images: EmojiImages

    init(session: AccountSession, onPick: @escaping (EmojiChoice) -> Void, onClose: @escaping () -> Void) {
        self.session = session
        self.onPick = onPick
        self.onClose = onClose
        _images = StateObject(wrappedValue: EmojiImages(session: session))
    }

    var body: some View {
        EmojiPicker(session: session, emojiNames: [:], emojis: images, onPick: onPick, onClose: onClose)
    }
}

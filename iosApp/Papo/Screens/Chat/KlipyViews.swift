import Combine
import Shared
import SwiftUI

/// O seletor do botão de emoji: a aba de emojis e, com uma chave da KLIPY, as de GIFs e figurinhas, como a gaveta do
/// Android. Um GIF ou uma figurinha sai sozinho como o link da KLIPY, que o servidor transforma no cartão do GIF.
struct ExpressionPicker: View {
    /// A conta: com ela o seletor traz os favoritos, os ocultos e os usados recentemente dela.
    var session: AccountSession?
    let emojiNames: [String: String]
    @ObservedObject var emojis: EmojiImages
    let canSendLinks: Bool
    let onEmoji: (EmojiChoice) -> Void
    let onLink: (String) -> Void
    let onClose: () -> Void

    @Environment(\.appGraph) private var graph
    @State private var tab = 0

    var body: some View {
        let klipy = canSendLinks && graph.map { Klipy.shared.enabled(graph: $0) } == true
        VStack(spacing: 0) {
            if klipy {
                Picker(L("gif_tab_emoji"), selection: $tab) {
                    Text(L("gif_tab_emoji")).tag(0)
                    Text(L("gif_tab_gifs")).tag(1)
                    Text(L("gif_tab_stickers")).tag(2)
                }
                .pickerStyle(.segmented)
                .padding([.horizontal, .top])
                .accessibilityIdentifier("picker.tabs")
            }
            if tab == 0 || !klipy {
                EmojiPicker(session: session, emojiNames: emojiNames, emojis: emojis, onPick: onEmoji, onClose: onClose)
            } else if let graph {
                KlipyGrid(graph: graph, kind: tab == 1 ? KlipyKind.gifs : KlipyKind.stickers, onPick: onLink, onClose: onClose)
                    .id(tab)
            }
        }
    }
}

/// A grade de uma aba da KLIPY: busca (em branco, os em alta), páginas ao rolar e prévias só na memória.
private struct KlipyGrid: View {
    let kind: KlipyKind
    let onPick: (String) -> Void
    let onClose: () -> Void
    @StateObject private var model: KlipyModel
    @State private var query = ""

    init(graph: AppGraph, kind: KlipyKind, onPick: @escaping (String) -> Void, onClose: @escaping () -> Void) {
        self.kind = kind
        self.onPick = onPick
        self.onClose = onClose
        _model = StateObject(wrappedValue: KlipyModel(graph: graph, kind: kind))
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                switch model.state.value {
                case let ready as KlipyFeedStateReady:
                    if ready.items.isEmpty {
                        Text(L("gif_none")).foregroundStyle(Brand.muted).padding(32)
                    }
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 110), spacing: 6)], spacing: 6) {
                        ForEach(Array(ready.items.enumerated()), id: \.element.slug) { index, item in
                            KlipyCell(model: model, item: item)
                                .onTapGesture {
                                    model.tab.shared(item: item)
                                    onPick(item.link)
                                }
                                .onAppear {
                                    if index >= ready.items.count - 6 && ready.hasNext && !ready.loadingMore && !ready.moreFailed {
                                        model.tab.more()
                                    }
                                }
                        }
                    }
                    .padding(6)
                    if ready.loadingMore { ProgressView().padding() }
                    if ready.moreFailed {
                        Button(L("action_retry")) { model.tab.retry() }.padding()
                    }
                case is KlipyFeedStateFailed:
                    VStack(spacing: 8) {
                        Text(L("gif_failed")).foregroundStyle(Brand.muted)
                        Button(L("action_retry")) { model.tab.retry() }
                    }
                    .padding(32)
                default:
                    ProgressView().padding(32)
                }
                Text(L("gif_powered_by")).font(.caption2).foregroundStyle(Brand.muted).padding(.bottom)
            }
            .searchable(text: $query, prompt: kind == KlipyKind.gifs ? L("gif_search") : L("sticker_search"))
            .onChange(of: query) { _, text in model.tab.search(text: text) }
            .onAppear { model.tab.search(text: query) }
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("action_close"), action: onClose) }
            }
        }
    }
}

private struct KlipyCell: View {
    @ObservedObject var model: KlipyModel
    let item: KlipyItem
    @State private var image: UIImage?

    var body: some View {
        let ratio = item.height > 0 ? CGFloat(item.width) / CGFloat(item.height) : 1
        ZStack {
            RoundedRectangle(cornerRadius: 6).fill(Brand.surfaceVariant)
            if let image {
                AnimatedImageView(image: image)
            }
        }
        .aspectRatio(max(0.5, min(ratio, 2)), contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: 6))
        .accessibilityLabel(L("gif_send", item.title))
        .accessibilityAddTraits(.isButton)
        .task(id: item.slug) {
            if let data = try? await model.tab.preview(item: item) {
                image = AnimatedImages.decode(data, maxPixelSize: 240)
            }
        }
    }
}

@MainActor
final class KlipyModel: ObservableObject {
    let tab: KlipyTab
    let state: FlowValue<KlipyFeedState?>
    private var watching: AnyCancellable?

    init(graph: AppGraph, kind: KlipyKind) {
        tab = KlipyTab(graph: graph, kind: kind)
        state = FlowValue(tab.state) { $0 as? KlipyFeedState }
        watching = state.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() }
    }

    deinit {
        tab.close()
    }
}

/// A chave própria da KLIPY: conferida com a KLIPY antes de ir para o registro cifrado, e nunca mostrada de novo.
struct KlipyKeyView: View {
    let graph: AppGraph
    let app: AppSession
    @StateObject private var own: FlowValue<Bool>
    @State private var key = ""
    @State private var busy = false
    @State private var message: String?
    @State private var failed = false

    init(graph: AppGraph, app: AppSession) {
        self.graph = graph
        self.app = app
        if let flow = Klipy.shared.ownKey(app: app) {
            _own = StateObject(wrappedValue: FlowValue(flow, Kt.bool))
        } else {
            _own = StateObject(wrappedValue: FlowValue(Klipy.shared.available(graph: graph)) { _ in false })
        }
    }

    var body: some View {
        Form {
            Section {
                Text(L("klipy_key_body")).font(.footnote)
                Text(summary).font(.footnote.weight(.semibold))
            }
            Section {
                SecureField(own.value ? L("klipy_key_replace") : L("klipy_key_field"), text: $key)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                Button(L("klipy_key_save")) { Task { await save() } }
                    .disabled(busy || key.trimmingCharacters(in: .whitespaces).isEmpty)
                if own.value {
                    Button(L("klipy_key_remove"), role: .destructive) { Task { await remove() } }
                        .disabled(busy)
                }
            }
            if let message {
                Text(message).font(.footnote).foregroundStyle(failed ? Brand.error : Brand.muted)
            }
        }
        .navigationTitle(L("settings_gifs"))
    }

    private var summary: String {
        if own.value { return L("klipy_summary_own") }
        return Klipy.shared.hasBuildKey(graph: graph) ? L("klipy_summary_app") : L("klipy_summary_off")
    }

    private func save() async {
        busy = true
        defer { busy = false }
        let result = (try? await Klipy.shared.saveKey(app: app, raw: key)) ?? KlipyKeySave.unreachable
        switch result {
        case KlipyKeySave.saved:
            key = ""
            failed = false
            message = L("klipy_key_saved")
        case KlipyKeySave.malformed:
            failed = true
            message = L("klipy_key_malformed")
        case KlipyKeySave.refused:
            failed = true
            message = L("klipy_key_refused")
        default:
            failed = true
            message = L("klipy_key_unreachable")
        }
    }

    private func remove() async {
        busy = true
        defer { busy = false }
        if (try? await Klipy.shared.removeKey(app: app))?.boolValue == true {
            failed = false
            message = L("klipy_key_removed")
        } else {
            failed = true
            message = L("klipy_key_remove_failed")
        }
    }
}

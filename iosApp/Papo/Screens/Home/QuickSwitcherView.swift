import Combine
import Shared
import SwiftUI

/// A troca rápida: as conversas de todas as contas (menções, não lidas e as mais recentes primeiro), com busca. Abre pelo
/// botão do início ou por Cmd+K num teclado físico, como no Android.
struct QuickSwitcherView: View {
    let accounts: AccountManager
    let onOpen: (SwitchEntry) -> Void
    let onClose: () -> Void
    @StateObject private var model: SwitcherModel
    @State private var query = ""

    init(accounts: AccountManager, onOpen: @escaping (SwitchEntry) -> Void, onClose: @escaping () -> Void) {
        self.accounts = accounts
        self.onOpen = onOpen
        self.onClose = onClose
        _model = StateObject(wrappedValue: SwitcherModel(accounts: accounts))
    }

    var body: some View {
        let all = model.entries.value
        let shown = SwitcherScreens.shared.filter(entries: all, query: query)
        NavigationStack {
            List {
                if shown.isEmpty && !all.isEmpty {
                    Text(L("switcher_empty")).foregroundStyle(Brand.muted)
                }
                ForEach(Array(shown.enumerated()), id: \.offset) { _, entry in
                    Button { onOpen(entry) } label: { row(entry) }
                        .buttonStyle(.plain)
                        .disabled(entry.kind == SwitchKind.voice)
                }
            }
            .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: L("switcher_hint"))
            .onSubmit(of: .search) {
                if let first = shown.first(where: { $0.kind != SwitchKind.voice }) { onOpen(first) }
            }
            .navigationTitle(L("switcher_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(L("action_close"), action: onClose) } }
        }
    }

    private func row(_ entry: SwitchEntry) -> some View {
        HStack(spacing: 10) {
            Image(systemName: entry.kind == SwitchKind.dm ? "person.crop.circle" : entry.kind == SwitchKind.voice ? "speaker.wave.2" : "number")
                .foregroundStyle(Brand.muted)
                .frame(width: 24)
                .accessibilityLabel(kindLabel(entry.kind))
            VStack(alignment: .leading, spacing: 2) {
                Text(entry.name).fontWeight(entry.unread ? .semibold : .regular).lineLimit(1)
                Text(entry.accountLabel).font(.caption).foregroundStyle(Brand.muted).lineLimit(1)
            }
            Spacer()
            if entry.mention {
                Text("@").font(.caption.weight(.bold)).foregroundStyle(.white).padding(5).background(Brand.error, in: Circle())
                    .accessibilityLabel(L("switcher_mention"))
            } else if entry.unreadCount > 0 {
                Text("\(entry.unreadCount)").font(.caption.weight(.semibold)).padding(.horizontal, 6).padding(.vertical, 2)
                    .background(Brand.accent.opacity(0.25), in: Capsule())
                    .accessibilityLabel(L("switcher_unread_count", Int(entry.unreadCount)))
            } else if entry.unread {
                Circle().fill(Brand.accent).frame(width: 8, height: 8).accessibilityLabel(L("switcher_unread"))
            }
        }
        .contentShape(Rectangle())
    }

    private func kindLabel(_ kind: SwitchKind) -> String {
        switch kind {
        case SwitchKind.dm: return L("switcher_kind_dm")
        case SwitchKind.voice: return L("switcher_kind_voice")
        default: return L("switcher_kind_text")
        }
    }
}

@MainActor
final class SwitcherModel: ObservableObject {
    let handle: QuickSwitcherHandle
    let entries: FlowValue<[SwitchEntry]>
    private var watching: AnyCancellable?

    init(accounts: AccountManager) {
        handle = SwitcherScreens.shared.switcher(accounts: accounts)
        entries = FlowValue(handle.viewModel.entries) { Kt.list($0) }
        watching = entries.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() }
    }

    deinit {
        handle.close()
    }
}

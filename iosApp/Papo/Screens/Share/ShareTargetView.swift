import Combine
import Shared
import SwiftUI

/// Para onde vai o que outro app compartilhou com o Papo, como a `ShareTargetScreen` do Android: o resumo do que chegou, a busca
/// por servidor, canal ou pessoa, o filtro por servidor (com mais de uma conta) e as conversas de cada conta. Tocar numa conversa
/// leva o compartilhamento ao compositor dela (`onPick`); fechar desiste dele (`onCancel`). Nada é enviado aqui: os destinos vêm
/// do que as sessões já têm (`ShareTargetViewModel`), sem nenhum pedido ao servidor.
struct ShareTargetView: View {
    let share: IncomingShare
    let onCancel: () -> Void
    let onPick: (ShareTarget) -> Void
    @StateObject private var model: ShareTargetsModel
    @State private var query = ""
    @State private var server: String?

    init(accounts: AccountManager, share: IncomingShare, onCancel: @escaping () -> Void, onPick: @escaping (ShareTarget) -> Void) {
        self.share = share
        self.onCancel = onCancel
        self.onPick = onPick
        _model = StateObject(wrappedValue: ShareTargetsModel(accounts: accounts, withFiles: share.hasFiles))
    }

    var body: some View {
        let groups = model.groups.value
        // Um servidor que deixou de ter destinos (a conta saiu) não filtra mais nada.
        let selected = server.flatMap { id in (groups?.contains { $0.accountId == id } ?? false) ? id : nil }
        let shown = groups.map { ShareScreens.shared.filter(groups: $0, query: query, accountId: selected) }
        NavigationStack {
            List {
                Section { summary }
                if let groups, groups.count > 1 {
                    Section { serverFilter(groups, selected: selected) }
                }
                // Antes da primeira leitura não se sabe se há conversas: nada de "nenhuma" piscando.
                if let shown {
                    if shown.isEmpty {
                        Text(L("switcher_empty")).foregroundStyle(Brand.muted)
                    }
                    ForEach(shown, id: \.accountId) { group in
                        section(group)
                    }
                }
            }
            .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: L("share_search_hint"))
            .navigationTitle(L("share_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(L("action_cancel"), action: onCancel) } }
        }
    }

    /// O que está sendo compartilhado: quantos arquivos e o começo do texto, sempre como texto (AGENTS.md, regra 6).
    private var summary: some View {
        VStack(alignment: .leading, spacing: 4) {
            if share.hasFiles {
                Label(Lp("share_files", Int(share.fileCount)), systemImage: "paperclip").font(.subheadline.weight(.semibold))
            }
            if let text = share.text {
                Text(verbatim: text).font(.subheadline).foregroundStyle(Brand.muted).lineLimit(3)
            }
        }
    }

    /// "Todos" e um filtro por conta, com o nome que a pessoa vê na lista de servidores.
    private func serverFilter(_ groups: [ShareGroup], selected: String?) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                chip(L("share_all_servers"), on: selected == nil) { server = nil }
                ForEach(groups, id: \.accountId) { group in
                    chip(group.label, on: selected == group.accountId) { server = selected == group.accountId ? nil : group.accountId }
                }
            }
        }
    }

    private func chip(_ title: String, on: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(verbatim: title)
                .font(.subheadline)
                .lineLimit(1)
                .padding(.horizontal, 12)
                .padding(.vertical, 6)
                .background(on ? Brand.accent.opacity(0.25) : Brand.surfaceVariant, in: Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    /// Uma conta: o cabeçalho com o nome e `usuário @ servidor`, os canais e as conversas diretas.
    @ViewBuilder
    private func section(_ group: ShareGroup) -> some View {
        Section {
            if !group.channels.isEmpty {
                sectionLabel(L("channels_tab_channels"))
                ForEach(group.channels, id: \.key) { row($0) }
            }
            if !group.dms.isEmpty {
                sectionLabel(L("channels_direct"))
                ForEach(group.dms, id: \.key) { row($0) }
            }
        } header: {
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: group.label).font(.headline).foregroundStyle(.primary)
                Text(verbatim: group.handle).font(.caption).foregroundStyle(Brand.muted)
            }
            .textCase(nil)
        }
    }

    private func sectionLabel(_ title: String) -> some View {
        Text(title.uppercased())
            .font(.caption.weight(.semibold))
            .foregroundStyle(Brand.muted)
            .listRowSeparator(.hidden)
            .accessibilityAddTraits(.isHeader)
    }

    private func row(_ target: ShareTarget) -> some View {
        Button { onPick(target) } label: {
            HStack(spacing: 10) {
                Image(systemName: icon(target.kind))
                    .foregroundStyle(Brand.muted)
                    .frame(width: 24)
                    .accessibilityLabel(kindLabel(target.kind))
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: target.name).lineLimit(1)
                    if let username = target.username {
                        Text(verbatim: "@\(username)").font(.caption).foregroundStyle(Brand.muted).lineLimit(1)
                    }
                }
                Spacer()
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func icon(_ kind: SwitchKind) -> String {
        switch kind {
        case SwitchKind.dm: return "person.crop.circle"
        case SwitchKind.voice: return "speaker.wave.2"
        default: return "number"
        }
    }

    private func kindLabel(_ kind: SwitchKind) -> String {
        switch kind {
        case SwitchKind.dm: return L("switcher_kind_dm")
        case SwitchKind.voice: return L("switcher_kind_voice")
        default: return L("switcher_kind_text")
        }
    }
}

/// Os destinos de um compartilhamento: o ViewModel do Android (`ShareTargetViewModel`) e a lista dele, fechados ao sair.
@MainActor
final class ShareTargetsModel: ObservableObject {
    let handle: ShareTargetsHandle
    /// Um grupo por conta, na ordem das contas; nil até a primeira leitura.
    let groups: FlowValue<[ShareGroup]?>
    private var watching: AnyCancellable?

    init(accounts: AccountManager, withFiles: Bool) {
        handle = ShareScreens.shared.targets(accounts: accounts, withFiles: withFiles)
        groups = FlowValue(handle.viewModel.groups) { (value: Any?) -> [ShareGroup]? in
            (value as? [Any])?.compactMap { $0 as? ShareGroup }
        }
        watching = groups.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() }
    }

    deinit {
        handle.close()
    }
}

/// O compartilhamento que espera destino (`graph.shares.pending`), para a tela principal mostrar a escolha.
@MainActor
final class PendingShareModel: ObservableObject {
    let pending: FlowValue<IncomingShare?>
    private var watching: AnyCancellable?

    init(graph: AppGraph) {
        pending = FlowValue(graph.shares.pending) { $0 as? IncomingShare }
        watching = pending.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() }
    }
}

extension View {
    /// Mostra a escolha do destino sempre que um compartilhamento espera por ela (`graph.shares`), como o `ShowShareTargets` do
    /// Android. [onPick] abre a conversa escolhida, que recebe o compartilhamento no compositor (`graph.shares.take`). Ponha em
    /// uma visão que não tenha outro `.sheet` (por exemplo, num `.background { Color.clear.shareTargets(...) }`): duas folhas na
    /// mesma visão se atrapalham.
    func shareTargets(graph: AppGraph, accounts: AccountManager, onPick: @escaping (ShareTarget) -> Void) -> some View {
        modifier(ShareTargetsPresenter(graph: graph, accounts: accounts, onPick: onPick))
    }
}

@MainActor
private struct ShareTargetsPresenter: ViewModifier {
    let graph: AppGraph
    let accounts: AccountManager
    let onPick: (ShareTarget) -> Void
    @StateObject private var model: PendingShareModel

    init(graph: AppGraph, accounts: AccountManager, onPick: @escaping (ShareTarget) -> Void) {
        self.graph = graph
        self.accounts = accounts
        self.onPick = onPick
        _model = StateObject(wrappedValue: PendingShareModel(graph: graph))
    }

    func body(content: Content) -> some View {
        content.sheet(isPresented: Binding(
            get: { model.pending.value != nil },
            // Fechar a folha puxando para baixo é desistir do compartilhamento.
            set: { shown in
                if !shown, let share = model.pending.value { graph.shares.discard(share: share) }
            }
        )) {
            if let share = model.pending.value {
                ShareTargetView(
                    accounts: accounts,
                    share: share,
                    onCancel: { graph.shares.discard(share: share) },
                    onPick: { target in
                        graph.shares.deliver(share: share, accountId: target.accountId, channelId: target.channelId)
                        onPick(target)
                    }
                )
                // Um compartilhamento novo no lugar do que esperava refaz a escolha (os canais dependem de ter arquivos).
                .id(ObjectIdentifier(share))
            }
        }
    }
}

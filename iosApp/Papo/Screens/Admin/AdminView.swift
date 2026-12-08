import Combine
import Shared
import SwiftUI

/// A administração do servidor da conta [session], como a do Android: uma aba por área que a conta pode gerenciar, na ordem do
/// TUI (visão geral, cargos, canais, emojis, webhooks, membros e auditoria). Cada aba é uma tela sobre o ViewModel de mesmo nome do
/// Android. Mostre-a numa folha (`.sheet`), porque ela traz a própria `NavigationStack`; quem a abre só a oferece com
/// `AdminScreens.shared.canAdminister(session:)` (e a conta com sessão válida).
///
/// As permissões são acompanhadas com a tela aberta: perdida a aba atual, passa à primeira que sobrou e avisa; perdidas todas,
/// avisa e fecha.
struct AdminView: View {
    let graph: AppGraph
    let session: AccountSession
    let onClose: () -> Void
    @StateObject private var model: AdminAreasModel
    /// O nome da área escolhida (vazio: ainda nenhuma, vale a primeira).
    @State private var selected = ""
    /// Uma área tem um Salvar com vários pedidos no ar: a administração não fecha até ele terminar.
    @State private var closeLocked = false

    init(graph: AppGraph, session: AccountSession, onClose: @escaping () -> Void) {
        self.graph = graph
        self.session = session
        self.onClose = onClose
        _model = StateObject(wrappedValue: AdminAreasModel(session: session))
    }

    var body: some View {
        let areas = model.areas.value
        let choice = AdminScreens.shared.choose(areas: areas, selected: selected)
        NavigationStack {
            VStack(spacing: 0) {
                if !choice.none {
                    AdminTabBar(areas: areas, selected: choice.selected) { selected = $0 }
                    Divider()
                    // Cada aba nasce de novo ao ser escolhida: o ViewModel dela relê a lista, como ao abrir a aba no Android.
                    AdminAreaContent(graph: graph, session: session, area: choice.selected, onSessionEnded: onClose)
                        .id("\(session.accountId)/\(choice.selected)")
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Brand.background.ignoresSafeArea())
            .onPreferenceChange(AdminCloseLockKey.self) { closeLocked = $0 }
            .navigationTitle(L("admin_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L("action_close"), action: onClose).disabled(closeLocked)
                }
            }
        }
        .interactiveDismissDisabled(closeLocked)
        .alert(L("admin_access_lost_title"), isPresented: Binding(get: { choice.none || choice.lost }, set: { _ in })) {
            Button(L("action_close")) {
                if choice.none { onClose() } else { selected = choice.selected }
            }
        } message: {
            Text(choice.none ? L("admin_access_lost_all") : L("admin_access_lost_area"))
        }
    }
}

/// As áreas que a conta vê agora, acompanhando as permissões dela.
@MainActor
final class AdminAreasModel: ObservableObject {
    let areas: FlowStream<[AdminAreaItem]>
    private var watching: AnyCancellable?

    init(session: AccountSession) {
        areas = FlowStream(AdminScreens.shared.areas(session: session), initial: []) { Kt.list($0) }
        watching = areas.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() }
    }
}

/// A fileira de abas, que rola para os lados quando as áreas não cabem.
private struct AdminTabBar: View {
    let areas: [AdminAreaItem]
    let selected: String
    let onSelect: (String) -> Void

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 4) {
                    ForEach(areas, id: \.id) { area in
                        tab(area).id(area.id)
                    }
                }
                .padding(.horizontal, 12)
            }
            .onAppear { proxy.scrollTo(selected, anchor: .center) }
            .onChange(of: selected) { _, id in
                withAnimation { proxy.scrollTo(id, anchor: .center) }
            }
        }
    }

    private func tab(_ area: AdminAreaItem) -> some View {
        let isSelected = area.id == selected
        return Button { onSelect(area.id) } label: {
            VStack(spacing: 6) {
                Text(L(area.titleKey))
                    .font(.subheadline.weight(isSelected ? .semibold : .regular))
                    .foregroundStyle(isSelected ? Brand.accent : Brand.muted)
                    .lineLimit(1)
                Rectangle().fill(isSelected ? Brand.accent : Color.clear).frame(height: 2)
            }
            .padding(.horizontal, 8)
            .padding(.top, 10)
        }
        .accessibilityAddTraits(isSelected ? .isSelected : [])
        .accessibilityIdentifier("admin.tab.\(area.id)")
    }
}

/// O conteúdo de uma área, escolhida pelo nome do `AdminArea` do Kotlin.
private struct AdminAreaContent: View {
    let graph: AppGraph
    let session: AccountSession
    let area: String
    let onSessionEnded: () -> Void

    var body: some View {
        switch area {
        case "Roles": AdminRolesScreen(session: session)
        case "Channels": AdminChannelsScreen(session: session)
        case "Emojis": AdminEmojisScreen(session: session)
        case "Webhooks": AdminWebhooksScreen(session: session)
        case "Members": AdminMembersScreen(session: session)
        case "Audit": AdminAuditScreen(session: session)
        default: AdminOverviewScreen(graph: graph, session: session, onSessionEnded: onSessionEnded)
        }
    }
}

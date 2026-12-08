import Shared
import SwiftUI

/// O aviso de versão nova nos Ajustes: ligar ou desligar, verificar agora e abrir a página da versão (o iOS não instala nada
/// pelo app; quem instala é o instalador de sideload).
struct UpdateSection: View {
    let graph: AppGraph
    @StateObject private var state: FlowValue<UpdateState?>
    @Environment(\.openURL) private var openURL

    init(graph: AppGraph) {
        self.graph = graph
        _state = StateObject(wrappedValue: FlowValue(IosUpdates.shared.state(graph: graph)) { $0 as? UpdateState })
    }

    var body: some View {
        let current = state.value
        Section {
            Toggle(L("settings_update_check"), isOn: Binding(
                get: { current?.enabled ?? true },
                set: { IosUpdates.shared.setEnabled(graph: graph, enabled: $0) }
            ))
            if current?.enabled != false {
                if let update = current?.update {
                    Text(L("about_update_available", update.version)).font(.subheadline.weight(.semibold))
                    Button(L("ios_update_open")) { open(update.version) }
                } else if let current {
                    switch IosUpdates.shared.outcome(state: current) {
                    case 1: Text(L("about_update_current")).font(.footnote).foregroundStyle(Brand.muted)
                    case 2: Text(L("about_update_failed")).font(.footnote).foregroundStyle(Brand.error)
                    default: EmptyView()
                    }
                }
                Button(current?.checking == true ? L("about_update_checking") : L("about_update_check_now")) {
                    IosUpdates.shared.checkNow(graph: graph)
                }
                .disabled(current?.checking == true)
            }
        } header: {
            Text(L("about_section_update"))
        } footer: {
            VStack(alignment: .leading, spacing: 4) {
                Text(L("ios_update_body"))
                Text(L("about_update_source"))
            }
        }
    }

    private func open(_ version: String) {
        if let url = URL(string: IosUpdates.shared.releasePage(version: version)) { openURL(url) }
    }
}

/// A faixa de versão nova no topo do início, como no Android; "Ver" abre a página da versão.
struct UpdateBanner: View {
    let graph: AppGraph
    @StateObject private var state: FlowValue<UpdateState?>
    @Environment(\.openURL) private var openURL

    init(graph: AppGraph) {
        self.graph = graph
        _state = StateObject(wrappedValue: FlowValue(IosUpdates.shared.state(graph: graph)) { $0 as? UpdateState })
    }

    var body: some View {
        if let update = state.value?.banner {
            HStack {
                Image(systemName: "arrow.down.circle.fill")
                Text(L("update_banner", update.version)).font(.subheadline.weight(.semibold))
                Spacer()
                Button(L("update_banner_open")) {
                    if let url = URL(string: IosUpdates.shared.releasePage(version: update.version)) { openURL(url) }
                }
                Button { IosUpdates.shared.dismiss(graph: graph) } label: { Image(systemName: "xmark") }
                    .accessibilityLabel(L("update_banner_dismiss"))
            }
            .padding(.horizontal)
            .padding(.vertical, 8)
            .foregroundStyle(Brand.onAccent)
            .background(Brand.accent)
        }
    }
}

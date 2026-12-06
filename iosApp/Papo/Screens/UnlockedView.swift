import Shared
import SwiftUI

/// O app desbloqueado, como o `Unlocked` do Compose: espera as contas carregarem; sem nenhuma, a primeira tela é a de entrar
/// num servidor; com contas, o início da conta ativa.
struct UnlockedView: View {
    let graph: AppGraph
    let session: AppSession
    @StateObject private var accounts: AccountsModel

    init(graph: AppGraph, session: AppSession) {
        self.graph = graph
        self.session = session
        _accounts = StateObject(wrappedValue: AccountsModel(manager: session.accounts))
    }

    var body: some View {
        AccountsContent(graph: graph, session: session, list: accounts.list, loaded: accounts.loaded, activeId: accounts.activeId)
    }
}

@MainActor
final class AccountsModel: ObservableObject {
    let manager: AccountManager
    let list: FlowValue<[Account]>
    let loaded: FlowValue<Bool>
    let activeId: FlowValue<String?>

    init(manager: AccountManager) {
        self.manager = manager
        list = FlowValue(manager.accounts) { Kt.list($0) }
        loaded = FlowValue(manager.loaded, Kt.bool)
        activeId = FlowValue(manager.activeId, Kt.string)
    }
}

private struct AccountsContent: View {
    let graph: AppGraph
    let session: AppSession
    @ObservedObject var list: FlowValue<[Account]>
    @ObservedObject var loaded: FlowValue<Bool>
    @ObservedObject var activeId: FlowValue<String?>

    var body: some View {
        if !loaded.value {
            Brand.background.ignoresSafeArea()
        } else if list.value.isEmpty {
            AddServerView(accounts: session.accounts, onDone: {}, onCancel: nil)
        } else {
            let active = list.value.first { $0.id == activeId.value } ?? list.value[0]
            HomeView(graph: graph, app: session, accounts: list.value, active: active)
                .id(active.id)
                .onAppear {
                    if activeId.value != active.id { session.accounts.select(accountId: active.id) }
                }
        }
    }
}

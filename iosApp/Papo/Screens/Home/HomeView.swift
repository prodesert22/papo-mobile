import Shared
import SwiftUI

/// O início de uma conta: a troca de servidor, os canais agrupados por categoria e as conversas diretas. As chamadas ainda
/// não existem no iOS: os canais de voz aparecem, sem abrir.
struct HomeView: View {
    let graph: AppGraph
    let app: AppSession
    let accounts: [Account]
    let active: Account

    @State private var path: [ChatRoute] = []
    @State private var sheet: HomeSheet?

    var body: some View {
        NavigationStack(path: $path) {
            Group {
                if let session = app.accounts.session(accountId: active.id), !active.sessionExpired {
                    ConversationList(session: session)
                } else {
                    SignedOut(account: active) { sheet = .signIn(active) }
                }
            }
            .background(Brand.background.ignoresSafeArea())
            .navigationTitle(active.label ?? active.serverName)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { accountMenu }
                ToolbarItem(placement: .topBarTrailing) {
                    Button { sheet = .settings } label: { Image(systemName: "gearshape") }
                        .accessibilityLabel(L("rail_settings"))
                        .accessibilityIdentifier("home.settings")
                }
            }
            .navigationDestination(for: ChatRoute.self) { route in
                if let session = app.accounts.session(accountId: route.accountId) {
                    ChatView(session: session, channelId: route.channelId, title: route.title, voice: app.voiceRecording) { channelId, name in
                        path.append(ChatRoute(accountId: route.accountId, channelId: channelId, title: name))
                    }
                }
            }
        }
        // O player de áudio da sessão: o cartão de cada áudio o usa, e a barra aparece quando o que toca saiu da tela.
        .environment(\.audioPlayback, app.audio)
        .environment(\.appGraph, graph)
        .safeAreaInset(edge: .top, spacing: 0) {
            if let audio = app.audio { AudioBar(audio: audio) }
        }
        .sheet(item: $sheet) { sheet in
            switch sheet {
            case .addAccount:
                AddServerView(accounts: app.accounts, onDone: { self.sheet = nil }, onCancel: { self.sheet = nil })
            case let .signIn(account):
                SignInAgainView(accounts: app.accounts, account: account) { self.sheet = nil }
            case .settings:
                SettingsView(graph: graph, app: app, account: active) { self.sheet = nil }
            }
        }
    }

    private var accountMenu: some View {
        Menu {
            ForEach(accounts, id: \.id) { account in
                Button {
                    app.accounts.select(accountId: account.id)
                } label: {
                    if account.id == active.id {
                        Label(accountTitle(account), systemImage: "checkmark")
                    } else {
                        Text(accountTitle(account))
                    }
                }
            }
            Divider()
            Button { sheet = .addAccount } label: { Label(L("rail_add"), systemImage: "plus") }
                .accessibilityIdentifier("home.addAccount")
        } label: {
            Image(systemName: "square.stack")
        }
        .accessibilityLabel(L("rail_menu_label"))
        .accessibilityIdentifier("home.accounts")
    }

    private func accountTitle(_ account: Account) -> String {
        let name = account.label ?? account.serverName
        return "\(name) · @\(account.username)"
    }
}

/// Uma conversa aberta: a conta e o canal (o mesmo id em outra conta é outra conversa, regra 4).
struct ChatRoute: Hashable {
    let accountId: String
    let channelId: String
    let title: String
}

enum HomeSheet: Identifiable {
    case addAccount
    case signIn(Account)
    case settings

    var id: String {
        switch self {
        case .addAccount: return "add"
        case let .signIn(account): return "signIn-\(account.id)"
        case .settings: return "settings"
        }
    }
}

/// A conta saiu ou o servidor encerrou a sessão: o servidor continua na lista, e entrar de novo a reabre.
private struct SignedOut: View {
    let account: Account
    let signIn: () -> Void

    var body: some View {
        VStack(spacing: 16) {
            Text(account.sessionExpired ? L("session_expired_title") : L("signed_out_title")).font(.title2.weight(.semibold))
            Text(account.sessionExpired ? L("session_expired_body") : L("signed_out_body"))
                .multilineTextAlignment(.center)
                .foregroundStyle(Brand.muted)
            Button(L("session_expired_action"), action: signIn).buttonStyle(.borderedProminent)
        }
        .padding(32)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

/// Entrar de novo numa conta que já está na lista: o endereço e o nome de usuário vêm preenchidos.
struct SignInAgainView: View {
    let accounts: AccountManager
    let account: Account
    let onDone: () -> Void

    var body: some View {
        AddServerView(
            accounts: accounts,
            address: account.server.value,
            username: account.username,
            onDone: onDone,
            onCancel: onDone
        )
    }
}

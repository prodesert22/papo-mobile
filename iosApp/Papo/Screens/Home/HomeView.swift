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
    @State private var showingCall = false

    @Environment(\.horizontalSizeClass) private var sizeClass

    var body: some View {
        Group {
            if sizeClass == .regular {
                // iPad e telas largas: a lista ao lado da conversa, como o layout de duas colunas do Android.
                NavigationSplitView {
                    home(twoPane: true)
                } detail: {
                    NavigationStack(path: $path) {
                        Text(L("two_pane_empty"))
                            .foregroundStyle(Brand.muted)
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                            .background(Brand.background.ignoresSafeArea())
                            .navigationDestination(for: ChatRoute.self) { destination($0) }
                    }
                }
            } else {
                NavigationStack(path: $path) {
                    home(twoPane: false)
                        .navigationDestination(for: ChatRoute.self) { destination($0) }
                }
            }
        }
        // O tema da conta ativa (o próprio do servidor, se ela tiver um), como o `AccountTheme` do Android.
        .modifier(AccountThemeFollower(graph: graph, app: app))
        // Ao abrir uma conta, a última conversa dela volta, como no Android.
        .task(id: active.id) {
            guard path.isEmpty, let session = app.accounts.session(accountId: active.id), !active.sessionExpired,
                  let id = try? await ChatAssist.shared.lastConversation(session: session), path.isEmpty,
                  let title = SearchScreens.shared.conversationName(session: session, channelId: id) else { return }
            path = [ChatRoute(accountId: session.accountId, channelId: id, title: title)]
        }
        // "Compartilhar com o Papo": a pessoa escolhe a conversa, que abre com os itens no compositor.
        .background {
            Color.clear.shareTargets(graph: graph, accounts: app.accounts) { target in
                if target.accountId != active.id { app.accounts.select(accountId: target.accountId) }
                sheet = nil
                let route = ChatRoute(
                    accountId: target.accountId,
                    channelId: target.channelId,
                    title: target.kind == SwitchKind.dm ? target.name : "#\(target.name)"
                )
                // A conversa abre de novo mesmo se já estava aberta: é ao aparecer que ela pega o compartilhamento.
                path = []
                DispatchQueue.main.async { path = [route] }
            }
        }
        // O toque numa notificação: a conta dela fica ativa e a conversa abre na mensagem.
        .onReceive(NotificationCenter.default.publisher(for: .papoOpenConversation)) { note in
            guard let info = note.userInfo, let accountId = info["accountId"] as? String,
                  let conversationId = info["conversationId"] as? String,
                  let session = app.accounts.session(accountId: accountId) else { return }
            if accountId != active.id { app.accounts.select(accountId: accountId) }
            sheet = nil
            path = [ChatRoute(
                accountId: accountId,
                channelId: conversationId,
                title: SearchScreens.shared.conversationName(session: session, channelId: conversationId) ?? L("inbox_conversation_unknown"),
                targetId: info["messageId"] as? String,
                targetAt: info["createdAt"] as? String
            )]
        }
        // O player de áudio da sessão: o cartão de cada áudio o usa, e a barra aparece quando o que toca saiu da tela.
        .environment(\.audioPlayback, app.audio)
        .environment(\.appGraph, graph)
        .safeAreaInset(edge: .top, spacing: 0) {
            VStack(spacing: 0) {
                UpdateBanner(graph: graph)
                if !showingCall { CallBar(calls: app.calls) { showingCall = true } }
                if let audio = app.audio { AudioBar(audio: audio) }
            }
        }
        .fullScreenCover(isPresented: $showingCall) {
            if let controller = app.calls.current.value as? CallController,
               let session = app.accounts.session(accountId: controller.accountId) {
                CallView(calls: app.calls, session: session) { showingCall = false }
            } else {
                // A chamada terminou e foi dispensada: a tela fecha sozinha.
                Color.clear.onAppear { showingCall = false }
            }
        }
        .sheet(item: $sheet) { sheet in
            switch sheet {
            case .addAccount:
                AddServerView(accounts: app.accounts, onDone: { self.sheet = nil }, onCancel: { self.sheet = nil })
            case let .signIn(account):
                SignInAgainView(accounts: app.accounts, account: account) { self.sheet = nil }
            case .settings:
                SettingsView(graph: graph, app: app, account: active) { self.sheet = nil }
            case .switcher:
                QuickSwitcherView(accounts: app.accounts, onOpen: { entry in
                    self.sheet = nil
                    if entry.accountId != active.id { app.accounts.select(accountId: entry.accountId) }
                    path = [ChatRoute(
                        accountId: entry.accountId,
                        channelId: entry.channelId,
                        title: entry.kind == SwitchKind.dm ? entry.name : "#\(entry.name)"
                    )]
                }, onClose: { self.sheet = nil })
            case .search:
                if let session = app.accounts.session(accountId: active.id) {
                    SearchView(session: session, onOpen: { channelId, title, target in open(session, channelId, title, target) }) {
                        self.sheet = nil
                    }
                }
            case .inbox:
                if let session = app.accounts.session(accountId: active.id) {
                    InboxView(session: session, onOpen: { channelId, title, target in open(session, channelId, title, target) }) {
                        self.sheet = nil
                    }
                }
            }
        }
    }

    /// A lista da conta com a barra de cima; em duas colunas a conversa abre ao lado.
    private func home(twoPane: Bool) -> some View {
        VStack(spacing: 0) {
            // A barra de servidores, como o trilho do Android: trocar de conta, ações ao segurar e a ordem arrastando.
            ServerBarView(app: app, accounts: accounts, active: active) { sheet = .addAccount }
            Divider()
            homeList(twoPane: twoPane)
        }
        .background(Brand.background.ignoresSafeArea())
        .navigationTitle(active.label ?? active.serverName)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarLeading) { accountMenu }
            ToolbarItem(placement: .topBarLeading) {
                // A troca rápida, também por Cmd+K num teclado físico.
                Button { sheet = .switcher } label: { Image(systemName: "arrow.left.arrow.right") }
                    .keyboardShortcut("k", modifiers: .command)
                    .accessibilityLabel(L("switcher_title"))
                    .accessibilityIdentifier("home.switcher")
            }
            ToolbarItemGroup(placement: .topBarTrailing) {
                if app.accounts.session(accountId: active.id) != nil, !active.sessionExpired {
                    Button { sheet = .search } label: { Image(systemName: "magnifyingglass") }
                        .accessibilityLabel(L("search_title"))
                        .accessibilityIdentifier("home.search")
                    Button { sheet = .inbox } label: { Image(systemName: "bell") }
                        .accessibilityLabel(L("inbox_bell"))
                        .accessibilityIdentifier("home.inbox")
                }
                Button { sheet = .settings } label: { Image(systemName: "gearshape") }
                    .accessibilityLabel(L("rail_settings"))
                    .accessibilityIdentifier("home.settings")
            }
        }
    }

    @ViewBuilder
    private func homeList(twoPane: Bool) -> some View {
        Group {
            if let session = app.accounts.session(accountId: active.id), !active.sessionExpired {
                ConversationList(
                    session: session,
                    current: twoPane ? path.first?.channelId : nil,
                    onOpen: twoPane ? { (route: ChatRoute) in path = [route] } : nil,
                    onJoinVoice: app.calls.supported ? { (channelId: String) in
                        app.calls.join(session: session, channelId: channelId)
                        showingCall = true
                    } : nil
                )
            } else {
                SignedOut(account: active) { sheet = .signIn(active) }
            }
        }
    }

    @ViewBuilder
    private func destination(_ route: ChatRoute) -> some View {
        if let session = app.accounts.session(accountId: route.accountId) {
            ChatView(
                session: session,
                channelId: route.channelId,
                title: route.title,
                voice: app.voiceRecording,
                target: route.target
            ) { channelId, name in
                path.append(ChatRoute(accountId: route.accountId, channelId: channelId, title: name))
            }
            .id(route)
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

    /// Fecha a folha (busca, caixa) e abre a conversa na mensagem.
    private func open(_ session: AccountSession, _ channelId: String, _ title: String, _ target: MessageTarget?) {
        sheet = nil
        path.append(ChatRoute(
            accountId: session.accountId,
            channelId: channelId,
            title: title,
            targetId: target?.id,
            targetAt: target?.createdAtIso
        ))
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
    /// A mensagem em que a conversa abre (um resultado da busca, uma notificação); nil abre no fim.
    var targetId: String? = nil
    var targetAt: String? = nil

    var target: MessageTarget? {
        guard let targetId, let targetAt else { return nil }
        return MessageTarget(id: targetId, createdAtIso: targetAt, approximate: false)
    }
}

enum HomeSheet: Identifiable {
    case addAccount
    case signIn(Account)
    case settings
    case search
    case inbox
    case switcher

    var id: String {
        switch self {
        case .addAccount: return "add"
        case let .signIn(account): return "signIn-\(account.id)"
        case .settings: return "settings"
        case .search: return "search"
        case .inbox: return "inbox"
        case .switcher: return "switcher"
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

/// Aplica o tema que vale para a conta ativa enquanto o início está na tela; ao sair (bloqueio), volta o global.
private struct AccountThemeFollower: ViewModifier {
    @StateObject private var spec: FlowStream<ThemeSpec?>

    init(graph: AppGraph, app: AppSession) {
        _spec = StateObject(wrappedValue: FlowStream(IosThemeColors.shared.active(graph: graph, app: app), initial: nil) {
            $0 as? ThemeSpec
        })
    }

    func body(content: Content) -> some View {
        content
            .onAppear {
                ThemeRuntime.followsAccount = true
                if let value = spec.value { ThemeRuntime.apply(value) }
            }
            .onChange(of: spec.value) { _, value in
                if let value { ThemeRuntime.apply(value) }
            }
            .onDisappear { ThemeRuntime.followsAccount = false }
    }
}

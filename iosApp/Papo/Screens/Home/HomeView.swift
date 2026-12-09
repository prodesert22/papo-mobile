import Shared
import SwiftUI

/// O início de uma conta: a troca de servidor, a própria pessoa, os canais agrupados por categoria (com quem está em cada canal de voz) e
/// as conversas diretas. Tocar num canal de voz entra na chamada, que abre numa tela por cima; o botão no fim da linha abre o chat
/// dele. Com 840 pt de largura ou mais (um iPad, um iPhone deitado) a lista fica ao lado da conversa, como o layout de duas colunas
/// do Android; senão a conversa empilha por cima.
struct HomeView: View {
    let graph: AppGraph
    let app: AppSession
    let accounts: [Account]
    let active: Account

    @State private var path: [ChatRoute] = []
    /// A última conversa aberta nesta conta: a linha dela fica marcada na lista também ao voltar a ela, em uma coluna só.
    @State private var openedId: String?
    @State private var sheet: HomeSheet?
    @State private var showingCall = false
    /// O toque numa notificação à espera da tela principal: fica na fila do grafo até uma conta que existe atendê-lo.
    @StateObject private var opens: FlowValue<NotificationOpen?>

    /// A largura a partir da qual lista e conversa ficam lado a lado (a classe "expandida" das diretrizes do Material, como no Android).
    private static let twoPaneMinWidth: CGFloat = 840
    /// A largura da coluna da lista com as duas lado a lado.
    private static let listPaneWidth: CGFloat = 400

    init(graph: AppGraph, app: AppSession, accounts: [Account], active: Account) {
        self.graph = graph
        self.app = app
        self.accounts = accounts
        self.active = active
        _opens = StateObject(wrappedValue: FlowValue(graph.notificationOpens.pending) { $0 as? NotificationOpen })
    }

    var body: some View {
        GeometryReader { geometry in
            Group {
                if geometry.size.width >= Self.twoPaneMinWidth {
                    // Duas colunas pela largura, não pela classe de tamanho: um iPhone deitado também tem espaço, e o
                    // `NavigationSplitView` o dobraria numa coluna só.
                    HStack(spacing: 0) {
                        NavigationStack { home(twoPane: true) }
                            .frame(width: Self.listPaneWidth)
                        Divider()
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
        }
        // O tema da conta ativa (o próprio do servidor, se ela tiver um), como o `AccountTheme` do Android.
        .modifier(AccountThemeFollower(graph: graph, app: app))
        // Ao abrir uma conta, a última conversa dela volta, ou o canal de texto do topo, como no Android.
        .task(id: active.id) {
            guard path.isEmpty, let session = app.accounts.session(accountId: active.id), !active.sessionExpired,
                  let id = try? await HomeLists.shared.startupConversation(session: session) else { return }
            // O que chegou enquanto a lista era lida vem antes: um toque numa notificação, ou uma conversa que a pessoa abriu.
            guard path.isEmpty, graph.notificationOpens.pending.value == nil,
                  let title = SearchScreens.shared.conversationName(session: session, channelId: id) else { return }
            path = [ChatRoute(accountId: session.accountId, channelId: id, title: title)]
        }
        .onChange(of: path) { _, now in
            if let last = now.last { openedId = last.channelId }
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
        // O toque numa notificação: a conta dela fica ativa e a conversa abre na mensagem. O pedido espera na fila do grafo, então um
        // toque com o app bloqueado, ou que abriu o app, é atendido quando esta tela existir.
        .onChange(of: opens.value, initial: true) { _, request in
            if let request { open(request) }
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
            case .editProfile:
                if let session = app.accounts.session(accountId: active.id) {
                    EditProfileView(session: session) { self.sheet = nil }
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
        .navigationTitle(active.title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            // O nome do servidor, com a marca de desconectado ao lado quando o tempo real está fora.
            ToolbarItem(placement: .principal) {
                HomeTitle(session: active.sessionExpired ? nil : app.accounts.session(accountId: active.id), title: active.title)
                    .id(active.id)
            }
            ToolbarItem(placement: .topBarLeading) { accountMenu }
            ToolbarItem(placement: .topBarLeading) {
                // A troca rápida, também por Cmd+K num teclado físico.
                Button { sheet = .switcher } label: { Image(systemName: "arrow.left.arrow.right") }
                    .keyboardShortcut("k", modifiers: .command)
                    .accessibilityLabel(L("switcher_title"))
                    .accessibilityIdentifier("home.switcher")
            }
            ToolbarItemGroup(placement: .topBarTrailing) {
                if let session = app.accounts.session(accountId: active.id), !active.sessionExpired {
                    Button { sheet = .search } label: { Image(systemName: "magnifyingglass") }
                        .accessibilityLabel(L("search_title"))
                        .accessibilityIdentifier("home.search")
                    BellButton(session: session) { sheet = .inbox }
                }
                Button { sheet = .settings } label: { Image(systemName: "gearshape").updateDot(graph: graph) }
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
                    account: active,
                    calls: app.calls,
                    current: openedId,
                    // Em uma coluna a conversa empilha; em duas ela troca a que está ao lado.
                    onOpen: { (route: ChatRoute) in openFromList(route, twoPane: twoPane) },
                    onJoinVoice: app.calls.supported ? { (channelId: String) in
                        app.calls.join(session: session, channelId: channelId)
                        showingCall = true
                    } : nil,
                    onEditProfile: { sheet = .editProfile },
                    onDmClosed: { dmId in if openedId == dmId { openedId = nil } }
                )
            } else {
                SignedOut(account: active) { sheet = .signIn(active) }
            }
        }
    }

    /// Uma linha da lista foi tocada: em duas colunas a conversa troca a do lado; em uma ela empilha.
    private func openFromList(_ route: ChatRoute, twoPane: Bool) {
        openedId = route.channelId
        if twoPane {
            path = [route]
        } else {
            path.append(route)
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

    /// Atende o toque numa notificação, como o `OpenFromNotification` do Android: abre a conversa na mensagem se a conta existe e é a
    /// ativa; outra conta vira a ativa, e a tela dela (que nasce no lugar desta) atende o pedido; uma conta que saiu o descarta.
    private func open(_ request: NotificationOpen) {
        guard let accountId = request.accountId, accounts.contains(where: { $0.id == accountId }) else {
            graph.notificationOpens.consume(request: request)
            return
        }
        if accountId != active.id {
            app.accounts.select(accountId: accountId)
            return
        }
        graph.notificationOpens.consume(request: request)
        guard let session = app.accounts.session(accountId: accountId), !active.sessionExpired else { return }
        sheet = nil
        let route = ChatRoute(
            accountId: accountId,
            channelId: request.conversationId,
            title: SearchScreens.shared.conversationName(session: session, channelId: request.conversationId) ?? L("inbox_conversation_unknown"),
            targetId: request.target?.messageId,
            targetAt: request.target?.createdAt,
            targetApproximate: request.target?.approximate ?? false
        )
        // A conversa abre de novo mesmo se já estava aberta: é ao aparecer que ela vai à mensagem.
        path = []
        DispatchQueue.main.async { path = [route] }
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
    /// O instante de [targetAt] é o da linha da caixa de notificações, um pouco depois da mensagem.
    var targetApproximate: Bool = false

    var target: MessageTarget? {
        guard let targetId, let targetAt else { return nil }
        return MessageTarget(id: targetId, createdAtIso: targetAt, approximate: targetApproximate)
    }
}

enum HomeSheet: Identifiable {
    case addAccount
    case signIn(Account)
    case settings
    case search
    case inbox
    case switcher
    case editProfile

    var id: String {
        switch self {
        case .addAccount: return "add"
        case let .signIn(account): return "signIn-\(account.id)"
        case .settings: return "settings"
        case .search: return "search"
        case .inbox: return "inbox"
        case .switcher: return "switcher"
        case .editProfile: return "editProfile"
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

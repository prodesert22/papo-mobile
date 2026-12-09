import Combine
import Shared
import SwiftUI

/// Os ajustes do app e os da conta ativa, como as telas de configurações do Android reunidas numa lista só: o bloqueio com Face ID e
/// a privacidade, as notificações do sistema, os itens da conta (perfil, esta conta no aparelho, aparência do servidor, preferências
/// guardadas no servidor, bloqueados, senha, aparelhos, informações do servidor, administração, sair e apagar o servidor), os do app
/// (aparência, idioma, toque duplo, GIFs, download automático), as atualizações e o "Sobre". Cada item leva o resumo de uma linha
/// do Android. Os identificadores de acessibilidade dos itens antigos (`settings.lock`, `settings.editProfile`, `settings.licenses`...)
/// seguem os mesmos: o teste de interface os usa.
struct SettingsView: View {
    let graph: AppGraph
    let app: AppSession
    let account: Account
    let onClose: () -> Void
    @StateObject private var model: SettingsModel

    init(graph: AppGraph, app: AppSession, account: Account, onClose: @escaping () -> Void) {
        self.graph = graph
        self.app = app
        self.account = account
        self.onClose = onClose
        _model = StateObject(wrappedValue: SettingsModel(lock: graph.lock))
    }

    var body: some View {
        SettingsContent(
            graph: graph, app: app, account: account, onClose: onClose,
            lockEnabled: model.lockEnabled, timeout: model.timeout
        )
    }
}

@MainActor
final class SettingsModel: ObservableObject {
    let lockEnabled: FlowValue<Bool>
    let timeout: FlowValue<LockTimeout?>

    init(lock: AppLock) {
        lockEnabled = FlowValue(lock.lockEnabled, Kt.bool)
        timeout = FlowValue(lock.timeout) { $0 as? LockTimeout }
    }
}

private struct SettingsContent: View {
    let graph: AppGraph
    let app: AppSession
    let account: Account
    let onClose: () -> Void
    @ObservedObject var lockEnabled: FlowValue<Bool>
    @ObservedObject var timeout: FlowValue<LockTimeout?>
    @StateObject private var summaries: SettingsSummaries

    @State private var changing = false
    @State private var lockProblem: String?
    @State private var confirmSignOut = false
    @State private var confirmDelete = false
    @State private var editingProfile = false
    @State private var administering = false

    init(
        graph: AppGraph,
        app: AppSession,
        account: Account,
        onClose: @escaping () -> Void,
        lockEnabled: FlowValue<Bool>,
        timeout: FlowValue<LockTimeout?>
    ) {
        self.graph = graph
        self.app = app
        self.account = account
        self.onClose = onClose
        self.lockEnabled = lockEnabled
        self.timeout = timeout
        _summaries = StateObject(wrappedValue: SettingsSummaries(graph: graph, app: app))
    }

    private var lock: AppLock { graph.lock }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Toggle(L("ios_settings_lock"), isOn: Binding(get: { lockEnabled.value }, set: setLock))
                        .disabled(changing || availability != UserAuthAvailability.available && !lockEnabled.value)
                        .accessibilityIdentifier("settings.lock")
                    if lockEnabled.value {
                        Picker(L("settings_lock_timeout"), selection: Binding(
                            get: { timeout.value?.id ?? LockTimeout.immediately.id },
                            set: { id in
                                if let choice = LockTimeout.entries.first(where: { $0.id == id }) { lock.setTimeout(value: choice) }
                            }
                        )) {
                            ForEach(LockTimeout.entries, id: \.id) { choice in
                                Text(timeoutText(choice)).tag(choice.id)
                            }
                        }
                    }
                } footer: {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(L("ios_settings_lock_body"))
                        if availability == UserAuthAvailability.notenrolled {
                            Text(L("ios_settings_lock_not_enrolled"))
                        }
                        if let lockProblem {
                            Text(lockProblem).foregroundStyle(Brand.error)
                        }
                    }
                }

                if let permission = graph.notificationPermission {
                    NotificationSection(permission: permission)
                }

                Section {
                    CoverToggle(lock: lock)
                } footer: {
                    Text(L("ios_privacy_cover_body"))
                }
                NotificationContentSection(graph: graph)

                accountSection

                Section {
                    NavigationLink { AppearanceView(graph: graph, backdrop: app.chatBackground) } label: {
                        SettingsRowLabel(title: L("settings_appearance"), summary: appearanceSummary)
                    }
                    .accessibilityIdentifier("settings.appearance")
                    // O idioma do app no iOS fica nos Ajustes do sistema (idioma por app), não numa escolha dentro dele.
                    Button {
                        if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
                    } label: {
                        SettingsRowLabel(title: L("settings_language"), summary: nil)
                    }
                    NavigationLink { DoubleTapView(graph: graph, app: app) } label: {
                        SettingsRowLabel(title: L("settings_double_tap"), summary: doubleTapSummary)
                    }
                    .accessibilityIdentifier("settings.doubleTap")
                    NavigationLink { KlipyKeyView(graph: graph, app: app) } label: {
                        SettingsRowLabel(title: L("settings_gifs"), summary: gifsSummary)
                    }
                    .accessibilityIdentifier("settings.gifs")
                    NavigationLink { AutoDownloadView(graph: graph) } label: {
                        SettingsRowLabel(title: L("settings_storage"), summary: L("settings_storage_summary"))
                    }
                    .accessibilityIdentifier("settings.autoDownload")
                }

                Section {
                    NavigationLink { UpdatesView(graph: graph) } label: {
                        SettingsRowLabel(title: L("settings_updates"), summary: updatesSummary)
                    }
                    .accessibilityIdentifier("settings.updates")
                }

                aboutSection
            }
            .navigationTitle(L("ios_settings_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button(L("action_close"), action: onClose) }
            }
            .sheet(isPresented: $editingProfile) {
                if let session = app.accounts.session(accountId: account.id) {
                    EditProfileView(session: session) { editingProfile = false }
                }
            }
            .sheet(isPresented: $administering) {
                if let session = app.accounts.session(accountId: account.id) {
                    AdminView(graph: graph, session: session) { administering = false }
                }
            }
            .alert(L("account_remove_title", account.handle), isPresented: $confirmSignOut) {
                Button(L("account_remove_confirm"), role: .destructive) {
                    onClose()
                    // O servidor fica na lista: a tela principal mostra que a pessoa saiu e oferece entrar de novo.
                    app.accounts.signOutInBackground(accountId: account.id)
                }
                Button(L("action_cancel"), role: .cancel) {}
            } message: {
                Text(L("account_remove_body"))
            }
            .alert(L("account_delete_title", account.handle), isPresented: $confirmDelete) {
                Button(L("account_delete_confirm"), role: .destructive) {
                    onClose()
                    app.accounts.removeInBackground(accountId: account.id)
                }
                Button(L("action_cancel"), role: .cancel) {}
            } message: {
                Text(L("account_delete_body"))
            }
        }
    }

    // MARK: - A conta

    /// Os itens da conta, os mesmos e na mesma ordem do Android (`serverEntries`): o que precisa de sessão ou de sessão válida some
    /// sem ela, e de uma conta de que a pessoa já saiu só se pode apagar.
    @ViewBuilder
    private var accountSection: some View {
        let session = app.accounts.session(accountId: account.id)
        let administers = session.map { !account.sessionExpired && AdminScreens.shared.canAdminister(session: $0) } ?? false
        let entries = SettingsScreens.shared.serverEntries(
            hasSession: session != nil, expired: account.sessionExpired, administers: administers, signedOut: account.signedOut
        )
        Section(account.title) {
            Text("@\(account.username) · \(account.server.display)").foregroundStyle(Brand.muted)
            ForEach(entries, id: \.self) { entry in
                accountRow(entry, session: session)
            }
        }
    }

    @ViewBuilder
    private func accountRow(_ entry: ServerEntry, session: AccountSession?) -> some View {
        switch entry {
        case ServerEntry.profile:
            Button { editingProfile = true } label: {
                SettingsRowLabel(title: L("settings_profile"), summary: L("profile_edit_row_body"))
            }
            .accessibilityIdentifier("settings.editProfile")
        case ServerEntry.accountlocal:
            NavigationLink { AccountLocalView(accounts: app.accounts, account: account) } label: {
                SettingsRowLabel(title: L("settings_account_local"), summary: L("settings_account_local_summary"))
            }
        case ServerEntry.servertheme:
            if let session {
                NavigationLink { ServerAppearanceView(graph: graph, session: session, title: L("settings_server_theme")) } label: {
                    SettingsRowLabel(title: L("settings_server_theme"), summary: L("settings_server_theme_summary"))
                }
            }
        case ServerEntry.accountprefs:
            if let session {
                NavigationLink { AccountPrefsView(session: session) } label: {
                    SettingsRowLabel(title: L("settings_account_prefs"), summary: L("settings_account_prefs_summary"))
                }
                .accessibilityIdentifier("settings.accountPrefs")
            }
        case ServerEntry.notifications:
            if let session { ServerNotificationsLink(session: session) }
        case ServerEntry.blocked:
            if let session {
                NavigationLink { BlockedUsersView(session: session) } label: {
                    SettingsRowLabel(title: L("account_blocked_users"), summary: L("settings_blocked_summary"))
                }
                .accessibilityIdentifier("settings.blocked")
            }
        case ServerEntry.password:
            if let session {
                NavigationLink { ChangePasswordView(accounts: app.accounts, session: session) } label: {
                    SettingsRowLabel(title: L("account_change_password"), summary: L("settings_password_summary"))
                }
            }
        case ServerEntry.devices:
            if let session {
                NavigationLink { DevicesView(session: session) } label: {
                    SettingsRowLabel(title: L("account_devices"), summary: L("settings_devices_summary"))
                }
            }
        case ServerEntry.serverinfo:
            NavigationLink { ServerInfoView(accounts: app.accounts, account: account) } label: {
                SettingsRowLabel(title: L("settings_server_info"), summary: account.server.display)
            }
            .accessibilityIdentifier("settings.serverInfo")
        case ServerEntry.administration:
            Button { administering = true } label: {
                SettingsRowLabel(title: L("admin_title"), summary: L("admin_entry_summary"))
            }
            .accessibilityIdentifier("settings.admin")
        case ServerEntry.signout:
            Button(role: .destructive) { confirmSignOut = true } label: {
                SettingsRowLabel(title: L("account_remove"), summary: L("settings_remove_summary"), destructive: true)
            }
            .accessibilityIdentifier("settings.signOut")
        case ServerEntry.delete_:
            Button(role: .destructive) { confirmDelete = true } label: {
                SettingsRowLabel(title: L("account_delete"), summary: L("settings_delete_summary"), destructive: true)
            }
            .accessibilityIdentifier("settings.delete")
        default:
            EmptyView()
        }
    }

    // MARK: - Sobre

    private var aboutSection: some View {
        Section(L("settings_about")) {
            let summary = AboutInfoKt.describeVersion(build: graph.build)
            if let release = SettingsScreens.shared.versionName(summary: summary) { Text(L("about_version", release)) }
            if let beta = summary.beta { Text(L("about_beta", beta.int32Value)) }
            if let build = summary.build { Text(Lplain("about_build", Int32(truncatingIfNeeded: build.int64Value))) }
            if summary.development { Text(L("about_debug")).foregroundStyle(Brand.muted) }
            Text(L("settings_storage_body")).font(.footnote).foregroundStyle(Brand.muted)
            Text(L("about_license_notice")).font(.footnote).foregroundStyle(Brand.muted)
            NavigationLink(L("about_license_read")) { LicenseTextView() }
                .accessibilityIdentifier("settings.license")
            NavigationLink(L("licenses_title")) { LicensesView() }
                .accessibilityIdentifier("settings.licenses")
            if let source = URL(string: "https://github.com/prodesert22/papo-mobile") {
                Link(source.absoluteString, destination: source).font(.footnote)
            }
        }
    }

    // MARK: - Resumos

    private var appearanceSummary: String? {
        guard let spec = summaries.theme.value else { return nil }
        let mode: String
        switch spec.mode {
        case ThemeMode.light: mode = L("theme_mode_light")
        case ThemeMode.dark: mode = L("theme_mode_dark")
        case ThemeMode.oled: mode = L("theme_mode_oled")
        default: mode = L("theme_mode_system")
        }
        return L("theme_summary", mode, L("theme_preset_\(spec.preset)"))
    }

    private var doubleTapSummary: String? {
        guard let choice = summaries.doubleTap.value else { return nil }
        switch choice.action {
        case DoubleTapAction.react: return L("msg_quick_react", choice.emoji)
        case DoubleTapAction.reply: return L("msg_reply")
        case DoubleTapAction.theCopy: return L("msg_copy")
        default: return L("double_tap_off")
        }
    }

    private var gifsSummary: String {
        if summaries.gifsOwn.value { return L("klipy_summary_own") }
        return summaries.gifsAvailable.value ? L("klipy_summary_app") : L("klipy_summary_off")
    }

    /// O resumo de "Atualizações": a versão nova, se há uma a avisar; senão, o que a tela tem.
    private var updatesSummary: String {
        guard let state = summaries.updates.value else { return L("settings_updates_summary") }
        if !state.enabled { return L("settings_updates_off") }
        if let update = state.update { return L("about_update_available", update.version) }
        return L("settings_updates_summary")
    }

    private var availability: UserAuthAvailability { lock.userAuthAvailability() }

    private func setLock(_ enabled: Bool) {
        changing = true
        lockProblem = nil
        let prompt = AuthPrompt(title: L("lock_prompt_title"), subtitle: L("lock_prompt_subtitle"))
        Task {
            defer { changing = false }
            guard let change = try? await lock.setLockEnabled(enabled: enabled, prompt: prompt) else {
                lockProblem = L("settings_lock_failed")
                return
            }
            switch change {
            case LockChange.done, LockChange.cancelled: break
            case LockChange.unavailable: lockProblem = L("ios_settings_lock_not_enrolled")
            default: lockProblem = L("settings_lock_failed")
            }
        }
    }

    private func timeoutText(_ value: LockTimeout) -> String {
        switch value {
        case LockTimeout.oneminute: return L("settings_lock_timeout_1m")
        case LockTimeout.fiveminutes: return L("settings_lock_timeout_5m")
        case LockTimeout.fifteenminutes: return L("settings_lock_timeout_15m")
        case LockTimeout.onehour: return L("settings_lock_timeout_1h")
        default: return L("settings_lock_timeout_immediately")
        }
    }
}

/// A escolha de "Capturas e gravação de tela" do Android (`secureScreen`); sem escolha, vale o bloqueio do app. O iOS não impede
/// capturas de tela: com a opção ligada, o conteúdo fica coberto na prévia da lista de apps e enquanto a tela está sendo gravada
/// ou espelhada (`SecureCover`, em `PapoApp.swift`).
private struct CoverToggle: View {
    let lock: AppLock
    @StateObject private var secure: FlowValue<Bool?>
    @StateObject private var lockEnabled: FlowValue<Bool>

    init(lock: AppLock) {
        self.lock = lock
        _secure = StateObject(wrappedValue: FlowValue(lock.secureScreen, Kt.optionalBool))
        _lockEnabled = StateObject(wrappedValue: FlowValue(lock.lockEnabled, Kt.bool))
    }

    var body: some View {
        Toggle(L("ios_privacy_cover"), isOn: Binding(
            get: { secure.value ?? lockEnabled.value },
            set: { lock.setSecureScreen(enabled: $0) }
        ))
        .accessibilityIdentifier("settings.cover")
    }
}

/// As notificações do sistema: pedir a permissão, ou abrir os Ajustes quando o iPhone a negou. Sem push nesta versão.
private struct NotificationSection: View {
    let permission: NotificationPermission
    @StateObject private var granted: FlowValue<Bool>

    init(permission: NotificationPermission) {
        self.permission = permission
        _granted = StateObject(wrappedValue: FlowValue(permission.granted, Kt.bool))
    }

    var body: some View {
        Section {
            if granted.value {
                Label(L("notif_system_permission_title"), systemImage: "bell.badge")
            } else if permission.canRequest {
                Button(L("notif_system_permission_allow")) {
                    Task { _ = try? await permission.request() }
                }
                .accessibilityIdentifier("settings.notifications")
            } else {
                Text(L("ios_notif_denied_title")).foregroundStyle(Brand.error)
                Button(L("ios_notif_open_settings")) { permission.openSettings() }
            }
        } header: {
            Text(L("notif_system_permission_title"))
        } footer: {
            Text(L("ios_notif_body"))
        }
        .onAppear { permission.refresh() }
    }
}

/// Um item das configurações: o título e, embaixo, o resumo de uma linha que o Android mostra.
struct SettingsRowLabel: View {
    let title: String
    let summary: String?
    var destructive = false

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).foregroundStyle(destructive ? Brand.error : Color.primary)
            if let summary, !summary.isEmpty {
                Text(summary).font(.caption).foregroundStyle(Brand.muted)
            }
        }
    }
}

/// O que os resumos da lista leem e que muda fora dela: o tema, o toque duplo, as atualizações e a chave dos GIFs.
@MainActor
final class SettingsSummaries: ObservableObject {
    let theme: FlowValue<ThemeSpec?>
    let doubleTap: FlowValue<DoubleTapChoice?>
    let updates: FlowValue<UpdateState?>
    let gifsOwn: FlowValue<Bool>
    let gifsAvailable: FlowValue<Bool>
    private var watching: [AnyCancellable] = []

    init(graph: AppGraph, app: AppSession) {
        theme = FlowValue(IosTheme.shared.spec(graph: graph)) { $0 as? ThemeSpec }
        doubleTap = FlowValue(graph.doubleTap.choice) { $0 as? DoubleTapChoice }
        updates = FlowValue(IosUpdates.shared.state(graph: graph)) { $0 as? UpdateState }
        if let own = Klipy.shared.ownKey(app: app) {
            gifsOwn = FlowValue(own, Kt.bool)
        } else {
            gifsOwn = FlowValue(Klipy.shared.available(graph: graph)) { _ in false }
        }
        gifsAvailable = FlowValue(Klipy.shared.available(graph: graph), Kt.bool)
        watching = [
            theme.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() },
            doubleTap.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() },
            updates.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() },
            gifsOwn.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() },
            gifsAvailable.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() },
        ]
    }
}

/// O item "Notificações" da conta (o nível, o silêncio e as menções do servidor). A `ServerNotificationsView` traz a própria
/// `NavigationStack`, então abre em folha, não como destino de um `NavigationLink`.
private struct ServerNotificationsLink: View {
    let session: AccountSession
    @State private var open = false

    var body: some View {
        Button { open = true } label: {
            SettingsRowLabel(title: L("notif_account_section"), summary: L("notif_account_open"))
        }
        .accessibilityIdentifier("settings.accountNotifications")
        .sheet(isPresented: $open) { ServerNotificationsView(session: session) { open = false } }
    }
}

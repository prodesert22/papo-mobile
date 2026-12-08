import Shared
import SwiftUI

/// Os ajustes que o iOS tem por enquanto: o bloqueio com Face ID, quando bloquear, sair da conta ativa e a versão.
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

    @State private var changing = false
    @State private var lockProblem: String?
    @State private var confirmSignOut = false
    @State private var editingProfile = false
    @State private var administering = false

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
                    Text(L("ios_settings_cover_body"))
                }

                Section(account.label ?? account.serverName) {
                    Text("@\(account.username) · \(account.server.display)").foregroundStyle(Brand.muted)
                    if app.accounts.session(accountId: account.id) != nil {
                        Button(L("profile_edit_action")) { editingProfile = true }
                            .accessibilityIdentifier("settings.editProfile")
                    }
                    Button(L("account_remove"), role: .destructive) { confirmSignOut = true }
                        .accessibilityIdentifier("settings.signOut")
                }

                if let session = app.accounts.session(accountId: account.id) {
                    Section {
                        if !account.sessionExpired, AdminScreens.shared.canAdminister(session: session) {
                            Button { administering = true } label: {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(L("admin_title")).foregroundStyle(.primary)
                                    Text(L("admin_entry_summary")).font(.caption).foregroundStyle(Brand.muted)
                                }
                            }
                            .accessibilityIdentifier("settings.admin")
                            .sheet(isPresented: $administering) {
                                AdminView(graph: graph, session: session) { administering = false }
                            }
                        }
                        NavigationLink(L("settings_account_local")) { AccountLocalView(accounts: app.accounts, account: account) }
                        NavigationLink(L("settings_server_theme")) {
                            ServerAppearanceView(graph: graph, session: session, title: L("settings_server_theme"))
                        }
                        NavigationLink(L("account_devices")) { DevicesView(session: session) }
                        NavigationLink(L("blocked_title")) { BlockedUsersView(session: session) }
                            .accessibilityIdentifier("settings.blocked")
                        NavigationLink(L("password_change_title")) { ChangePasswordView(accounts: app.accounts, session: session) }
                        NavigationLink(L("settings_double_tap")) { DoubleTapView(graph: graph, session: session) }
                    }
                }

                Section {
                    NavigationLink(L("settings_appearance")) { AppearanceView(graph: graph) }
                        .accessibilityIdentifier("settings.appearance")
                    NavigationLink(L("storage_auto_title")) { AutoDownloadView(graph: graph) }
                        .accessibilityIdentifier("settings.autoDownload")
                    NavigationLink(L("settings_gifs")) { KlipyKeyView(graph: graph, app: app) }
                        .accessibilityIdentifier("settings.gifs")
                    // O idioma do app no iOS fica nos Ajustes do sistema (idioma por app), não numa escolha dentro dele.
                    Button(L("settings_language")) {
                        if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
                    }
                }

                UpdateSection(graph: graph)

                Section(L("settings_about")) {
                    Text(L("settings_version", graph.appVersion))
                    Text(L("settings_storage_body")).font(.footnote).foregroundStyle(Brand.muted)
                    Text(L("about_license_notice")).font(.footnote).foregroundStyle(Brand.muted)
                    NavigationLink(L("licenses_title")) { LicensesView() }
                        .accessibilityIdentifier("settings.licenses")
                    if let source = URL(string: "https://github.com/prodesert22/papo-mobile") {
                        Link(source.absoluteString, destination: source).font(.footnote)
                    }
                }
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
            .alert(L("account_remove_title", account.label ?? account.serverName), isPresented: $confirmSignOut) {
                Button(L("account_remove_confirm"), role: .destructive) {
                    onClose()
                    app.accounts.signOutInBackground(accountId: account.id)
                }
                Button(L("action_cancel"), role: .cancel) {}
            } message: {
                Text(L("account_remove_body"))
            }
        }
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

/// A capa da prévia na lista de apps: a mesma escolha de "Capturas e gravação de tela" do Android (`secureScreen`); sem
/// escolha, vale o bloqueio do app.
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
        Toggle(L("ios_settings_cover"), isOn: Binding(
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

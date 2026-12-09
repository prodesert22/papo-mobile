import Shared
import SwiftUI

/// Entrar num servidor, como a `AddServerModel` do Compose: endereço, aviso de conexão sem criptografia, senha do servidor
/// fechado e, por fim, entrar ou criar a conta. "Redefinir senha com um link" (na entrada, não no cadastro) leva ao passo da senha
/// nova: o link que o dono do servidor gerou é colado ali, como no Android. O link é um endereço de site (o contrato não diz qual),
/// não um endereço do app: sem Universal Links (um app de sideload não tem o Associated Domains), tocar nele não abre o Papo.
struct AddServerView: View {
    @StateObject private var screen: AddServerModel
    /// A conta foi gravada; quem abriu a tela a fecha.
    let onDone: () -> Void
    /// Fechar sem entrar; nulo quando a tela é a primeira do app (não há para onde voltar).
    let onCancel: (() -> Void)?

    init(
        accounts: AccountManager,
        address: String? = nil,
        username: String? = nil,
        onDone: @escaping () -> Void,
        onCancel: (() -> Void)?
    ) {
        _screen = StateObject(wrappedValue: AddServerModel(accounts: accounts, address: address, username: username))
        self.onDone = onDone
        self.onCancel = onCancel
    }

    var body: some View {
        AddServerContent(screen: screen, state: screen.state, onDone: onDone, onCancel: onCancel)
    }
}

/// O ViewModel do Kotlin e o estado dele, donos do que a tela mostra.
@MainActor
final class AddServerModel: ObservableObject {
    let handle: AddServerHandle
    let state: FlowValue<AddServerState>

    var viewModel: AddServerViewModel { handle.viewModel }

    init(accounts: AccountManager, address: String?, username: String?) {
        handle = Screens.shared.addServer(accounts: accounts, address: address, username: username)
        state = FlowValue(handle.viewModel.state) { $0 as! AddServerState }
    }

    deinit {
        handle.close()
    }
}

private struct AddServerContent: View {
    let screen: AddServerModel
    @ObservedObject var state: FlowValue<AddServerState>
    let onDone: () -> Void
    let onCancel: (() -> Void)?

    @State private var address = ""
    @State private var serverPassword = ""
    @State private var username = ""
    @State private var password = ""
    @State private var showPassword = false
    @State private var seeded = false
    /// O link de redefinição e a senha nova, só neste estado e no do ViewModel: nunca num estado salvo, log ou mensagem.
    @State private var resetLink = ""
    @State private var newPassword = ""
    @State private var newPasswordRepeat = ""

    private var vm: AddServerViewModel { screen.viewModel }
    private var current: AddServerState { state.value }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    switch current.step {
                    case AddServerStep.insecurewarning: insecure
                    case AddServerStep.serverpassword: closedServer
                    case AddServerStep.credentials: credentials
                    case AddServerStep.resetpassword: resetStep
                    default: addressStep
                    }
                    if let error = current.error {
                        Text(errorText(error))
                            .foregroundStyle(Brand.error)
                            .accessibilityIdentifier("addServer.error")
                    }
                    if current.busy {
                        ProgressView().frame(maxWidth: .infinity)
                    }
                }
                .padding(24)
            }
            .scrollDismissesKeyboard(.interactively)
            .background(Brand.background.ignoresSafeArea())
            .navigationTitle(L("add_server_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    if current.step != AddServerStep.address {
                        Button(L("action_back")) { _ = vm.back() }
                    } else if let onCancel {
                        Button(L("action_cancel"), action: onCancel)
                    }
                }
            }
        }
        .onChange(of: current.done != nil) { _, done in
            if done { onDone() }
        }
        // O ViewModel apaga a senha ao entrar e o link e as senhas novas ao enviar e ao voltar: os campos daqui os seguem.
        .onChange(of: current.passwordWasReset) { _, reset in
            if reset {
                password = ""
                showPassword = false
            }
        }
        .onChange(of: current.resetLink) { _, value in if value.isEmpty { resetLink = "" } }
        .onChange(of: current.newPassword) { _, value in if value.isEmpty { newPassword = "" } }
        .onChange(of: current.newPasswordRepeat) { _, value in if value.isEmpty { newPasswordRepeat = "" } }
        .onAppear {
            // Entrar de novo numa conta: o ViewModel já nasce com o endereço e o usuário.
            guard !seeded else { return }
            seeded = true
            address = current.address
            username = current.username
        }
    }

    // MARK: - Passos

    private var addressStep: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text(L("welcome_title")).font(.title.weight(.semibold))
            Text(L("welcome_body")).foregroundStyle(Brand.muted)
            TextField(L("add_server_address_hint"), text: $address)
                .textContentType(.URL)
                .keyboardType(.URL)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .submitLabel(.go)
                .onSubmit(find)
                .onChange(of: address) { _, value in vm.setAddress(value: value) }
                .padding(12)
                .background(Brand.surfaceVariant, in: RoundedRectangle(cornerRadius: 12))
                .accessibilityLabel(L("add_server_address"))
                .accessibilityIdentifier("addServer.address")
            primary(L("add_server_find"), id: "addServer.find", enabled: !address.trimmingCharacters(in: .whitespaces).isEmpty, action: find)
        }
    }

    private var insecure: some View {
        VStack(alignment: .leading, spacing: 16) {
            Label(L("add_server_insecure_title"), systemImage: "exclamationmark.triangle.fill")
                .font(.title2.weight(.semibold))
                .foregroundStyle(Brand.error)
            Text(L("add_server_insecure_body"))
            primary(L("add_server_insecure_accept"), id: "addServer.acceptInsecure", enabled: true) { vm.acceptInsecure() }
            Button(L("add_server_change")) { _ = vm.back() }
        }
    }

    private var closedServer: some View {
        VStack(alignment: .leading, spacing: 16) {
            serverHeader
            Text(L("add_server_password_title")).font(.title2.weight(.semibold))
            Text(L("add_server_password_body")).foregroundStyle(Brand.muted)
            SecureField(L("add_server_password_label"), text: $serverPassword)
                .onChange(of: serverPassword) { _, value in vm.setServerPassword(value: value) }
                .submitLabel(.continue)
                .onSubmit { vm.submitServerPassword() }
                .padding(12)
                .background(Brand.surfaceVariant, in: RoundedRectangle(cornerRadius: 12))
                .accessibilityIdentifier("addServer.serverPassword")
            primary(L("action_continue"), id: "addServer.submitServerPassword", enabled: !serverPassword.isEmpty) {
                vm.submitServerPassword()
            }
        }
    }

    private var credentials: some View {
        VStack(alignment: .leading, spacing: 16) {
            serverHeader
            Picker("", selection: Binding(
                get: { current.mode == CredentialsMode.register_ ? 1 : 0 },
                set: { vm.setMode(value: $0 == 1 ? CredentialsMode.register_ : CredentialsMode.login) }
            )) {
                Text(L("login_tab")).tag(0)
                Text(L("register_tab")).tag(1)
            }
            .pickerStyle(.segmented)
            if current.passwordWasReset {
                Text(L("reset_done")).foregroundStyle(Brand.accent)
            }
            TextField(L("login_username"), text: $username)
                .textContentType(.username)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .onChange(of: username) { _, value in vm.setUsername(value: value) }
                .padding(12)
                .background(Brand.surfaceVariant, in: RoundedRectangle(cornerRadius: 12))
                .accessibilityIdentifier("addServer.username")
            HStack {
                Group {
                    if showPassword {
                        TextField(L("login_password"), text: $password)
                    } else {
                        SecureField(L("login_password"), text: $password)
                    }
                }
                .textContentType(current.mode == CredentialsMode.register_ ? .newPassword : .password)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .submitLabel(.go)
                .onSubmit(submit)
                .onChange(of: password) { _, value in vm.setPassword(value: value) }
                .accessibilityIdentifier("addServer.password")
                Button {
                    showPassword.toggle()
                } label: {
                    Image(systemName: showPassword ? "eye.slash" : "eye")
                }
                .accessibilityLabel(showPassword ? L("password_hide") : L("password_show"))
            }
            .padding(12)
            .background(Brand.surfaceVariant, in: RoundedRectangle(cornerRadius: 12))
            if current.mode == CredentialsMode.register_ {
                Text(L("register_password_rule")).font(.footnote).foregroundStyle(Brand.muted)
            }
            primary(
                current.mode == CredentialsMode.register_ ? L("register_submit") : L("login_submit"),
                id: "addServer.submit",
                enabled: !username.isEmpty && !password.isEmpty,
                action: submit
            )
            if current.mode == CredentialsMode.login {
                Button(L("reset_open")) { vm.openReset() }
                    .frame(maxWidth: .infinity)
                    .disabled(current.busy)
                    .accessibilityIdentifier("addServer.resetOpen")
            }
        }
    }

    /// A senha nova com o link de redefinição que o dono do servidor gerou (o `ResetPasswordStep` do Android). O token do link vai
    /// só ao servidor em que a pessoa está entrando; um link com o endereço de outra conta dela mostra os dois e só envia no
    /// segundo toque. Nada é repetido sozinho: as rotas de autenticação têm limite por endereço.
    private var resetStep: some View {
        let outcome = current.resetOutcome
        let check = (outcome as? ResetOutcomeCheck)?.check
        return VStack(alignment: .leading, spacing: 16) {
            serverHeader
            Text(L("reset_title")).font(.title2.weight(.semibold))
            Text(L("reset_body")).foregroundStyle(Brand.muted)
            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    TextField(L("reset_link"), text: $resetLink)
                        .keyboardType(.URL)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .submitLabel(.next)
                        .onChange(of: resetLink) { _, value in vm.setResetLink(value: value) }
                        .accessibilityIdentifier("addServer.resetLink")
                    // O botão do sistema cola sem o aviso "Permitir colar" que o campo comum pede no iOS.
                    PasteButton(payloadType: String.self) { pasted in
                        DispatchQueue.main.async {
                            if let text = pasted.first { resetLink = text.trimmingCharacters(in: .whitespacesAndNewlines) }
                        }
                    }
                    .labelStyle(.iconOnly)
                    .buttonBorderShape(.capsule)
                    .accessibilityIdentifier("addServer.resetPaste")
                }
                .padding(12)
                .background(Brand.surfaceVariant, in: RoundedRectangle(cornerRadius: 12))
                if outcome is ResetOutcomeInvalidLink {
                    Text(L("reset_link_invalid")).font(.footnote).foregroundStyle(Brand.error)
                }
            }
            VStack(alignment: .leading, spacing: 6) {
                SecureField(L("password_new"), text: $newPassword)
                    .textContentType(.newPassword)
                    .submitLabel(.next)
                    .onChange(of: newPassword) { _, value in vm.setNewPassword(value: value) }
                    .padding(12)
                    .background(Brand.surfaceVariant, in: RoundedRectangle(cornerRadius: 12))
                    .accessibilityIdentifier("addServer.newPassword")
                if check is PasswordCheckWeak, let text = passwordCheckText(check) {
                    Text(text).font(.footnote).foregroundStyle(Brand.error)
                } else {
                    Text(L("password_rules")).font(.footnote).foregroundStyle(Brand.muted)
                }
            }
            VStack(alignment: .leading, spacing: 6) {
                SecureField(L("password_repeat"), text: $newPasswordRepeat)
                    .textContentType(.newPassword)
                    .submitLabel(.go)
                    .onSubmit { vm.submitReset() }
                    .onChange(of: newPasswordRepeat) { _, value in vm.setNewPasswordRepeat(value: value) }
                    .padding(12)
                    .background(Brand.surfaceVariant, in: RoundedRectangle(cornerRadius: 12))
                    .accessibilityIdentifier("addServer.newPasswordRepeat")
                if check is PasswordCheckMismatch, let text = passwordCheckText(check) {
                    Text(text).font(.footnote).foregroundStyle(Brand.error)
                }
            }
            if let message = resetMessage(outcome) {
                Text(message).foregroundStyle(Brand.error).accessibilityIdentifier("addServer.resetError")
            }
            if let probe = current.probe {
                Text(L("reset_destination", probe.url.host)).font(.footnote).foregroundStyle(Brand.muted)
            }
            primary(
                outcome is ResetOutcomeOtherAccountLink ? L("reset_submit_anyway") : L("reset_submit"),
                id: "addServer.resetSubmit",
                enabled: !resetLink.trimmingCharacters(in: .whitespaces).isEmpty && !newPassword.isEmpty && !newPasswordRepeat.isEmpty
            ) { vm.submitReset() }
        }
    }

    /// O que falta à senha nova, numa frase (`PasswordCheck.text()` do Android); nil quando está certa.
    private func passwordCheckText(_ check: PasswordCheck?) -> String? {
        guard let check else { return nil }
        let keys = SettingsScreens.shared.passwordProblems(check: check)
        return keys.isEmpty ? nil : keys.map { L($0) }.joined(separator: " ")
    }

    /// O que a redefinição deixou além dos campos: o aviso do link de outra conta, o link gasto ou a falha do pedido.
    private func resetMessage(_ outcome: ResetOutcome?) -> String? {
        switch outcome {
        case let other as ResetOutcomeOtherAccountLink: return L("reset_other_account", other.linkHost, other.serverHost)
        case is ResetOutcomeGone: return L("reset_gone")
        case let failed as ResetOutcomeFailed: return mutationText(failed.result, uncertain: L("reset_uncertain"))
        default: return nil
        }
    }

    @ViewBuilder
    private var serverHeader: some View {
        if let probe = current.probe {
            VStack(alignment: .leading, spacing: 4) {
                Text(probe.info.name.isEmpty ? probe.url.display : probe.info.name).font(.headline)
                Text(probe.url.display).font(.footnote).foregroundStyle(Brand.muted)
            }
        }
    }

    private func primary(_ title: String, id: String, enabled: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title).frame(maxWidth: .infinity, minHeight: 44)
        }
        .buttonStyle(.borderedProminent)
        .disabled(!enabled || current.busy)
        .accessibilityIdentifier(id)
    }

    private func find() {
        vm.setAddress(value: address)
        vm.findServer()
    }

    private func submit() {
        guard !username.isEmpty, !password.isEmpty else { return }
        vm.submitCredentials()
    }
}

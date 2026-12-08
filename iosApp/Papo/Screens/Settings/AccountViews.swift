import Shared
import SwiftUI

/// O apelido e a cor locais da conta (só neste aparelho), que aparecem no lugar do nome do servidor.
struct AccountLocalView: View {
    let accounts: AccountManager
    let account: Account
    @State private var label: String
    @State private var color: Int32?

    init(accounts: AccountManager, account: Account) {
        self.accounts = accounts
        self.account = account
        _label = State(initialValue: account.label ?? "")
        _color = State(initialValue: account.color?.int32Value)
    }

    var body: some View {
        Form {
            Section {
                TextField(L("account_label_hint"), text: $label)
                    .onSubmit { accounts.setLabel(accountId: account.id, label: label) }
                    .onChange(of: label) { _, value in accounts.setLabel(accountId: account.id, label: value) }
            } header: {
                Text(L("account_label"))
            } footer: {
                Text(L("account_label_help"))
            }
            Section(L("account_color")) {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 40), spacing: 10)], spacing: 10) {
                    Button { pick(nil) } label: {
                        Circle().strokeBorder(Brand.muted, lineWidth: 1.5)
                            .overlay(Image(systemName: color == nil ? "checkmark" : "slash.circle").foregroundStyle(Brand.muted))
                            .frame(width: 36, height: 36)
                    }
                    .accessibilityLabel(L("account_color_none"))
                    ForEach(IosAccounts.shared.colors().map { $0.int32Value }, id: \.self) { argb in
                        Button { pick(argb) } label: {
                            Circle().fill(Color(uiColor: UIColor(rgb: UInt32(bitPattern: argb))))
                                .overlay(color == argb ? Image(systemName: "checkmark").foregroundStyle(.white) : nil)
                                .frame(width: 36, height: 36)
                        }
                    }
                }
                .buttonStyle(.plain)
                .padding(.vertical, 4)
            }
        }
        .navigationTitle(L("settings_account_local"))
    }

    private func pick(_ argb: Int32?) {
        color = argb
        accounts.setColor(accountId: account.id, color: argb.map { KotlinInt(int: $0) })
    }
}

/// Os aparelhos com sessão aberta na conta, com o desconectar de cada um e de todos (inclusive este).
struct DevicesView: View {
    let session: AccountSession
    @State private var devices: [ConnectionDto]?
    @State private var error: UiError?
    @State private var confirmAll = false

    var body: some View {
        List {
            if let error { Text(errorText(error)).foregroundStyle(Brand.error) }
            if devices?.isEmpty == true { Text(L("account_devices_empty")).foregroundStyle(Brand.muted) }
            ForEach(devices ?? [], id: \.id) { connection in
                HStack {
                    Image(systemName: "iphone").foregroundStyle(Brand.muted)
                    Text(L("account_device_since", IosAccounts.shared.since(connection: connection))).font(.subheadline)
                    Spacer()
                    Button(L("account_device_drop"), role: .destructive) {
                        Task {
                            error = try? await IosAccounts.shared.drop(session: session, connectionId: connection.id)
                            await load()
                        }
                    }
                    .buttonStyle(.bordered)
                }
            }
            if devices?.isEmpty == false {
                Button(L("account_devices_drop_all"), role: .destructive) { confirmAll = true }
            }
            if devices == nil && error == nil { ProgressView().frame(maxWidth: .infinity) }
        }
        .navigationTitle(L("account_devices"))
        .task { await load() }
        .refreshable { await load() }
        .alert(L("account_devices_drop_all"), isPresented: $confirmAll) {
            Button(L("account_devices_drop_all"), role: .destructive) {
                Task {
                    error = try? await IosAccounts.shared.drop(session: session, connectionId: "ALL")
                    await load()
                }
            }
            Button(L("action_cancel"), role: .cancel) {}
        } message: {
            Text(L("account_devices_drop_all_body"))
        }
    }

    private func load() async {
        guard let result = try? await IosAccounts.shared.devices(session: session) else { return }
        devices = result.devices
        if result.error != nil { error = result.error }
    }
}

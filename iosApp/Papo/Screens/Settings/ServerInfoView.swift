import Shared
import SwiftUI

/// "Informações do servidor" da conta, para qualquer pessoa (a `ServerSection` do Android): ícone, nome, endereço com "Copiar
/// endereço" e os dados do `GET /server` (público ou fechado, dono, membros, canais, cargos e quando foi criado). O pedido sai
/// uma vez ao abrir e depois só a cada toque em "Tentar de novo" (regra 15); sem rede, o cabeçalho segue com o que está no
/// registro e o erro vem marcado. Nome, endereço e dono são texto simples, nunca interpretados (regra 6).
struct ServerInfoView: View {
    let accounts: AccountManager
    let account: Account
    @State private var info: ServerDto?
    @State private var error: UiError?
    @State private var loading = true
    /// Cada toque em "Tentar de novo" é um pedido novo; nenhum se repete sozinho.
    @State private var attempt = 0
    @State private var copied = false

    var body: some View {
        List {
            header
            if loading && info == nil {
                ProgressView().frame(maxWidth: .infinity)
            }
            if let error {
                Section {
                    Text(errorText(error)).foregroundStyle(Brand.error)
                    Text(info == nil ? L("server_stale") : L("server_info_stale")).font(.footnote).foregroundStyle(Brand.muted)
                    Button(L("action_retry")) { attempt += 1 }.disabled(loading)
                }
            }
            if let info {
                details(info)
            }
        }
        .navigationTitle(L("settings_server_info"))
        .task(id: attempt) { await load() }
        // A confirmação some depois de uns segundos; um toque novo não é apagado pela espera do anterior.
        .task(id: copied) {
            guard copied else { return }
            try? await Task.sleep(nanoseconds: 3_000_000_000)
            guard !Task.isCancelled else { return }
            copied = false
        }
    }

    private var header: some View {
        Section {
            VStack(spacing: 8) {
                icon
                Text(account.serverName).font(.title2.weight(.semibold)).multilineTextAlignment(.center)
                Text(account.server.display).font(.subheadline).foregroundStyle(Brand.muted).multilineTextAlignment(.center)
                if !account.server.isSecure {
                    Label(L("add_server_insecure_title"), systemImage: "exclamationmark.triangle.fill")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(Brand.error)
                    Text(L("add_server_insecure_body")).font(.footnote).foregroundStyle(Brand.muted).multilineTextAlignment(.center)
                }
                Button {
                    // O endereço inteiro, com o esquema: é o que se cola para adicionar o servidor em outro aparelho.
                    UIPasteboard.general.string = account.server.value
                    copied = true
                } label: {
                    Label(L("server_copy_address"), systemImage: "doc.on.doc")
                }
                .buttonStyle(.bordered)
                .accessibilityIdentifier("serverInfo.copy")
                if copied {
                    Text(L("server_address_copied")).font(.footnote).foregroundStyle(Brand.accent)
                }
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 8)
        }
    }

    /// O ícone do servidor, ou a inicial do nome enquanto ele não tem um.
    @ViewBuilder
    private var icon: some View {
        let image = account.serverIcon.flatMap { UIImage(data: Bytes.shared.toData(bytes: $0)) }
        ZStack {
            RoundedRectangle(cornerRadius: 18).fill(Brand.surfaceVariant)
            if let image {
                Image(uiImage: image).resizable().scaledToFill()
            } else {
                Text(String(account.serverName.prefix(1)).uppercased()).font(.title.weight(.bold)).foregroundStyle(Brand.muted)
            }
        }
        .frame(width: 72, height: 72)
        .clipShape(RoundedRectangle(cornerRadius: 18))
        .accessibilityHidden(true)
    }

    private func details(_ server: ServerDto) -> some View {
        Section(L("server_info_section")) {
            Label(server.public_ ? L("server_public") : L("server_closed"), systemImage: server.public_ ? "globe" : "lock")
            if let owner = IosServerInfo.shared.owner(server: server) {
                Label(L("server_owner", owner), systemImage: "person")
            }
            Label(Lp("members_count", Int(server.memberCount)), systemImage: "person.2")
            Label(Lp("server_channels", Int(server.channelCount)), systemImage: "number")
            Label(Lp("server_roles", Int(server.roleCount)), systemImage: "shield")
            if let created = IosServerInfo.shared.createdAt(server: server) {
                Label(L("server_created", created), systemImage: "calendar")
            }
        }
    }

    private func load() async {
        loading = true
        if let result = try? await IosServerInfo.shared.refresh(accounts: accounts, accountId: account.id) {
            // Sem sessão não há o que pedir (os dois nulos): fica o que já se sabia.
            if let server = result.server { info = server }
            error = result.error
        }
        loading = false
    }
}

import Shared
import SwiftUI
import UniformTypeIdentifiers

/// A barra de servidores do Android, no topo do início: um ícone por conta (o do servidor, ou a inicial na cor da conta), com o
/// ponto de não lida e o número de menções. O toque troca de conta; segurar abre as ações do servidor (marcar como lido,
/// silenciar, mover, sair, apagar); arrastar um ícone sobre outro muda a ordem, que vale para o app inteiro.
struct ServerBarView: View {
    let app: AppSession
    let accounts: [Account]
    let active: Account
    let onAdd: () -> Void

    @State private var dragging: String?
    @State private var confirm: ServerConfirm?
    @State private var problem: UiError?

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 10) {
                ForEach(Array(accounts.enumerated()), id: \.element.id) { index, account in
                    ServerIcon(app: app, account: account, selected: account.id == active.id)
                        .onTapGesture { app.accounts.select(accountId: account.id) }
                        .contextMenu { menu(account, index: index) }
                        .onDrag {
                            dragging = account.id
                            return NSItemProvider(object: account.id as NSString)
                        }
                        .onDrop(of: [UTType.plainText], delegate: ServerDrop(target: account.id, order: accounts.map(\.id), dragging: $dragging) {
                            app.accounts.reorder(ids: $0)
                        })
                        .accessibilityAction(named: Text(L("rail_move_up"))) { move(index, by: -1) }
                        .accessibilityAction(named: Text(L("rail_move_down"))) { move(index, by: 1) }
                }
                Button(action: onAdd) {
                    Image(systemName: "plus")
                        .font(.title3.weight(.semibold))
                        .frame(width: 44, height: 44)
                        .background(Brand.surfaceVariant, in: Circle())
                }
                .accessibilityLabel(L("rail_add"))
                .accessibilityIdentifier("home.addAccount.bar")
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 6)
        }
        .alert(confirmTitle, isPresented: Binding(get: { confirm != nil }, set: { if !$0 { confirm = nil } })) {
            if let confirm {
                Button(confirm.delete ? L("account_delete_confirm") : L("account_remove_confirm"), role: .destructive) {
                    if confirm.delete {
                        app.accounts.removeInBackground(accountId: confirm.account.id)
                    } else {
                        app.accounts.signOutInBackground(accountId: confirm.account.id)
                    }
                    self.confirm = nil
                }
            }
            Button(L("action_cancel"), role: .cancel) { confirm = nil }
        } message: {
            if let confirm { Text(confirm.delete ? L("account_delete_body") : L("account_remove_body")) }
        }
        .alert(problem.map(errorText) ?? "", isPresented: Binding(get: { problem != nil }, set: { if !$0 { problem = nil } })) {
            Button(L("action_close")) { problem = nil }
        }
    }

    private var confirmTitle: String {
        guard let confirm else { return "" }
        return confirm.delete ? L("account_delete_title", confirm.account.handle) : L("account_remove_title", confirm.account.handle)
    }

    @ViewBuilder
    private func menu(_ account: Account, index: Int) -> some View {
        let session = app.accounts.session(accountId: account.id)
        if let session, !account.sessionExpired {
            ServerMenuItems(session: session) { problem = $0 }
        }
        if index > 0 {
            Button { move(index, by: -1) } label: { Label(L("rail_move_up"), systemImage: "arrow.left") }
        }
        if index < accounts.count - 1 {
            Button { move(index, by: 1) } label: { Label(L("rail_move_down"), systemImage: "arrow.right") }
        }
        if !account.signedOut {
            Button { confirm = ServerConfirm(account: account, delete: false) } label: {
                Label(L("rail_menu_sign_out"), systemImage: "rectangle.portrait.and.arrow.right")
            }
        }
        Button(role: .destructive) { confirm = ServerConfirm(account: account, delete: true) } label: {
            Label(L("account_delete"), systemImage: "trash")
        }
    }

    private func move(_ index: Int, by step: Int) {
        var ids = accounts.map(\.id)
        let target = index + step
        guard ids.indices.contains(index), ids.indices.contains(target) else { return }
        ids.swapAt(index, target)
        app.accounts.reorder(ids: ids)
    }
}

private struct ServerConfirm {
    let account: Account
    let delete: Bool
}

/// As ações que dependem da sessão: marcar tudo como lido (só com algo não lido) e silenciar ou reativar o servidor.
private struct ServerMenuItems: View {
    let session: AccountSession
    let onError: (UiError) -> Void
    @StateObject private var badge: FlowStream<ServerBadge?>

    init(session: AccountSession, onError: @escaping (UiError) -> Void) {
        self.session = session
        self.onError = onError
        _badge = StateObject(wrappedValue: FlowStream(ServerBar.shared.badge(session: session), initial: nil) { $0 as? ServerBadge })
    }

    var body: some View {
        if let ids = badge.value?.toMarkRead, !ids.isEmpty {
            Button {
                ServerBar.shared.markRead(session: session, ids: ids) { error in
                    DispatchQueue.main.async { onError(error) }
                }
            } label: { Label(L("channel_mark_read"), systemImage: "checkmark.circle") }
        }
        if badge.value?.muted == true {
            Button { ServerBar.shared.unmute(session: session) } label: {
                Label("\(L("notif_mute_server")) · \(L("notif_unmute"))", systemImage: "bell")
            }
        } else {
            Menu {
                ForEach(ServerBar.shared.durations(), id: \.self) { duration in
                    Button(Self.label(duration)) { ServerBar.shared.mute(session: session, duration: duration) }
                }
            } label: { Label(L("notif_mute_server"), systemImage: "bell.slash") }
        }
    }

    static func label(_ duration: MuteDuration) -> String {
        switch duration {
        case MuteDuration.minutes15: return L("notif_mute_15m")
        case MuteDuration.hour1: return L("notif_mute_1h")
        case MuteDuration.hours3: return L("notif_mute_3h")
        case MuteDuration.hours8: return L("notif_mute_8h")
        case MuteDuration.hours24: return L("notif_mute_24h")
        default: return L("notif_mute_forever")
        }
    }
}

/// Um servidor da barra: o ícone, o anel da conta ativa, o ponto de não lida ou o número de menções.
private struct ServerIcon: View {
    let account: Account
    let selected: Bool
    @StateObject private var badge: FlowStream<ServerBadge?>

    init(app: AppSession, account: Account, selected: Bool) {
        self.account = account
        self.selected = selected
        if let session = app.accounts.session(accountId: account.id), !account.sessionExpired {
            _badge = StateObject(wrappedValue: FlowStream(ServerBar.shared.badge(session: session), initial: nil) { $0 as? ServerBadge })
        } else {
            _badge = StateObject(wrappedValue: FlowStream(ServerBar.shared.noBadge(), initial: nil) { $0 as? ServerBadge })
        }
    }

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: selected ? 14 : 22, style: .continuous)
        ZStack {
            if let data = ServerBar.shared.icon(account: account), let image = UIImage(data: data) {
                Image(uiImage: image).resizable().scaledToFill()
            } else {
                accent.opacity(0.85)
                Text(String(account.title.prefix(1)).uppercased()).font(.headline).foregroundStyle(.white)
            }
        }
        .frame(width: 44, height: 44)
        .clipShape(shape)
        .overlay(shape.stroke(selected ? Brand.accent : .clear, lineWidth: 2.5).padding(-3))
        .overlay(alignment: .topTrailing) { marker }
        .opacity(account.sessionExpired ? 0.55 : 1)
        .padding(3)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(label)
        .accessibilityAddTraits(selected ? [.isButton, .isSelected] : .isButton)
        .accessibilityHint(L("rail_menu_label"))
    }

    @ViewBuilder
    private var marker: some View {
        if let mentions = badge.value?.mentions {
            Text(mentions).font(.caption2.weight(.bold)).foregroundStyle(.white)
                .padding(.horizontal, 5).padding(.vertical, 1)
                .background(Color.red, in: Capsule())
                .offset(x: 4, y: -4)
        } else if badge.value?.unread == true || account.sessionExpired {
            Circle().fill(account.sessionExpired ? Color.red : Brand.accent).frame(width: 10, height: 10).offset(x: 2, y: -2)
        }
    }

    private var accent: Color {
        guard let color = account.color?.int32Value else { return Brand.accent }
        return Color(uiColor: UIColor(rgb: UInt32(bitPattern: color)))
    }

    private var label: String {
        var text = account.handle
        if let name = account.label, !name.isEmpty { text += " (\(name))" }
        if let mentions = badge.value?.mentions {
            text += L("rail_mentions", mentions)
        } else if badge.value?.unread == true {
            text += L("rail_unread")
        }
        return text
    }
}

/// Soltar um ícone sobre outro: o arrastado passa a ocupar o lugar do alvo.
private struct ServerDrop: DropDelegate {
    let target: String
    let order: [String]
    @Binding var dragging: String?
    let onReorder: ([String]) -> Void

    func performDrop(info: DropInfo) -> Bool {
        defer { dragging = nil }
        guard let dragging, dragging != target,
              let from = order.firstIndex(of: dragging), let to = order.firstIndex(of: target) else { return false }
        var next = order
        next.remove(at: from)
        next.insert(dragging, at: to)
        onReorder(next)
        return true
    }

    func dropUpdated(info: DropInfo) -> DropProposal? { DropProposal(operation: .move) }
}

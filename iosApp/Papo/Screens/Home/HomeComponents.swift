import Combine
import Shared
import SwiftUI

/// O número vermelho de menções (ou de mensagens não lidas numa conversa direta), como o `MentionBadge` do Android.
struct MentionPill: View {
    let text: String

    var body: some View {
        Text(text)
            .font(.caption2.weight(.bold))
            .foregroundStyle(.white)
            .padding(.horizontal, 6)
            .padding(.vertical, 1)
            .background(Color.red, in: Capsule())
            .accessibilityLabel(L("rail_mentions", text))
    }
}

/// O disco do status da própria pessoa: verde online, na cor de destaque ausente, na de erro ocupado, cinza offline.
struct HomeStatusDisc: View {
    let status: String?

    var body: some View {
        Circle()
            .fill(color)
            .frame(width: 12, height: 12)
            .accessibilityLabel(label)
    }

    private var color: Color {
        switch status {
        case "online": return PresenceDot.onlineColor
        case "away": return Brand.accent
        case "busy": return Brand.error
        default: return Brand.muted
        }
    }

    private var label: String {
        switch status {
        case "online": return L("presence_online")
        case "away": return L("presence_away")
        case "busy": return L("presence_busy")
        default: return L("presence_offline")
        }
    }
}

/// O ponto de presença no canto do avatar de uma conversa direta; offline não tem ponto, como no Android.
struct HomePresenceDot: View {
    let status: String?

    var body: some View {
        if let color {
            Circle()
                .fill(color)
                .frame(width: 11, height: 11)
                .overlay(Circle().stroke(Brand.background, lineWidth: 2))
                .accessibilityHidden(true)
        }
    }

    private var color: Color? {
        switch status {
        case "online": return PresenceDot.onlineColor
        case "away": return Brand.accent
        case "busy": return Brand.error
        default: return nil
        }
    }
}

/// O ícone de servidor desconectado, com a descrição para o leitor de tela.
struct OfflineMark: View {
    var size: CGFloat = 16

    var body: some View {
        Image(systemName: "icloud.slash")
            .font(.system(size: size))
            .foregroundStyle(Brand.error)
            .accessibilityLabel(L("connection_offline"))
    }
}

/// O nome do servidor no topo da lista, com o ícone de desconectado ao lado quando o tempo real está fora há mais de 2 s.
struct HomeTitle: View {
    let title: String
    @StateObject private var offline: FlowStream<Bool>

    init(session: AccountSession?, title: String) {
        self.title = title
        if let session {
            _offline = StateObject(wrappedValue: FlowStream(HomeLists.shared.offline(session: session), initial: false, Kt.bool))
        } else {
            _offline = StateObject(wrappedValue: FlowStream(ServerBar.shared.noBadge(), initial: false) { _ in false })
        }
    }

    var body: some View {
        HStack(spacing: 6) {
            Text(title).font(.headline).lineLimit(1)
            if offline.value { OfflineMark() }
        }
    }
}

/// O sino da caixa de notificações, com o número de menções não lidas da conta.
struct BellButton: View {
    let action: () -> Void
    @StateObject private var badge: FlowStream<String?>

    init(session: AccountSession, action: @escaping () -> Void) {
        self.action = action
        _badge = StateObject(wrappedValue: FlowStream(
            HomeLists.shared.bell(session: session),
            initial: HomeLists.shared.bellNow(session: session)
        ) { $0 as? String })
    }

    var body: some View {
        Button(action: action) {
            Image(systemName: "bell")
                .overlay(alignment: .topTrailing) {
                    if let text = badge.value {
                        Text(text)
                            .font(.system(size: 10, weight: .bold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 4)
                            .background(Color.red, in: Capsule())
                            .offset(x: 10, y: -8)
                    }
                }
        }
        .accessibilityLabel(badge.value.map { L("inbox_bell_unread", $0) } ?? L("inbox_bell"))
        .accessibilityIdentifier("home.inbox")
    }
}

/// A linha da própria pessoa no topo da lista de canais: foto, status e nome. O toque abre a edição do perfil.
struct OwnUserRow: View {
    let session: AccountSession
    let account: Account
    let onEdit: () -> Void
    @StateObject private var user: FlowStream<User?>
    @StateObject private var status: FlowStream<String?>

    init(session: AccountSession, account: Account, onEdit: @escaping () -> Void) {
        self.session = session
        self.account = account
        self.onEdit = onEdit
        _user = StateObject(wrappedValue: FlowStream(
            HomeLists.shared.ownUser(session: session),
            initial: HomeLists.shared.ownUserNow(session: session)
        ) { $0 as? User })
        _status = StateObject(wrappedValue: FlowStream(
            HomeLists.shared.ownStatus(session: session),
            initial: HomeLists.shared.ownStatusNow(session: session)
        ) { $0 as? String })
    }

    var body: some View {
        let shown = user.value?.displayName ?? ""
        let name = shown.trimmingCharacters(in: .whitespaces).isEmpty ? account.displayName : shown
        Button(action: onEdit) {
            HStack(spacing: 10) {
                Avatar(session: session, user: user.value, name: account.username, size: 32)
                HomeStatusDisc(status: status.value)
                Text(name).foregroundStyle(Brand.muted).lineLimit(1)
                Spacer()
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityHint(L("profile_edit_action"))
        .accessibilityIdentifier("home.ownProfile")
    }
}

/// Escolher com quem começar uma conversa direta, com busca por nome ou `@usuário`. A escolha abre (ou cria) a conversa.
struct DmPickerView: View {
    let session: AccountSession
    let onPick: (User) -> Void
    let onClose: () -> Void
    @State private var query = ""

    init(session: AccountSession, onPick: @escaping (User) -> Void, onClose: @escaping () -> Void) {
        self.session = session
        self.onPick = onPick
        self.onClose = onClose
    }

    var body: some View {
        let people: [User] = Kt.list(HomeLists.shared.dmCandidates(session: session, query: query))
        NavigationStack {
            List {
                ForEach(people, id: \.id) { user in
                    Button { onPick(user) } label: {
                        HStack(spacing: 12) {
                            Avatar(session: session, user: user, name: user.displayName, size: 36)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(user.displayName)
                                if user.displayName != user.username {
                                    Text("@\(user.username)").font(.footnote).foregroundStyle(Brand.muted)
                                }
                            }
                            Spacer()
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }
            .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: L("dm_pick_search"))
            .navigationTitle(L("dm_pick_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(L("action_cancel"), action: onClose) } }
        }
    }
}

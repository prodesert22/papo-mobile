import Shared
import SwiftUI

/// Os canais (agrupados por categoria, com a mesma regra do Compose) e as conversas diretas de uma conta.
struct ConversationList: View {
    let session: AccountSession
    /// Em duas colunas (iPad), a conversa abre ao lado pela tela de início; nil empilha pelo `NavigationLink`.
    var onOpen: ((ChatRoute) -> Void)? = nil
    /// A conversa aberta ao lado, destacada na lista.
    var current: String? = nil
    /// Entrar num canal de voz; nil onde não há chamadas (o canal aparece sem abrir).
    var onJoinVoice: ((String) -> Void)? = nil
    @StateObject private var model: ConversationListModel

    init(
        session: AccountSession,
        current: String? = nil,
        onOpen: ((ChatRoute) -> Void)? = nil,
        onJoinVoice: ((String) -> Void)? = nil
    ) {
        self.session = session
        self.current = current
        self.onOpen = onOpen
        self.onJoinVoice = onJoinVoice
        _model = StateObject(wrappedValue: ConversationListModel(session: session))
    }

    var body: some View {
        ConversationListContent(
            session: session,
            actions: model.actions,
            onOpen: onOpen,
            current: current,
            onJoinVoice: onJoinVoice,
            channels: model.channels,
            dms: model.dms,
            users: model.users,
            syncError: model.syncError,
            synced: model.synced
        )
    }
}

@MainActor
final class ConversationListModel: ObservableObject {
    let channels: FlowValue<[Channel]>
    let dms: FlowValue<[Dm]>
    let users: FlowValue<[String: User]>
    let syncError: FlowValue<Bool>
    let synced: FlowValue<Bool>
    /// Marcar como lida e fechar conversa direta, com o escopo da lista (fecha com ela).
    let actions: ConversationListActions

    init(session: AccountSession) {
        let chat = session.chat
        actions = ConversationListActions(session: session)
        channels = FlowValue(chat.visibleChannels) { Kt.list($0) }
        dms = FlowValue(chat.dms) { Kt.list($0) }
        users = FlowValue(chat.users) { Kt.map($0) }
        syncError = FlowValue(chat.syncError) { $0 != nil }
        synced = FlowValue(chat.channelsSynced, Kt.bool)
    }

    deinit {
        actions.close()
    }
}

/// As abas da lista, como no Android: canais e conversas diretas.
enum ConversationTab: Hashable {
    case channels, direct
}

private struct ConversationListContent: View {
    let session: AccountSession
    let actions: ConversationListActions
    let onOpen: ((ChatRoute) -> Void)?
    let current: String?
    let onJoinVoice: ((String) -> Void)?
    @ObservedObject var channels: FlowValue<[Channel]>
    @ObservedObject var dms: FlowValue<[Dm]>
    @ObservedObject var users: FlowValue<[String: User]>
    @ObservedObject var syncError: FlowValue<Bool>
    @ObservedObject var synced: FlowValue<Bool>
    @State private var tab = ConversationTab.channels

    var body: some View {
        let unreadChannels = channels.value.filter { $0.unread && $0.type != ChannelType.voice && $0.type != ChannelType.category }.count
        let unreadDms = dms.value.filter { $0.unreadCount > 0 }.count
        List {
            Picker(L("channels_tab_channels"), selection: $tab) {
                Text(unreadChannels > 0 ? "\(L("channels_tab_channels")) · \(unreadChannels)" : L("channels_tab_channels"))
                    .tag(ConversationTab.channels)
                Text(unreadDms > 0 ? "\(L("channels_tab_direct_short")) · \(unreadDms)" : L("channels_tab_direct_short"))
                    .tag(ConversationTab.direct)
            }
            .pickerStyle(.segmented)
            .listRowBackground(Color.clear)
            .listRowInsets(EdgeInsets())
            .accessibilityIdentifier("home.tabs")
            if tab == .channels {
                channelSections
            } else {
                directSection
            }
        }
        .listStyle(.insetGrouped)
        .scrollContentBackground(.hidden)
        .refreshable { try? await session.chat.reloadChannels() }
    }

    @ViewBuilder
    private var channelSections: some View {
            if syncError.value {
                Section {
                    HStack {
                        Text(L("channels_sync_failed")).foregroundStyle(Brand.error)
                        Spacer()
                        Button(L("action_retry")) { session.chat.requestRefresh() }
                    }
                }
            }
            let groups: [ChannelGroup] = Screens.shared.channelGroups(channels: channels.value)
            if groups.isEmpty && synced.value {
                Section { Text(L("channels_none_visible")).foregroundStyle(Brand.muted) }
            }
            ForEach(Array(groups.enumerated()), id: \.offset) { _, group in
                Section(group.category?.name ?? L("channels_uncategorized")) {
                    ForEach(group.channels, id: \.id) { channel in
                        channelRow(channel)
                    }
                }
            }
    }

    private var directSection: some View {
            Section(L("channels_direct")) {
                if dms.value.isEmpty {
                    Text(L("channels_direct_empty")).foregroundStyle(Brand.muted)
                }
                ForEach(dms.value, id: \.id) { dm in
                    let name = users.value[dm.userId]?.displayName ?? "…"
                    RouteLink(route: ChatRoute(accountId: session.accountId, channelId: dm.id, title: name), onOpen: onOpen, current: current) {
                        ConversationRow(
                            icon: "person.crop.circle",
                            title: name,
                            subtitle: dm.lastMessageText,
                            unread: dm.unreadCount > 0
                        )
                    }
                    .accessibilityIdentifier("home.dm.\(name)")
                    .swipeActions(edge: .trailing) {
                        Button(role: .destructive) { actions.closeDm(dmId: dm.id) } label: {
                            Label(L("dm_close"), systemImage: "xmark")
                        }
                        if dm.unreadCount > 0 {
                            Button { actions.markRead(channelId: dm.id) } label: {
                                Label(L("notif_action_mark_read"), systemImage: "envelope.open")
                            }
                            .tint(Brand.accent)
                        }
                    }
                }
            }
    }

    @ViewBuilder
    private func channelRow(_ channel: Channel) -> some View {
        if channel.type == ChannelType.voice {
            if let onJoinVoice {
                Button { onJoinVoice(channel.id) } label: {
                    ConversationRow(icon: "speaker.wave.2", title: channel.name, subtitle: nil, unread: false)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("home.voice.\(channel.name)")
            } else {
                // Sem motor de chamadas: o canal aparece, sem abrir.
                ConversationRow(icon: "speaker.wave.2", title: channel.name, subtitle: nil, unread: false)
                    .foregroundStyle(Brand.muted)
            }
        } else {
            RouteLink(route: ChatRoute(accountId: session.accountId, channelId: channel.id, title: "#\(channel.name)"), onOpen: onOpen, current: current) {
                ConversationRow(icon: "number", title: channel.name, subtitle: channel.topic, unread: channel.unread)
            }
            .accessibilityIdentifier("home.channel.\(channel.name)")
            .swipeActions(edge: .trailing) {
                if channel.unread {
                    Button { actions.markRead(channelId: channel.id) } label: {
                        Label(L("channel_mark_read"), systemImage: "envelope.open")
                    }
                    .tint(Brand.accent)
                }
            }
        }
    }
}

private struct ConversationRow: View {
    let icon: String
    let title: String
    let subtitle: String?
    let unread: Bool

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: icon).foregroundStyle(Brand.muted).frame(width: 20)
            VStack(alignment: .leading, spacing: 2) {
                Text(title).fontWeight(unread ? .bold : .regular).lineLimit(1)
                if let subtitle, !subtitle.isEmpty {
                    Text(subtitle).font(.footnote).foregroundStyle(Brand.muted).lineLimit(1)
                }
            }
            Spacer()
            if unread {
                Circle().fill(Brand.accent).frame(width: 8, height: 8)
                    .accessibilityLabel(L("rail_unread"))
            }
        }
    }
}

/// A linha que abre uma conversa: empilha pelo `NavigationLink` no iPhone; em duas colunas chama [onOpen] e destaca a aberta.
private struct RouteLink<Label: View>: View {
    let route: ChatRoute
    let onOpen: ((ChatRoute) -> Void)?
    let current: String?
    @ViewBuilder let label: () -> Label

    var body: some View {
        if let onOpen {
            Button { onOpen(route) } label: { label().contentShape(Rectangle()) }
                .buttonStyle(.plain)
                .listRowBackground(current == route.channelId ? Brand.accent.opacity(0.18) : nil)
        } else {
            NavigationLink(value: route) { label() }
        }
    }
}

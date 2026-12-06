import Shared
import SwiftUI

/// Os canais (agrupados por categoria, com a mesma regra do Compose) e as conversas diretas de uma conta.
struct ConversationList: View {
    let session: AccountSession
    @StateObject private var model: ConversationListModel

    init(session: AccountSession) {
        self.session = session
        _model = StateObject(wrappedValue: ConversationListModel(chat: session.chat))
    }

    var body: some View {
        ConversationListContent(
            session: session,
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

    init(chat: ChatStore) {
        channels = FlowValue(chat.visibleChannels) { Kt.list($0) }
        dms = FlowValue(chat.dms) { Kt.list($0) }
        users = FlowValue(chat.users) { Kt.map($0) }
        syncError = FlowValue(chat.syncError) { $0 != nil }
        synced = FlowValue(chat.channelsSynced, Kt.bool)
    }
}

private struct ConversationListContent: View {
    let session: AccountSession
    @ObservedObject var channels: FlowValue<[Channel]>
    @ObservedObject var dms: FlowValue<[Dm]>
    @ObservedObject var users: FlowValue<[String: User]>
    @ObservedObject var syncError: FlowValue<Bool>
    @ObservedObject var synced: FlowValue<Bool>

    var body: some View {
        List {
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
            Section(L("channels_direct")) {
                if dms.value.isEmpty {
                    Text(L("channels_direct_empty")).foregroundStyle(Brand.muted)
                }
                ForEach(dms.value, id: \.id) { dm in
                    let name = users.value[dm.userId]?.displayName ?? "…"
                    NavigationLink(value: ChatRoute(accountId: session.accountId, channelId: dm.id, title: name)) {
                        ConversationRow(
                            icon: "person.crop.circle",
                            title: name,
                            subtitle: dm.lastMessageText,
                            unread: dm.unreadCount > 0
                        )
                    }
                    .accessibilityIdentifier("home.dm.\(name)")
                }
            }
        }
        .listStyle(.insetGrouped)
        .scrollContentBackground(.hidden)
        .refreshable { try? await session.chat.reloadChannels() }
    }

    @ViewBuilder
    private func channelRow(_ channel: Channel) -> some View {
        if channel.type == ChannelType.voice {
            // Sem chamadas no iOS por enquanto: o canal aparece, sem abrir.
            ConversationRow(icon: "speaker.wave.2", title: channel.name, subtitle: nil, unread: false)
                .foregroundStyle(Brand.muted)
        } else {
            NavigationLink(value: ChatRoute(accountId: session.accountId, channelId: channel.id, title: "#\(channel.name)")) {
                ConversationRow(icon: "number", title: channel.name, subtitle: channel.topic, unread: channel.unread)
            }
            .accessibilityIdentifier("home.channel.\(channel.name)")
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

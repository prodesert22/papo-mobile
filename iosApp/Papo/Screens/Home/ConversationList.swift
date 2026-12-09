import Combine
import Shared
import SwiftUI

/// Os canais (agrupados por categoria, com a mesma regra do Compose) e as conversas diretas de uma conta, como o `ChannelListPane`
/// do Android: a linha da própria pessoa, as duas abas com o selo de menções, o aviso de conexão, quem está em cada canal de voz e
/// as linhas silenciadas esmaecidas. Tocar numa linha abre a conversa por [onOpen]; o canal de voz entra na chamada por
/// [onJoinVoice] e abre o chat pelo botão no fim da linha.
struct ConversationList: View {
    let session: AccountSession
    let account: Account
    /// A conversa em que a pessoa está (ou esteve por último): a linha dela fica marcada.
    let current: String?
    let onOpen: (ChatRoute) -> Void
    /// Entrar num canal de voz; nil onde não há chamadas (tocar no canal abre o chat).
    let onJoinVoice: ((String) -> Void)?
    let onEditProfile: () -> Void
    /// A conversa direta foi fechada: quem guarda a conversa aberta a esquece.
    let onDmClosed: (String) -> Void
    @StateObject private var model: ConversationListModel

    init(
        session: AccountSession,
        account: Account,
        calls: CallManager,
        current: String?,
        onOpen: @escaping (ChatRoute) -> Void,
        onJoinVoice: ((String) -> Void)?,
        onEditProfile: @escaping () -> Void,
        onDmClosed: @escaping (String) -> Void
    ) {
        self.session = session
        self.account = account
        self.current = current
        self.onOpen = onOpen
        self.onJoinVoice = onJoinVoice
        self.onEditProfile = onEditProfile
        self.onDmClosed = onDmClosed
        _model = StateObject(wrappedValue: ConversationListModel(session: session, calls: calls))
    }

    var body: some View {
        ConversationListContent(
            session: session,
            account: account,
            model: model,
            current: current,
            onOpen: onOpen,
            onJoinVoice: onJoinVoice,
            onEditProfile: onEditProfile,
            onDmClosed: onDmClosed
        )
    }
}

@MainActor
final class ConversationListModel: ObservableObject {
    let channels: FlowValue<[Channel]>
    let dms: FlowValue<[Dm]>
    let users: FlowValue<[String: User]>
    let presence: FlowValue<[String: Presence]>
    let syncError: FlowValue<Bool>
    let synced: FlowValue<Bool>
    /// O estilo e os números de cada linha, com as regras do Android (silêncio, menções, canal de voz).
    let rows: FlowStream<HomeRows>
    let notice: FlowStream<ConnectionNotice>
    /// O canal de voz da chamada em curso desta conta, para a linha dele ficar verde.
    let callChannel: FlowStream<String?>
    /// Marcar como lida e fechar conversa direta, com o escopo da lista (fecha com ela).
    let actions: ConversationListActions
    /// Reconectar, reler a lista e abrir uma conversa direta, com o escopo da lista.
    let home: HomeActions
    private var watching: [AnyCancellable] = []

    init(session: AccountSession, calls: CallManager) {
        let chat = session.chat
        actions = ConversationListActions(session: session)
        home = HomeActions(session: session)
        channels = FlowValue(chat.visibleChannels) { Kt.list($0) }
        dms = FlowValue(chat.dms) { Kt.list($0) }
        users = FlowValue(chat.users) { Kt.map($0) }
        presence = FlowValue(chat.presence) { Kt.map($0) }
        syncError = FlowValue(chat.syncError) { $0 != nil }
        synced = FlowValue(chat.channelsSynced, Kt.bool)
        let firstRows = HomeLists.shared.rowsNow(session: session)
        rows = FlowStream(HomeLists.shared.rows(session: session), initial: firstRows) { ($0 as? HomeRows) ?? firstRows }
        let firstNotice = HomeLists.shared.connectionNow(session: session)
        notice = FlowStream(HomeLists.shared.connection(session: session), initial: firstNotice) { ($0 as? ConnectionNotice) ?? firstNotice }
        callChannel = FlowStream(HomeLists.shared.callChannel(calls: calls, accountId: session.accountId), initial: nil) { $0 as? String }
        // O que muda em cada fluxo refaz a lista.
        let changes: [ObservableObjectPublisher] = [
            channels.objectWillChange, dms.objectWillChange, users.objectWillChange, presence.objectWillChange,
            syncError.objectWillChange, synced.objectWillChange, rows.objectWillChange, notice.objectWillChange,
            callChannel.objectWillChange,
        ]
        watching = changes.map { publisher in publisher.sink { [weak self] _ in self?.objectWillChange.send() } }
    }

    deinit {
        actions.close()
        home.close()
    }
}

/// As abas da lista, como no Android: canais e conversas diretas.
enum ConversationTab: Hashable {
    case channels, direct
}

/// O que uma folha da lista mostra: as notificações de um canal ou de uma conversa direta, ou a escolha de com quem conversar.
private enum ListSheet: Identifiable {
    case channel(Channel)
    case dm(Dm, String)
    case newDm

    var id: String {
        switch self {
        case let .channel(channel): return "channel-\(channel.id)"
        case let .dm(dm, _): return "dm-\(dm.id)"
        case .newDm: return "new-dm"
        }
    }
}

/// Onde a pessoa está numa linha: na conversa aberta, no canal de voz da chamada, ou em nenhum dos dois.
private enum ListPlace {
    case elsewhere, open, inCall
}

private struct ConversationListContent: View {
    let session: AccountSession
    let account: Account
    @ObservedObject var model: ConversationListModel
    let current: String?
    let onOpen: (ChatRoute) -> Void
    let onJoinVoice: ((String) -> Void)?
    let onEditProfile: () -> Void
    let onDmClosed: (String) -> Void
    @State private var tab = ConversationTab.channels
    @State private var sheet: ListSheet?
    @State private var problem: UiError?

    var body: some View {
        let rows = model.rows.value
        List {
            Section { OwnUserRow(session: session, account: account, onEdit: onEditProfile) }
            Picker(L("channels_tab_channels"), selection: $tab) {
                Text(tabTitle(L("channels_tab_channels"), rows.channelsTabBadge)).tag(ConversationTab.channels)
                Text(tabTitle(L("channels_tab_direct_short"), rows.directTabBadge)).tag(ConversationTab.direct)
            }
            .pickerStyle(.segmented)
            .listRowBackground(Color.clear)
            .listRowInsets(EdgeInsets())
            .accessibilityIdentifier("home.tabs")
            // Os avisos de conexão valem para as duas abas.
            if model.notice.value.show {
                HStack {
                    OfflineMark()
                    Text(L("channels_reconnecting")).foregroundStyle(Brand.muted)
                    Spacer()
                    // O app tenta sozinho, com espera crescente; o toque só adianta a próxima tentativa. Com a sessão vencida não há o
                    // que tentar: quem resolve é entrar de novo.
                    if model.notice.value.canRetry {
                        Button { model.home.reconnect() } label: { Image(systemName: "arrow.clockwise") }
                            .buttonStyle(.borderless)
                            .accessibilityLabel(L("action_retry"))
                            .accessibilityIdentifier("home.reconnect")
                    }
                }
            }
            if model.syncError.value {
                HStack {
                    Text(L("channels_sync_failed")).foregroundStyle(Brand.error)
                    Spacer()
                    Button(L("action_retry")) { model.home.retrySync() }.buttonStyle(.borderless)
                }
            }
            if tab == .channels {
                channelSections(rows)
            } else {
                directSection(rows)
            }
        }
        .listStyle(.insetGrouped)
        .scrollContentBackground(.hidden)
        .refreshable { try? await session.chat.reloadChannels() }
        .sheet(item: $sheet) { sheet in
            switch sheet {
            case let .channel(channel):
                ChannelNotificationsView(session: session, channelId: channel.id, name: channel.name) { self.sheet = nil }
            case let .dm(dm, name):
                DmNotificationsView(session: session, dmId: dm.id, name: name) { self.sheet = nil }
            case .newDm:
                DmPickerView(session: session) { user in
                    self.sheet = nil
                    model.home.openDm(
                        userId: user.id,
                        onOpened: { channelId in
                            onOpen(ChatRoute(accountId: session.accountId, channelId: channelId, title: user.displayName))
                        },
                        onError: { error in problem = error }
                    )
                } onClose: { self.sheet = nil }
            }
        }
        .alert(problem.map(errorText) ?? "", isPresented: Binding(get: { problem != nil }, set: { if !$0 { problem = nil } })) {
            Button(L("action_close")) { problem = nil }
        }
    }

    /// O nome da aba com o número de menções dela, se houver (a aba do SwiftUI só leva texto).
    private func tabTitle(_ title: String, _ badge: String?) -> String {
        guard let badge else { return title }
        return "\(title) · \(badge)"
    }

    private func whereAbout(_ id: String) -> ListPlace {
        if model.callChannel.value == id { return .inCall }
        if current == id { return .open }
        return .elsewhere
    }

    @ViewBuilder
    private func channelSections(_ rows: HomeRows) -> some View {
        let groups: [ChannelGroup] = Screens.shared.channelGroups(channels: model.channels.value)
        if groups.isEmpty && model.synced.value && !model.syncError.value {
            Section { Text(L("channels_none_visible")).foregroundStyle(Brand.muted) }
        }
        ForEach(Array(groups.enumerated()), id: \.offset) { _, group in
            Section(group.category?.name ?? L("channels_uncategorized")) {
                ForEach(group.channels, id: \.id) { channel in
                    channelRow(channel, rows.channels[channel.id])
                }
            }
        }
    }

    @ViewBuilder
    private func channelRow(_ channel: Channel, _ row: HomeRow?) -> some View {
        let place = whereAbout(channel.id)
        let isVoice = channel.type == ChannelType.voice
        let route = ChatRoute(accountId: session.accountId, channelId: channel.id, title: "#\(channel.name)")
        // Tocar no canal de voz entra na chamada, se a conta pode e o app tem chamadas; senão abre o chat. O chat também abre pelo
        // botão no fim da linha, que só existe quando o toque entra na chamada e a conta lê o canal.
        let join = joinAction(channel, row)
        let showsChatButton = join != nil && row?.chatButton == true
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 8) {
                Button { if let join { join() } else { onOpen(route) } } label: {
                    ChannelLine(
                        icon: place == .inCall ? "phone.fill" : (isVoice ? "speaker.wave.2" : "number"),
                        title: channel.name,
                        subtitle: isVoice ? nil : channel.topic,
                        row: row,
                        place: place
                    )
                    .contentShape(Rectangle())
                }
                .buttonStyle(.borderless)
                .accessibilityHint(place == .inCall ? L("channels_in_call_state") : "")
                if showsChatButton {
                    Button { onOpen(route) } label: { Image(systemName: "bubble.left") }
                        .buttonStyle(.borderless)
                        .accessibilityLabel(L("channels_open_chat"))
                        .accessibilityIdentifier("home.voiceChat.\(channel.name)")
                }
            }
            if isVoice, let row, !row.voiceShown.isEmpty {
                VoiceParticipants(session: session, row: row, users: model.users.value)
            }
        }
        .opacity(row?.dimmed == true ? 0.45 : 1)
        .listRowBackground(rowBackground(place))
        .accessibilityElement(children: .contain)
        .accessibilityAddTraits(place == .open ? .isSelected : [])
        .accessibilityIdentifier(isVoice ? "home.voice.\(channel.name)" : "home.channel.\(channel.name)")
        .contextMenu {
            if channel.unread || row?.badge != nil {
                Button { model.actions.markRead(channelId: channel.id) } label: { Label(L("channel_mark_read"), systemImage: "envelope.open") }
            }
            Button { sheet = .channel(channel) } label: { Label(L("notif_open"), systemImage: "bell") }
        }
        .swipeActions(edge: .trailing) {
            if !isVoice, channel.unread || row?.badge != nil {
                Button { model.actions.markRead(channelId: channel.id) } label: {
                    Label(L("channel_mark_read"), systemImage: "envelope.open")
                }
                .tint(Brand.accent)
            }
        }
    }

    /// Entrar na chamada do canal de voz: só se a conta pode e o app tem chamadas; nil abre o chat.
    private func joinAction(_ channel: Channel, _ row: HomeRow?) -> (() -> Void)? {
        guard channel.type == ChannelType.voice, row?.joinsCall == true, let onJoinVoice else { return nil }
        return { onJoinVoice(channel.id) }
    }

    private func rowBackground(_ place: ListPlace) -> Color? {
        switch place {
        case .elsewhere: return nil
        case .open: return Color.primary.opacity(0.1)
        case .inCall: return Color.green.opacity(0.18)
        }
    }

    @ViewBuilder
    private func directSection(_ rows: HomeRows) -> some View {
        if model.dms.value.isEmpty {
            // A mensagem de vazio só vale com a leitura feita e sem erro: antes disso, ou com o aviso de falha, não se sabe.
            if model.synced.value && !model.syncError.value {
                VStack(spacing: 12) {
                    Text(L("channels_direct_empty")).foregroundStyle(Brand.muted)
                    Button { sheet = .newDm } label: { Label(L("channels_new_dm_button"), systemImage: "plus") }
                        .buttonStyle(.borderedProminent)
                        .accessibilityIdentifier("home.newDm")
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 12)
                .listRowBackground(Color.clear)
            }
        } else {
            Section(L("channels_direct")) {
                HStack {
                    Spacer()
                    Button { sheet = .newDm } label: { Image(systemName: "plus") }
                        .buttonStyle(.borderless)
                        .accessibilityLabel(L("channels_new_dm"))
                        .accessibilityIdentifier("home.newDm")
                }
                ForEach(model.dms.value, id: \.id) { dm in
                    dmRow(dm, rows.dms[dm.id])
                }
            }
        }
    }

    @ViewBuilder
    private func dmRow(_ dm: Dm, _ row: HomeRow?) -> some View {
        let user = model.users.value[dm.userId]
        let name = user?.displayName ?? "?"
        let place = whereAbout(dm.id)
        Button { onOpen(ChatRoute(accountId: session.accountId, channelId: dm.id, title: name)) } label: {
            HStack(spacing: 12) {
                Avatar(session: session, user: user, name: name, size: 40)
                    .overlay(alignment: .bottomTrailing) { HomePresenceDot(status: model.presence.value[dm.userId]?.status) }
                VStack(alignment: .leading, spacing: 2) {
                    Text(name).fontWeight(row?.emphasized == true ? .semibold : (place == .open ? .medium : .regular)).lineLimit(1)
                    if let text = dm.lastMessageText, !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        Text(text).font(.footnote).foregroundStyle(Brand.muted).lineLimit(1)
                    }
                }
                Spacer()
                if let badge = row?.badge { MentionPill(text: badge) }
            }
            .opacity(row?.dimmed == true ? 0.45 : 1)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .listRowBackground(rowBackground(place))
        .accessibilityAddTraits(place == .open ? .isSelected : [])
        .accessibilityIdentifier("home.dm.\(name)")
        .contextMenu {
            if dm.unreadCount > 0 {
                Button { model.actions.markRead(channelId: dm.id) } label: { Label(L("notif_action_mark_read"), systemImage: "envelope.open") }
            }
            Button { sheet = .dm(dm, name) } label: { Label(L("notif_open"), systemImage: "bell") }
            Button(role: .destructive) { closeDm(dm) } label: { Label(L("dm_close"), systemImage: "xmark") }
        }
        .swipeActions(edge: .trailing) {
            Button(role: .destructive) { closeDm(dm) } label: { Label(L("dm_close"), systemImage: "xmark") }
            if dm.unreadCount > 0 {
                Button { model.actions.markRead(channelId: dm.id) } label: { Label(L("notif_action_mark_read"), systemImage: "envelope.open") }
                    .tint(Brand.accent)
            }
        }
    }

    private func closeDm(_ dm: Dm) {
        model.actions.closeDm(dmId: dm.id)
        onDmClosed(dm.id)
    }
}

/// A linha de um canal: o ícone, o nome (com o tópico embaixo), o selo de menções ou o círculo de mensagem nova.
private struct ChannelLine: View {
    let icon: String
    let title: String
    let subtitle: String?
    let row: HomeRow?
    let place: ListPlace

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: icon)
                .foregroundStyle(place == .inCall ? Color.green : Brand.muted)
                .frame(width: 20)
            VStack(alignment: .leading, spacing: 2) {
                Text(title).fontWeight(row?.emphasized == true ? .bold : (place == .open ? .medium : .regular)).lineLimit(1)
                if let subtitle, !subtitle.isEmpty {
                    Text(subtitle).font(.footnote).foregroundStyle(Brand.muted).lineLimit(1)
                }
            }
            Spacer()
            if let badge = row?.badge {
                MentionPill(text: badge)
            } else if row?.showDot == true {
                Circle().fill(Brand.accent).frame(width: 8, height: 8)
                    .accessibilityLabel(L("rail_unread"))
            }
        }
    }
}

/// Quem está no canal de voz, embaixo dele e alinhado ao nome: foto e nome de até 5 pessoas e, se houver mais, "+ N na chamada".
private struct VoiceParticipants: View {
    let session: AccountSession
    let row: HomeRow
    let users: [String: User]

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            ForEach(row.voiceShown, id: \.self) { id in
                let user = users[id]
                HStack(spacing: 8) {
                    Avatar(session: session, user: user, name: user?.displayName ?? "?", size: 20)
                    Text(user?.displayName ?? "?").font(.subheadline).foregroundStyle(Brand.muted).lineLimit(1)
                }
            }
            if row.voiceMore > 0 {
                Text(L("channels_in_voice_more", Int(row.voiceMore))).font(.caption).foregroundStyle(Brand.muted)
            }
        }
        .padding(.leading, 32)
        .padding(.top, 4)
        .padding(.bottom, 6)
    }
}

import Combine
import Shared
import SwiftUI

/// A busca de mensagens no servidor, com os filtros do Android (conversa, autor, menção, link, anexos, datas e ordem). O
/// toque num resultado abre a conversa na mensagem.
struct SearchView: View {
    let session: AccountSession
    let onOpen: (String, String, MessageTarget?) -> Void
    let onClose: () -> Void

    @StateObject private var model: SearchModel
    @State private var text = ""
    @State private var picking: SearchPick?
    @State private var choosingDates = false

    init(session: AccountSession, onOpen: @escaping (String, String, MessageTarget?) -> Void, onClose: @escaping () -> Void) {
        self.session = session
        self.onOpen = onOpen
        self.onClose = onClose
        _model = StateObject(wrappedValue: SearchModel(session: session))
    }

    private var vm: SearchViewModel { model.handle.viewModel }

    var body: some View {
        let state = model.state.value
        let filters = state?.filters ?? SearchScreens.shared.cleared()
        NavigationStack {
            List {
                Section { filterBar(filters) }
                if state?.searched != true {
                    Text(L("search_idle")).font(.footnote).foregroundStyle(Brand.muted)
                    Text(L("search_dm_note")).font(.footnote).foregroundStyle(Brand.muted)
                } else if let error = state?.error {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(errorText(error)).foregroundStyle(Brand.error)
                        Button(L("action_retry")) { vm.retry() }
                    }
                } else if state?.loading == true {
                    ProgressView().frame(maxWidth: .infinity)
                } else if state?.results.isEmpty == true {
                    Text(L("search_empty")).foregroundStyle(Brand.muted)
                }
                ForEach(state?.results ?? [], id: \.id) { hit in
                    Button {
                        onOpen(hit.channelId, conversationTitle(hit), SearchScreens.shared.target(hit: hit))
                    } label: {
                        HitRow(session: session, hit: hit, users: model.users.value, emojiNames: model.emojiNames.value, emojis: model.emojis)
                    }
                    .buttonStyle(.plain)
                }
                if state?.truncated == true {
                    Text(L("search_truncated", state?.results.count ?? 0)).font(.footnote).foregroundStyle(Brand.muted)
                }
                if state?.loadingMore == true {
                    ProgressView().frame(maxWidth: .infinity)
                } else if state?.hasMore == true {
                    Button(L("search_load_more")) { vm.loadMore() }
                } else if state?.searched == true, state?.results.isEmpty == false {
                    Text(L("search_end")).font(.footnote).foregroundStyle(Brand.muted)
                }
            }
            .searchable(text: $text, placement: .navigationBarDrawer(displayMode: .always), prompt: L("search_title"))
            .onSubmit(of: .search) { vm.submit(text: text) }
            .navigationTitle(L("search_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("action_close"), action: onClose) }
                ToolbarItem(placement: .confirmationAction) { Button(L("search_submit")) { vm.submit(text: text) } }
            }
            .sheet(item: $picking) { pick in
                PersonOrConversationPicker(session: session, pick: pick) { id in
                    switch pick {
                    case .conversation: apply(SearchScreens.shared.withChannel(filters: filters, channelId: id))
                    case .author: apply(SearchScreens.shared.withAuthor(filters: filters, userId: id))
                    case .mention: apply(SearchScreens.shared.withMention(filters: filters, userId: id))
                    }
                    picking = nil
                } onClose: { picking = nil }
            }
            .sheet(isPresented: $choosingDates) {
                DateRangeSheet(filters: filters) { start, end in
                    apply(SearchScreens.shared.withDates(filters: filters, start: start, end: end))
                    choosingDates = false
                } onClose: { choosingDates = false }
            }
        }
    }

    private func apply(_ filters: SearchFilters) {
        vm.setFilters(filters: filters, text: text)
    }

    private func conversationTitle(_ hit: SearchHit) -> String {
        SearchScreens.shared.conversationName(session: session, channelId: hit.channelId) ?? "#\(hit.channelName)"
    }

    @ViewBuilder
    private func filterBar(_ filters: SearchFilters) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                chip(
                    filters.channelId.flatMap { SearchScreens.shared.conversationName(session: session, channelId: $0) }
                        ?? L("search_filter_conversation"),
                    on: filters.channelId != nil
                ) {
                    if filters.channelId != nil { apply(SearchScreens.shared.withChannel(filters: filters, channelId: nil)) } else { picking = .conversation }
                }
                chip(
                    filters.authorId.flatMap { model.users.value[$0]?.displayName }.map { L("search_filter_author_value", $0) }
                        ?? L("search_filter_author"),
                    on: filters.authorId != nil
                ) {
                    if filters.authorId != nil { apply(SearchScreens.shared.withAuthor(filters: filters, userId: nil)) } else { picking = .author }
                }
                chip(
                    filters.mentionId.flatMap { model.users.value[$0]?.displayName }.map { L("search_filter_mentions_value", $0) }
                        ?? L("search_filter_mentions"),
                    on: filters.mentionId != nil
                ) {
                    if filters.mentionId != nil { apply(SearchScreens.shared.withMention(filters: filters, userId: nil)) } else { picking = .mention }
                }
                chip(L("search_filter_link"), on: filters.hasLink) {
                    apply(SearchScreens.shared.withLink(filters: filters, hasLink: !filters.hasLink))
                }
                Menu {
                    ForEach(SearchScreens.shared.attachmentFilters(), id: \.self) { option in
                        Button(Self.attachmentLabel(option)) { apply(SearchScreens.shared.withAttachments(filters: filters, attachments: option)) }
                    }
                } label: {
                    chipLabel(
                        filters.attachments.name == "Any" ? L("search_filter_attachments") : Self.attachmentLabel(filters.attachments),
                        on: filters.attachments.name != "Any"
                    )
                }
                chip(dateLabel(filters) ?? L("search_filter_date"), on: dateLabel(filters) != nil) { choosingDates = true }
                chip(L("search_order_oldest"), on: filters.order == SearchOrder.oldest) {
                    apply(SearchScreens.shared.withOrder(filters: filters, order: filters.order == SearchOrder.oldest ? SearchOrder.newest : SearchOrder.oldest))
                }
                if filters.hasCriteria {
                    Button(L("search_clear_filters")) { apply(SearchScreens.shared.cleared()) }.font(.footnote)
                }
            }
        }
    }

    private func dateLabel(_ filters: SearchFilters) -> String? {
        let start = SearchScreens.shared.dateText(filters: filters, start: true)
        let end = SearchScreens.shared.dateText(filters: filters, start: false)
        switch (start, end) {
        case let (start?, end?): return L("search_date_range", start, end)
        case let (start?, nil): return L("search_date_from", start)
        case let (nil, end?): return L("search_date_until", end)
        default: return nil
        }
    }

    private func chip(_ title: String, on: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) { chipLabel(title, on: on) }.buttonStyle(.plain)
    }

    private func chipLabel(_ title: String, on: Bool) -> some View {
        HStack(spacing: 4) {
            Text(title).lineLimit(1)
            if on { Image(systemName: "xmark.circle.fill").font(.caption) }
        }
        .font(.footnote)
        .padding(.horizontal, 10)
        .padding(.vertical, 6)
        .background(on ? Brand.accent.opacity(0.25) : Brand.surfaceVariant, in: Capsule())
    }

    static func attachmentLabel(_ filter: AttachmentFilter) -> String {
        switch filter {
        case AttachmentFilter.with: return L("search_attachments_with")
        case AttachmentFilter.without: return L("search_attachments_without")
        default: return L("search_attachments_any")
        }
    }
}

private struct HitRow: View {
    let session: AccountSession
    let hit: SearchHit
    let users: [String: User]
    let emojiNames: [String: String]
    let emojis: EmojiImages

    var body: some View {
        let name = hit.externalAuthor?.name ?? hit.authorId.flatMap { users[$0]?.displayName } ?? hit.authorUsername ?? L("chat_unknown_user")
        HStack(alignment: .top, spacing: 10) {
            Avatar(session: session, user: hit.authorId.flatMap { users[$0] }, name: name, size: 32)
            VStack(alignment: .leading, spacing: 2) {
                HStack {
                    Text(name).font(.subheadline.weight(.semibold))
                    Text("#\(hit.channelName)").font(.caption).foregroundStyle(Brand.muted)
                }
                // Conteúdo remoto como prévia, como no Android: spoiler coberto, menção com o nome e emoji do servidor como imagem.
                if hit.content.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    Text(L("search_no_text")).font(.subheadline).italic().foregroundStyle(Brand.muted)
                } else {
                    PreviewLine(content: hit.content, users: users, emojiNames: emojiNames, emojis: emojis, lineLimit: 6)
                        .font(.subheadline)
                }
                Text(SearchScreens.shared.hitTime(hit: hit)).font(.caption2).foregroundStyle(Brand.muted)
            }
        }
        .contentShape(Rectangle())
    }
}

enum SearchPick: String, Identifiable {
    case conversation, author, mention
    var id: String { rawValue }
}

/// Escolher a conversa (os canais da conta) ou a pessoa de um filtro, com busca pelo nome.
private struct PersonOrConversationPicker: View {
    let session: AccountSession
    let pick: SearchPick
    let onPick: (String) -> Void
    let onClose: () -> Void
    @State private var query = ""

    var body: some View {
        NavigationStack {
            List {
                if pick == .conversation {
                    let channels = Kt.list(session.chat.visibleChannels.value) as [Channel]
                    ForEach(channels.filter { $0.type == ChannelType.text && matches($0.name) }, id: \.id) { channel in
                        Button("#\(channel.name)") { onPick(channel.id) }
                    }
                } else {
                    let users = (Kt.map(session.chat.users.value) as [String: User]).values.sorted { $0.displayName < $1.displayName }
                    ForEach(users.filter { matches($0.displayName) || matches($0.username) }, id: \.id) { user in
                        Button { onPick(user.id) } label: {
                            HStack {
                                Avatar(session: session, user: user, name: user.displayName, size: 28)
                                Text(user.displayName)
                                Text("@\(user.username)").font(.caption).foregroundStyle(Brand.muted)
                            }
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .searchable(text: $query, prompt: pick == .conversation ? L("search_pick_conversation_search") : L("members_search"))
            .navigationTitle(pick == .conversation ? L("search_pick_conversation") : pick == .author ? L("search_pick_author") : L("search_pick_mention"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(L("action_close"), action: onClose) } }
        }
    }

    private func matches(_ text: String) -> Bool {
        query.isEmpty || text.localizedCaseInsensitiveContains(query)
    }
}

/// O período da busca: dois dias inteiros, que o servidor conta em UTC.
private struct DateRangeSheet: View {
    let onApply: (String?, String?) -> Void
    let onClose: () -> Void
    @State private var useStart: Bool
    @State private var useEnd: Bool
    @State private var start: Date
    @State private var end: Date

    init(filters: SearchFilters, onApply: @escaping (String?, String?) -> Void, onClose: @escaping () -> Void) {
        self.onApply = onApply
        self.onClose = onClose
        let startText = SearchScreens.shared.dateText(filters: filters, start: true)
        let endText = SearchScreens.shared.dateText(filters: filters, start: false)
        _useStart = State(initialValue: startText != nil)
        _useEnd = State(initialValue: endText != nil)
        _start = State(initialValue: startText.flatMap(Self.day) ?? Date())
        _end = State(initialValue: endText.flatMap(Self.day) ?? Date())
    }

    var body: some View {
        NavigationStack {
            Form {
                Text(L("search_date_help")).font(.footnote).foregroundStyle(Brand.muted)
                Toggle(L("search_date_start"), isOn: $useStart)
                if useStart { DatePicker(L("search_date_start"), selection: $start, displayedComponents: .date) }
                Toggle(L("search_date_end"), isOn: $useEnd)
                if useEnd { DatePicker(L("search_date_end"), selection: $end, displayedComponents: .date) }
            }
            .navigationTitle(L("search_date_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("action_cancel"), action: onClose) }
                ToolbarItem(placement: .confirmationAction) {
                    Button(L("search_submit")) { onApply(useStart ? Self.text(start) : nil, useEnd ? Self.text(end) : nil) }
                }
            }
        }
    }

    private static let format: DateFormatter = {
        let format = DateFormatter()
        format.calendar = Calendar(identifier: .gregorian)
        format.locale = Locale(identifier: "en_US_POSIX")
        format.dateFormat = "yyyy-MM-dd"
        return format
    }()

    static func text(_ date: Date) -> String { format.string(from: date) }

    static func day(_ text: String) -> Date? { format.date(from: text) }
}

@MainActor
final class SearchModel: ObservableObject {
    let handle: SearchHandle
    let state: FlowValue<SearchUiState?>
    let users: FlowValue<[String: User]>
    /// Os emojis do servidor para as prévias: os nomes e as imagens, que este modelo carrega e larga com a tela.
    let emojiNames: FlowValue<[String: String]>
    let emojis: EmojiImages
    private var watching: [AnyCancellable] = []

    init(session: AccountSession) {
        handle = SearchScreens.shared.search(session: session, channelId: nil)
        state = FlowValue(handle.viewModel.state) { $0 as? SearchUiState }
        users = FlowValue(session.chat.users) { Kt.map($0) }
        emojiNames = FlowValue(session.emojis.state) { (value: Any?) -> [String: String] in
            guard let emojis = value as? ServerEmojis else { return [:] }
            return emojis.idByName
        }
        emojis = EmojiImages(session: session)
        watching = [
            state.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() },
            users.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() },
            emojiNames.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() },
        ]
    }

    deinit {
        handle.close()
    }
}

/// A caixa de notificações da conta (menções, respostas, diretas), com "marcar todas como lidas"; o toque abre a mensagem.
struct InboxView: View {
    let session: AccountSession
    let onOpen: (String, String, MessageTarget?) -> Void
    let onClose: () -> Void
    @StateObject private var model: InboxModel

    init(session: AccountSession, onOpen: @escaping (String, String, MessageTarget?) -> Void, onClose: @escaping () -> Void) {
        self.session = session
        self.onOpen = onOpen
        self.onClose = onClose
        _model = StateObject(wrappedValue: InboxModel(session: session))
    }

    private var vm: InboxViewModel { model.handle.viewModel }

    var body: some View {
        let inbox = model.inbox.value
        let screen = model.screen.value
        NavigationStack {
            List {
                if inbox?.capped == true {
                    Text(L("inbox_capped")).font(.footnote).foregroundStyle(Brand.muted)
                }
                if let text = mutationText(screen?.markFailure, uncertain: L("inbox_mark_uncertain")) {
                    Text(text).font(.footnote).foregroundStyle(Brand.error)
                }
                if let error = screen?.openError {
                    Text(errorText(error)).font(.footnote).foregroundStyle(Brand.error).onTapGesture { vm.dismissOpenError() }
                }
                if inbox?.error != nil, inbox?.items.isEmpty == true {
                    VStack(alignment: .leading) {
                        Text(L("inbox_load_failed")).foregroundStyle(Brand.error)
                        Button(L("action_retry")) { vm.retry() }
                    }
                } else if inbox?.loaded == true, inbox?.items.isEmpty == true {
                    Text(L("inbox_empty")).foregroundStyle(Brand.muted)
                }
                ForEach(inbox?.items ?? [], id: \.id) { item in
                    Button {
                        vm.open(item: item) { channelId, target in
                            let title = SearchScreens.shared.conversationName(session: session, channelId: channelId)
                                ?? L("inbox_conversation_unknown")
                            onOpen(channelId, title, target)
                        }
                    } label: {
                        InboxRow(
                            session: session,
                            item: item,
                            users: model.users.value,
                            emojiNames: model.emojiNames.value,
                            emojis: model.emojis,
                            opening: screen?.opening == item.id
                        )
                    }
                    .buttonStyle(.plain)
                }
                if inbox?.loading == true {
                    ProgressView().frame(maxWidth: .infinity)
                } else if inbox?.hasMore == true {
                    Button(L("inbox_load_more")) { vm.loadMore() }
                }
            }
            .refreshable { vm.retry() }
            .navigationTitle(L("inbox_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("action_close"), action: onClose) }
                ToolbarItem(placement: .primaryAction) {
                    Button { vm.markAllRead() } label: { Image(systemName: "checkmark.circle") }
                        .accessibilityLabel(L("inbox_mark_all"))
                        .disabled(screen?.markingAll == true || inbox?.items.contains { !$0.read } != true)
                }
            }
            .alert(L("inbox_unavailable_title"), isPresented: Binding(
                get: { screen?.unavailable == true },
                set: { if !$0 { vm.dismissUnavailable() } }
            )) {
                Button(L("action_close")) { vm.dismissUnavailable() }
            } message: {
                Text(L("inbox_unavailable_body"))
            }
        }
    }
}

private struct InboxRow: View {
    let session: AccountSession
    let item: NotificationItem
    let users: [String: User]
    let emojiNames: [String: String]
    let emojis: EmojiImages
    let opening: Bool

    var body: some View {
        let name = item.externalAuthor?.name ?? item.authorId.flatMap { users[$0]?.displayName } ?? L("chat_unknown_user")
        HStack(alignment: .top, spacing: 10) {
            Avatar(session: session, user: item.authorId.flatMap { users[$0] }, name: name, size: 32)
            VStack(alignment: .leading, spacing: 2) {
                HStack {
                    Text(name).font(.subheadline.weight(item.read ? .regular : .semibold)).lineLimit(1)
                    Spacer()
                    Text(SearchScreens.shared.itemTime(item: item)).font(.caption2).foregroundStyle(Brand.muted).lineLimit(1)
                    if opening { ProgressView().controlSize(.small) }
                    if !item.read { Circle().fill(Brand.accent).frame(width: 8, height: 8) }
                }
                // Onde e por quê, como no Android: "#canal · Menção"; numa conversa direta só o motivo (a pessoa já é o nome).
                Text(whereText).font(.caption).foregroundStyle(Brand.muted).lineLimit(1)
                if !item.content.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    PreviewLine(content: item.content, users: users, emojiNames: emojiNames, emojis: emojis, lineLimit: 2)
                        .font(.subheadline)
                        .foregroundStyle(item.read ? Brand.muted : Color.primary)
                }
            }
        }
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
        .accessibilityValue(item.read ? "" : L("inbox_row_unread"))
    }

    /// O motivo da linha (o servidor não o diz; o app o deduz do conteúdo, como o Android) e, fora das diretas, a conversa.
    private var whereText: String {
        let kind = SearchScreens.shared.reason(session: session, item: item)
        let reason = Self.reasonText(kind)
        if kind == TriggerKind.dm { return reason }
        let place = SearchScreens.shared.conversationName(session: session, channelId: item.channelId) ?? L("inbox_conversation_unknown")
        return "\(place) · \(reason)"
    }

    static func reasonText(_ kind: TriggerKind) -> String {
        switch kind {
        case TriggerKind.mention: return L("inbox_reason_mention")
        case TriggerKind.reply: return L("inbox_reason_reply")
        case TriggerKind.everyone: return L("inbox_reason_everyone")
        default: return L("inbox_reason_dm")
        }
    }
}

@MainActor
final class InboxModel: ObservableObject {
    let handle: InboxHandle
    let inbox: FlowValue<InboxState?>
    let screen: FlowValue<InboxScreenState?>
    let users: FlowValue<[String: User]>
    /// Os emojis do servidor para as prévias: os nomes e as imagens, que este modelo carrega e larga com a tela.
    let emojiNames: FlowValue<[String: String]>
    let emojis: EmojiImages
    private var watching: [AnyCancellable] = []

    init(session: AccountSession) {
        handle = SearchScreens.shared.inbox(session: session)
        inbox = FlowValue(SearchScreens.shared.inboxState(session: session)) { $0 as? InboxState }
        screen = FlowValue(handle.viewModel.state) { $0 as? InboxScreenState }
        users = FlowValue(session.chat.users) { Kt.map($0) }
        emojiNames = FlowValue(session.emojis.state) { (value: Any?) -> [String: String] in
            guard let emojis = value as? ServerEmojis else { return [:] }
            return emojis.idByName
        }
        emojis = EmojiImages(session: session)
        watching = [
            inbox.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() },
            screen.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() },
            users.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() },
            emojiNames.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() },
        ]
    }

    deinit {
        handle.close()
    }
}

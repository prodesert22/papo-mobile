import Combine
import Shared
import SwiftUI

/// O texto de uma mudança que não deu certo (o `failureText` do Android), ou nil se deu. [uncertain] diz o que conferir
/// quando o servidor pode ter aplicado a mudança.
func mutationText(_ result: MutationResult?, uncertain: String) -> String? {
    switch result {
    case nil, is MutationResultDone: return nil
    case is MutationResultRateLimited: return L("mutation_rate_limited")
    case is MutationResultNotSent: return L("mutation_not_sent")
    case is MutationResultUnauthorized: return L("mutation_unauthorized")
    case is MutationResultUncertain: return uncertain
    case let rejected as MutationResultRejected:
        if let detail = rejected.detail, !detail.trimmingCharacters(in: .whitespaces).isEmpty { return detail }
        return L("mutation_rejected")
    default: return L("mutation_rejected")
    }
}

/// O próprio status (disponível, ausente, ocupado), pelo `OwnStatusViewModel` do Android.
struct OwnStatusPicker: View {
    @StateObject private var model: OwnStatusModel

    init(session: AccountSession) {
        _model = StateObject(wrappedValue: OwnStatusModel(session: session))
    }

    var body: some View {
        let state = model.state.value
        VStack(alignment: .leading, spacing: 6) {
            Text(L("profile_status_title")).font(.headline)
            Picker(L("profile_status_title"), selection: Binding(
                get: { state?.selected },
                set: { if let status = $0 { model.handle.viewModel.choose(status: status) } }
            )) {
                ForEach(ConversationScreens.shared.statuses(), id: \.self) { status in
                    Text(Self.label(status)).tag(Optional(status))
                }
            }
            .pickerStyle(.segmented)
            .disabled(state?.saving == true)
            .accessibilityIdentifier("profile.status")
            if let text = mutationText(state?.problem, uncertain: L("profile_edit_failed_uncertain")) {
                Text(text).font(.footnote).foregroundStyle(Brand.error)
            }
        }
    }

    static func label(_ status: OwnStatus) -> String {
        switch status {
        case OwnStatus.away: return L("profile_status_away")
        case OwnStatus.busy: return L("profile_status_busy")
        default: return L("profile_status_available")
        }
    }
}

@MainActor
final class OwnStatusModel: ObservableObject {
    let handle: OwnStatusHandle
    let state: FlowValue<OwnStatusState?>
    private var watching: AnyCancellable?

    init(session: AccountSession) {
        handle = ConversationScreens.shared.ownStatus(session: session)
        state = FlowValue(handle.viewModel.state) { $0 as? OwnStatusState }
        watching = state.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() }
    }

    deinit {
        handle.close()
    }
}

/// Bloquear ou desbloquear alguém pelo perfil, com a confirmação do Android antes de bloquear.
struct BlockButton: View {
    let name: String
    @StateObject private var model: BlockModel
    @State private var confirming = false

    init(session: AccountSession, userId: String, name: String) {
        self.name = name
        _model = StateObject(wrappedValue: BlockModel(session: session, userId: userId))
    }

    var body: some View {
        let blocked = model.blocked.value
        let state = model.state.value
        VStack(alignment: .leading, spacing: 4) {
            Button(role: blocked ? nil : .destructive) {
                if blocked { model.handle.viewModel.unblock() } else { confirming = true }
            } label: {
                if state?.busy == true {
                    ProgressView()
                } else {
                    Label(blocked ? L("profile_unblock") : L("profile_block"), systemImage: blocked ? "hand.raised.slash" : "hand.raised")
                }
            }
            .buttonStyle(.bordered)
            .disabled(state?.busy == true)
            .accessibilityIdentifier("profile.block")
            if let text = mutationText(state?.failure, uncertain: L("blocked_uncertain")) {
                Text(text).font(.footnote).foregroundStyle(Brand.error)
            }
        }
        .alert(L("profile_block_title", name), isPresented: $confirming) {
            Button(L("profile_block"), role: .destructive) { model.handle.viewModel.block() }
            Button(L("action_cancel"), role: .cancel) {}
        } message: {
            Text(L("profile_block_body"))
        }
    }
}

@MainActor
final class BlockModel: ObservableObject {
    let handle: BlockActionHandle
    let state: FlowValue<BlockActionState?>
    let blocked: FlowStream<Bool>
    private var watching: [AnyCancellable] = []

    init(session: AccountSession, userId: String) {
        handle = ConversationScreens.shared.blockAction(session: session, userId: userId)
        state = FlowValue(handle.viewModel.state) { $0 as? BlockActionState }
        blocked = FlowStream(ConversationScreens.shared.blocked(session: session, userId: userId), initial: false, Kt.bool)
        watching = [
            state.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() },
            blocked.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() },
        ]
    }

    deinit {
        handle.close()
    }
}

/// Quem pode ver a conversa, por status, com busca; o toque abre o perfil. Como a gaveta de membros do Android.
struct MembersView: View {
    let session: AccountSession
    let channelId: String?
    let onProfile: (String) -> Void
    let onClose: () -> Void

    @StateObject private var model: MembersModel

    init(session: AccountSession, channelId: String?, onProfile: @escaping (String) -> Void, onClose: @escaping () -> Void) {
        self.session = session
        self.channelId = channelId
        self.onProfile = onProfile
        self.onClose = onClose
        _model = StateObject(wrappedValue: MembersModel(session: session, channelId: channelId))
    }

    var body: some View {
        NavigationStack {
            List {
                if let channelId, let name = ConversationScreens.shared.restrictedTo(session: session, channelId: channelId) {
                    Text(L("members_channel_readers", name)).font(.footnote).foregroundStyle(Brand.muted)
                }
                switch model.listing.value {
                case let grouped as MemberListingGrouped:
                    ForEach(Array(grouped.sections.enumerated()), id: \.offset) { _, section in
                        Section(Self.title(section)) {
                            ForEach(section.members, id: \.id) { member in row(member) }
                        }
                    }
                case let found as MemberListingFound:
                    ForEach(found.members, id: \.id) { member in row(member) }
                default:
                    EmptyView()
                }
                if model.listing.value?.isEmpty == true {
                    Text(L("members_none")).foregroundStyle(Brand.muted)
                }
            }
            .searchable(text: $model.query, prompt: L("members_search"))
            .navigationTitle(L("members_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("action_close"), action: onClose) }
            }
        }
    }

    private func row(_ member: Member) -> some View {
        Button { onProfile(member.id) } label: {
            HStack(spacing: 10) {
                Avatar(session: session, user: member.user, name: member.user.displayName, size: 34)
                    .overlay(alignment: .bottomTrailing) { PresenceDot(session: session, userId: member.id) }
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 4) {
                        Text(member.user.displayName).font(.subheadline.weight(.semibold)).foregroundStyle(.primary)
                        if member.isMe { Text("(\(L("members_you")))").font(.caption).foregroundStyle(Brand.muted) }
                    }
                    if let status = member.statusMessage {
                        Text(status).font(.caption).foregroundStyle(Brand.muted).lineLimit(1)
                    }
                }
            }
        }
        .accessibilityHint(L("members_view_profile"))
    }

    static func title(_ section: MemberSection) -> String {
        let count = Int(section.count)
        switch section.status {
        case MemberStatus.online: return L("members_section_online", count)
        case MemberStatus.away: return L("members_section_away", count)
        case MemberStatus.busy: return L("members_section_busy", count)
        default: return L("members_section_offline", count)
        }
    }
}

@MainActor
final class MembersModel: ObservableObject {
    @Published var query = "" {
        didSet { queries.send(text: query) }
    }
    let listing: FlowStream<MemberListing?>
    private let queries: QueryFlow
    private var watching: AnyCancellable?

    init(session: AccountSession, channelId: String?) {
        queries = QueryFlow(initial: "")
        listing = FlowStream(ConversationScreens.shared.members(session: session, channelId: channelId, query: queries.flow), initial: nil) {
            $0 as? MemberListing
        }
        watching = listing.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() }
    }
}

/// O nome e o tópico do canal, com permissão de gerenciar; senão só leitura. Pelo `ChannelSettingsViewModel` do Android.
struct ChannelSettingsView: View {
    let session: AccountSession
    let channelId: String
    let onMembers: () -> Void
    let onClose: () -> Void
    @StateObject private var model: ChannelSettingsModel

    init(session: AccountSession, channelId: String, onMembers: @escaping () -> Void, onClose: @escaping () -> Void) {
        self.session = session
        self.channelId = channelId
        self.onMembers = onMembers
        self.onClose = onClose
        _model = StateObject(wrappedValue: ChannelSettingsModel(session: session, channelId: channelId))
    }

    var body: some View {
        let state = model.state.value
        let vm = model.handle.viewModel
        NavigationStack {
            Form {
                if let state, state.loaded {
                    Section(L("channel_edit_name")) {
                        TextField(L("channel_edit_name"), text: Binding(get: { state.name }, set: { vm.setName(value: $0) }))
                            .disabled(!state.editable)
                            .textInputAutocapitalization(.never)
                    }
                    if state.hasTopic {
                        Section(L("channel_edit_topic")) {
                            TextField(L("channel_edit_topic"), text: Binding(get: { state.topic }, set: { vm.setTopic(value: $0) }), axis: .vertical)
                                .lineLimit(2...6)
                                .disabled(!state.editable)
                        }
                    }
                    if state.gone {
                        Text(L("channel_edit_gone")).foregroundStyle(Brand.error)
                    }
                    if !state.canManage {
                        Text(L("channel_edit_no_permission")).font(.footnote).foregroundStyle(Brand.muted)
                    }
                    ChannelLevelSection(prefs: session.notificationPrefs, channelId: channelId)
                    Section {
                        Button { onMembers() } label: { Label(L("members_open"), systemImage: "person.2") }
                    }
                } else {
                    ProgressView()
                }
            }
            .navigationTitle(L("channel_settings"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("action_close"), action: onClose) }
                if state?.canManage == true {
                    ToolbarItem(placement: .confirmationAction) {
                        Button(L("action_save")) { vm.save() }.disabled(state?.canSave != true)
                    }
                }
            }
            .onChange(of: state?.saved == true) { _, saved in
                if saved { onClose() }
            }
        }
    }
}

@MainActor
final class ChannelSettingsModel: ObservableObject {
    let handle: ChannelSettingsHandle
    let state: FlowValue<ChannelSettingsState?>
    private var watching: AnyCancellable?

    init(session: AccountSession, channelId: String) {
        handle = ConversationScreens.shared.channelSettings(session: session, channelId: channelId)
        state = FlowValue(handle.viewModel.state) { $0 as? ChannelSettingsState }
        watching = state.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() }
    }

    deinit {
        handle.close()
    }
}

/// O nível de notificação do canal (todas, só menções, nada), pelo `NotificationPrefs` do Android: salvo no servidor quando a
/// sincronização está ligada, senão só neste aparelho.
private struct ChannelLevelSection: View {
    let prefs: NotificationPrefs
    let channelId: String
    @State private var level: NotificationLevel

    init(prefs: NotificationPrefs, channelId: String) {
        self.prefs = prefs
        self.channelId = channelId
        _level = State(initialValue: prefs.effectiveFor(channelId: channelId).level)
    }

    var body: some View {
        Section {
            Picker(L("notif_level_title"), selection: Binding(get: { level }, set: { value in
                level = value
                prefs.setChannelLevel(channelId: channelId, level: value)
            })) {
                Text(L("notif_level_all")).tag(NotificationLevel.all)
                Text(L("notif_level_mentions")).tag(NotificationLevel.onlymentions)
                Text(L("notif_level_nothing")).tag(NotificationLevel.nothing)
            }
        } footer: {
            Text(prefs.isSyncing(channelId: channelId) ? L("notif_level_note_synced") : L("notif_level_note_local"))
        }
    }
}

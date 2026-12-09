import Combine
import Shared
import SwiftUI

/// Os textos das telas de notificação, com as mesmas strings do Android.
enum NotificationTexts {
    static func level(_ level: NotificationLevel) -> String {
        switch level {
        case NotificationLevel.all: return L("notif_level_all")
        case NotificationLevel.onlymentions: return L("notif_level_mentions")
        default: return L("notif_level_nothing")
        }
    }

    static func duration(_ duration: MuteDuration) -> String {
        switch duration {
        case MuteDuration.minutes15: return L("notif_mute_15m")
        case MuteDuration.hour1: return L("notif_mute_1h")
        case MuteDuration.hours3: return L("notif_mute_3h")
        case MuteDuration.hours8: return L("notif_mute_8h")
        case MuteDuration.hours24: return L("notif_mute_24h")
        default: return L("notif_mute_forever")
        }
    }

    /// O estado do silêncio em texto, ou nil se não há.
    static func mute(_ mute: NotifMute) -> String? {
        switch mute.kind {
        case MuteKind.byserver: return L("notif_muted_by_server")
        case MuteKind.forever: return L("notif_muted_forever")
        case MuteKind.until: return L("notif_muted_until", mute.until ?? "")
        default: return nil
        }
    }

    /// Por que a gravação do nível no servidor não valeu, em palavras.
    static func failure(_ reason: LevelFailureReason) -> String {
        switch reason {
        case LevelFailureReason.forbidden: return L("notif_save_forbidden")
        case LevelFailureReason.notfound: return L("notif_save_not_found")
        case LevelFailureReason.ratelimited: return L("notif_save_rate_limited")
        case LevelFailureReason.rejected: return L("notif_save_rejected")
        case LevelFailureReason.notsent: return L("notif_save_not_sent")
        case LevelFailureReason.unauthorized: return L("notif_save_unauthorized")
        default: return L("notif_save_uncertain")
        }
    }

    static func onOff(_ value: Bool) -> String { value ? L("notif_value_on") : L("notif_value_off") }

    /// "Usar padrão do servidor (valor)": a opção que segue o servidor, dizendo o que ele tem agora.
    static func serverDefault(_ value: String) -> String { L("notif_use_server_default", value) }
}

/// O silêncio de um canal, de uma conversa ou do servidor: o estado de agora, com "Reativar", e os tempos para silenciar.
private struct MuteSection: View {
    let title: String
    let mute: NotifMute
    let note: String
    let onMute: (MuteDuration) -> Void
    let onUnmute: () -> Void

    var body: some View {
        Section {
            if let status = NotificationTexts.mute(mute) {
                HStack {
                    Text(status)
                    Spacer()
                    if mute.canUnmute { Button(L("notif_unmute"), action: onUnmute).buttonStyle(.borderless) }
                }
            }
            ForEach(NotificationScreens.shared.durations(), id: \.self) { duration in
                Button(NotificationTexts.duration(duration)) { onMute(duration) }
            }
        } header: {
            Text(title)
        } footer: {
            Text(note)
        }
    }
}

/// Uma escolha que pode seguir o servidor: usar o padrão, ou um dos dois valores.
private struct TriChoicePicker: View {
    let title: String
    let value: TriChoice
    let defaultLabel: String
    let onLabel: String
    let offLabel: String
    let note: String
    let onSelect: (TriChoice) -> Void

    var body: some View {
        Section {
            Picker(title, selection: Binding(get: { value }, set: { onSelect($0) })) {
                Text(defaultLabel).tag(TriChoice.inherit)
                Text(onLabel).tag(TriChoice.on)
                Text(offLabel).tag(TriChoice.off)
            }
            .pickerStyle(.inline)
        } header: {
            Text(title)
        } footer: {
            Text(note)
        }
    }
}

// MARK: - Um canal

/// As notificações de um canal (o que a folha de toque longo do Android mostra): silêncio, nível, supressão de `@everyone` e de
/// menções, e sincronização. Cada opção começa em "Usar padrão do servidor". Pode ser aberta de qualquer tela que tenha o canal.
struct ChannelNotificationsView: View {
    let session: AccountSession
    let channelId: String
    let name: String
    let onClose: () -> Void

    var body: some View {
        NavigationStack {
            ChannelNotificationsScreen(session: session, channelId: channelId)
                .navigationTitle(L("notif_channel_title", name))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button(L("action_close"), action: onClose) } }
        }
    }
}

/// O formulário com o próprio modelo, para empilhar numa tela que já tem a barra de cima (as configurações do canal, por exemplo).
struct ChannelNotificationsScreen: View {
    let session: AccountSession
    let channelId: String
    @StateObject private var model: ChannelNotifModel

    init(session: AccountSession, channelId: String) {
        self.session = session
        self.channelId = channelId
        _model = StateObject(wrappedValue: ChannelNotifModel(session: session, channelId: channelId))
    }

    var body: some View {
        ChannelNotificationsForm(session: session, channelId: channelId, state: model.state.value)
            // Uma falha de gravação é desta tela: a próxima abertura começa limpa.
            .onDisappear { NotificationScreens.shared.clearLevelFailure(session: session) }
    }
}

/// O formulário das notificações de um canal, sem a barra de cima: serve também de linha numa tela que já tem a própria.
struct ChannelNotificationsForm: View {
    let session: AccountSession
    let channelId: String
    let state: ChannelNotifState

    var body: some View {
        let screens = NotificationScreens.shared
        Form {
            MuteSection(
                title: L("notif_mute_channel"),
                mute: state.mute,
                note: L("notif_mute_note_channel"),
                onMute: { screens.muteChannel(session: session, channelId: channelId, duration: $0) },
                onUnmute: { screens.unmuteChannel(session: session, channelId: channelId) }
            )
            levelSection
            TriChoicePicker(
                title: L("notif_suppress_everyone"),
                value: state.suppressEveryone,
                defaultLabel: NotificationTexts.serverDefault(NotificationTexts.onOff(state.serverSuppressEveryone)),
                onLabel: L("notif_suppress"),
                offLabel: L("notif_allow"),
                note: L("notif_suppress_everyone_note"),
                onSelect: { screens.setChannelSuppressEveryone(session: session, channelId: channelId, choice: $0) }
            )
            TriChoicePicker(
                title: L("notif_suppress_mentions"),
                value: state.suppressMentions,
                defaultLabel: NotificationTexts.serverDefault(NotificationTexts.onOff(state.serverSuppressMentions)),
                onLabel: L("notif_suppress"),
                offLabel: L("notif_allow"),
                note: L("notif_suppress_mentions_note"),
                onSelect: { screens.setChannelSuppressMentions(session: session, channelId: channelId, choice: $0) }
            )
            TriChoicePicker(
                title: L("notif_sync_title"),
                value: state.sync,
                defaultLabel: NotificationTexts.serverDefault(NotificationTexts.onOff(state.serverSync)),
                onLabel: L("notif_value_on"),
                offLabel: L("notif_value_off"),
                note: L("notif_sync_note_channel"),
                onSelect: { screens.setChannelSync(session: session, channelId: channelId, choice: $0) }
            )
            Section { EmptyView() } footer: { Text(L("notif_local_only_note")) }
        }
    }

    /// O nível do canal. Sincronizado são as três opções do servidor, com a gravação e as falhas à vista; sem sincronização entra
    /// "Usar padrão do servidor", com o nível geral deste aparelho.
    private var levelSection: some View {
        let screens = NotificationScreens.shared
        let defaultLabel = NotificationTexts.serverDefault(NotificationTexts.level(state.defaultLevel))
        let selected: NotificationLevel? = state.synced ? state.serverLevel : state.level
        return Section {
            Picker(L("notif_level_title"), selection: Binding<NotificationLevel?>(
                get: { selected },
                set: { screens.setChannelLevel(session: session, channelId: channelId, level: $0) }
            )) {
                if !state.synced { Text(defaultLabel).tag(NotificationLevel?.none) }
                Text(NotificationTexts.level(NotificationLevel.all)).tag(Optional(NotificationLevel.all))
                Text(NotificationTexts.level(NotificationLevel.onlymentions)).tag(Optional(NotificationLevel.onlymentions))
                Text(NotificationTexts.level(NotificationLevel.nothing)).tag(Optional(NotificationLevel.nothing))
            }
            .pickerStyle(.inline)
            // Uma gravação por vez: enquanto ela não volta, as opções esperam.
            .disabled(state.saving)
            if state.saving { Text(L("notif_saving")).foregroundStyle(Brand.muted) }
            if let failure = state.failure { Text(NotificationTexts.failure(failure)).foregroundStyle(Brand.error) }
        } header: {
            Text(L("notif_level_title"))
        } footer: {
            VStack(alignment: .leading, spacing: 6) {
                if state.synced && selected == NotificationLevel.nothing { Text(L("notif_level_nothing_warning")) }
                Text(state.synced ? L("notif_level_note_synced") : L("notif_level_note_local"))
            }
        }
    }
}

@MainActor
final class ChannelNotifModel: ObservableObject {
    let state: FlowStream<ChannelNotifState>
    private var watching: AnyCancellable?

    init(session: AccountSession, channelId: String) {
        let first = NotificationScreens.shared.channelNow(session: session, channelId: channelId)
        state = FlowStream(NotificationScreens.shared.channel(session: session, channelId: channelId), initial: first) {
            ($0 as? ChannelNotifState) ?? first
        }
        watching = state.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() }
    }
}

// MARK: - Uma conversa direta

/// As notificações de uma conversa direta: só o silêncio, porque o servidor não tem nível de notificação para elas.
struct DmNotificationsView: View {
    let session: AccountSession
    let dmId: String
    let name: String
    let onClose: () -> Void
    @StateObject private var model: DmNotifModel

    init(session: AccountSession, dmId: String, name: String, onClose: @escaping () -> Void) {
        self.session = session
        self.dmId = dmId
        self.name = name
        self.onClose = onClose
        _model = StateObject(wrappedValue: DmNotifModel(session: session, dmId: dmId))
    }

    var body: some View {
        let screens = NotificationScreens.shared
        NavigationStack {
            Form {
                MuteSection(
                    title: L("notif_mute_conversation"),
                    mute: model.state.value.mute,
                    note: L("notif_mute_note_dm"),
                    onMute: { screens.muteDm(session: session, dmId: dmId, duration: $0) },
                    onUnmute: { screens.unmuteDm(session: session, dmId: dmId) }
                )
                Section { EmptyView() } footer: { Text(L("notif_local_only_note")) }
            }
            .navigationTitle(name.isEmpty ? L("notif_open") : L("notif_dm_title", name))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(L("action_close"), action: onClose) } }
        }
    }
}

@MainActor
final class DmNotifModel: ObservableObject {
    let state: FlowStream<DmNotifState>
    private var watching: AnyCancellable?

    init(session: AccountSession, dmId: String) {
        let first = NotificationScreens.shared.dmNow(session: session, dmId: dmId)
        state = FlowStream(NotificationScreens.shared.dm(session: session, dmId: dmId), initial: first) { ($0 as? DmNotifState) ?? first }
        watching = state.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() }
    }
}

// MARK: - O servidor

/// As notificações da conta inteira: o que vale em todo canal que não escolheu o próprio valor (nível, supressão, silêncio e
/// sincronização). Abre do menu de toque longo do ícone do servidor e pode ser ligada às configurações da conta.
struct ServerNotificationsView: View {
    let session: AccountSession
    let onClose: () -> Void
    @StateObject private var model: ServerNotifModel

    init(session: AccountSession, onClose: @escaping () -> Void) {
        self.session = session
        self.onClose = onClose
        _model = StateObject(wrappedValue: ServerNotifModel(session: session))
    }

    var body: some View {
        let screens = NotificationScreens.shared
        let state = model.state.value
        NavigationStack {
            Form {
                Section {
                    Picker(L("notif_level_account_title"), selection: Binding(
                        get: { state.level },
                        set: { screens.setServerLevel(session: session, level: $0) }
                    )) {
                        Text(NotificationTexts.level(NotificationLevel.all)).tag(NotificationLevel.all)
                        Text(NotificationTexts.level(NotificationLevel.onlymentions)).tag(NotificationLevel.onlymentions)
                        Text(NotificationTexts.level(NotificationLevel.nothing)).tag(NotificationLevel.nothing)
                    }
                    .pickerStyle(.inline)
                } header: {
                    Text(L("notif_level_account_title"))
                } footer: {
                    Text(L("notif_level_note"))
                }
                Section {
                    Toggle(isOn: Binding(
                        get: { state.suppressEveryone },
                        set: { screens.setServerSuppressEveryone(session: session, value: $0) }
                    )) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(L("notif_suppress_everyone"))
                            Text(L("notif_suppress_everyone_note")).font(.footnote).foregroundStyle(Brand.muted)
                        }
                    }
                    Toggle(isOn: Binding(
                        get: { state.suppressMentions },
                        set: { screens.setServerSuppressMentions(session: session, value: $0) }
                    )) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(L("notif_suppress_mentions"))
                            Text(L("notif_suppress_mentions_note")).font(.footnote).foregroundStyle(Brand.muted)
                        }
                    }
                }
                MuteSection(
                    title: L("notif_mute_server"),
                    mute: state.mute,
                    note: L("notif_mute_note_server"),
                    onMute: { screens.muteServer(session: session, duration: $0) },
                    onUnmute: { screens.unmuteServer(session: session) }
                )
                Section {
                    Toggle(L("notif_sync_title"), isOn: Binding(
                        get: { state.sync },
                        set: { screens.setServerSync(session: session, value: $0) }
                    ))
                } footer: {
                    Text(L("notif_sync_note_account") + "\n\n" + L("notif_local_only_note"))
                }
            }
            .navigationTitle(L("notif_account_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(L("action_close"), action: onClose) } }
        }
    }
}

@MainActor
final class ServerNotifModel: ObservableObject {
    let state: FlowStream<ServerNotifState>
    private var watching: AnyCancellable?

    init(session: AccountSession) {
        let first = NotificationScreens.shared.serverNow(session: session)
        state = FlowStream(NotificationScreens.shared.server(session: session), initial: first) { ($0 as? ServerNotifState) ?? first }
        watching = state.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() }
    }
}

// MARK: - Conteúdo nas notificações

/// A escolha de "Conteúdo nas notificações" (mostrar tudo, ocultar na tela de bloqueio, ocultar sempre), pronta para entrar numa
/// lista ou formulário de Segurança e privacidade: `NotificationContentSection(graph: graph)`. A escolha vale já na próxima
/// notificação e para todas as contas; quem a aplica é o `LocalNotificationCenter`.
struct NotificationContentSection: View {
    private let privacy: NotificationPrivacy
    @StateObject private var content: FlowValue<NotificationContent?>

    init(graph: AppGraph) {
        privacy = graph.notificationPrivacy
        _content = StateObject(wrappedValue: FlowValue(graph.notificationPrivacy.content) { $0 as? NotificationContent })
    }

    var body: some View {
        let selected = content.value ?? NotificationContent.show
        Section {
            Picker(L("settings_notif_content"), selection: Binding(get: { selected }, set: { privacy.setContent(value: $0) })) {
                Text(L("settings_notif_content_show")).tag(NotificationContent.show)
                Text(L("settings_notif_content_lock_screen")).tag(NotificationContent.hideonlockscreen)
                Text(L("settings_notif_content_always")).tag(NotificationContent.hidealways)
            }
            .pickerStyle(.inline)
            .labelsHidden()
            .accessibilityIdentifier("settings.notificationContent")
        } header: {
            Text(L("settings_notif_content"))
        } footer: {
            Text(L("ios_notif_content_note"))
        }
    }
}

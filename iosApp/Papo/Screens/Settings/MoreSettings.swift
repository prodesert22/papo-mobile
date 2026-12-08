import Combine
import Shared
import SwiftUI

/// O download automático de mídia por rede, como no Android. O iOS não informa roaming: ficam Wi-Fi e dados móveis.
struct AutoDownloadView: View {
    let graph: AppGraph
    @State private var version = 0

    private let networks: [NetworkKind] = SettingsScreens.shared.networks().filter { $0 != NetworkKind.roaming }

    var body: some View {
        Form {
            Section {
                Text(L("storage_auto_body")).font(.footnote).foregroundStyle(Brand.muted)
                Text(L("storage_auto_now", networkName(SettingsScreens.shared.currentNetwork(graph: graph))))
                    .font(.footnote.weight(.semibold))
            }
            ForEach(networks, id: \.self) { network in
                Section(networkTitle(network)) {
                    ForEach(SettingsScreens.shared.media(), id: \.self) { media in
                        Toggle(mediaName(media), isOn: Binding(
                            get: { _ = version; return SettingsScreens.shared.autoDownloads(graph: graph, network: network, media: media) },
                            set: { on in
                                SettingsScreens.shared.setAutoDownload(graph: graph, network: network, media: media, on: on)
                                version += 1
                            }
                        ))
                    }
                }
            }
        }
        .navigationTitle(L("storage_auto_title"))
    }

    private func networkTitle(_ network: NetworkKind) -> String {
        network == NetworkKind.wifi ? L("storage_auto_wifi") : L("storage_auto_mobile")
    }

    private func networkName(_ network: NetworkKind) -> String {
        switch network {
        case NetworkKind.wifi: return L("storage_network_wifi")
        case NetworkKind.roaming: return L("storage_network_roaming")
        default: return L("storage_network_mobile")
        }
    }

    private func mediaName(_ media: AutoMedia) -> String {
        switch media {
        case AutoMedia.photos: return L("storage_auto_photos")
        case AutoMedia.videos: return L("storage_auto_videos")
        default: return L("storage_auto_links")
        }
    }
}

/// O que o toque duplo numa mensagem faz (preferência do aparelho, como no Android).
struct DoubleTapView: View {
    let graph: AppGraph
    let session: AccountSession
    @State private var action: DoubleTapAction
    @State private var emoji: String
    @State private var choosing = false

    init(graph: AppGraph, session: AccountSession) {
        self.graph = graph
        self.session = session
        _action = State(initialValue: SettingsScreens.shared.doubleTapAction(graph: graph))
        _emoji = State(initialValue: SettingsScreens.shared.doubleTapEmoji(graph: graph))
    }

    var body: some View {
        Form {
            Section { Text(L("double_tap_body")).font(.footnote).foregroundStyle(Brand.muted) }
            Section {
                ForEach(SettingsScreens.shared.doubleTapActions(), id: \.self) { option in
                    Button {
                        action = option
                        SettingsScreens.shared.setDoubleTapAction(graph: graph, action: option)
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(title(option)).foregroundStyle(.primary)
                                if let hint = hint(option) { Text(hint).font(.caption).foregroundStyle(Brand.muted) }
                            }
                            Spacer()
                            if option == action { Image(systemName: "checkmark").foregroundStyle(Brand.accent) }
                        }
                    }
                }
                if action == DoubleTapAction.react {
                    Button(L("double_tap_emoji_hint", emoji)) { choosing = true }
                }
            }
        }
        .navigationTitle(L("settings_double_tap"))
        .sheet(isPresented: $choosing) {
            EmojiPicker(emojiNames: [:], emojis: EmojiImages(session: session), onPick: { choice in
                if case let .unicode(char) = choice {
                    emoji = char
                    SettingsScreens.shared.setDoubleTapEmoji(graph: graph, emoji: char)
                }
                choosing = false
            }, onClose: { choosing = false })
        }
    }

    private func title(_ option: DoubleTapAction) -> String {
        switch option {
        case DoubleTapAction.react: return L("msg_quick_react", emoji)
        case DoubleTapAction.reply: return L("msg_reply")
        case DoubleTapAction.theCopy: return L("msg_copy")
        default: return L("double_tap_off")
        }
    }

    private func hint(_ option: DoubleTapAction) -> String? {
        switch option {
        case DoubleTapAction.react: return L("double_tap_emoji_hint", emoji)
        case DoubleTapAction.reply: return L("double_tap_reply_hint")
        case DoubleTapAction.theCopy: return L("double_tap_copy_hint")
        default: return nil
        }
    }
}

/// Quem a conta bloqueou neste servidor, com o desbloqueio.
struct BlockedUsersView: View {
    @StateObject private var model: BlockedUsersModel

    init(session: AccountSession) {
        _model = StateObject(wrappedValue: BlockedUsersModel(session: session))
    }

    var body: some View {
        let state = model.state.value
        List {
            Section { Text(L("blocked_help")).font(.footnote).foregroundStyle(Brand.muted) }
            if let error = state?.loadError {
                Text(errorText(error)).foregroundStyle(Brand.error)
            }
            if let text = mutationText(state?.failure, uncertain: L("blocked_uncertain")) {
                Text(text).foregroundStyle(Brand.error)
            }
            if model.users.value.isEmpty && state?.loading == false {
                Text(L("blocked_empty")).foregroundStyle(Brand.muted)
            }
            ForEach(model.users.value, id: \.id) { user in
                HStack {
                    VStack(alignment: .leading) {
                        Text(user.displayName)
                        Text("@\(user.username)").font(.caption).foregroundStyle(Brand.muted)
                    }
                    Spacer()
                    if state?.unblocking == user.id {
                        ProgressView()
                    } else {
                        Button(L("blocked_unblock")) { model.handle.viewModel.unblock(userId: user.id) }
                            .buttonStyle(.bordered)
                            .disabled(state?.unblocking != nil)
                    }
                }
            }
            if state?.loading == true { ProgressView().frame(maxWidth: .infinity) }
        }
        .refreshable { model.handle.viewModel.reload() }
        .navigationTitle(L("blocked_title"))
    }
}

@MainActor
final class BlockedUsersModel: ObservableObject {
    let handle: BlockedUsersHandle
    let state: FlowValue<BlockedUsersState?>
    let users: FlowValue<[BlockedUser]>
    private var watching: [AnyCancellable] = []

    init(session: AccountSession) {
        handle = SettingsScreens.shared.blockedUsers(session: session)
        state = FlowValue(handle.viewModel.state) { $0 as? BlockedUsersState }
        users = FlowValue(SettingsScreens.shared.blockedList(session: session)) { Kt.list($0) }
        watching = [
            state.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() },
            users.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() },
        ]
    }

    deinit {
        handle.close()
    }
}

/// Trocar a senha da conta no servidor. Todas as sessões da conta terminam, inclusive esta, como no Android.
struct ChangePasswordView: View {
    @StateObject private var model: ChangePasswordModel
    @State private var password = ""
    @State private var repeated = ""
    @State private var confirming = false

    init(accounts: AccountManager, session: AccountSession) {
        _model = StateObject(wrappedValue: ChangePasswordModel(accounts: accounts, session: session))
    }

    var body: some View {
        let state = model.state.value
        Form {
            Section { Text(L("password_change_body")).font(.footnote).foregroundStyle(Brand.muted) }
            Section {
                SecureField(L("password_new"), text: $password).textContentType(.newPassword)
                SecureField(L("password_repeat"), text: $repeated).textContentType(.newPassword)
            }
            if let text = failure(state?.outcome) {
                Text(text).foregroundStyle(Brand.error)
            }
            Section {
                Button(role: .destructive) { confirming = true } label: {
                    if state?.busy == true { ProgressView() } else { Text(L("password_change_submit")) }
                }
                .disabled(state?.busy == true || password.isEmpty || repeated.isEmpty)
            }
        }
        .navigationTitle(L("password_change_title"))
        .alert(L("password_change_confirm_title"), isPresented: $confirming) {
            Button(L("password_change_submit"), role: .destructive) {
                model.handle.viewModel.submit(password: password, repeat: repeated)
            }
            Button(L("action_cancel"), role: .cancel) {}
        } message: {
            Text(L("password_change_confirm_body"))
        }
    }

    private func failure(_ outcome: ChangePasswordOutcome?) -> String? {
        switch outcome {
        case let invalid as ChangePasswordOutcomeInvalid:
            let keys = SettingsScreens.shared.passwordProblems(check: invalid.check)
            return keys.isEmpty ? nil : keys.map { L($0) }.joined(separator: " ")
        case let failed as ChangePasswordOutcomeFailed:
            let uncertain = failed.step == PasswordStep.prepare ? L("password_change_uncertain_prepare") : L("password_change_uncertain")
            return mutationText(failed.result, uncertain: uncertain)
        default:
            return nil
        }
    }
}

@MainActor
final class ChangePasswordModel: ObservableObject {
    let handle: ChangePasswordHandle
    let state: FlowValue<ChangePasswordState?>
    private var watching: AnyCancellable?

    init(accounts: AccountManager, session: AccountSession) {
        handle = SettingsScreens.shared.changePassword(accounts: accounts, session: session)
        state = FlowValue(handle.viewModel.state) { $0 as? ChangePasswordState }
        watching = state.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() }
    }

    deinit {
        handle.close()
    }
}

/// A aparência do app: o modo (sistema, claro, escuro, OLED) e as predefinições do Android. As cores próprias e o tema por
/// servidor ainda não existem no iOS.
struct AppearanceView: View {
    let graph: AppGraph
    @StateObject private var spec: FlowValue<ThemeSpec?>

    init(graph: AppGraph) {
        self.graph = graph
        _spec = StateObject(wrappedValue: FlowValue(IosTheme.shared.spec(graph: graph)) { $0 as? ThemeSpec })
    }

    var body: some View {
        Form {
            Section(L("theme_mode_title")) {
                Picker(L("theme_mode_title"), selection: Binding(
                    get: { spec.value?.mode ?? ThemeMode.system },
                    set: { IosTheme.shared.setMode(graph: graph, mode: $0) }
                )) {
                    ForEach(IosTheme.shared.modes(), id: \.self) { mode in
                        Text(modeName(mode)).tag(mode)
                    }
                }
                .pickerStyle(.segmented)
                if spec.value?.mode == ThemeMode.oled {
                    Text(L("theme_mode_oled_hint")).font(.footnote).foregroundStyle(Brand.muted)
                }
            }
            Section(L("theme_presets_title")) {
                ForEach(IosTheme.shared.presetIds(), id: \.self) { id in
                    Button {
                        IosTheme.shared.setPreset(graph: graph, id: id)
                    } label: {
                        HStack {
                            Circle().fill(swatch(id)).frame(width: 22, height: 22)
                            Text(L("theme_preset_\(id)")).foregroundStyle(.primary)
                            Spacer()
                            if spec.value?.preset == id { Image(systemName: "checkmark").foregroundStyle(Brand.accent) }
                        }
                    }
                    .accessibilityIdentifier("theme.\(id)")
                }
            }
        }
        .navigationTitle(L("settings_appearance"))
    }

    private func modeName(_ mode: ThemeMode) -> String {
        switch mode {
        case ThemeMode.light: return L("theme_mode_light")
        case ThemeMode.dark: return L("theme_mode_dark")
        case ThemeMode.oled: return L("theme_mode_oled")
        default: return L("theme_mode_system")
        }
    }

    /// A cor de destaque da predefinição [id] no modo de agora, para a amostra da lista.
    private func swatch(_ id: String) -> Color {
        guard let current = spec.value else { return Brand.accent }
        let preview = current.withPreset(id: id)
        let dark = UITraitCollection.current.userInterfaceStyle == .dark
        let palette = IosTheme.shared.palette(spec: preview, systemDark: dark)
        return Color(uiColor: UIColor(rgb: UInt32(bitPattern: palette.accent)))
    }
}

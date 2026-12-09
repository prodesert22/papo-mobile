import Combine
import Shared
import SwiftUI

/// O download automático de mídia por rede, como no Android. O iOS não informa roaming a um app (nem o `NWPath` nem o
/// `CTTelephonyNetworkInfo` dizem se a conexão é de roaming): a rede é só Wi-Fi ou dados móveis, e a linha "Em roaming" não aparece.
/// A categoria "Capas de vídeos" fica: quem a lê é o código comum, e as capas dos vídeos (o quadro que o cartão mostra) dependem
/// dela na conversa.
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

/// O que o toque duplo numa mensagem faz, como a `DoubleTapScreen` do Android: reagir com um emoji (👍 até a pessoa escolher outro),
/// responder, copiar o texto ou nada. A ação e o emoji de todos os servidores valem para o app (preferência do aparelho) e esse emoji
/// é um Unicode; cada conta aberta pode ter o seu, também um emoji do próprio servidor, guardado no banco cifrado dela.
struct DoubleTapView: View {
    let graph: AppGraph
    let app: AppSession
    @StateObject private var accounts: FlowValue<[Account]>
    @State private var action: DoubleTapAction
    @State private var emoji: String
    @State private var picking: DoubleTapTarget?

    init(graph: AppGraph, app: AppSession) {
        self.graph = graph
        self.app = app
        _accounts = StateObject(wrappedValue: FlowValue(app.accounts.accounts) { Kt.list($0) })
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
            }
            // A escolha do emoji só aparece com "reagir" marcado.
            if action == DoubleTapAction.react {
                Section {
                    Button { picking = .allServers } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(L("double_tap_all_servers")).foregroundStyle(.primary)
                            Text(L("double_tap_emoji_hint", emoji)).font(.caption).foregroundStyle(Brand.muted)
                        }
                    }
                    .accessibilityIdentifier("doubleTap.allServers")
                    ForEach(accounts.value, id: \.id) { account in
                        if let session = app.accounts.session(accountId: account.id) {
                            DoubleTapAccountRow(graph: graph, account: account, session: session, appEmoji: emoji) {
                                picking = .account(account.id)
                            }
                        }
                    }
                } header: {
                    Text(L("double_tap_emoji_body")).textCase(nil)
                }
            }
        }
        .navigationTitle(L("settings_double_tap"))
        .sheet(item: $picking) { target in
            DoubleTapEmojiSheet(app: app, target: target) { choice in
                apply(choice, to: target)
                picking = nil
            } onClose: { picking = nil }
        }
    }

    /// O emoji escolhido vale para todos os servidores (só Unicode) ou para uma conta (Unicode ou do servidor dela), e a ação
    /// passa a ser reagir, como no Android.
    private func apply(_ choice: EmojiChoice, to target: DoubleTapTarget) {
        switch (target, choice) {
        case let (.allServers, .unicode(char)):
            SettingsScreens.shared.setDoubleTapEmoji(graph: graph, emoji: char)
            emoji = char
        case let (.account(id), .unicode(char)):
            guard let session = app.accounts.session(accountId: id) else { return }
            IosDoubleTap.shared.useUnicode(session: session, char: char)
            SettingsScreens.shared.setDoubleTapAction(graph: graph, action: DoubleTapAction.react)
        case let (.account(id), .server(serverId, _)):
            guard let session = app.accounts.session(accountId: id) else { return }
            IosDoubleTap.shared.useServerEmoji(session: session, id: serverId)
            SettingsScreens.shared.setDoubleTapAction(graph: graph, action: DoubleTapAction.react)
        case (.allServers, .server):
            // Sem conta o seletor só tem emojis Unicode: um emoji do servidor não é de todos os servidores.
            return
        }
        action = DoubleTapAction.react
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
        case DoubleTapAction.reply: return L("double_tap_reply_hint")
        case DoubleTapAction.theCopy: return L("double_tap_copy_hint")
        default: return nil
        }
    }
}

/// Para quem é o emoji que o seletor aberto escolhe: todos os servidores ou uma conta.
enum DoubleTapTarget: Identifiable, Hashable {
    case allServers
    case account(String)

    var id: String {
        switch self {
        case .allServers: return ""
        case let .account(id): return id
        }
    }
}

/// A linha de uma conta: o emoji dela, ou o de todos os servidores; o X volta a usar o de todos.
private struct DoubleTapAccountRow: View {
    let account: Account
    let session: AccountSession
    let appEmoji: String
    let onPick: () -> Void
    @StateObject private var value: FlowStream<DoubleTapEmojiValue?>

    init(graph: AppGraph, account: Account, session: AccountSession, appEmoji: String, onPick: @escaping () -> Void) {
        self.account = account
        self.session = session
        self.appEmoji = appEmoji
        self.onPick = onPick
        _value = StateObject(wrappedValue: FlowStream<DoubleTapEmojiValue?>(
            IosDoubleTap.shared.resolved(graph: graph, session: session), initial: nil
        ) { $0 as? DoubleTapEmojiValue })
    }

    var body: some View {
        let current = value.value
        HStack {
            Button(action: onPick) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(account.title).foregroundStyle(.primary)
                    Text(summary(current)).font(.caption).foregroundStyle(Brand.muted)
                }
            }
            .buttonStyle(.borderless)
            Spacer()
            if current?.own == true {
                Button { IosDoubleTap.shared.reset(session: session) } label: {
                    Image(systemName: "xmark.circle.fill").foregroundStyle(Brand.muted)
                }
                .buttonStyle(.borderless)
                .accessibilityLabel(L("double_tap_account_reset"))
            }
        }
    }

    private func summary(_ current: DoubleTapEmojiValue?) -> String {
        guard let current, current.own else { return L("double_tap_account_same", appEmoji) }
        if let unicode = current.unicode { return L("double_tap_account_own", unicode) }
        return L("double_tap_account_own", ":\(current.serverName ?? ""):")
    }
}

/// O seletor do emoji do toque duplo (o `EmojiPickerSheet` do Android): sem conta, só emojis Unicode; com ela, também os do servidor
/// dela, os favoritos e os recentes da conta.
private struct DoubleTapEmojiSheet: View {
    let app: AppSession
    let target: DoubleTapTarget
    let onPick: (EmojiChoice) -> Void
    let onClose: () -> Void

    var body: some View {
        switch target {
        case .allServers:
            EmojiChooser(session: nil, onPick: onPick, onClose: onClose)
        case let .account(id):
            if let session = app.accounts.session(accountId: id) {
                EmojiChooser(session: session, onPick: onPick, onClose: onClose)
            }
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

/// A aparência: o modo (sistema, claro, escuro, OLED), as predefinições e as cores próprias do Android, num tema que pode ser o
/// do app ou o próprio de um servidor ([target]). As cores editadas são as do modo que está na tela, como no Android.
///
/// Mostra a prévia da interface (a lista e a conversa) com as cores que estão valendo, ao vivo, e embaixo o fundo das conversas
/// ([backdrop], o do app inteiro ou o de um servidor). Com o modo "Sistema" a prévia tem os dois lados (claro e escuro) e as
/// cores trocadas valem para o lado que está nela, como no Android.
struct AppearanceView: View {
    let graph: AppGraph
    let target: ThemeTarget
    var title: String = L("settings_appearance")
    let backdrop: ChatBackgroundStore?
    let backdropHint: String
    @State private var version = 0
    @State private var editing: ThemeToken?
    /// O lado da prévia escolhido com o modo "Sistema"; nulo segue o aparelho.
    @State private var previewDark: Bool?
    @Environment(\.colorScheme) private var scheme

    init(
        graph: AppGraph,
        target: ThemeTarget? = nil,
        title: String? = nil,
        backdrop: ChatBackgroundStore? = nil,
        backdropHint: String = L("chat_background_app_hint")
    ) {
        self.graph = graph
        self.target = target ?? IosThemeColors.shared.appTarget(graph: graph)
        self.backdrop = backdrop
        self.backdropHint = backdropHint
        if let title { self.title = title }
    }

    /// O lado em que as cores são lidas e editadas: o escolhido na prévia com o modo "Sistema"; nos outros modos, o do tema.
    private func shownDark(_ spec: ThemeSpec) -> Bool {
        spec.mode == ThemeMode.system ? (previewDark ?? (scheme == .dark)) : scheme == .dark
    }

    var body: some View {
        let _ = version
        let spec = target.spec
        let dark = shownDark(spec)
        Form {
            // A prévia da lista e da conversa com as cores de agora; com o modo "Sistema", dos dois lados.
            Section {
                if spec.mode == ThemeMode.system {
                    Picker(L("theme_preview_title"), selection: Binding(get: { dark }, set: { previewDark = $0 })) {
                        Text(L("theme_mode_light")).tag(false)
                        Text(L("theme_mode_dark")).tag(true)
                    }
                    .pickerStyle(.segmented)
                }
                ThemePreview(spec: spec, systemDark: dark)
                    .listRowInsets(EdgeInsets(top: 8, leading: 16, bottom: 8, trailing: 16))
            } header: {
                Text(L("theme_preview_title"))
            }
            Section(L("theme_mode_title")) {
                Picker(L("theme_mode_title"), selection: Binding(
                    get: { spec.mode },
                    set: { update(spec.withMode(mode: $0)) }
                )) {
                    ForEach(IosTheme.shared.modes(), id: \.self) { mode in
                        Text(modeName(mode)).tag(mode)
                    }
                }
                .pickerStyle(.segmented)
                if spec.mode == ThemeMode.oled {
                    Text(L("theme_mode_oled_hint")).font(.footnote).foregroundStyle(Brand.muted)
                }
            }
            Section(L("theme_presets_title")) {
                ForEach(IosTheme.shared.presetIds(), id: \.self) { id in
                    Button { update(spec.withPreset(id: id)) } label: {
                        HStack {
                            Circle().fill(swatch(spec.withPreset(id: id), .accent, dark: dark)).frame(width: 22, height: 22)
                            Text(L("theme_preset_\(id)")).foregroundStyle(.primary)
                            Spacer()
                            if spec.preset == id { Image(systemName: "checkmark").foregroundStyle(Brand.accent) }
                        }
                    }
                    .accessibilityIdentifier("theme.\(id)")
                }
            }
            Section {
                ForEach(IosThemeColors.shared.tokens(), id: \.self) { token in
                    Button { editing = token } label: {
                        HStack(spacing: 12) {
                            Circle().fill(swatch(spec, token, dark: dark)).frame(width: 26, height: 26)
                                .overlay(Circle().stroke(Brand.muted.opacity(0.4)))
                            VStack(alignment: .leading, spacing: 2) {
                                Text(L(IosThemeColors.shared.labelKey(token: token))).foregroundStyle(.primary)
                                Text(L(IosThemeColors.shared.hintKey(token: token))).font(.caption).foregroundStyle(Brand.muted)
                            }
                            Spacer()
                            if IosThemeColors.shared.changed(spec: spec, systemDark: dark, token: token) {
                                Text(L("theme_item_changed")).font(.caption2).foregroundStyle(Brand.accent)
                            }
                        }
                    }
                    .accessibilityIdentifier("theme.color.\(token.name)")
                }
            } header: {
                Text(L("theme_items_title"))
            } footer: {
                Text(L("theme_items_hint"))
            }
            // O fundo das conversas: o do app inteiro, ou o do servidor quando esta é a aparência dele.
            if let backdrop {
                ChatBackgroundSection(store: backdrop, hint: backdropHint)
            }
        }
        .navigationTitle(title)
        .sheet(item: Binding(get: { editing.map(EditingToken.init) }, set: { editing = $0?.token })) { item in
            ColorEditor(target: target, token: item.token, dark: shownDark(target.spec)) {
                version += 1
                ThemeRuntime.reapply()
            } onClose: { editing = nil }
        }
    }

    private func update(_ spec: ThemeSpec) {
        target.set(spec: spec)
        version += 1
        ThemeRuntime.reapply()
    }

    private func swatch(_ spec: ThemeSpec, _ token: ThemeToken, dark: Bool) -> Color {
        let argb = IosThemeColors.shared.color(spec: spec, systemDark: dark, token: token)
        return Color(uiColor: UIColor(rgb: UInt32(bitPattern: argb)))
    }

    private func modeName(_ mode: ThemeMode) -> String {
        switch mode {
        case ThemeMode.light: return L("theme_mode_light")
        case ThemeMode.dark: return L("theme_mode_dark")
        case ThemeMode.oled: return L("theme_mode_oled")
        default: return L("theme_mode_system")
        }
    }
}

private struct EditingToken: Identifiable {
    let token: ThemeToken
    var id: String { token.name }
}

/// O editor de uma cor: o seletor do iOS, o código #RRGGBB, as amostras do Android, "Restaurar" e o aviso de contraste
/// (que só informa).
private struct ColorEditor: View {
    let target: ThemeTarget
    let token: ThemeToken
    let dark: Bool
    let onChange: () -> Void
    let onClose: () -> Void
    @State private var hex = ""
    @State private var version = 0

    var body: some View {
        let _ = version
        let spec = target.spec
        let argb = IosThemeColors.shared.color(spec: spec, systemDark: dark, token: token)
        NavigationStack {
            Form {
                // A prévia fica à vista e muda a cada cor escolhida (mais baixa, para dividir a folha com o seletor).
                Section {
                    ThemePreview(spec: spec, systemDark: dark, height: 168)
                        .listRowInsets(EdgeInsets(top: 8, leading: 16, bottom: 8, trailing: 16))
                }
                Section {
                    Text(L("theme_color_editing_variant", variantName(spec))).font(.footnote).foregroundStyle(Brand.muted)
                    ColorPicker(L(IosThemeColors.shared.labelKey(token: token)), selection: Binding(
                        get: { Color(uiColor: UIColor(rgb: UInt32(bitPattern: argb))) },
                        set: { pick(Self.argb(of: $0)) }
                    ), supportsOpacity: false)
                    .accessibilityLabel(L("theme_color_picker_description"))
                    HStack {
                        TextField(L("theme_color_hex_label"), text: $hex)
                            .textInputAutocapitalization(.characters)
                            .autocorrectionDisabled()
                            .onSubmit { applyHex() }
                        Button(L("action_apply")) { applyHex() }
                            .disabled(IosThemeColors.shared.parseHex(text: hex) == nil)
                    }
                    if !hex.isEmpty, IosThemeColors.shared.parseHex(text: hex) == nil {
                        Text(L("theme_color_hex_hint")).font(.caption).foregroundStyle(Brand.error)
                    }
                    if IosThemeColors.shared.lowContrast(spec: spec, systemDark: dark, token: token) {
                        Label(L("theme_color_contrast_warning"), systemImage: "exclamationmark.triangle")
                            .font(.footnote)
                            .foregroundStyle(Brand.error)
                    }
                }
                Section(L("theme_color_swatches")) {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 36), spacing: 10)], spacing: 10) {
                        ForEach(IosThemeColors.shared.swatches().map { $0.int32Value }, id: \.self) { value in
                            Button { pick(value) } label: {
                                Circle().fill(Color(uiColor: UIColor(rgb: UInt32(bitPattern: value))))
                                    .overlay(Circle().stroke(Brand.muted.opacity(0.4)))
                                    .frame(width: 34, height: 34)
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(L("theme_color_swatch_description", IosThemeColors.shared.formatHex(argb: value)))
                        }
                    }
                    .padding(.vertical, 4)
                }
                if IosThemeColors.shared.changed(spec: spec, systemDark: dark, token: token) {
                    Section {
                        Button(L("theme_color_restore")) {
                            target.set(spec: IosThemeColors.shared.restored(spec: spec, systemDark: dark, token: token))
                            refresh()
                        }
                    }
                }
            }
            .navigationTitle(L(IosThemeColors.shared.labelKey(token: token)))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L("action_close"), action: onClose) } }
            .onAppear { hex = IosThemeColors.shared.formatHex(argb: argb) }
        }
        .presentationDetents([.medium, .large])
    }

    private func pick(_ value: Int32) {
        target.set(spec: IosThemeColors.shared.picked(spec: target.spec, systemDark: dark, token: token, argb: value))
        hex = IosThemeColors.shared.formatHex(argb: value)
        refresh()
    }

    private func applyHex() {
        guard let value = IosThemeColors.shared.parseHex(text: hex)?.int32Value else { return }
        pick(value)
    }

    private func refresh() {
        version += 1
        onChange()
    }

    private func variantName(_ spec: ThemeSpec) -> String {
        switch IosThemeColors.shared.variantName(spec: spec, systemDark: dark) {
        case "Light": return L("theme_mode_light")
        case "Oled": return L("theme_mode_oled")
        default: return L("theme_mode_dark")
        }
    }

    /// A cor escolhida no seletor, opaca, em ARGB.
    static func argb(of color: Color) -> Int32 {
        var red: CGFloat = 0
        var green: CGFloat = 0
        var blue: CGFloat = 0
        var alpha: CGFloat = 0
        UIColor(color).getRed(&red, green: &green, blue: &blue, alpha: &alpha)
        let value = (UInt32(0xFF) << 24) | (UInt32((red * 255).rounded()) << 16) | (UInt32((green * 255).rounded()) << 8)
            | UInt32((blue * 255).rounded())
        return Int32(bitPattern: value)
    }
}

/// A aparência de um servidor: seguir o tema do app ou ter um tema próprio, só neste aparelho (`ServerThemeStore`).
struct ServerAppearanceView: View {
    let graph: AppGraph
    let session: AccountSession
    let title: String
    @StateObject private var own: FlowValue<Bool>

    init(graph: AppGraph, session: AccountSession, title: String) {
        self.graph = graph
        self.session = session
        self.title = title
        _own = StateObject(wrappedValue: FlowValue(IosThemeColors.shared.serverOwn(session: session)) {
            IosThemeColors.shared.isOwn(theme: $0 as? ServerTheme)
        })
    }

    @Environment(\.colorScheme) private var scheme

    var body: some View {
        Group {
            if own.value {
                AppearanceView(
                    graph: graph,
                    target: IosThemeColors.shared.serverTarget(graph: graph, session: session),
                    title: title,
                    backdrop: session.chatBackground,
                    backdropHint: L("chat_background_hint")
                )
                .safeAreaInset(edge: .top) { choice }
            } else {
                Form {
                    Section { choice }
                    // Sem tema próprio mostra o do app, que é o que este servidor usa, sem controles.
                    Section {
                        ThemePreview(spec: IosThemeColors.shared.appTarget(graph: graph).spec, systemDark: scheme == .dark)
                            .listRowInsets(EdgeInsets(top: 8, leading: 16, bottom: 8, trailing: 16))
                    } header: {
                        Text(L("theme_preview_title"))
                    }
                    // O fundo das conversas é desta conta, com o tema do app ou com o próprio.
                    ChatBackgroundSection(store: session.chatBackground, hint: L("chat_background_hint"))
                }
                .navigationTitle(title)
            }
        }
    }

    private var choice: some View {
        VStack(alignment: .leading, spacing: 6) {
            Picker(L("settings_appearance"), selection: Binding(get: { own.value }, set: { mine in
                if mine {
                    IosThemeColors.shared.useOwn(graph: graph, session: session)
                } else {
                    IosThemeColors.shared.useApp(session: session)
                }
                ThemeRuntime.reapply()
            })) {
                Text(L("theme_server_use_app")).tag(false)
                Text(L("theme_server_own")).tag(true)
            }
            .pickerStyle(.segmented)
            Text(own.value ? L("theme_server_own_hint") : L("theme_server_use_app_hint"))
                .font(.footnote)
                .foregroundStyle(Brand.muted)
        }
        .padding()
    }
}

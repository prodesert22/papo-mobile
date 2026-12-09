import Combine
import Shared
import SwiftUI

/// As preferências que o servidor guarda da conta (tema, notificações e exibição das mensagens), as mesmas que os outros clientes
/// Papo usam, como a `AccountPrefsScreen` do Android. Cada mudança vale já e vai ao servidor logo depois (`AccountSettings`); se
/// ele a recusa, o valor volta e um aviso aparece. A exibição que se escolhe aqui é a que `DisplayPreferences` entrega às conversas.
struct AccountPrefsView: View {
    let session: AccountSession
    @StateObject private var model: AccountPrefsModel

    init(session: AccountSession) {
        self.session = session
        _model = StateObject(wrappedValue: AccountPrefsModel(session: session))
    }

    private var prefs: IosAccountPreferences { IosAccountPreferences.shared }

    var body: some View {
        let config = model.config.value
        Form {
            Section {
                Text(L("account_prefs_intro")).font(.footnote).foregroundStyle(Brand.muted)
                if model.failed.value {
                    Text(L("account_prefs_failed")).font(.footnote).foregroundStyle(Brand.error)
                }
            }

            Section {
                ForEach(prefs.themes(), id: \.self) { value in
                    choiceRow(themeName(value), selected: config.theme == value) { prefs.setTheme(session: session, value: value) }
                }
            } header: {
                Text(L("account_prefs_theme"))
            } footer: {
                Text(L("account_prefs_theme_hint"))
            }

            Section(L("account_prefs_notifications")) {
                let notifications = config.notifications
                switchRow(
                    L("account_prefs_notif_enabled"), L("account_prefs_notif_enabled_body"),
                    on: notifications.enabled, enabled: true
                ) { prefs.setNotificationsEnabled(session: session, on: $0) }
                switchRow(
                    L("account_prefs_notif_mentions"), L("account_prefs_notif_mentions_body"),
                    on: notifications.mentions, enabled: notifications.enabled
                ) { prefs.setMentions(session: session, on: $0) }
                switchRow(
                    L("account_prefs_notif_sound"), L("account_prefs_notif_sound_body"),
                    on: notifications.sound, enabled: notifications.enabled
                ) { prefs.setSound(session: session, on: $0) }
                switchRow(
                    L("account_prefs_notif_preview"), L("account_prefs_notif_preview_body"),
                    on: notifications.messagePreview, enabled: notifications.enabled
                ) { prefs.setMessagePreview(session: session, on: $0) }
            }

            Section(L("account_prefs_messages")) {
                let display = config.display
                VStack(alignment: .leading, spacing: 6) {
                    Text(L("account_prefs_font")).font(.subheadline.weight(.semibold))
                    Picker(L("account_prefs_font"), selection: Binding(
                        get: { display.fontSize },
                        set: { prefs.setFontSize(session: session, value: $0) }
                    )) {
                        ForEach(prefs.fontSizes(), id: \.self) { Text(fontName($0)).tag($0) }
                    }
                    .pickerStyle(.segmented)
                    .labelsHidden()
                }
                VStack(alignment: .leading, spacing: 6) {
                    Text(L("account_prefs_density")).font(.subheadline.weight(.semibold))
                    Picker(L("account_prefs_density"), selection: Binding(
                        get: { display.messageDensity },
                        set: { prefs.setDensity(session: session, value: $0) }
                    )) {
                        ForEach(prefs.densities(), id: \.self) { Text(densityName($0)).tag($0) }
                    }
                    .pickerStyle(.segmented)
                    .labelsHidden()
                }
                switchRow(
                    L("account_prefs_show_timestamps"), L("account_prefs_show_timestamps_body"),
                    on: display.showTimestamps, enabled: true
                ) { prefs.setShowTimestamps(session: session, on: $0) }
                switchRow(
                    L("account_prefs_show_avatars"), L("account_prefs_show_avatars_body"),
                    on: display.showAvatars, enabled: true
                ) { prefs.setShowAvatars(session: session, on: $0) }
            }
        }
        .navigationTitle(L("settings_account_prefs"))
        .onDisappear { prefs.clearFailure(session: session) }
    }

    private func choiceRow(_ title: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack {
                Text(title).foregroundStyle(.primary)
                Spacer()
                if selected { Image(systemName: "checkmark").foregroundStyle(Brand.accent) }
            }
        }
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    private func switchRow(_ title: String, _ body: String, on: Bool, enabled: Bool, set: @escaping (Bool) -> Void) -> some View {
        Toggle(isOn: Binding(get: { on }, set: set)) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                Text(body).font(.caption).foregroundStyle(Brand.muted)
            }
        }
        .disabled(!enabled)
    }

    private func themeName(_ value: String) -> String {
        switch value {
        case "light": return L("account_prefs_theme_light")
        case "dark": return L("account_prefs_theme_dark")
        default: return L("account_prefs_theme_system")
        }
    }

    private func fontName(_ value: String) -> String {
        switch value {
        case "small": return L("account_prefs_font_small")
        case "huge": return L("account_prefs_font_huge")
        default: return L("account_prefs_font_medium")
        }
    }

    private func densityName(_ value: String) -> String {
        switch value {
        case "compact": return L("account_prefs_density_compact")
        case "comfortable": return L("account_prefs_density_comfortable")
        default: return L("account_prefs_density_normal")
        }
    }
}

@MainActor
final class AccountPrefsModel: ObservableObject {
    let config: FlowValue<UserConfig>
    let failed: FlowValue<Bool>
    private var watching: [AnyCancellable] = []

    init(session: AccountSession) {
        config = FlowValue(IosAccountPreferences.shared.config(session: session)) { $0 as! UserConfig }
        failed = FlowValue(IosAccountPreferences.shared.failed(session: session), Kt.bool)
        watching = [
            config.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() },
            failed.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() },
        ]
    }
}

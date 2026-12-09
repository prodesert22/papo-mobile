import Shared
import SwiftUI

/// A tela "Atualizações" dos ajustes, como a `UpdatesScreen` do Android: "Verificar agora" com o resultado da última consulta, a
/// versão nova, a opção dos avisos, "Lembrar de atualizar" e as novidades da versão instalada, que vêm do próprio app e não
/// pedem rede. O iOS não instala nada pelo app (a Apple não deixa): a versão nova leva à página dela, onde está o `.ipa` para o
/// instalador de sideload. As notas da versão nova não vêm: o app não baixa nem confere nada dela.
struct UpdatesView: View {
    let graph: AppGraph
    @StateObject private var state: FlowValue<UpdateState?>
    @State private var notes: [String] = []
    @State private var notesLoaded = false
    @Environment(\.openURL) private var openURL

    init(graph: AppGraph) {
        self.graph = graph
        _state = StateObject(wrappedValue: FlowValue(IosUpdates.shared.state(graph: graph)) { $0 as? UpdateState })
    }

    var body: some View {
        let current = state.value
        let offered = current?.enabled == true ? current?.update?.version : nil
        Form {
            // A verificação vem primeiro; com os avisos desligados o app não pergunta nada ao GitHub.
            if let current, current.enabled {
                Section {
                    if let status = status(current) {
                        Text(status.text).font(.subheadline).foregroundStyle(status.failed ? Brand.error : Brand.accent)
                    }
                    Button(current.checking ? L("about_update_checking") : L("about_update_check_now")) {
                        IosUpdates.shared.checkNow(graph: graph)
                    }
                    .disabled(current.checking)
                    .accessibilityIdentifier("updates.checkNow")
                } header: {
                    Text(L("about_section_update"))
                } footer: {
                    Text(L("about_update_source"))
                }
            }

            if let offered {
                Section {
                    Text(L("ios_update_body")).font(.footnote).foregroundStyle(Brand.muted)
                    Button(L("ios_update_open")) { open(offered) }
                        .accessibilityIdentifier("updates.open")
                } header: {
                    Text(L("update_title", offered))
                }
            }

            Section {
                Toggle(isOn: Binding(
                    get: { current?.enabled ?? true },
                    set: { IosUpdates.shared.setEnabled(graph: graph, enabled: $0) }
                )) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(L("settings_update_check"))
                        Text(L("settings_update_check_body")).font(.caption).foregroundStyle(Brand.muted)
                    }
                }
            }

            Section {
                ForEach(IosUpdates.shared.reminders(), id: \.id) { reminder in
                    Button {
                        IosUpdates.shared.setReminder(graph: graph, reminder: reminder)
                    } label: {
                        HStack {
                            Text(reminderName(reminder)).foregroundStyle(.primary)
                            Spacer()
                            if current?.reminder == reminder { Image(systemName: "checkmark").foregroundStyle(Brand.accent) }
                        }
                    }
                    .disabled(current?.enabled == false)
                }
            } header: {
                Text(L("updates_reminder_title"))
            } footer: {
                Text(L("updates_reminder_body"))
            }

            // Nada aparece enquanto as notas são lidas: vêm do próprio app, num instante.
            if notesLoaded {
                Section(L("updates_installed_title", graph.appVersion)) {
                    if notes.isEmpty {
                        Text(L("updates_installed_none")).foregroundStyle(Brand.muted)
                    } else {
                        ForEach(Array(notes.enumerated()), id: \.offset) { _, note in
                            HStack(alignment: .firstTextBaseline, spacing: 8) {
                                Text(verbatim: "•")
                                // Texto puro: nada do que está nas notas vira link ou formatação (regra 6).
                                Text(verbatim: note)
                            }
                        }
                    }
                }
            }
        }
        .navigationTitle(L("settings_updates"))
        // Abrir a tela é ver a versão nova: tira o ponto do ícone de configurações.
        .task(id: offered) {
            if offered != nil { IosUpdates.shared.markSeen(graph: graph) }
        }
        .task { loadNotes() }
    }

    private func status(_ current: UpdateState) -> (text: String, failed: Bool)? {
        if current.checking { return (L("about_update_checking"), false) }
        switch IosUpdates.shared.outcome(state: current) {
        case 1: return (L("about_update_current"), false)
        case 2: return (L("about_update_failed"), true)
        default: return nil
        }
    }

    private func reminderName(_ reminder: UpdateReminder) -> String {
        switch reminder {
        case UpdateReminder.daily: return L("updates_reminder_day")
        case UpdateReminder.weekly: return L("updates_reminder_week")
        case UpdateReminder.onceperversion: return L("updates_reminder_version")
        default: return L("updates_reminder_open")
        }
    }

    private func open(_ version: String) {
        if let url = URL(string: IosUpdates.shared.releasePage(version: version)) { openURL(url) }
    }

    /// O `update-notes.json` que a compilação pôs no pacote do app: o arquivo da versão em `update-notes/`.
    private func loadNotes() {
        defer { notesLoaded = true }
        guard let url = Bundle.main.url(forResource: "update-notes", withExtension: "json"),
              let data = try? Data(contentsOf: url), let json = String(data: data, encoding: .utf8) else { return }
        notes = IosUpdates.shared.installedNotes(json: json, language: L("update_notes_language"))
    }
}

/// A faixa de versão nova no topo do início, como no Android; "Ver" abre a página da versão.
struct UpdateBanner: View {
    let graph: AppGraph
    @StateObject private var state: FlowValue<UpdateState?>
    @Environment(\.openURL) private var openURL

    init(graph: AppGraph) {
        self.graph = graph
        _state = StateObject(wrappedValue: FlowValue(IosUpdates.shared.state(graph: graph)) { $0 as? UpdateState })
    }

    var body: some View {
        if let update = state.value?.banner {
            HStack {
                Image(systemName: "arrow.down.circle.fill")
                Text(L("update_banner", update.version)).font(.subheadline.weight(.semibold))
                Spacer()
                Button(L("update_banner_open")) {
                    if let url = URL(string: IosUpdates.shared.releasePage(version: update.version)) { openURL(url) }
                }
                Button { IosUpdates.shared.dismiss(graph: graph) } label: { Image(systemName: "xmark") }
                    .accessibilityLabel(L("update_banner_dismiss"))
            }
            .padding(.horizontal)
            .padding(.vertical, 8)
            .foregroundStyle(Brand.onAccent)
            .background(Brand.accent)
        }
    }
}

// MARK: - O ponto no ícone e o popup

extension View {
    /// O ponto de "há versão nova" no canto do ícone de configurações (`UpdateState.showDot` do Android): aparece com os avisos
    /// ligados e uma versão final mais nova que a instalada, e some quando a pessoa abre "Atualizações" ou fecha a faixa.
    /// Uso, na tela inicial: `Image(systemName: "gearshape").updateDot(graph: graph)`.
    func updateDot(graph: AppGraph) -> some View {
        modifier(UpdateDotModifier(graph: graph))
    }

    /// O popup de versão nova (o `UpdatePopup` do Android): abre sozinho quando é hora de lembrar da versão, com o app destravado
    /// e fora de uma chamada, e volta conforme "Lembrar de atualizar". Fica na raiz do app (`PapoApp`).
    func updatePrompt(graph: AppGraph) -> some View {
        modifier(UpdatePromptModifier(graph: graph))
    }
}

private struct UpdateDotModifier: ViewModifier {
    @StateObject private var state: FlowValue<UpdateState?>

    init(graph: AppGraph) {
        _state = StateObject(wrappedValue: FlowValue(IosUpdates.shared.state(graph: graph)) { $0 as? UpdateState })
    }

    func body(content: Content) -> some View {
        let dot = state.value?.showDot == true
        content
            .overlay(alignment: .topTrailing) {
                if dot {
                    Circle().fill(Brand.error).frame(width: 9, height: 9).offset(x: 3, y: -3).accessibilityHidden(true)
                }
            }
            .accessibilityValue(dot ? L("about_update_available", state.value?.update?.version ?? "") : "")
    }
}

private struct UpdatePromptModifier: ViewModifier {
    let graph: AppGraph
    @StateObject private var wanted: FlowStream<String?>
    @State private var presented = false
    /// A versão do popup aberto: fica mesmo depois de o lembrete passar a valer (o estado muda ao abrir), até a próxima.
    @State private var version = ""
    @Environment(\.openURL) private var openURL

    init(graph: AppGraph) {
        self.graph = graph
        _wanted = StateObject(wrappedValue: FlowStream<String?>(IosUpdates.shared.promptVersion(graph: graph), initial: nil) { $0 as? String })
    }

    func body(content: Content) -> some View {
        content
            .onChange(of: wanted.value, initial: true) { _, next in
                guard let next, !presented else { return }
                version = next
                presented = true
                // Com o texto na tela a pessoa já foi lembrada: o popup só volta na hora de lembrar de novo.
                IosUpdates.shared.markPrompted(graph: graph, version: next)
            }
            .alert(L("update_title", version), isPresented: $presented) {
                Button(L("ios_update_open")) {
                    if let url = URL(string: IosUpdates.shared.releasePage(version: version)) { openURL(url) }
                }
                Button(L("update_later"), role: .cancel) {}
            } message: {
                Text(L("ios_update_body"))
            }
    }
}

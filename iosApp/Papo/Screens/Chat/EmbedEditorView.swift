import Combine
import Shared
import SwiftUI

/// O editor de embed do Android, sobre o `EmbedForm` comum: as mesmas seções, limites e problemas. O texto do compositor,
/// a resposta e os arquivos escolhidos saem na mesma mensagem.
struct EmbedEditorView: View {
    @ObservedObject var screen: ChatScreenModel
    let onClose: () -> Void

    @StateObject private var model = EmbedEditorModel()
    @State private var confirmDiscard = false

    var body: some View {
        let issues = model.handle.issues(chat: screen.viewModel)
        NavigationStack {
            Form {
                Section { Text(L("embed_editor_message_note")).font(.footnote).foregroundStyle(Brand.muted) }
                Section(L("embed_editor_section_text")) {
                    field("Title", L("embed_editor_title_label"), issues)
                    field("Url", L("embed_editor_url_label"), issues, keyboard: .URL)
                    field("Description", L("embed_editor_description_label"), issues, multiline: true)
                    field("SiteName", L("embed_editor_site_label"), issues)
                }
                Section(L("embed_editor_section_color")) {
                    field("Color", L("embed_editor_color_label"), issues, keyboard: .asciiCapable)
                }
                Section(L("embed_editor_section_author")) {
                    field("AuthorName", L("embed_editor_author_name_label"), issues)
                    field("AuthorUrl", L("embed_editor_author_url_label"), issues, keyboard: .URL)
                    field("AuthorIcon", L("embed_editor_author_icon_label"), issues, keyboard: .URL)
                }
                fields(issues)
                Section {
                    field("Image", "\(L("embed_editor_image")) · \(L("embed_editor_media_url_label"))", issues, keyboard: .URL)
                    field("Thumbnail", "\(L("embed_editor_thumbnail")) · \(L("embed_editor_media_url_label"))", issues, keyboard: .URL)
                    field("VideoUrl", L("embed_editor_video_url_label"), issues, keyboard: .URL)
                    Picker(L("embed_editor_video_type"), selection: Binding(
                        get: { model.handle.value(spot: "VideoType") },
                        set: { model.set("VideoType", $0) }
                    )) {
                        Text("—").tag("")
                        ForEach(model.handle.videoTypes, id: \.self) { Text($0).tag($0) }
                    }
                    problems("VideoType", issues)
                } header: {
                    Text(L("embed_editor_section_media"))
                } footer: {
                    Text(L("embed_editor_media_note"))
                }
                Section(L("embed_editor_section_footer")) {
                    field("Footer", L("embed_editor_footer_label"), issues, multiline: true)
                }
                Section {
                    Text(L("embed_editor_total", Int(model.handle.total), Int(model.handle.maxTotal)))
                        .font(.footnote)
                        .foregroundStyle(Brand.muted)
                    problems("Whole", issues)
                }
            }
            .navigationTitle(L("embed_editor_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L("action_cancel")) {
                        if model.handle.isBlank { close() } else { confirmDiscard = true }
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(L("embed_editor_send")) {
                        if model.handle.send(chat: screen.viewModel) {
                            screen.syncDraft()
                            close()
                        }
                    }
                    .disabled(!issues.isEmpty)
                }
            }
            .alert(L("embed_editor_discard_title"), isPresented: $confirmDiscard) {
                Button(L("embed_editor_discard"), role: .destructive) { close() }
                Button(L("action_cancel"), role: .cancel) {}
            } message: {
                Text(L("embed_editor_discard_body"))
            }
        }
        .interactiveDismissDisabled(!model.handle.isBlank)
    }

    private func close() {
        model.handle.close()
        onClose()
    }

    @ViewBuilder
    private func field(
        _ spot: String,
        _ label: String,
        _ issues: [EmbedIssueText],
        keyboard: UIKeyboardType = .default,
        multiline: Bool = false
    ) -> some View {
        let binding = Binding(get: { model.handle.value(spot: spot) }, set: { model.set(spot, $0) })
        VStack(alignment: .leading, spacing: 4) {
            if multiline {
                TextField(label, text: binding, axis: .vertical).lineLimit(2...8)
            } else {
                TextField(label, text: binding)
                    .keyboardType(keyboard)
                    .textInputAutocapitalization(keyboard == .default ? .sentences : .never)
                    .autocorrectionDisabled(keyboard != .default)
            }
            problems(spot, issues)
        }
    }

    @ViewBuilder
    private func problems(_ spot: String, _ issues: [EmbedIssueText]) -> some View {
        ForEach(Array(issues.filter { $0.spot == spot }.enumerated()), id: \.offset) { _, issue in
            Text(issue.limit > 0 ? L(issue.key, Int(issue.limit)) : L(issue.key))
                .font(.caption)
                .foregroundStyle(Brand.error)
        }
    }

    private func fields(_ issues: [EmbedIssueText]) -> some View {
        let list = model.form.value?.fields ?? []
        return Section {
            ForEach(Array(list.enumerated()), id: \.element.id) { index, item in
                let id = item.id
                VStack(alignment: .leading, spacing: 6) {
                    TextField(L("embed_editor_field_name_label"), text: Binding(
                        get: { item.name },
                        set: { model.handle.setFieldName(id: id, name: $0) }
                    ))
                    TextField(L("embed_editor_field_value_label"), text: Binding(
                        get: { item.value },
                        set: { model.handle.setFieldValue(id: id, value: $0) }
                    ), axis: .vertical)
                    Toggle(L("embed_editor_field_inline"), isOn: Binding(
                        get: { item.inline_ },
                        set: { model.handle.setFieldInline(id: id, inline: $0) }
                    ))
                    HStack {
                        Button { model.handle.moveField(id: id, by: -1) } label: { Image(systemName: "arrow.up") }
                            .disabled(index == 0)
                            .accessibilityLabel(L("embed_editor_field_up"))
                        Button { model.handle.moveField(id: id, by: 1) } label: { Image(systemName: "arrow.down") }
                            .disabled(index == list.count - 1)
                            .accessibilityLabel(L("embed_editor_field_down"))
                        Spacer()
                        Button(role: .destructive) { model.handle.removeField(id: id) } label: { Image(systemName: "trash") }
                            .accessibilityLabel(L("embed_editor_field_remove"))
                    }
                    .buttonStyle(.borderless)
                }
            }
            if model.handle.canAddField {
                Button(L("embed_editor_field_add")) { model.handle.addField() }
            }
            problems("Fields", issues)
        } header: {
            Text(L("embed_editor_section_fields"))
        } footer: {
            Text(L("embed_editor_fields_count", list.count, Int(EmbedFormKt.MAX_EMBED_FIELDS)))
        }
    }
}

/// O formulário em edição: o `EmbedEditorHandle` e o estado que a tela observa.
@MainActor
final class EmbedEditorModel: ObservableObject {
    let handle = EmbedEditorHandle()
    let form: FlowValue<EmbedForm?>
    private var watching: AnyCancellable?

    init() {
        form = FlowValue(handle.form) { $0 as? EmbedForm }
        // Cada mudança do formulário redesenha a tela (os problemas e os contadores saem dele).
        watching = form.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() }
    }

    func set(_ spot: String, _ value: String) {
        handle.set(spot: spot, value: value)
    }
}

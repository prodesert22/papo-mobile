import Shared
import SwiftUI

/// A aba Emojis, sobre o `EmojisViewModel` do Android: os emojis do servidor, com busca, "Adicionar emoji" e, em cada um que a
/// conta pode excluir (quem o criou, o dono ou `manage_server`), o botão de excluir, sempre com confirmação. Os nomes vêm do
/// servidor e vão como texto.
struct AdminEmojisScreen: View {
    let session: AccountSession
    @StateObject private var model: AdminModel<AdminEmojisHandle, AdminEmojisData>
    @State private var query = ""

    init(session: AccountSession) {
        self.session = session
        _model = StateObject(wrappedValue: AdminModel(
            make: { AdminScreens.shared.emojis(session: session, resizer: ProfileImageResizer()) },
            screen: { $0.screen }
        ))
    }

    var body: some View {
        Group {
            if let data = model.data.value {
                content(data)
            } else {
                ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .searchable(text: $query, prompt: L("admin_emojis_search"))
        .onChange(of: query) { _, text in model.handle.setQuery(value: text) }
    }

    private func content(_ data: AdminEmojisData) -> some View {
        let handle = model.handle
        return List {
            // Com a janela de novo emoji aberta, o motivo aparece nela.
            if data.form == nil, let text = adminText(data.failureKey) {
                Section { AdminFailureNotice(text: text, onDismiss: { handle.dismissFailure() }) }
            }
            Section {
                Button { handle.openForm() } label: { Label(L("admin_emojis_add"), systemImage: "plus") }
                    .disabled(data.busy)
                    .accessibilityIdentifier("admin.emojis.add")
            }
            switch data.phase {
            case "loading":
                Section { ProgressView().frame(maxWidth: .infinity) }
            case "failed":
                Section { AdminRetryRow(text: L("admin_emojis_load_failed"), onRetry: { handle.reload() }) }
            case "empty":
                Section { Text(L("admin_empty")).foregroundStyle(Brand.muted) }
            default:
                list(data)
            }
        }
        .scrollContentBackground(.hidden)
        .sheet(isPresented: Binding(get: { data.form != nil }, set: { if !$0 { handle.closeForm() } })) {
            if let form = data.form {
                AdminNewEmojiSheet(handle: handle, form: form, busy: data.busy, failureKey: data.failureKey)
            }
        }
        .alert(
            L("admin_emojis_delete_title", data.deleting ?? ""),
            isPresented: Binding(get: { data.deleting != nil }, set: { _ in })
        ) {
            Button(L("admin_emojis_delete_confirm"), role: .destructive) { handle.confirmDelete() }
            Button(L("action_cancel"), role: .cancel) { handle.cancelDelete() }
        } message: {
            Text(L("admin_emojis_delete_body"))
        }
    }

    @ViewBuilder
    private func list(_ data: AdminEmojisData) -> some View {
        if data.reloadNeeded {
            Section { AdminRetryRow(text: L("admin_emojis_load_failed"), onRetry: { model.handle.reload() }) }
        }
        Section {
            if data.searchNone {
                Text(L("admin_emojis_search_none")).foregroundStyle(Brand.muted)
            }
            ForEach(data.rows, id: \.id) { row in
                HStack(spacing: 12) {
                    AdminEmojiImage(session: session, id: row.id, size: 40)
                    Text(verbatim: ":\(row.name):").lineLimit(1)
                    Spacer()
                    if row.canDelete {
                        Button(role: .destructive) { model.handle.askDelete(id: row.id) } label: { Image(systemName: "trash") }
                            .buttonStyle(.borderless)
                            .disabled(data.busy)
                            .accessibilityLabel(L("admin_emojis_delete_description", row.name))
                    }
                }
            }
        }
    }
}

/// A janela de novo emoji: o nome, a imagem (recortada ao centro e reduzida pelo Kotlin) e o motivo de uma falha.
private struct AdminNewEmojiSheet: View {
    let handle: AdminEmojisHandle
    let form: AdminEmojiFormData
    let busy: Bool
    let failureKey: String?

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField(L("admin_emojis_name_label"), text: Binding(get: { form.name }, set: { handle.setName(value: $0) }))
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .disabled(busy)
                        .accessibilityIdentifier("admin.emojis.name")
                } footer: {
                    Text(nameHint).foregroundStyle(nameError ? Brand.error : Brand.muted)
                }
                Section {
                    HStack(spacing: 12) {
                        preview
                        AdminImagePicker(
                            title: form.hasImage ? L("admin_emojis_pick_change") : L("admin_emojis_pick"),
                            enabled: !busy && !form.preparing
                        ) { handle.pick(file: $0) }
                    }
                } footer: {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(form.preparing ? L("admin_emojis_preparing") : L("admin_emojis_image_help"))
                        if let refusal = form.refusal {
                            Text(adminRefusalText(refusal, emoji: true)).foregroundStyle(Brand.error)
                        }
                    }
                }
                if let text = adminText(failureKey) {
                    Section { Text(text).foregroundStyle(Brand.error) }
                }
            }
            .navigationTitle(L("admin_emojis_form_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L("action_cancel")) { handle.closeForm() }.disabled(busy)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(L("admin_emojis_create")) { handle.create() }
                        .disabled(!form.canCreate || busy)
                        .accessibilityIdentifier("admin.emojis.create")
                }
            }
        }
        .interactiveDismissDisabled(busy)
    }

    /// A imagem que vai ao servidor, parada (uma animação mostra o primeiro quadro).
    private var preview: some View {
        ZStack {
            if form.preparing {
                ProgressView()
            } else if let data = form.imageData, let image = UIImage(data: data) {
                Image(uiImage: image).resizable().scaledToFit().accessibilityLabel(L("admin_emojis_preview_description"))
            }
        }
        .frame(width: 64, height: 64)
    }

    private var nameError: Bool { !form.name.isEmpty && !form.nameProblem.isEmpty }

    private var nameHint: String {
        switch form.nameProblem {
        case "invalid": return L("admin_emojis_name_invalid")
        case "too_long": return L("admin_emojis_name_too_long", Int(form.nameMax))
        default: return L("admin_emojis_name_help")
        }
    }
}

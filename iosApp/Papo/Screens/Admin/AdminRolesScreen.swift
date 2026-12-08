import Combine
import Shared
import SwiftUI

/// A aba Cargos, sobre o `RolesViewModel` do Android: os cargos do servidor, com "Novo cargo" e, em cada um, editar e excluir
/// (sempre com confirmação). Os cargos não têm hierarquia: o texto da aba diz isso. Nomes de cargo vêm do servidor e vão como texto.
struct AdminRolesScreen: View {
    let session: AccountSession
    @StateObject private var model: AdminModel<AdminRolesHandle, AdminRolesData>

    init(session: AccountSession) {
        self.session = session
        _model = StateObject(wrappedValue: AdminModel(
            make: { AdminScreens.shared.roles(session: session) },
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
    }

    private func content(_ data: AdminRolesData) -> some View {
        let handle = model.handle
        return List {
            // Com a janela do cargo aberta, o motivo aparece nela.
            if data.editor == nil, let text = adminText(data.failureKey) {
                Section { AdminFailureNotice(text: text, onDismiss: { handle.dismissFailure() }) }
            }
            Section {
                Button { handle.openCreate() } label: { Label(L("admin_roles_new"), systemImage: "plus") }
                    .disabled(data.busy)
                    .accessibilityIdentifier("admin.roles.new")
            }
            switch data.phase {
            case "loading":
                Section { ProgressView().frame(maxWidth: .infinity) }
            case "failed":
                Section { AdminRetryRow(text: L("admin_member_roles_failed"), onRetry: { handle.reload() }) }
            default:
                Section { Text(L("admin_roles_note")).font(.footnote).foregroundStyle(Brand.muted) }
                if data.roles.isEmpty {
                    Section { Text(L("admin_member_roles_empty")).foregroundStyle(Brand.muted) }
                } else {
                    Section {
                        ForEach(data.roles, id: \.id) { role in row(role, data: data, handle: handle) }
                    }
                }
            }
        }
        .scrollContentBackground(.hidden)
        .sheet(isPresented: Binding(get: { data.editor != nil }, set: { if !$0 { handle.closeEditor() } })) {
            if let editor = data.editor {
                AdminRoleEditorSheet(handle: handle, editor: editor, busy: data.busy, failureKey: data.failureKey)
            }
        }
        .alert(
            L("admin_role_delete_title", data.deleting ?? ""),
            isPresented: Binding(get: { data.deleting != nil }, set: { _ in })
        ) {
            Button(L("admin_role_delete_confirm"), role: .destructive) { handle.confirmDelete() }
            Button(L("action_cancel"), role: .cancel) { handle.cancelDelete() }
        } message: {
            Text(L("admin_role_delete_body"))
        }
    }

    /// A bolinha da cor do cargo, o nome e as permissões ligadas, tudo como texto.
    private func row(_ role: AdminRoleRow, data: AdminRolesData, handle: AdminRolesHandle) -> some View {
        let summary = role.flagKeys.isEmpty
            ? L("admin_role_no_permissions")
            : role.flagKeys.map { L($0) }.joined(separator: ", ")
        return HStack(spacing: 12) {
            Button { handle.openEdit(id: role.id) } label: {
                HStack(spacing: 12) {
                    Circle()
                        .fill(role.hasColor ? adminColor(role.color) : Brand.muted.opacity(0.5))
                        .frame(width: 14, height: 14)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(role.name).lineLimit(1)
                        Text(summary).font(.footnote).foregroundStyle(Brand.muted).lineLimit(2)
                    }
                    Spacer(minLength: 0)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(data.busy)
            .accessibilityLabel(L("admin_role_edit_description", role.name))
            Button(role: .destructive) { handle.askDelete(id: role.id) } label: { Image(systemName: "trash") }
                .buttonStyle(.borderless)
                .disabled(data.busy)
                .accessibilityLabel(L("admin_role_delete_description", role.name))
        }
    }
}

/// O formulário de cargo: nome, cor, as permissões e, num cargo novo, quem já o recebe.
private struct AdminRoleEditorSheet: View {
    let handle: AdminRolesHandle
    let editor: AdminRoleEditorData
    let busy: Bool
    let failureKey: String?
    @State private var picking = false

    var body: some View {
        NavigationStack {
            Form {
                if let text = adminText(failureKey) {
                    Section { AdminFailureNotice(text: text, onDismiss: { handle.dismissFailure() }) }
                }
                nameSection
                colorSection
                swatchSection
                permissionsSection
                if editor.isNew { membersSection }
            }
            .navigationTitle(editor.isNew ? L("admin_role_form_new_title") : L("admin_role_form_edit_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L("action_close")) { handle.closeEditor() }.disabled(busy)
                }
                ToolbarItem(placement: .confirmationAction) {
                    if busy {
                        ProgressView()
                    } else {
                        Button(editor.isNew ? L("admin_role_form_create") : L("admin_role_form_save")) { handle.save() }
                            .disabled(!editor.canSave)
                            .accessibilityIdentifier("admin.roles.save")
                    }
                }
            }
            .sheet(isPresented: $picking) {
                AdminRoleMembersPicker(handle: handle, onDone: { picking = false })
            }
        }
        .interactiveDismissDisabled(busy)
    }

    private var nameSection: some View {
        Section {
            TextField(L("admin_role_form_name"), text: Binding(get: { editor.name }, set: { handle.setName(value: $0) }))
                .disabled(busy)
                .accessibilityIdentifier("admin.roles.name")
        } footer: {
            HStack {
                if editor.nameProblem == "empty" {
                    Text(L("channel_edit_name_empty")).foregroundStyle(Brand.error)
                }
                Spacer()
                Text(L("channel_edit_counter", Int(editor.nameCount), Int(editor.nameMax)))
                    .foregroundStyle(editor.nameProblem == "too_long" ? Brand.error : Brand.muted)
            }
        }
    }

    /// O campo `#RRGGBB` com a cor ao lado. Só o texto que o servidor aceita deixa salvar.
    private var colorSection: some View {
        Section {
            HStack(spacing: 12) {
                TextField(L("admin_role_form_color"), text: Binding(get: { editor.color }, set: { handle.setColor(value: $0) }))
                    .keyboardType(.asciiCapable)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .disabled(busy)
                Circle()
                    .fill(editor.hasPreview ? adminColor(editor.preview) : Color.clear)
                    .overlay(Circle().stroke(Brand.muted.opacity(0.4)))
                    .frame(width: 28, height: 28)
            }
        } footer: {
            Text(editor.colorInvalid ? L("admin_role_form_color_invalid") : L("admin_role_form_color_hint"))
                .foregroundStyle(editor.colorInvalid ? Brand.error : Brand.muted)
        }
    }

    private var swatchSection: some View {
        Section(L("theme_color_swatches")) {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 44))], spacing: 12) {
                ForEach(AdminScreens.shared.swatches(), id: \.hex) { swatch in
                    Button { handle.setColor(value: swatch.hex) } label: {
                        Circle()
                            .fill(adminColor(swatch.argb))
                            .overlay(Circle().stroke(Brand.muted.opacity(0.4)))
                            .frame(width: 36, height: 36)
                    }
                    .buttonStyle(.borderless)
                    .disabled(busy)
                    .accessibilityLabel(L("theme_color_swatch_description", swatch.hex))
                }
            }
            Button(L("admin_role_form_color_none")) { handle.setColor(value: "") }
                .buttonStyle(.borderless)
                .disabled(busy || editor.color.isEmpty)
        }
    }

    /// "Banir membros" o servidor nunca confere: aparece desligado, com o motivo, e o valor guardado volta como veio.
    private var permissionsSection: some View {
        Section(L("admin_role_form_permissions")) {
            ForEach(editor.flags, id: \.id) { flag in
                Toggle(isOn: Binding(get: { flag.on }, set: { _ in handle.toggleFlag(id: flag.id) })) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(L(flag.labelKey))
                        Text(L(flag.noteKey)).font(.footnote).foregroundStyle(Brand.muted)
                    }
                }
                .disabled(busy || flag.locked)
            }
        }
    }

    /// Quem recebe o cargo ao ser criado: o servidor atribui na mesma operação (e um usuário que não existe cancela tudo).
    private var membersSection: some View {
        Section {
            Text(editor.memberCount == 0 ? L("admin_role_form_members_none") : L("admin_role_form_members_chosen", Int(editor.memberCount)))
                .foregroundStyle(Brand.muted)
            Button(L("admin_role_form_members_pick")) { picking = true }.disabled(busy)
        } header: {
            Text(L("admin_role_form_members"))
        }
    }
}

@MainActor
final class AdminPickerModel: ObservableObject {
    let rows: FlowStream<[AdminPickRow]>
    private var watching: AnyCancellable?

    init(handle: AdminRolesHandle) {
        rows = FlowStream(handle.picker, initial: []) { Kt.list($0) }
        watching = rows.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() }
    }
}

/// A lista dos membros ativos já sincronizados, com busca; marcar e desmarcar muda o formulário na hora.
private struct AdminRoleMembersPicker: View {
    let handle: AdminRolesHandle
    let onDone: () -> Void
    @StateObject private var model: AdminPickerModel
    @State private var query = ""

    init(handle: AdminRolesHandle, onDone: @escaping () -> Void) {
        self.handle = handle
        self.onDone = onDone
        _model = StateObject(wrappedValue: AdminPickerModel(handle: handle))
    }

    var body: some View {
        NavigationStack {
            List {
                if model.rows.value.isEmpty {
                    Text(L("members_none")).foregroundStyle(Brand.muted)
                }
                ForEach(model.rows.value, id: \.member.id) { row in
                    Button { handle.toggleMember(id: row.member.id) } label: {
                        HStack(spacing: 12) {
                            Image(systemName: row.checked ? "checkmark.square.fill" : "square")
                                .foregroundStyle(row.checked ? Brand.accent : Brand.muted)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(row.member.name).lineLimit(1)
                                Text(verbatim: "@\(row.member.username)").font(.footnote).foregroundStyle(Brand.muted).lineLimit(1)
                            }
                            Spacer()
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(row.checked ? .isSelected : [])
                }
            }
            .searchable(text: $query, prompt: L("admin_role_members_search"))
            .onChange(of: query) { _, text in handle.setPickerQuery(value: text) }
            .navigationTitle(L("admin_role_form_members"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                // Marcar e desmarcar já mudou o formulário: não há o que cancelar, só fechar a lista.
                ToolbarItem(placement: .confirmationAction) { Button(L("action_close"), action: onDone) }
            }
        }
    }
}

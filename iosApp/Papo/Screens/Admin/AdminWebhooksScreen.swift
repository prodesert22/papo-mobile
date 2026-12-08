import Shared
import SwiftUI

/// A aba Webhooks, sobre o `WebhooksViewModel` do Android: os webhooks ativos do servidor, com "Novo webhook" e, em cada um,
/// editar (nome de exibição e avatar) e revogar (sempre com confirmação). Nomes e canais vêm do servidor e vão como texto. O token
/// de um webhook novo aparece só na janela da criação.
struct AdminWebhooksScreen: View {
    let session: AccountSession
    @StateObject private var model: AdminModel<AdminWebhooksHandle, AdminWebhooksData>

    init(session: AccountSession) {
        self.session = session
        _model = StateObject(wrappedValue: AdminModel(
            make: { AdminScreens.shared.webhooks(session: session, resizer: ProfileImageResizer()) },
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

    private func content(_ data: AdminWebhooksData) -> some View {
        let handle = model.handle
        return List {
            // Com uma janela aberta, o motivo aparece nela.
            if data.form == nil && data.editing == nil, let text = adminText(data.failureKey) {
                Section { AdminFailureNotice(text: text, onDismiss: { handle.dismissFailure() }) }
            }
            Section {
                Button { handle.openForm() } label: { Label(L("webhooks_new"), systemImage: "plus") }
                    .disabled(data.busy || !data.hasChannels)
                    .accessibilityIdentifier("admin.webhooks.new")
            } footer: {
                if !data.hasChannels { Text(L("webhooks_no_channels")) }
            }
            switch data.phase {
            case "loading":
                Section { ProgressView().frame(maxWidth: .infinity) }
            case "failed":
                Section { AdminRetryRow(text: L("webhooks_load_failed"), onRetry: { handle.reload() }) }
            case "empty":
                Section { Text(L("admin_empty")).foregroundStyle(Brand.muted) }
            default:
                Section {
                    ForEach(data.rows, id: \.id) { webhook in row(webhook, busy: data.busy, handle: handle) }
                }
            }
        }
        .scrollContentBackground(.hidden)
        // Uma janela só: criar um webhook troca o formulário pelo token sem fechar e abrir outra.
        .sheet(isPresented: Binding(get: { hasSheet(data) }, set: { if !$0 { dismissSheet(data, handle: handle) } })) {
            sheetContent(data, handle: handle)
        }
        .alert(
            L("webhook_revoke_title", data.revoking ?? ""),
            isPresented: Binding(get: { data.revoking != nil }, set: { _ in })
        ) {
            Button(L("webhook_revoke_confirm"), role: .destructive) { handle.confirmRevoke() }
            Button(L("action_cancel"), role: .cancel) { handle.cancelRevoke() }
        } message: {
            Text(L("webhook_revoke_body"))
        }
    }

    private func hasSheet(_ data: AdminWebhooksData) -> Bool {
        data.created != nil || data.form != nil || data.editing != nil
    }

    /// A janela aberta: o token do webhook recém-criado, o formulário de novo webhook ou a edição de um.
    @ViewBuilder
    private func sheetContent(_ data: AdminWebhooksData, handle: AdminWebhooksHandle) -> some View {
        if let created = data.created {
            AdminSecretSheet(
                title: L("webhook_secret_title"),
                message: L("webhook_secret_body"),
                fields: [
                    AdminSecretField(
                        label: L("webhook_secret_token"),
                        value: created.token,
                        copyTitle: L("webhook_secret_copy_token"),
                        copiedTitle: L("webhook_secret_copied")
                    ),
                    AdminSecretField(
                        label: L("webhook_secret_url"),
                        value: created.url,
                        copyTitle: L("webhook_secret_copy_url"),
                        copiedTitle: L("webhook_secret_copied")
                    ),
                ],
                footnote: L("webhook_secret_howto"),
                locked: true,
                onClose: { handle.dismissCreated() }
            )
        } else if let form = data.form {
            // Um 404 ao criar quer dizer que o canal sumiu; os outros motivos têm o texto de sempre.
            AdminNewWebhookSheet(
                handle: handle,
                form: form,
                busy: data.busy,
                failureKey: data.failureIsNotFound ? "webhook_error_channel_missing" : data.failureKey
            )
        } else if let editing = data.editing {
            AdminEditWebhookSheet(session: session, handle: handle, editing: editing, busy: data.busy, failureKey: data.failureKey)
        }
    }

    /// O deslize que fecha a janela de fora: cada uma sai do estado do ViewModel do jeito dela.
    private func dismissSheet(_ data: AdminWebhooksData, handle: AdminWebhooksHandle) {
        if data.created != nil {
            handle.dismissCreated()
        } else if data.form != nil {
            handle.closeForm()
        } else {
            handle.closeEdit()
        }
    }

    /// Uma linha de webhook: avatar, nome, como aparece nas mensagens, o canal e quem o criou.
    private func row(_ webhook: AdminWebhookRow, busy: Bool, handle: AdminWebhooksHandle) -> some View {
        let channel = webhook.channelName.map { "#\($0)" } ?? L("webhook_channel_missing")
        let detail = webhook.hasAuthor
            ? L("webhook_row_detail", channel, webhook.authorName ?? L("webhook_author_unknown"))
            : L("webhook_row_detail_no_author", channel)
        return HStack(spacing: 12) {
            AdminWebhookAvatar(
                session: session,
                webhookId: webhook.id,
                name: webhook.displayName ?? webhook.name,
                version: webhook.avatarVersion,
                size: 40
            )
            VStack(alignment: .leading, spacing: 2) {
                Text(webhook.name).lineLimit(1)
                if let shown = webhook.displayName {
                    Text(L("webhook_row_display", shown)).font(.footnote).foregroundStyle(Brand.muted).lineLimit(1)
                }
                Text(detail).font(.footnote).foregroundStyle(Brand.muted).lineLimit(2)
            }
            Spacer(minLength: 0)
            Button { handle.openEdit(id: webhook.id) } label: { Image(systemName: "pencil") }
                .buttonStyle(.borderless)
                .disabled(busy)
                .accessibilityLabel(L("webhook_edit_description", webhook.name))
            Button(role: .destructive) { handle.askRevoke(id: webhook.id) } label: { Image(systemName: "trash") }
                .buttonStyle(.borderless)
                .disabled(busy)
                .accessibilityLabel(L("webhook_revoke_description", webhook.name))
        }
    }
}

/// A janela de novo webhook: o nome e o canal em que ele fala (o servidor não deixa trocar de canal depois).
private struct AdminNewWebhookSheet: View {
    let handle: AdminWebhooksHandle
    let form: AdminWebhookFormData
    let busy: Bool
    let failureKey: String?

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField(L("webhook_form_name"), text: Binding(get: { form.name }, set: { handle.setName(value: $0) }))
                        .disabled(busy)
                        .accessibilityIdentifier("admin.webhooks.name")
                } footer: {
                    Text(nameHint).foregroundStyle(form.nameProblem.isEmpty ? Brand.muted : Brand.error)
                }
                Section {
                    ForEach(form.channels, id: \.id) { channel in
                        Button { handle.setChannel(id: channel.id) } label: {
                            HStack(spacing: 12) {
                                Image(systemName: form.channelId == channel.id ? "largecircle.fill.circle" : "circle")
                                    .foregroundStyle(form.channelId == channel.id ? Brand.accent : Brand.muted)
                                Text(verbatim: "#\(channel.name)").lineLimit(1)
                                Spacer()
                            }
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .disabled(busy)
                        .accessibilityAddTraits(form.channelId == channel.id ? .isSelected : [])
                    }
                } header: {
                    Text(L("webhook_form_channel"))
                } footer: {
                    Text(L("webhook_form_channel_help"))
                }
                if let text = adminText(failureKey) {
                    Section { Text(text).foregroundStyle(Brand.error) }
                }
            }
            .navigationTitle(L("webhook_form_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L("action_cancel")) { handle.closeForm() }.disabled(busy)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(L("webhook_form_create")) { handle.create() }
                        .disabled(!form.canCreate || busy)
                        .accessibilityIdentifier("admin.webhooks.create")
                }
            }
        }
        .interactiveDismissDisabled(busy)
    }

    private var nameHint: String {
        switch form.nameProblem {
        case "empty": return L("webhook_form_name_empty")
        case "too_long": return L("webhook_form_name_too_long", Int(form.nameMax))
        default: return L("webhook_form_name_help")
        }
    }
}

/// A edição de um webhook: o nome de exibição e o avatar (o canal e o nome do webhook o servidor não deixa trocar).
private struct AdminEditWebhookSheet: View {
    let session: AccountSession
    let handle: AdminWebhooksHandle
    let editing: AdminWebhookEditData
    let busy: Bool
    let failureKey: String?

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField(
                        L("webhook_edit_display"),
                        text: Binding(get: { editing.displayName }, set: { handle.setDisplayName(value: $0) })
                    )
                    .disabled(busy)
                } header: {
                    Text(L("webhook_edit_display"))
                } footer: {
                    if editing.displayTooLong {
                        Text(L("webhook_edit_display_too_long", Int(editing.displayMax))).foregroundStyle(Brand.error)
                    } else {
                        Text(L("webhook_edit_display_help", editing.webhookName))
                    }
                }
                avatarSection
                if let text = adminText(failureKey) {
                    Section { Text(text).foregroundStyle(Brand.error) }
                }
            }
            .navigationTitle(L("webhook_edit_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L("action_cancel")) { handle.closeEdit() }.disabled(busy)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(L("action_save")) { handle.save() }
                        .disabled(!editing.canSave || busy)
                        .accessibilityIdentifier("admin.webhooks.save")
                }
            }
        }
        .interactiveDismissDisabled(busy)
    }

    private var avatarSection: some View {
        Section {
            HStack(spacing: 12) {
                preview
                VStack(alignment: .leading, spacing: 8) {
                    AdminImagePicker(
                        title: editing.avatar == "picked" ? L("webhook_edit_avatar_change") : L("webhook_edit_avatar_pick"),
                        enabled: !busy && !editing.preparing
                    ) { handle.pickAvatar(file: $0) }
                    if editing.avatar != "remove" {
                        Button(L("webhook_edit_avatar_remove")) { handle.removeAvatar() }
                            .buttonStyle(.borderless)
                            .disabled(busy || editing.preparing)
                    }
                    if editing.avatar != "keep" {
                        Button(L("webhook_edit_avatar_undo")) { handle.keepAvatar() }
                            .buttonStyle(.borderless)
                            .disabled(busy || editing.preparing)
                    }
                }
            }
        } header: {
            Text(L("webhook_edit_avatar"))
        } footer: {
            VStack(alignment: .leading, spacing: 4) {
                Text(avatarNote)
                if let refusal = editing.refusal {
                    Text(adminRefusalText(refusal)).foregroundStyle(Brand.error)
                }
            }
        }
    }

    private var avatarNote: String {
        if editing.preparing { return L("webhook_edit_preparing") }
        if editing.avatar == "remove" { return L("webhook_edit_avatar_removed") }
        return L("webhook_edit_avatar_help")
    }

    /// O avatar como ficará: a imagem escolhida (parada), as iniciais se ele vai sair, ou o que o servidor tem.
    @ViewBuilder
    private var preview: some View {
        if editing.preparing {
            ProgressView().frame(width: 64, height: 64)
        } else if editing.avatar == "picked" {
            AdminPicture(data: editing.pickedData, name: editing.initialsName, size: 64)
        } else if editing.avatar == "remove" {
            AdminPicture(data: nil, name: editing.initialsName, size: 64)
        } else {
            AdminWebhookAvatar(session: session, webhookId: editing.webhookId, name: editing.initialsName, version: editing.avatarVersion, size: 64)
        }
    }
}

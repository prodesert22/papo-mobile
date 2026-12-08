import Shared
import SwiftUI

/// A aba Visão geral, sobre o `OverviewViewModel` do Android: nome, ícone, dono, criação e contagens do servidor e, para quem
/// pode (dono ou `manage_server`), editar nome, ícone e se ele é público ou fechado com senha. Trocar a senha ou a visibilidade
/// encerra todas as sessões do servidor, a desta conta inclusive: pede confirmação e, feita a mudança, [onSessionEnded] sai da
/// administração para a tela principal levar ao "Entrar de novo".
struct AdminOverviewScreen: View {
    let graph: AppGraph
    let session: AccountSession
    let onSessionEnded: () -> Void
    @StateObject private var model: AdminModel<AdminOverviewHandle, AdminOverviewData>

    init(graph: AppGraph, session: AccountSession, onSessionEnded: @escaping () -> Void) {
        self.graph = graph
        self.session = session
        self.onSessionEnded = onSessionEnded
        _model = StateObject(wrappedValue: AdminModel(
            make: { AdminScreens.shared.overview(graph: graph, session: session, resizer: ProfileImageResizer()) },
            screen: { $0.screen }
        ))
    }

    var body: some View {
        Group {
            if let data = model.data.value {
                AdminOverviewForm(handle: model.handle, data: data)
            } else {
                ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .onChange(of: model.data.value?.sessionEnded ?? false) { _, ended in
            if ended { onSessionEnded() }
        }
    }
}

private struct AdminOverviewForm: View {
    let handle: AdminOverviewHandle
    let data: AdminOverviewData

    /// Os campos esperam enquanto uma mudança está no ar ou o servidor está sendo lido.
    private var enabled: Bool { !data.busy && !data.loading }

    var body: some View {
        Form {
            if let text = adminText(data.failureKey) {
                Section { AdminFailureNotice(text: text, onDismiss: { handle.dismissFailure() }) }
            }
            if data.loaded {
                if data.loadFailed {
                    Section { AdminRetryRow(text: L("admin_server_load_failed"), onRetry: { handle.reload() }) }
                }
                iconSection
                nameSection
                detailsSection
                accessSection
                saveSection
            } else if data.loading {
                Section { ProgressView().frame(maxWidth: .infinity) }
            } else {
                Section { AdminRetryRow(text: L("admin_server_load_failed"), onRetry: { handle.reload() }) }
            }
        }
        .scrollContentBackground(.hidden)
        .alert(L("admin_server_confirm_title"), isPresented: Binding(get: { data.confirming }, set: { _ in })) {
            Button(L("admin_server_confirm_action"), role: .destructive) { handle.confirmSave() }
            Button(L("action_cancel"), role: .cancel) { handle.cancelSave() }
        } message: {
            Text(confirmBody)
        }
    }

    // MARK: - Ícone

    private var iconSection: some View {
        Section {
            HStack(spacing: 16) {
                AdminPicture(data: data.iconData, name: data.name.isEmpty ? data.serverName : data.name, size: 56, round: false)
                VStack(alignment: .leading, spacing: 8) {
                    // "Escolher" quando não há imagem à vista (o servidor não tem ícone, ou ele será removido); senão "Trocar".
                    AdminImagePicker(
                        title: data.hasIcon ? L("admin_server_icon_change") : L("admin_server_icon_pick"),
                        enabled: enabled && !data.preparing
                    ) { handle.pick(file: $0) }
                    if data.iconEdited {
                        Button(L("admin_server_icon_undo")) { handle.keepIcon() }
                            .buttonStyle(.borderless)
                            .disabled(!enabled)
                    } else if data.canRemoveIcon {
                        Button(L("admin_server_icon_remove"), role: .destructive) { handle.removeIcon() }
                            .buttonStyle(.borderless)
                            .disabled(!enabled)
                    }
                }
            }
        } footer: {
            VStack(alignment: .leading, spacing: 4) {
                Text(iconNote)
                if let refusal = data.refusal {
                    Text(adminRefusalText(refusal)).foregroundStyle(Brand.error)
                }
            }
        }
    }

    private var iconNote: String {
        if data.preparing { return L("admin_server_icon_preparing") }
        if data.iconRemoving { return L("admin_server_icon_removing") }
        return L("admin_server_icon_help")
    }

    // MARK: - Nome e dados

    private var nameSection: some View {
        Section {
            TextField(L("admin_server_name_label"), text: Binding(get: { data.name }, set: { handle.setName(value: $0) }))
                .disabled(!enabled)
                .accessibilityIdentifier("admin.server.name")
        } footer: {
            Text(nameHint).foregroundStyle(data.nameProblem.isEmpty ? Brand.muted : Brand.error)
        }
    }

    private var nameHint: String {
        switch data.nameProblem {
        case "empty": return L("admin_server_name_empty")
        case "too_long": return L("admin_server_name_too_long", Int(data.nameMax))
        default: return L("admin_server_name_help", Int(data.nameMax))
        }
    }

    private var detailsSection: some View {
        Section(L("server_info_section")) {
            if let owner = data.ownerName {
                Label(L("server_owner", owner), systemImage: "person")
            }
            Label(Lp("members_count", Int(data.memberCount)), systemImage: "person.2")
            Label(Lp("server_channels", Int(data.channelCount)), systemImage: "number")
            Label(Lp("server_roles", Int(data.roleCount)), systemImage: "shield")
            if let created = data.createdText {
                Label(L("server_created", created), systemImage: "calendar")
            }
        }
    }

    // MARK: - Acesso

    private var accessSection: some View {
        Section {
            Toggle(isOn: Binding(get: { data.isPublic }, set: { handle.setPublic(value: $0) })) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(L("admin_server_public_title"))
                    Text(data.isPublic ? L("admin_server_public_on") : L("admin_server_public_off"))
                        .font(.footnote)
                        .foregroundStyle(Brand.muted)
                }
            }
            .disabled(!enabled)
            .accessibilityIdentifier("admin.server.public")
            if !data.isPublic {
                SecureField(
                    L("admin_server_password_label"),
                    text: Binding(get: { data.password }, set: { handle.setPassword(value: $0) })
                )
                .disabled(!enabled)
                .accessibilityIdentifier("admin.server.password")
            }
        } header: {
            Text(L("admin_server_access_title"))
        } footer: {
            if !data.isPublic {
                VStack(alignment: .leading, spacing: 4) {
                    if let error = passwordError {
                        Text(error).foregroundStyle(Brand.error)
                    }
                    Text(passwordHint)
                }
            }
        }
    }

    /// O que está errado com a senha. Vazia, ela só é um erro de verdade quando o servidor era público; num fechado, vazia é
    /// "manter a atual".
    private var passwordError: String? {
        switch data.passwordProblem {
        case "too_long": return L("admin_server_password_too_long")
        case "weak": return data.passwordWeakKeys.map { L($0) }.joined(separator: " ")
        default: return nil
        }
    }

    private var passwordHint: String {
        if data.passwordProblem == "required" { return L("admin_server_password_required") }
        if !data.wasPublic && data.password.isEmpty { return L("admin_server_password_keep") }
        return L("password_rules")
    }

    // MARK: - Salvar

    private var saveSection: some View {
        Section {
            if data.endsSessions {
                Text(L("admin_server_sessions_warning")).font(.subheadline).foregroundStyle(Brand.error)
            }
            Button {
                handle.save()
            } label: {
                if data.busy { ProgressView().frame(maxWidth: .infinity) } else { Text(L("admin_server_save")).frame(maxWidth: .infinity) }
            }
            .disabled(!data.canSave || data.busy)
            .accessibilityIdentifier("admin.server.save")
            if data.saved {
                Text(L("admin_server_saved")).font(.subheadline).foregroundStyle(Brand.accent)
            }
        }
    }

    private var confirmBody: String {
        let body = L("admin_server_confirm_body")
        guard data.queued > 0 else { return body }
        return body + "\n\n" + Lp("password_change_queue", Int(data.queued))
    }
}

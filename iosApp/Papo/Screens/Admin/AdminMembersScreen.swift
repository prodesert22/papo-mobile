import Shared
import SwiftUI

/// A aba Membros, sobre o `MembersViewModel` do Android: os usuários já sincronizados da conta, com busca, e a folha de cada um com
/// o que a conta pode fazer ali (cargos, banir ou desbanir, link de redefinição de senha). Nomes, apelidos e cargos vêm do servidor
/// e vão como texto.
struct AdminMembersScreen: View {
    let session: AccountSession
    @StateObject private var model: AdminModel<AdminMembersHandle, AdminMembersData>
    @State private var query = ""

    init(session: AccountSession) {
        self.session = session
        _model = StateObject(wrappedValue: AdminModel(
            make: { AdminScreens.shared.members(session: session) },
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
        .searchable(text: $query, prompt: L("members_search"))
        .onChange(of: query) { _, text in model.handle.setQuery(value: text) }
    }

    private func content(_ data: AdminMembersData) -> some View {
        let handle = model.handle
        return List {
            if data.active.isEmpty && data.banned.isEmpty {
                Text(L("members_none")).foregroundStyle(Brand.muted)
            }
            if !data.active.isEmpty {
                Section(L("admin_members_section_active", Int(data.active.count))) {
                    ForEach(data.active, id: \.id) { member in row(member, handle: handle) }
                }
            }
            if !data.banned.isEmpty {
                Section(L("admin_members_section_banned", Int(data.banned.count))) {
                    ForEach(data.banned, id: \.id) { member in row(member, handle: handle) }
                }
            }
        }
        .scrollContentBackground(.hidden)
        .sheet(isPresented: Binding(get: { data.sheet != nil }, set: { if !$0 { handle.closeSheet() } })) {
            if let sheet = data.sheet {
                AdminMemberSheet(session: session, handle: handle, sheet: sheet)
            }
        }
    }

    /// Avatar, nome na cor do cargo e `@usuário`; "você" e "Banido" marcam a própria conta e quem está banido.
    private func row(_ member: AdminMemberRow, handle: AdminMembersHandle) -> some View {
        Button { handle.select(id: member.id) } label: {
            HStack(spacing: 12) {
                Avatar(session: session, user: member.user, name: member.name, size: 40)
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        Text(member.name)
                            .foregroundStyle(member.hasColor ? adminColor(member.color) : Color.primary)
                            .lineLimit(1)
                        if member.isMe { Text(L("members_you")).font(.caption).foregroundStyle(Brand.muted) }
                    }
                    Text(verbatim: "@\(member.username)").font(.footnote).foregroundStyle(Brand.muted).lineLimit(1)
                }
                Spacer()
                if member.banned { AdminBannedBadge() }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("admin.member.\(member.username)")
    }
}

private struct AdminBannedBadge: View {
    var body: some View {
        Text(L("admin_members_banned_badge"))
            .font(.caption2.weight(.semibold))
            .foregroundStyle(Brand.error)
            .padding(.horizontal, 8)
            .padding(.vertical, 2)
            .background(Brand.error.opacity(0.15), in: Capsule())
    }
}

/// A folha do membro: só as ações que a conta pode fazer com ele, relidas a cada mudança das permissões.
private struct AdminMemberSheet: View {
    let session: AccountSession
    let handle: AdminMembersHandle
    let sheet: AdminMemberSheetData

    var body: some View {
        NavigationStack {
            Form {
                Section { header }
                if let text = adminText(sheet.failureKey) {
                    Section { AdminFailureNotice(text: text, onDismiss: { handle.dismissFailure() }) }
                }
                if !sheet.canAssignRoles && !sheet.canBan && !sheet.canResetLink {
                    Section { Text(L("admin_member_no_actions")).foregroundStyle(Brand.muted) }
                }
                if sheet.canAssignRoles { rolesSection }
                if sheet.canBan {
                    Section {
                        Button(role: sheet.member.banned ? nil : .destructive) { handle.askBan() } label: {
                            Text(sheet.member.banned ? L("admin_member_unban") : L("admin_member_ban")).frame(maxWidth: .infinity)
                        }
                        .disabled(sheet.busy)
                        .accessibilityIdentifier("admin.member.ban")
                    }
                }
                if sheet.canResetLink {
                    Section {
                        Button { handle.createResetLink() } label: {
                            Text(L("admin_member_reset")).frame(maxWidth: .infinity)
                        }
                        .disabled(sheet.busy)
                    } footer: {
                        Text(L("admin_member_reset_summary"))
                    }
                }
            }
            .navigationTitle(sheet.member.name)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("action_close")) { handle.closeSheet() } }
            }
            .alert(confirmTitle, isPresented: Binding(get: { !sheet.confirm.isEmpty }, set: { _ in })) {
                Button(
                    sheet.confirm == "ban" ? L("admin_member_ban") : L("admin_member_unban"),
                    role: sheet.confirm == "ban" ? .destructive : nil
                ) { handle.confirmBan() }
                Button(L("action_cancel"), role: .cancel) { handle.cancelConfirm() }
            } message: {
                Text(sheet.confirm == "ban" ? L("admin_member_ban_body") : L("admin_member_unban_body"))
            }
            // O link é um segredo de uso único: sai da memória quando o diálogo fecha.
            .sheet(isPresented: Binding(get: { sheet.resetLink != nil }, set: { if !$0 { handle.dismissResetLink() } })) {
                if let link = sheet.resetLink {
                    AdminSecretSheet(
                        title: L("admin_reset_title"),
                        message: L("admin_reset_body", sheet.member.name),
                        fields: [AdminSecretField(
                            label: L("admin_reset_title"),
                            value: link,
                            copyTitle: L("admin_reset_copy"),
                            copiedTitle: L("admin_reset_copied")
                        )],
                        footnote: nil,
                        locked: false,
                        onClose: { handle.dismissResetLink() }
                    )
                }
            }
        }
    }

    private var confirmTitle: String {
        sheet.confirm == "ban"
            ? L("admin_member_ban_title", sheet.member.name)
            : L("admin_member_unban_title", sheet.member.name)
    }

    private var header: some View {
        HStack(spacing: 16) {
            Avatar(session: session, user: sheet.member.user, name: sheet.member.name, size: 48)
            VStack(alignment: .leading, spacing: 2) {
                Text(sheet.member.name)
                    .font(.headline)
                    .foregroundStyle(sheet.member.hasColor ? adminColor(sheet.member.color) : Color.primary)
                    .lineLimit(1)
                Text(verbatim: "@\(sheet.member.username)").font(.subheadline).foregroundStyle(Brand.muted).lineLimit(1)
            }
            Spacer()
            if sheet.member.banned { AdminBannedBadge() }
        }
    }

    private var rolesSection: some View {
        Section {
            switch sheet.rolesPhase {
            case "loading":
                ProgressView().frame(maxWidth: .infinity)
            case "failed":
                AdminRetryRow(text: L("admin_member_roles_failed"), onRetry: { handle.reloadRoles() })
            case "empty":
                Text(L("admin_member_roles_empty")).foregroundStyle(Brand.muted)
            default:
                if sheet.rolesUnknown {
                    Text(L("admin_member_roles_unknown")).font(.footnote).foregroundStyle(Brand.muted)
                }
                ForEach(sheet.roles, id: \.id) { role in roleRow(role) }
            }
        } header: {
            Text(L("admin_member_roles_title"))
        }
    }

    /// Um cargo com a bolinha da cor dele; o nome vem do servidor, como texto.
    private func roleRow(_ role: AdminRoleChoice) -> some View {
        Button { handle.toggleRole(id: role.id) } label: {
            HStack(spacing: 12) {
                Image(systemName: role.checked ? "checkmark.square.fill" : "square")
                    .foregroundStyle(role.checked ? Brand.accent : Brand.muted)
                Circle().fill(role.hasColor ? adminColor(role.color) : Brand.muted.opacity(0.5)).frame(width: 12, height: 12)
                Text(role.name).lineLimit(1)
                Spacer()
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(sheet.rolesUnknown || sheet.busy)
        .accessibilityAddTraits(role.checked ? .isSelected : [])
    }
}

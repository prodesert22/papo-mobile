import Shared
import SwiftUI

/// Uma janela que a aba Canais abre fora do `ChannelsViewModel`: a edição de nome e descrição do canal (a tela que já existe),
/// a lista de quem lê o canal e o perfil de alguém dela.
private enum AdminChannelOverlay: Identifiable {
    case settings(String)
    case members(String)
    case profile(String)

    var id: String {
        switch self {
        case let .settings(channel): return "settings/\(channel)"
        case let .members(channel): return "members/\(channel)"
        case let .profile(user): return "profile/\(user)"
        }
    }
}

/// A aba Canais, sobre o `ChannelsViewModel` do Android: os canais do servidor por categoria, na ordem dele, com "Novo canal" e,
/// em cada um, subir e descer, editar (a tela de edição do canal, que já existe), mudar de categoria, as permissões por cargo e
/// excluir. Subir, descer e mudar de categoria só mexem num rascunho da ordem: nada vai ao servidor antes de "Salvar", e criar,
/// excluir, editar e as permissões esperam. Nomes e descrições vêm do servidor e vão como texto.
struct AdminChannelsScreen: View {
    let session: AccountSession
    @StateObject private var model: AdminModel<AdminChannelsHandle, AdminChannelsData>
    @State private var overlay: AdminChannelOverlay?

    init(session: AccountSession) {
        self.session = session
        _model = StateObject(wrappedValue: AdminModel(
            make: { AdminScreens.shared.channels(session: session) },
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
        .sheet(item: $overlay) { item in overlayView(item) }
        // Salvar a ordem tem vários pedidos: a administração não fecha no meio deles.
        .preference(key: AdminCloseLockKey.self, value: model.data.value.map { $0.busy || $0.progressTotal > 0 } ?? false)
    }

    private func content(_ data: AdminChannelsData) -> some View {
        let handle = model.handle
        return List {
            // Com uma janela aberta, o motivo aparece nela.
            if data.form == nil && data.access == nil, let text = adminText(data.failureKey) {
                Section { AdminFailureNotice(text: text, onDismiss: { handle.dismissFailure() }) }
            }
            if let name = data.createdElsewhere {
                Section {
                    AdminFailureNotice(
                        text: L("admin_channels_created_elsewhere", name),
                        onDismiss: { handle.dismissCreatedElsewhere() }
                    )
                }
            }
            Section {
                Button { handle.openForm() } label: { Label(L("admin_channels_new"), systemImage: "plus") }
                    .disabled(data.busy || data.locked)
                    .accessibilityIdentifier("admin.channels.new")
            }
            if data.loadFailed {
                Section { AdminRetryRow(text: L("admin_channels_load_failed"), onRetry: { handle.reload() }) }
            }
            if data.misplaced > 0 {
                Section {
                    HStack {
                        Text(Lp("admin_channels_misplaced", Int(data.misplaced))).font(.footnote).foregroundStyle(Brand.muted)
                        Spacer()
                        Button(L("admin_channels_align")) { handle.align() }.buttonStyle(.borderless).disabled(data.busy)
                    }
                }
            }
            if data.progressTotal > 0 {
                Section {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(L("admin_channels_moving", Int(data.progressCurrent), Int(data.progressTotal))).font(.footnote)
                        ProgressView(value: Double(data.progressCurrent), total: Double(data.progressTotal))
                    }
                }
            }
            if data.isEmpty {
                Section { Text(L("admin_empty")).foregroundStyle(Brand.muted) }
            } else {
                ForEach(data.sections, id: \.category?.id) { section in sectionView(section, data: data) }
            }
        }
        .scrollContentBackground(.hidden)
        .safeAreaInset(edge: .bottom) {
            if data.locked { draftBar(data) }
        }
        .sheet(isPresented: Binding(get: { data.form != nil }, set: { if !$0 { handle.closeForm() } })) {
            if let form = data.form {
                AdminNewChannelSheet(handle: handle, form: form, busy: data.busy, failureKey: data.failureKey)
            }
        }
        .sheet(isPresented: Binding(get: { data.access != nil }, set: { if !$0 { handle.closeAccess() } })) {
            if let access = data.access {
                AdminAccessSheet(handle: handle, access: access, busy: data.busy, failureKey: data.failureKey)
            }
        }
        .confirmationDialog(
            L("admin_channel_move_title", data.moving?.channelName ?? ""),
            isPresented: Binding(get: { data.moving != nil }, set: { _ in }),
            titleVisibility: .visible
        ) {
            ForEach(data.moving?.targets ?? [], id: \.id) { target in
                Button(target.id.isEmpty ? L("admin_channels_section_root") : target.name) { handle.moveTo(id: target.id) }
            }
            Button(L("action_cancel"), role: .cancel) { handle.cancelMove() }
        } message: {
            Text(L("admin_channel_move_help"))
        }
        .alert(
            L("admin_channel_delete_title", data.deleting?.name ?? ""),
            isPresented: Binding(get: { data.deleting != nil }, set: { _ in })
        ) {
            Button(L("admin_channel_delete_confirm"), role: .destructive) { handle.confirmDelete() }
            Button(L("action_cancel"), role: .cancel) { handle.cancelDelete() }
        } message: {
            Text(data.deleting?.isCategory == true ? L("admin_channel_delete_category_body") : L("admin_channel_delete_body"))
        }
    }

    // MARK: - Lista

    /// "Sem categoria" (só se houver canal nela) ou uma categoria com os canais dela.
    @ViewBuilder
    private func sectionView(_ section: AdminChannelSection, data: AdminChannelsData) -> some View {
        Section {
            if let category = section.category {
                row(category, data: data, indented: false)
                if section.channels.isEmpty {
                    Text(L("admin_channels_category_empty"))
                        .font(.footnote)
                        .foregroundStyle(Brand.muted)
                        .padding(.leading, 28)
                }
            }
            ForEach(section.channels, id: \.id) { channel in row(channel, data: data, indented: true) }
        } header: {
            if section.category == nil {
                VStack(alignment: .leading, spacing: 2) {
                    Text(L("admin_channels_section_root"))
                    Text(Lp("server_channels", section.channels.count)).font(.caption)
                }
            }
        }
    }

    /// Uma linha de categoria (faixa com o nome em destaque e a contagem) ou de canal (recuada, com o ícone do tipo e só o nome).
    /// Ao lado, subir, descer e o menu das outras ações.
    private func row(_ channel: AdminChannelRow, data: AdminChannelsData, indented: Bool) -> some View {
        let handle = model.handle
        let isCategory = channel.kind == "category"
        let enabled = !data.busy
        return HStack(spacing: 8) {
            Image(systemName: icon(channel.kind))
                .foregroundStyle(isCategory ? Brand.accent : Brand.muted)
                .frame(width: 24)
                .accessibilityLabel(kindName(channel.kind))
            VStack(alignment: .leading, spacing: 2) {
                Text(channel.name)
                    .font(isCategory ? .subheadline.weight(.semibold) : .body)
                    .lineLimit(1)
                if isCategory {
                    Text(Lp("server_channels", Int(channel.channelCount))).font(.caption).foregroundStyle(Brand.muted)
                }
            }
            Spacer(minLength: 0)
            Button { handle.move(id: channel.id, up: true) } label: { Image(systemName: "chevron.up") }
                .buttonStyle(.borderless)
                .disabled(!enabled || !channel.canUp)
                .accessibilityLabel(L("admin_channel_move_up", channel.name))
            Button { handle.move(id: channel.id, up: false) } label: { Image(systemName: "chevron.down") }
                .buttonStyle(.borderless)
                .disabled(!enabled || !channel.canDown)
                .accessibilityLabel(L("admin_channel_move_down", channel.name))
            rowMenu(channel, data: data, isCategory: isCategory)
                .buttonStyle(.borderless)
                .disabled(!enabled)
        }
        .padding(.leading, indented ? 20 : 0)
        .listRowBackground(rowTint(channel, isCategory: isCategory))
    }

    private func rowMenu(_ channel: AdminChannelRow, data: AdminChannelsData, isCategory: Bool) -> some View {
        let handle = model.handle
        return Menu {
            Button(isCategory ? L("admin_channel_action_edit_category") : L("admin_channel_action_edit")) {
                overlay = .settings(channel.id)
            }
            .disabled(data.locked)
            if !isCategory {
                Button(L("admin_channel_action_move")) { handle.askMove(id: channel.id) }
            }
            if channel.hasPermissions {
                Button(L("admin_channel_action_access")) { handle.openAccess(id: channel.id) }.disabled(data.locked)
            }
            Button(L("admin_channel_action_delete"), role: .destructive) { handle.askDelete(id: channel.id) }.disabled(data.locked)
        } label: {
            Image(systemName: "ellipsis.circle")
        }
        .accessibilityLabel(L("admin_channel_more", channel.name))
    }

    /// [changed]: o rascunho mexeu nesta linha; a categoria tem a faixa própria.
    private func rowTint(_ channel: AdminChannelRow, isCategory: Bool) -> Color? {
        if channel.changed { return Brand.highlight }
        return isCategory ? Brand.surfaceVariant : nil
    }

    private func icon(_ kind: String) -> String {
        switch kind {
        case "voice": return "speaker.wave.2"
        case "category": return "folder"
        default: return "number"
        }
    }

    private func kindName(_ kind: String) -> String {
        switch kind {
        case "voice": return L("admin_channel_type_voice")
        case "category": return L("admin_channel_type_category")
        default: return L("admin_channel_type_text")
        }
    }

    /// A barra fixa de alterações de ordem: elas só vão ao servidor no Salvar, e Descartar volta à ordem dele sem pedido nenhum.
    private func draftBar(_ data: AdminChannelsData) -> some View {
        let handle = model.handle
        return HStack(spacing: 8) {
            VStack(alignment: .leading, spacing: 2) {
                Text(L("admin_channels_unsaved")).font(.subheadline.weight(.semibold))
                Text(L("admin_channels_unsaved_hint")).font(.caption).foregroundStyle(Brand.muted)
            }
            Spacer(minLength: 0)
            Button(L("admin_channels_discard")) { handle.discard() }
                .buttonStyle(.bordered)
                .disabled(data.busy)
            Button { handle.save() } label: {
                if data.busy { ProgressView() } else { Text(L("admin_channels_save")) }
            }
            .buttonStyle(.borderedProminent)
            .disabled(data.busy)
            .accessibilityIdentifier("admin.channels.save")
        }
        .padding(12)
        .background(.bar)
    }

    // MARK: - Janelas de fora do ViewModel

    @ViewBuilder
    private func overlayView(_ item: AdminChannelOverlay) -> some View {
        switch item {
        case let .settings(channelId):
            ChannelSettingsView(session: session, channelId: channelId, onMembers: {
                overlay = nil
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) { overlay = .members(channelId) }
            }, onClose: { overlay = nil })
        case let .members(channelId):
            MembersView(session: session, channelId: channelId, onProfile: { userId in
                overlay = nil
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) { overlay = .profile(userId) }
            }, onClose: { overlay = nil })
        case let .profile(userId):
            // Conversar com a pessoa não faz parte da administração: o botão só fecha o perfil.
            ProfileView(session: session, userId: userId, onOpenChat: { _, _ in overlay = nil }, onClose: { overlay = nil })
        }
    }
}

/// A janela de novo canal: tipo, nome, descrição (não numa categoria), categoria e os cargos que já nascem com acesso.
private struct AdminNewChannelSheet: View {
    let handle: AdminChannelsHandle
    let form: AdminChannelFormData
    let busy: Bool
    let failureKey: String?

    private var isCategory: Bool { form.kind == "category" }

    var body: some View {
        NavigationStack {
            Form {
                Section(L("admin_channel_form_type")) {
                    Picker(L("admin_channel_form_type"), selection: Binding(get: { form.kind }, set: { handle.setKind(value: $0) })) {
                        Text(L("admin_channel_type_text")).tag("text")
                        Text(L("admin_channel_type_voice")).tag("voice")
                        Text(L("admin_channel_type_category")).tag("category")
                    }
                    .pickerStyle(.segmented)
                    .disabled(busy)
                }
                nameSection
                if !isCategory {
                    topicSection
                    parentSection
                    accessSection
                }
                if let text = adminText(failureKey) {
                    Section { Text(text).foregroundStyle(Brand.error) }
                }
            }
            .navigationTitle(L("admin_channel_form_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L("action_cancel")) { handle.closeForm() }.disabled(busy)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(L("admin_channel_form_create")) { handle.create() }
                        .disabled(!form.canCreate || busy)
                        .accessibilityIdentifier("admin.channels.create")
                }
            }
        }
        .interactiveDismissDisabled(busy)
    }

    private var nameSection: some View {
        Section {
            TextField(L("admin_channel_form_name"), text: Binding(get: { form.name }, set: { handle.setName(value: $0) }))
                .textInputAutocapitalization(.never)
                .disabled(busy)
                .accessibilityIdentifier("admin.channels.name")
        } footer: {
            HStack {
                if form.nameProblem == "empty" {
                    Text(L("channel_edit_name_empty")).foregroundStyle(Brand.error)
                }
                Spacer()
                Text(L("channel_edit_counter", Int(form.nameCount), Int(form.nameMax)))
                    .foregroundStyle(form.nameProblem == "too_long" ? Brand.error : Brand.muted)
            }
        }
    }

    private var topicSection: some View {
        Section {
            TextField(
                L("admin_channel_form_topic"),
                text: Binding(get: { form.topic }, set: { handle.setTopic(value: $0) }),
                axis: .vertical
            )
            .lineLimit(2...5)
            .disabled(busy)
        } footer: {
            HStack {
                Spacer()
                Text(L("channel_edit_counter", Int(form.topicCount), Int(form.topicMax)))
                    .foregroundStyle(form.topicFits ? Brand.muted : Brand.error)
            }
        }
    }

    /// "Sem categoria" ou uma das categorias; a escolha vale só para este canal novo.
    private var parentSection: some View {
        Section {
            Picker(
                L("admin_channel_form_parent"),
                selection: Binding(get: { form.parentId ?? "" }, set: { handle.setParent(value: $0.isEmpty ? nil : $0) })
            ) {
                Text(L("admin_channels_section_root")).tag("")
                ForEach(form.categories, id: \.id) { category in Text(category.name).tag(category.id) }
            }
            .disabled(busy)
        }
    }

    /// Os cargos que já nascem com acesso (ler, enviar e voz); nenhum marcado deixa o canal aberto.
    private var accessSection: some View {
        Section {
            switch form.rolesPhase {
            case "loading":
                ProgressView().frame(maxWidth: .infinity)
            case "failed":
                AdminRetryRow(text: L("admin_member_roles_failed"), onRetry: { handle.reloadRoles() })
            default:
                ForEach(form.roles, id: \.id) { role in
                    Button { handle.toggleAccessRole(id: role.id) } label: {
                        HStack(spacing: 12) {
                            Image(systemName: role.checked ? "checkmark.square.fill" : "square")
                                .foregroundStyle(role.checked ? Brand.accent : Brand.muted)
                            Circle()
                                .fill(role.hasColor ? adminColor(role.color) : Brand.muted.opacity(0.5))
                                .frame(width: 12, height: 12)
                            Text(role.name).lineLimit(1)
                            Spacer()
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .disabled(busy)
                    .accessibilityAddTraits(role.checked ? .isSelected : [])
                }
            }
        } header: {
            Text(L("admin_channel_form_access"))
        } footer: {
            Text(L("admin_channel_form_access_help"))
        }
    }
}

/// As permissões por cargo de um canal de texto ou de voz: cada entrada é salva de uma vez, com as quatro opções, e só então
/// vai ao servidor. Um cargo sem entrada fica sem acesso quando o canal tem alguma.
private struct AdminAccessSheet: View {
    let handle: AdminChannelsHandle
    let access: AdminAccessData
    let busy: Bool
    let failureKey: String?

    var body: some View {
        NavigationStack {
            List {
                if let text = adminText(failureKey) {
                    Section { AdminFailureNotice(text: text, onDismiss: { handle.dismissFailure() }) }
                }
                switch access.phase {
                case "loading":
                    Section { ProgressView().frame(maxWidth: .infinity) }
                case "failed":
                    Section { AdminRetryRow(text: L("admin_access_load_failed"), onRetry: { handle.reloadAccess() }) }
                default:
                    Section {
                        Text(access.isOpen ? L("admin_access_open") : L("admin_access_restricted"))
                            .font(.footnote)
                            .foregroundStyle(Brand.muted)
                    }
                    ForEach(access.entries, id: \.roleId) { entry in entrySection(entry) }
                    addSection
                }
            }
            .navigationTitle(L("admin_access_title", access.channelName))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("action_close")) { handle.closeAccess() } }
            }
            .alert(
                L("admin_access_remove_title", access.removing ?? ""),
                isPresented: Binding(get: { access.removing != nil }, set: { _ in })
            ) {
                Button(L("admin_access_remove_confirm"), role: .destructive) { handle.confirmRemoveEntry() }
                Button(L("action_cancel"), role: .cancel) { handle.cancelRemoveEntry() }
            } message: {
                Text(access.removingLast ? L("admin_access_remove_last_body") : L("admin_access_remove_body"))
            }
        }
    }

    /// A entrada de um cargo: as quatro opções mudam na memória e "Salvar" envia a entrada inteira, uma vez.
    private func entrySection(_ entry: AdminAccessEntry) -> some View {
        Section {
            ForEach(entry.flags, id: \.id) { flag in
                Toggle(
                    L(flag.labelKey),
                    isOn: Binding(get: { flag.on }, set: { _ in handle.toggleFlag(roleId: entry.roleId, flag: flag.id) })
                )
                .disabled(busy)
            }
            HStack {
                Button(L("admin_access_remove"), role: .destructive) { handle.askRemoveEntry(roleId: entry.roleId) }
                    .buttonStyle(.borderless)
                    .disabled(busy)
                Spacer()
                Button(L("admin_access_save")) { handle.saveEntry(roleId: entry.roleId) }
                    .buttonStyle(.borderedProminent)
                    .disabled(busy || !entry.dirty)
            }
        } header: {
            HStack(spacing: 8) {
                Text(entry.roleName)
                if entry.isNew { Text(L("admin_access_unsaved")).font(.caption).foregroundStyle(Brand.muted) }
            }
        }
    }

    private var addSection: some View {
        Section {
            if access.addable.isEmpty {
                Text(L("admin_access_add_none")).font(.footnote).foregroundStyle(Brand.muted)
            } else {
                Menu(L("admin_access_add")) {
                    ForEach(access.addable, id: \.id) { role in
                        Button(role.name) { handle.addEntry(roleId: role.id) }
                    }
                }
                .disabled(busy)
            }
        }
    }
}

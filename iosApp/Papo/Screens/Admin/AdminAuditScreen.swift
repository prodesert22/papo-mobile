import Shared
import SwiftUI

/// A frase de uma linha da auditoria: a chave do strings.xml com os argumentos (nomes e arquivos que o servidor manda) nos
/// marcadores `%1$@`, `%2$@`... Tudo entra como texto, nunca como marcação.
func adminSentence(_ key: String, _ args: [String]) -> String {
    String(format: NSLocalizedString(key, comment: ""), locale: Locale.current, arguments: args.map { $0 as CVarArg })
}

/// A aba Auditoria, sobre o `AuditViewModel` do Android: o registro do servidor, do mais novo ao mais antigo, com filtros e a
/// página seguinte lida quando a lista chega ao fim. É só leitura: não há mudança aqui. Uma falha (um 429 também) não é repetida
/// sozinha: a tela oferece "Tentar de novo". Tudo que o servidor manda vai como texto.
struct AdminAuditScreen: View {
    let session: AccountSession
    @StateObject private var model: AdminModel<AdminAuditHandle, AdminAuditData>

    init(session: AccountSession) {
        self.session = session
        _model = StateObject(wrappedValue: AdminModel(
            make: {
                AdminScreens.shared.audit(
                    session: session,
                    actorUnknown: L("audit_actor_unknown"),
                    targetUnknown: L("audit_target_unknown")
                )
            },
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

    private func content(_ data: AdminAuditData) -> some View {
        let handle = model.handle
        return List {
            Section {
                HStack {
                    Button { handle.openFilters() } label: {
                        Label(
                            data.activeFilters == 0 ? L("audit_filters") : L("audit_filters_count", Int(data.activeFilters)),
                            systemImage: "line.3.horizontal.decrease.circle"
                        )
                    }
                    .buttonStyle(.borderless)
                    .accessibilityIdentifier("admin.audit.filters")
                    Spacer()
                    Button { handle.refresh() } label: { Image(systemName: "arrow.clockwise") }
                        .buttonStyle(.borderless)
                        .disabled(data.phase == "loading")
                        .accessibilityLabel(L("audit_refresh"))
                }
            }
            switch data.phase {
            case "loading":
                Section { ProgressView().frame(maxWidth: .infinity) }
            case "failed":
                Section { failureRow(data, fallback: L("audit_load_failed")) }
            default:
                if data.rows.isEmpty {
                    Section {
                        Text(data.activeFilters > 0 ? L("audit_empty_filtered") : L("audit_empty")).foregroundStyle(Brand.muted)
                    }
                } else {
                    Section {
                        ForEach(data.rows, id: \.id) { row in
                            VStack(alignment: .leading, spacing: 2) {
                                Text(adminSentence(row.key, row.args)).lineLimit(4)
                                if !row.time.isEmpty { Text(row.time).font(.footnote).foregroundStyle(Brand.muted) }
                            }
                        }
                        if data.hasMore { moreRow(data) }
                    }
                }
            }
        }
        .scrollContentBackground(.hidden)
        .sheet(isPresented: Binding(get: { data.draft != nil }, set: { if !$0 { handle.closeFilters() } })) {
            if let draft = data.draft {
                AdminAuditFilterSheet(handle: handle, draft: draft, actors: data.actors)
            }
        }
    }

    /// O fim da lista: a página seguinte é pedida quando esta linha aparece (uma vez por página: o cursor muda a cada uma), ou o
    /// motivo de ela ter falhado, com "Tentar de novo".
    @ViewBuilder
    private func moreRow(_ data: AdminAuditData) -> some View {
        if data.phase == "more_failed" {
            failureRow(data, fallback: L("audit_more_failed"))
        } else {
            ProgressView()
                .frame(maxWidth: .infinity)
                .id(data.cursor ?? "")
                .onAppear { model.handle.loadMore() }
        }
    }

    /// Por que a leitura falhou, no texto que cabe ao motivo, e "Tentar de novo". Nada é repetido sozinho.
    private func failureRow(_ data: AdminAuditData, fallback: String) -> some View {
        let text: String
        switch data.error {
        case "rate_limited": text = L("admin_error_rate_limited")
        case "forbidden": text = L("admin_error_forbidden")
        case "session_ended": text = L("mutation_unauthorized")
        default: text = fallback
        }
        return AdminRetryRow(text: text, onRetry: { model.handle.retry() })
    }
}

/// A janela de filtros: ação (texto livre, com a lista das conhecidas), quem fez, tipo e os dois dias. "Aplicar" lê a lista de novo.
private struct AdminAuditFilterSheet: View {
    let handle: AdminAuditHandle
    let draft: AdminAuditFilterData
    let actors: [AdminNamedId]
    private let entities = AdminScreens.shared.auditEntities()
    private let actions = AdminScreens.shared.auditActions()

    var body: some View {
        NavigationStack {
            Form {
                actionSection
                actorSection
                entitySection
                dateSection
                Section {
                    Button(L("audit_filter_clear_all"), role: .destructive) { handle.clearFilters() }
                }
            }
            .navigationTitle(L("audit_filter_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("action_cancel")) { handle.closeFilters() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(L("action_apply")) { handle.applyFilters() }
                        .disabled(draft.rangeInverted)
                        .accessibilityIdentifier("admin.audit.apply")
                }
            }
        }
    }

    /// O campo da ação: texto livre (um servidor mais novo pode gravar ações que o app não conhece) com a lista das conhecidas.
    private var actionSection: some View {
        Section {
            HStack {
                TextField(L("audit_filter_action"), text: Binding(get: { draft.action }, set: { handle.setAction(value: $0) }))
                    .font(.system(.body, design: .monospaced))
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                Menu {
                    ForEach(actions, id: \.self) { action in
                        Button(action) { handle.setAction(value: action) }
                    }
                } label: {
                    Image(systemName: "chevron.down.circle")
                }
                .accessibilityLabel(L("audit_filter_action_list"))
            }
        } header: {
            Text(L("audit_filter_action"))
        } footer: {
            Text(L("audit_filter_action_help"))
        }
    }

    /// Quem fez: qualquer pessoa, ou uma da lista de usuários do servidor.
    private var actorSection: some View {
        Section {
            Picker(
                L("audit_filter_actor"),
                selection: Binding(get: { draft.actorId ?? "" }, set: { handle.setActor(id: $0.isEmpty ? nil : $0) })
            ) {
                Text(L("audit_filter_actor_any")).tag("")
                ForEach(actors, id: \.id) { actor in Text(actor.name).tag(actor.id) }
            }
            .pickerStyle(.navigationLink)
        }
    }

    private var entitySection: some View {
        Section(L("audit_filter_entity")) {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 110), spacing: 8)], alignment: .leading, spacing: 8) {
                ForEach(entities, id: \.id) { entity in
                    let selected = draft.entityType == entity.id
                    Button { handle.toggleEntity(id: entity.id) } label: {
                        Text(entity.titleKey.map { L($0) } ?? entity.id).lineLimit(1).frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.bordered)
                    .tint(selected ? Brand.accent : Brand.muted)
                    .accessibilityAddTraits(selected ? .isSelected : [])
                }
            }
        }
    }

    private var dateSection: some View {
        Section {
            dateRow(
                title: L("audit_filter_since"),
                day: draft.since,
                set: { let day = parts($0); handle.setSince(year: day.0, month: day.1, day: day.2) },
                clear: { handle.clearSince() }
            )
            dateRow(
                title: L("audit_filter_until"),
                day: draft.until,
                set: { let day = parts($0); handle.setUntil(year: day.0, month: day.1, day: day.2) },
                clear: { handle.clearUntil() }
            )
        } footer: {
            if draft.rangeInverted {
                Text(L("audit_filter_range_inverted")).foregroundStyle(Brand.error)
            }
        }
    }

    /// Um dia do filtro: sem dia, "Qualquer dia" o escolhe (hoje, para mudar em seguida); com dia, o seletor de datas e "Limpar".
    private func dateRow(title: String, day: AdminDay?, set: @escaping (Date) -> Void, clear: @escaping () -> Void) -> some View {
        HStack {
            if let day {
                DatePicker(title, selection: Binding(get: { date(day) }, set: set), displayedComponents: .date)
                Button(L("audit_filter_date_clear"), action: clear).buttonStyle(.borderless)
            } else {
                Text(title)
                Spacer()
                Button(L("audit_filter_date_any")) { set(Date()) }.buttonStyle(.borderless)
            }
        }
    }

    private func date(_ day: AdminDay) -> Date {
        Calendar.current.date(from: DateComponents(year: Int(day.year), month: Int(day.month), day: Int(day.day))) ?? Date()
    }

    /// O dia de [date] na folhinha do aparelho (ano, mês de 1 a 12, dia), para o Kotlin montar o filtro.
    private func parts(_ date: Date) -> (Int32, Int32, Int32) {
        let found = Calendar.current.dateComponents([.year, .month, .day], from: date)
        return (Int32(found.year ?? 1970), Int32(found.month ?? 1), Int32(found.day ?? 1))
    }
}

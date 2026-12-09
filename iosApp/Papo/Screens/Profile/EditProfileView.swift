import PhotosUI
import Shared
import SwiftUI

/// A edição do próprio perfil, sobre o `EditProfileViewModel` do Compose: apelido, frase de status, descrição, frase de
/// digitação, avatar e banner. A imagem escolhida passa pela tela de recorte (`ImageCropperView`), é reduzida e recodificada sem
/// metadados antes do envio. "Salvar" manda só o que mudou e mostra o resultado de cada parte.
struct EditProfileView: View {
    let session: AccountSession
    let onClose: () -> Void
    @StateObject private var model: EditProfileModel

    init(session: AccountSession, onClose: @escaping () -> Void) {
        self.session = session
        self.onClose = onClose
        _model = StateObject(wrappedValue: EditProfileModel(session: session))
    }

    var body: some View {
        EditProfileContent(session: session, model: model, state: model.state, onClose: onClose)
    }
}

@MainActor
final class EditProfileModel: ObservableObject {
    let handle: EditProfileHandle
    let state: FlowValue<EditProfileState>
    var viewModel: EditProfileViewModel { handle.viewModel }

    init(session: AccountSession) {
        handle = ProfileScreens.shared.editProfile(session: session, resizer: ProfileImageResizer())
        state = FlowValue(handle.viewModel.state) { $0 as! EditProfileState }
    }

    deinit {
        handle.close()
    }
}

private struct EditProfileContent: View {
    let session: AccountSession
    let model: EditProfileModel
    @ObservedObject var state: FlowValue<EditProfileState>
    let onClose: () -> Void

    @State private var nickname = ""
    @State private var statusMessage = ""
    @State private var description = ""
    @State private var typing = ""
    @State private var seeded = false
    @State private var avatarItem: PhotosPickerItem?
    @State private var bannerItem: PhotosPickerItem?

    private var vm: EditProfileViewModel { model.viewModel }
    private var current: EditProfileState { state.value }

    var body: some View {
        NavigationStack {
            Group {
                switch current.load {
                case let failed as EditLoadFailed:
                    VStack(spacing: 16) {
                        Text(errorText(failed.error)).foregroundStyle(Brand.muted).multilineTextAlignment(.center)
                        Button(L("action_retry")) { vm.reload() }
                    }
                    .padding(32)
                case is EditLoadReady:
                    form
                default:
                    ProgressView()
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Brand.background.ignoresSafeArea())
            .navigationTitle(L("profile_edit_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("action_close"), action: onClose) }
                ToolbarItem(placement: .confirmationAction) {
                    Button(L("profile_edit_save")) { vm.save() }
                        .disabled(!current.canSave)
                        .accessibilityIdentifier("editProfile.save")
                }
            }
        }
        .onChange(of: current.ready) { _, ready in seed(ready) }
        .onAppear { seed(current.ready) }
        // A imagem escolhida passa pela tela de recorte, como no Android.
        .fullScreenCover(isPresented: Binding(get: { current.cropping != nil }, set: { if !$0 { vm.cancelCrop() } })) {
            if let pending = current.cropping {
                ImageCropperView(pending: pending, onConfirm: { vm.confirmCrop(request: $0) }, onCancel: { vm.cancelCrop() })
            }
        }
        .onChange(of: avatarItem) { _, item in pick(item, kind: ProfileImageKind.avatar) }
        .onChange(of: bannerItem) { _, item in pick(item, kind: ProfileImageKind.banner) }
    }

    private var form: some View {
        Form {
            Section {
                imageRow(kind: ProfileImageKind.avatar, picked: current.avatar, item: $avatarItem, title: L("profile_edit_pick_avatar"))
                if current.avatar != nil {
                    Button(L("profile_edit_discard")) { vm.discardAvatar() }
                }
            } header: {
                Text(L("profile_edit_step_avatar"))
            } footer: {
                Text(L("profile_edit_avatar_help"))
            }

            Section {
                imageRow(kind: ProfileImageKind.banner, picked: (current.banner as? BannerChangeReplace)?.picked, item: $bannerItem, title: L("profile_edit_pick_banner"))
                if current.banner is BannerChangeRemove {
                    Text(L("profile_edit_banner_removal")).foregroundStyle(Brand.muted)
                }
                if !(current.banner is BannerChangeKeep) {
                    Button(L("profile_edit_discard")) { vm.discardBanner() }
                } else if current.hasBanner {
                    Button(L("profile_edit_remove_banner"), role: .destructive) { vm.removeBanner() }
                }
            } header: {
                Text(L("profile_edit_step_banner"))
            } footer: {
                Text(L("profile_edit_banner_help"))
            }

            Section(L("profile_edit_step_text")) {
                field(L("profile_edit_nickname"), text: $nickname, field: ProfileField.nickname)
                field(L("profile_edit_status_message"), text: $statusMessage, field: ProfileField.statusmessage, emoji: true)
                field(L("profile_edit_description"), text: $description, field: ProfileField.description_, multiline: true, emoji: true)
                field(L("profile_edit_typing"), text: $typing, field: ProfileField.typing)
                Text(L("profile_edit_typing_help")).font(.footnote).foregroundStyle(Brand.muted)
            }

            let outcomes = outcomeLines
            if !outcomes.isEmpty {
                Section {
                    ForEach(outcomes, id: \.self) { Text($0).font(.footnote) }
                }
            }
            if current.hasUnsavedChanges {
                Section {
                    Text(L("profile_edit_unsaved")).foregroundStyle(Brand.muted)
                    Button(L("profile_edit_discard_all"), role: .destructive) {
                        vm.discardAll()
                        seeded = false
                        seed(true)
                    }
                }
            }
        }
        .scrollContentBackground(.hidden)
    }

    @ViewBuilder
    private func imageRow(kind: ProfileImageKind, picked: PickedImage?, item: Binding<PhotosPickerItem?>, title: String) -> some View {
        HStack(spacing: 12) {
            if let picked, let image = UIImage(data: Bytes.shared.toData(bytes: picked.image.bytes)) {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFill()
                    .frame(width: kind == ProfileImageKind.avatar ? 56 : 120, height: 56)
                    .clipShape(RoundedRectangle(cornerRadius: kind == ProfileImageKind.avatar ? 28 : 8))
            }
            if current.reducing == kind {
                ProgressView()
            }
            PhotosPicker(selection: item, matching: .images) { Text(title) }
                .disabled(current.saving)
        }
        if let refusal = current.refusals[kind] {
            Text(refusalText(refusal)).font(.footnote).foregroundStyle(Brand.error)
        }
    }

    private func field(_ title: String, text: Binding<String>, field: ProfileField, multiline: Bool = false, emoji: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            input(title, text: text, multiline: multiline, emoji: emoji)
                .onChange(of: text.wrappedValue) { _, value in vm.edit(field: field, text: value) }
            let count = text.wrappedValue.count
            let limit = Int(field.limit)
            Text(L("profile_edit_counter", count, limit))
                .font(.caption2)
                .foregroundStyle(count > limit ? Brand.error : Brand.muted)
        }
    }

    /// O campo de texto de um campo do perfil. Os campos com `emoji == true` (a frase de status e a descrição) usam o campo com
    /// sugestões de `:nome:` e o seletor de emoji; ele só lê e escreve [text] (o envio ao ViewModel e o contador ficam em `field`).
    @ViewBuilder
    private func input(_ title: String, text: Binding<String>, multiline: Bool, emoji: Bool) -> some View {
        if emoji {
            EmojiTextField(
                session: session,
                label: title,
                text: text,
                minLines: multiline ? 3 : 1,
                maxLines: multiline ? 8 : 1,
                singleLine: !multiline,
                identifier: multiline ? "editProfile.description" : "editProfile.statusMessage"
            )
        } else {
            TextField(title, text: text, axis: multiline ? .vertical : .horizontal)
                .lineLimit(multiline ? 3...8 : 1...1)
        }
    }

    /// Os campos começam com o perfil lido do servidor (uma vez; depois é a pessoa que escreve).
    private func seed(_ ready: Bool) {
        guard ready, !seeded else { return }
        seeded = true
        let draft = current.draft
        nickname = draft.nickname
        statusMessage = draft.statusMessage
        description = draft.description_
        typing = draft.typing
    }

    private func pick(_ item: PhotosPickerItem?, kind: ProfileImageKind) {
        guard let item else { return }
        Task {
            guard let data = try? await item.loadTransferable(type: Data.self) else { return }
            let type = item.supportedContentTypes.first
            vm.pick(kind: kind, file: OutgoingFiles.shared.fromData(
                data: data,
                name: kind == ProfileImageKind.avatar ? "avatar" : "banner",
                mimeType: type?.preferredMIMEType ?? "image/jpeg"
            ))
        }
    }

    private var outcomeLines: [String] {
        let steps: [(SaveStep, String)] = [
            (SaveStep.text, L("profile_edit_step_text")),
            (SaveStep.avatar, L("profile_edit_step_avatar")),
            (SaveStep.banner, L("profile_edit_step_banner")),
        ]
        return steps.compactMap { step, name in
            guard let outcome = current.outcomes[step] else { return nil }
            return "\(name): \(outcomeText(outcome))"
        }
    }

    private func outcomeText(_ outcome: StepOutcome) -> String {
        switch outcome {
        case is StepOutcomeSending: return L("profile_edit_outcome_sending")
        case is StepOutcomeSaved: return L("profile_edit_outcome_saved")
        case is StepOutcomeSkipped: return L("profile_edit_outcome_skipped")
        case let failed as StepOutcomeFailed: return mutationText(failed.result)
        default: return ""
        }
    }

    private func mutationText(_ result: MutationResult) -> String {
        switch result {
        case is MutationResultRateLimited: return L("profile_edit_failed_rate_limited")
        case is MutationResultUnauthorized: return L("profile_edit_failed_unauthorized")
        case is MutationResultUncertain: return L("profile_edit_failed_uncertain")
        case let rejected as MutationResultRejected:
            return rejected.detail.map { "\(L("profile_edit_failed_rejected")) \($0)" } ?? L("profile_edit_failed_rejected")
        default: return L("profile_edit_failed_not_sent")
        }
    }

    private func refusalText(_ refusal: ImageRefusal) -> String {
        switch refusal {
        case ImageRefusal.sourcetoolarge: return L("profile_edit_refused_source_too_large")
        case ImageRefusal.animationtoolarge: return L("profile_edit_refused_animation")
        case ImageRefusal.stilltooheavy: return L("profile_edit_refused_too_heavy")
        case ImageRefusal.unreadable: return L("profile_edit_refused_unreadable")
        default: return L("profile_edit_refused_not_an_image")
        }
    }
}

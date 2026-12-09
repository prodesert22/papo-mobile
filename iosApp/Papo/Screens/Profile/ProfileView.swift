import Shared
import SwiftUI

/// O perfil de um usuário da conta, sobre o `ProfileViewModel` do Compose: foto, nome, presença, frase de status, descrição,
/// cargos e desde quando a conta existe. De outra pessoa abre a conversa direta; o próprio, a edição.
struct ProfileView: View {
    let session: AccountSession
    let userId: String
    let onOpenChat: (String, String) -> Void
    let onClose: () -> Void
    @StateObject private var model: ProfileModel

    init(session: AccountSession, userId: String, onOpenChat: @escaping (String, String) -> Void, onClose: @escaping () -> Void) {
        self.session = session
        self.userId = userId
        self.onOpenChat = onOpenChat
        self.onClose = onClose
        _model = StateObject(wrappedValue: ProfileModel(session: session, userId: userId))
    }

    var body: some View {
        ProfileContent(
            session: session, model: model, state: model.state, users: model.users, presence: model.presence,
            onOpenChat: onOpenChat, onClose: onClose
        )
    }
}

@MainActor
final class ProfileModel: ObservableObject {
    let handle: ProfileHandle
    let state: FlowValue<ProfileUiState>
    let users: FlowValue<[String: User]>
    let presence: FlowValue<[String: Presence]>
    let emojiImages: EmojiImages
    let emojiNames: FlowValue<[String: String]>

    var viewModel: ProfileViewModel { handle.viewModel }

    init(session: AccountSession, userId: String) {
        handle = ProfileScreens.shared.profile(session: session, userId: userId)
        state = FlowValue(handle.viewModel.state) { $0 as! ProfileUiState }
        users = FlowValue(session.chat.users) { Kt.map($0) }
        presence = FlowValue(session.chat.presence) { Kt.map($0) }
        emojiImages = EmojiImages(session: session)
        emojiNames = FlowValue(session.emojis.state) { (value: Any?) -> [String: String] in
            (value as? ServerEmojis)?.idByName ?? [:]
        }
    }

    deinit {
        handle.close()
    }
}

private struct ProfileContent: View {
    let session: AccountSession
    let model: ProfileModel
    @ObservedObject var state: FlowValue<ProfileUiState>
    @ObservedObject var users: FlowValue<[String: User]>
    @ObservedObject var presence: FlowValue<[String: Presence]>
    let onOpenChat: (String, String) -> Void
    let onClose: () -> Void

    @State private var editing = false
    @State private var revealed: Set<Int> = []

    private var vm: ProfileViewModel { model.viewModel }
    private var mine: Bool { vm.userId == session.userId }

    var body: some View {
        NavigationStack {
            Group {
                switch state.value.load {
                case let loaded as ProfileLoadLoaded:
                    profile(loaded.profile)
                case is ProfileLoadNotFound:
                    message(L("profile_not_found"), retry: false)
                case let failed as ProfileLoadFailed:
                    message(errorText(failed.error), retry: true)
                default:
                    ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
                }
            }
            .background(Brand.background.ignoresSafeArea())
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("action_close"), action: onClose) }
            }
        }
        .sheet(isPresented: $editing, onDismiss: { vm.showCached() }) {
            EditProfileView(session: session) { editing = false }
        }
    }

    private func profile(_ profile: UserProfile) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                // O banner, com a foto descendo pela metade sobre o conteúdo, com um aro da cor do fundo (como no Android).
                ZStack(alignment: .bottomLeading) {
                    ProfileBanner(session: session, sha: profile.bannerSha)
                    Avatar(session: session, user: users.value[profile.id], name: profile.displayName, size: 72)
                        .padding(4)
                        .background(Circle().fill(Brand.background))
                        .padding(.leading, 16)
                        .offset(y: 40)
                }
                .padding(.bottom, 40)
                VStack(alignment: .leading, spacing: 4) {
                    Text(profile.displayName).font(.title2.weight(.semibold))
                    Text("@\(profile.username)").foregroundStyle(Brand.muted)
                        .contextMenu {
                            Button(L("profile_copy_username")) { UIPasteboard.general.string = "@\(profile.username)" }
                        }
                    Text(presenceText(profile.id)).font(.footnote).foregroundStyle(Brand.muted)
                }
                .padding(.horizontal, 20)
                .padding(.top, 8)
                .padding(.bottom, 16)
                profileDetails(profile)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private func profileDetails(_ profile: UserProfile) -> some View {
        Group {
            VStack(alignment: .leading, spacing: 16) {
                if let status = profile.statusMessage, !status.isEmpty {
                    Text(status)
                }
                if mine {
                    Button(L("profile_edit_action")) { editing = true }
                        .buttonStyle(.borderedProminent)
                        .accessibilityIdentifier("profile.edit")
                    OwnStatusPicker(session: session)
                } else {
                    Button {
                        vm.openChat { channelId in onOpenChat(channelId, profile.displayName) }
                    } label: {
                        if state.value.opening { ProgressView() } else { Text(L("profile_message")) }
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(state.value.opening)
                    if let error = state.value.openError {
                        Text(errorText(error)).font(.footnote).foregroundStyle(Brand.error)
                    }
                    BlockButton(session: session, userId: profile.id, name: profile.displayName)
                }
                if let description = profile.description_, !description.isEmpty {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(L("profile_about")).font(.headline)
                        MessageBody(
                            content: description,
                            users: users.value,
                            emojiNames: model.emojiNames.value,
                            emojis: model.emojiImages,
                            revealed: $revealed
                        )
                    }
                }
                if !profile.roles.isEmpty {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(L("profile_roles")).font(.headline)
                        FlowRoles(roles: profile.roles)
                    }
                }
                if let since = ProfileScreens.shared.memberSince(profile: profile) {
                    Text(L("profile_member_since", since)).font(.footnote).foregroundStyle(Brand.muted)
                }
            }
            .padding(.horizontal, 20)
            .padding(.bottom, 20)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private func presenceText(_ id: String) -> String {
        switch presence.value[id]?.status {
        case "online": return L("presence_online")
        case "away": return L("presence_away")
        case "busy": return L("presence_busy")
        default: return L("presence_offline")
        }
    }

    private func message(_ text: String, retry: Bool) -> some View {
        VStack(spacing: 16) {
            Text(text).multilineTextAlignment(.center).foregroundStyle(Brand.muted)
            if retry { Button(L("action_retry")) { vm.retry() } }
        }
        .padding(32)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

/// Os cargos, com a cor de cada um quando o servidor a manda.
private struct FlowRoles: View {
    let roles: [RoleSummaryDto]

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            ForEach(roles, id: \.id) { role in
                HStack(spacing: 6) {
                    Circle().fill(color(role.color)).frame(width: 10, height: 10)
                    Text(role.name)
                }
            }
        }
    }

    private func color(_ hex: String?) -> Color {
        guard let hex, hex.hasPrefix("#"), hex.count == 7, let value = UInt32(hex.dropFirst(), radix: 16) else {
            return Brand.muted
        }
        return Color(uiColor: UIColor(rgb: value))
    }
}

/// O banner do perfil (`GET /media/{sha}`, pelo cache cifrado da conta): três de largura para um de altura, recortado para cobrir.
/// Sem banner fica a cor de fundo; enquanto a imagem vem, um indicador de carregamento. Nada aqui é interpretado: é só uma imagem.
private struct ProfileBanner: View {
    let session: AccountSession
    let sha: String?
    @State private var image: UIImage?
    @State private var loading = false

    var body: some View {
        Color.clear
            .aspectRatio(3, contentMode: .fit)
            .background(Brand.surfaceVariant)
            .overlay {
                if let image {
                    Image(uiImage: image).resizable().scaledToFill()
                } else if loading {
                    ProgressView().accessibilityLabel(L("profile_banner_loading"))
                }
            }
            .clipped()
            .accessibilityHidden(image != nil)
            .task(id: sha) {
                image = nil
                guard let sha else { return }
                loading = true
                if let data = try? await IosProfileMedia.shared.banner(session: session, sha: sha) {
                    image = UIImage(data: data)
                }
                loading = false
            }
    }
}

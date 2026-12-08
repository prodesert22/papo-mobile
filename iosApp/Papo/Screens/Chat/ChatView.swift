import Shared
import SwiftUI

/// Uma conversa, sobre o `ChatViewModel` do Compose: mensagens, fila de envio, compositor, responder, editar e apagar.
struct ChatView: View {
    let session: AccountSession
    let title: String
    /// Abre outra conversa (a direta que o perfil abriu) na pilha da tela principal.
    let onOpenChat: (String, String) -> Void
    @StateObject private var screen: ChatScreenModel

    init(
        session: AccountSession,
        channelId: String,
        title: String,
        voice: VoiceRecording? = nil,
        onOpenChat: @escaping (String, String) -> Void
    ) {
        self.session = session
        self.title = title
        self.onOpenChat = onOpenChat
        _screen = StateObject(wrappedValue: ChatScreenModel(session: session, channelId: channelId, voice: voice))
    }

    var body: some View {
        ChatContent(
            session: session,
            screen: screen,
            title: title,
            messages: screen.messages,
            pending: screen.pending,
            state: screen.state,
            access: screen.access,
            users: screen.users,
            emojiNames: screen.emojiNames,
            onOpenChat: onOpenChat
        )
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        .onAppear { screen.viewModel.onVisible() }
        .onDisappear { screen.viewModel.onHidden() }
    }
}

/// O ViewModel do Kotlin desta conversa e o que a tela observa nele; fecha tudo ao sair (AGENTS.md, regra 7).
@MainActor
final class ChatScreenModel: ObservableObject {
    let handle: ChatHandle
    let messages: FlowValue<[Message]>
    let pending: FlowValue<[PendingMessage]>
    let state: FlowValue<ChatUiState>
    let access: FlowValue<ConversationAccess?>
    let users: FlowValue<[String: User]>
    /// O nome de cada emoji do servidor e o id dele, para o `:nome:` virar imagem.
    let emojiNames: FlowValue<[String: String]>
    let emojiImages: EmojiImages
    @Published var draft = ""
    private var draftSubscription: FlowSubscription?

    var viewModel: ChatViewModel { handle.viewModel }

    /// A gravação de voz do app (uma por vez), que o compositor mostra; null onde não há microfone.
    let voice: VoiceRecording?

    init(session: AccountSession, channelId: String, voice: VoiceRecording?) {
        self.voice = voice
        handle = Screens.shared.chat(session: session, channelId: channelId, voice: voice)
        let vm = handle.viewModel
        messages = FlowValue(vm.messages) { Kt.list($0) }
        pending = FlowValue(vm.pending) { Kt.list($0) }
        state = FlowValue(vm.state) { $0 as! ChatUiState }
        access = FlowValue(vm.access) { $0 as? ConversationAccess }
        users = FlowValue(session.chat.users) { Kt.map($0) }
        emojiNames = FlowValue(session.emojis.state) { (value: Any?) -> [String: String] in
            guard let emojis = value as? ServerEmojis else { return [:] }
            return emojis.idByName
        }
        emojiImages = EmojiImages(session: session)
        session.emojis.start(force: false)
        draft = ChatDraft.shared.text(viewModel: vm)
        // O que o ViewModel põe no compositor (rascunho guardado, texto da edição, campo limpo depois de enviar).
        draftSubscription = ChatDraft.shared.watch(viewModel: vm) { [weak self] text in
            MainActor.assumeIsolated {
                if self?.draft != text { self?.draft = text }
            }
        }
    }

    /// A pessoa digitou: o rascunho vai para o ViewModel, que o guarda e avisa que ela está digitando.
    func typed(_ text: String) {
        ChatDraft.shared.set(viewModel: viewModel, text: text)
        viewModel.draftEdited()
    }

    /// Relê o compositor depois de uma ação que o muda na hora (enviar, começar uma edição).
    func syncDraft() {
        draft = ChatDraft.shared.text(viewModel: viewModel)
    }

    deinit {
        draftSubscription?.close()
        handle.close()
    }
}

private struct ChatContent: View {
    let session: AccountSession
    let screen: ChatScreenModel
    let title: String
    @ObservedObject var messages: FlowValue<[Message]>
    @ObservedObject var pending: FlowValue<[PendingMessage]>
    @ObservedObject var state: FlowValue<ChatUiState>
    @ObservedObject var access: FlowValue<ConversationAccess?>
    @ObservedObject var users: FlowValue<[String: User]>
    @ObservedObject var emojiNames: FlowValue<[String: String]>
    let onOpenChat: (String, String) -> Void

    @State private var deleting: Message?
    @State private var viewing: ViewedImage?
    @State private var playing: ViewedMedia?
    @State private var profile: ProfileTarget?
    @State private var reactingTo: Message?
    @State private var atBottom = true
    /// A lista já chegou ao fim uma vez: só depois disso o topo à vista pede a página anterior. Antes, a primeira linha
    /// "aparece" durante o primeiro desenho, e cada página carregada puxava a seguinte.
    @State private var reachedBottom = false

    private var vm: ChatViewModel { screen.viewModel }

    var body: some View {
        VStack(spacing: 0) {
            messageList
            if let error = state.value.error {
                Text(errorText(error))
                    .font(.footnote)
                    .foregroundStyle(Brand.error)
                    .padding(.horizontal)
                    .onTapGesture { vm.dismissError() }
            }
            if access.value?.send != false || state.value.editing != nil {
                Composer(
                    screen: screen,
                    state: state.value,
                    canAttach: access.value?.attach == true,
                    placeholder: L("chat_placeholder", title),
                    users: users.value,
                    emojiNames: emojiNames.value
                )
            }
        }
        .background(Brand.background.ignoresSafeArea())
        .alert(L("msg_delete_title"), isPresented: Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } })) {
            Button(L("msg_delete"), role: .destructive) {
                if let message = deleting { vm.delete(message: message) }
                deleting = nil
            }
            Button(L("action_cancel"), role: .cancel) { deleting = nil }
        } message: {
            Text(L("msg_delete_body"))
        }
        .fullScreenCover(item: $viewing) { image in
            ImageViewer(session: session, image: image) { viewing = nil }
        }
        .fullScreenCover(item: $playing) { media in
            MediaPlayerView(session: session, media: media) { playing = nil }
        }
        .sheet(item: $profile) { target in
            ProfileView(session: session, userId: target.id, onOpenChat: { channelId, name in
                profile = nil
                onOpenChat(channelId, name)
            }, onClose: { profile = nil })
        }
        .sheet(item: $reactingTo) { message in
            EmojiPicker(emojiNames: emojiNames.value, emojis: screen.emojiImages, onPick: { choice in
                switch choice {
                case let .unicode(char): vm.react(message: message, emojiId: nil, unicode: char)
                case let .server(id, _): vm.react(message: message, emojiId: id, unicode: nil)
                }
                reactingTo = nil
            }, onClose: { reactingTo = nil })
        }
    }

    private var messageList: some View {
        // Mais antigas em cima, como numa conversa; o ViewModel as entrega da mais nova para a mais antiga.
        let ordered = Array(messages.value.reversed())
        return ScrollViewReader { proxy in
          ScrollView {
            LazyVStack(alignment: .leading, spacing: 2) {
                if state.value.loadingOlder {
                    ProgressView().frame(maxWidth: .infinity).padding()
                }
                if ordered.isEmpty && state.value.loadedOnce && pending.value.isEmpty {
                    Text(access.value?.send == false ? L("chat_empty_read_only") : L("chat_empty"))
                        .foregroundStyle(Brand.muted)
                        .frame(maxWidth: .infinity)
                        .padding(32)
                }
                ForEach(Array(ordered.enumerated()), id: \.element.id) { index, message in
                    MessageRow(
                        session: session,
                        message: message,
                        previous: index > 0 ? ordered[index - 1] : nil,
                        users: users.value,
                        emojiNames: emojiNames.value,
                        emojis: screen.emojiImages,
                        mine: message.authorId == session.userId,
                        onImage: { viewing = $0 },
                        onMedia: { playing = $0 },
                        onProfile: { profile = ProfileTarget(id: $0) },
                        onReact: { reaction in
                            vm.react(message: message, emojiId: reaction.emojiId, unicode: reaction.unicode)
                        }
                    )
                    .contextMenu { actions(for: message) }
                    .onAppear {
                        if index == 0 && reachedBottom && !atBottom && !state.value.reachedStart && !state.value.loadingOlder {
                            vm.loadOlder()
                        }
                        if index == ordered.count - 1 { vm.markRead(message: message) }
                    }
                }
                ForEach(pending.value, id: \.localId) { item in
                    PendingRow(item: item, vm: vm)
                }
                Color.clear.frame(height: 4).id(ChatBottom.id)
                    .onAppear {
                        atBottom = true
                        // Com a lista ainda vazia o fim aparece logo: só conta depois de haver mensagens.
                        if !ordered.isEmpty { reachedBottom = true }
                    }
                    .onDisappear { atBottom = false }
            }
            .padding(.vertical, 8)
          }
          .modifier(AnchoredAtBottom())
          .scrollDismissesKeyboard(.interactively)
          .accessibilityIdentifier("chat.messages")
          // Como a lista invertida do Compose: quem está no fim continua no fim quando chega mensagem ou o teclado abre, e o
          // que a pessoa envia sempre aparece. Quem rolou para ler o histórico fica onde está.
          .onChange(of: ordered.last?.id) { _, _ in
              // Até chegar ao fim pela primeira vez (a primeira página chegando) a lista vai para ele, sem animar.
              if !reachedBottom { scrollToBottom(proxy, animated: false) } else if atBottom { scrollToBottom(proxy) }
          }
          // A primeira carga e os emojis do servidor (que chegam aos poucos e mudam a altura das linhas) não tiram do fim
          // quem estava nele.
          .onChange(of: state.value.loadedOnce) { _, loaded in
              if loaded { scrollToBottom(proxy, animated: false) }
          }
          .onChange(of: emojiNames.value.count) { _, _ in
              if atBottom { scrollToBottom(proxy, animated: false) }
          }
          .onChange(of: pending.value.count) { old, new in
              if new > old { scrollToBottom(proxy) }
          }
          .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardDidShowNotification)) { _ in
              if atBottom { scrollToBottom(proxy) }
          }
        }
    }

    /// Vai para o fim na próxima volta da thread principal: na mesma volta em que as linhas mudam, a lista ainda não as
    /// desenhou e o fim de antes é que estaria à vista.
    private func scrollToBottom(_ proxy: ScrollViewProxy, animated: Bool = true) {
        DispatchQueue.main.async {
            if animated {
                withAnimation(.easeOut(duration: 0.2)) { proxy.scrollTo(ChatBottom.id, anchor: .bottom) }
            } else {
                proxy.scrollTo(ChatBottom.id, anchor: .bottom)
            }
        }
    }

    @ViewBuilder
    private func actions(for message: Message) -> some View {
        let mine = message.authorId == session.userId
        if access.value?.send == true {
            Button { vm.startReply(message: message) } label: { Label(L("msg_reply"), systemImage: "arrowshape.turn.up.left") }
        }
        if access.value?.react == true {
            Button { reactingTo = message } label: { Label(L("ios_msg_react"), systemImage: "face.smiling") }
        }
        if !message.content.isEmpty {
            Button { UIPasteboard.general.string = message.content } label: { Label(L("msg_copy"), systemImage: "doc.on.doc") }
        }
        if mine && message.webhookId == nil {
            Button {
                vm.startEdit(message: message)
                screen.syncDraft()
            } label: { Label(L("msg_edit"), systemImage: "pencil") }
        }
        if mine || access.value?.deleteOthers == true {
            Button(role: .destructive) { deleting = message } label: { Label(L("msg_delete"), systemImage: "trash") }
        }
    }
}

/// A lista começa no fim e, no iOS 18, continua presa a ele quando o conteúdo muda de tamanho (página antiga carregada em
/// cima, imagem ou emoji que chega e muda a altura de uma linha): o que está à vista não pula.
private struct AnchoredAtBottom: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 18.0, *) {
            content
                .defaultScrollAnchor(.bottom, for: .initialOffset)
                .defaultScrollAnchor(.bottom, for: .sizeChanges)
        } else {
            content.defaultScrollAnchor(.bottom)
        }
    }
}

/// O usuário cujo perfil está aberto.
struct ProfileTarget: Identifiable {
    let id: String
}

extension Message: @retroactive Identifiable {}

enum ChatBottom {
    static let id = "chat.bottom"
}

/// Uma mensagem que ainda não saiu: o texto, o andamento e, se falhou, reenviar ou desistir.
private struct PendingRow: View {
    let item: PendingMessage
    let vm: ChatViewModel
    @State private var confirmResend = false

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            if !item.content.isEmpty {
                Text(item.content).foregroundStyle(Brand.muted)
            }
            ForEach(Array(item.files.enumerated()), id: \.offset) { _, file in
                Label(file.name, systemImage: "paperclip").font(.footnote).foregroundStyle(Brand.muted)
            }
            status
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 6)
        .frame(maxWidth: .infinity, alignment: .leading)
        .alert(L("outbox_resend_title"), isPresented: $confirmResend) {
            Button(L("outbox_resend")) { vm.retry(localId: item.localId, confirmedDuplicate: true) }
            Button(L("action_cancel"), role: .cancel) {}
        } message: {
            Text(L("outbox_resend_body"))
        }
    }

    @ViewBuilder
    private var status: some View {
        switch item.status {
        case let failed as PendingStatusFailed:
            VStack(alignment: .leading, spacing: 4) {
                Text(failureText(failed)).font(.footnote).foregroundStyle(Brand.error)
                HStack {
                    Button(L("outbox_resend")) { vm.retry(localId: item.localId, confirmedDuplicate: false) }
                    Button(L("outbox_cancel_send"), role: .destructive) { vm.withdraw(localId: item.localId) }
                }
                .font(.footnote)
            }
        case is PendingStatusUncertain:
            HStack {
                Button(L("outbox_resend")) { confirmResend = true }
                Button(L("outbox_cancel_send"), role: .destructive) { vm.withdraw(localId: item.localId) }
            }
            .font(.footnote)
        default:
            HStack(spacing: 6) {
                ProgressView().controlSize(.small)
                if let progress = item.progress?.floatValue {
                    Text(L("outbox_sending_progress", "\(Int(progress * 100))%")).font(.footnote).foregroundStyle(Brand.muted)
                } else {
                    Text(L("outbox_sending")).font(.footnote).foregroundStyle(Brand.muted)
                }
            }
        }
    }

    private func failureText(_ failed: PendingStatusFailed) -> String {
        switch failed.reason {
        case SendFailure.ratelimited: return L("outbox_failed_rate_limited")
        case SendFailure.unauthorized: return L("outbox_failed_unauthorized")
        case SendFailure.toolarge: return L("outbox_failed_too_large")
        case SendFailure.fileunavailable: return L("outbox_failed_file_unavailable", failed.detail ?? "")
        case SendFailure.rejected:
            if let detail = failed.detail { return L("outbox_failed_rejected_detail", detail) }
            return L("outbox_failed_rejected")
        default: return L("outbox_failed_not_sent")
        }
    }
}

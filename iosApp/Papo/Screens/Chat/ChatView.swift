import Shared
import SwiftUI

/// Uma conversa, sobre o `ChatViewModel` do Compose: mensagens, fila de envio, compositor, responder, editar e apagar.
struct ChatView: View {
    let session: AccountSession
    let title: String
    /// Abre outra conversa (a direta que o perfil abriu) na pilha da tela principal.
    let onOpenChat: (String, String) -> Void
    @StateObject private var screen: ChatScreenModel
    @Environment(\.appGraph) private var graph

    init(
        session: AccountSession,
        channelId: String,
        title: String,
        voice: VoiceRecording? = nil,
        target: MessageTarget? = nil,
        onOpenChat: @escaping (String, String) -> Void
    ) {
        self.session = session
        self.title = title
        self.onOpenChat = onOpenChat
        _screen = StateObject(wrappedValue: ChatScreenModel(session: session, channelId: channelId, voice: voice, target: target))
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
            header: screen.header,
            detached: screen.detached,
            offline: screen.offline,
            transfers: screen.transfers,
            onOpenChat: onOpenChat
        )
        // As medidas das mensagens (preferências da conta) e a imagem de fundo (da conta ou do app) entram pelo ambiente.
        .modifier(AccountChatAppearance(graph: graph, session: session))
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        .task {
            // Os itens compartilhados para esta conversa entram no compositor, como no Android.
            if let graph, let share = graph.shares.take(accountId: session.accountId, channelId: screen.viewModel.channelId) {
                screen.viewModel.receiveShare(share: share)
                screen.syncDraft()
            }
        }
        .onAppear {
            screen.viewModel.onVisible()
            ChatAssist.shared.rememberOpen(session: session, channelId: screen.viewModel.channelId)
        }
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
    /// A barra da conversa: o nome, o status da outra pessoa de uma conversa direta e a descrição do canal.
    let header: FlowStream<ConversationHeader?>
    /// A conversa mostra um trecho antigo (aberta a partir de uma busca), que não chega às mensagens mais novas.
    let detached: FlowStream<Bool>
    /// O tempo real está fora do ar há uns instantes.
    let offline: FlowStream<Bool>
    /// Os downloads que a pessoa pediu nesta conversa, com o aviso flutuante de andamento e o cancelar.
    let transfers: ChatTransfers
    /// Os spoilers já mostrados, guardados no ViewModel.
    let spoilers: SpoilerMemory
    @Published var draft = ""
    /// A seleção do compositor, em UTF-16 (a mesma contagem do Kotlin).
    @Published var selection = NSRange(location: 0, length: 0)
    let session: AccountSession
    private var draftSubscription: FlowSubscription?

    var viewModel: ChatViewModel { handle.viewModel }

    /// A gravação de voz do app (uma por vez), que o compositor mostra; null onde não há microfone.
    let voice: VoiceRecording?

    init(session: AccountSession, channelId: String, voice: VoiceRecording?, target: MessageTarget? = nil) {
        self.voice = voice
        self.session = session
        handle = Screens.shared.chat(session: session, channelId: channelId, voice: voice, target: target)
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
        header = FlowStream(ChatAssist.shared.header(session: session, channelId: channelId), initial: nil) { $0 as? ConversationHeader }
        detached = FlowStream(ChatAssist.shared.detached(session: session, channelId: channelId), initial: false) { Kt.bool($0) }
        offline = FlowStream(ChatAssist.shared.offline(session: session), initial: false) { Kt.bool($0) }
        transfers = ChatTransfers(session: session)
        spoilers = SpoilerMemory(viewModel: vm)
        session.emojis.start(force: false)
        draft = ChatDraft.shared.text(viewModel: vm)
        selection = NSRange(location: Int(ChatAssist.shared.selectionStart(viewModel: vm)), length: 0)
        // O que o ViewModel põe no compositor (rascunho guardado, texto da edição, campo limpo depois de enviar).
        draftSubscription = ChatDraft.shared.watch(viewModel: vm) { [weak self] text in
            MainActor.assumeIsolated {
                guard let self, self.draft != text else { return }
                self.draft = text
                self.readSelection()
            }
        }
    }

    /// A pessoa digitou: o rascunho (com o cursor) vai para o ViewModel, que o guarda e avisa que ela está digitando. Um
    /// `:atalho:` fechado vira o emoji, como no Android.
    func typed(_ text: String, selection: NSRange, previous: String, composing: Bool) {
        ChatAssist.shared.setDraft(
            viewModel: viewModel,
            text: text,
            selectionStart: Int32(selection.location),
            selectionEnd: Int32(selection.location + selection.length)
        )
        draft = text
        self.selection = selection
        if !composing, let edit = ChatAssist.shared.closeShortcode(session: session, viewModel: viewModel, previous: previous) {
            apply(edit)
        }
        viewModel.draftEdited()
    }

    /// O cursor andou sem mudar o texto: as sugestões e a barra de formatação seguem a seleção.
    func selected(_ range: NSRange) {
        guard range != selection else { return }
        selection = range
        ChatAssist.shared.setDraft(
            viewModel: viewModel,
            text: draft,
            selectionStart: Int32(range.location),
            selectionEnd: Int32(range.location + range.length)
        )
    }

    /// O resultado de uma ação no compositor (menção, emoji, formatação), que o ViewModel já tem.
    func apply(_ edit: ComposerEdit?) {
        guard let edit else { return }
        draft = edit.text
        selection = NSRange(location: Int(edit.selectionStart), length: Int(edit.selectionEnd - edit.selectionStart))
        viewModel.draftEdited()
    }

    /// Relê o compositor depois de uma ação que o muda na hora (enviar, começar uma edição).
    func syncDraft() {
        draft = ChatDraft.shared.text(viewModel: viewModel)
        readSelection()
    }

    private func readSelection() {
        let start = Int(ChatAssist.shared.selectionStart(viewModel: viewModel))
        let end = Int(ChatAssist.shared.selectionEnd(viewModel: viewModel))
        selection = NSRange(location: start, length: max(0, end - start))
    }

    deinit {
        draftSubscription?.close()
        handle.close()
    }
}

/// Quem reagiu a uma mensagem, pedido pela reação em que se segurou (ou pela primeira, no menu).
private struct ReactorsRequest: Identifiable {
    let messageId: String
    let first: ReactionSummaryDto
    var id: String { messageId + "/" + (first.emojiId ?? first.unicode ?? "") }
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
    @ObservedObject var header: FlowStream<ConversationHeader?>
    @ObservedObject var detached: FlowStream<Bool>
    @ObservedObject var offline: FlowStream<Bool>
    @ObservedObject var transfers: ChatTransfers
    let onOpenChat: (String, String) -> Void

    @State private var deleting: Message?
    @State private var viewing: ViewedImage?
    @State private var playing: ViewedMedia?
    @State private var profile: ProfileTarget?
    @State private var reactingTo: Message?
    @State private var reactorsRequest: ReactorsRequest?
    @State private var selecting: Message?
    @State private var showingTopic = false
    @State private var showingSettings = false
    @State private var showingMembers = false
    @Environment(\.appGraph) private var graph
    @State private var atBottom = true
    /// O teclado começou a subir com a lista no fim: ao encolher, a lista tira o fim da vista (e [atBottom] vira falso) antes de
    /// o teclado terminar de aparecer, então é este valor que diz se ela volta para o fim.
    @State private var keyboardFromBottom = false
    /// Quando o fim saiu da vista pela última vez: o layout do teclado acontece antes de o aviso dele chegar a esta tela.
    @State private var leftBottomAt = Date.distantPast
    /// No iOS 18, se a lista está rolando (pelo dedo, pela inércia ou por uma animação); nil no iOS 17, que não diz.
    @State private var scrolling: Bool?
    /// A lista já chegou ao fim uma vez: só depois disso o topo à vista pede a página anterior. Antes, a primeira linha
    /// "aparece" durante o primeiro desenho, e cada página carregada puxava a seguinte.
    @State private var reachedBottom = false
    /// Mensagens de outras pessoas que chegaram enquanto a lista estava rolada para cima, sem acompanhar o fim.
    @State private var unseen = 0
    /// A mensagem mais nova que a tela já conhecia, para contar o que chegou depois dela.
    @State private var previousNewest: String?

    private var vm: ChatViewModel { screen.viewModel }

    var body: some View {
        VStack(spacing: 0) {
            messageList
            if detached.value {
                olderHistoryBar
            }
            if let problem = state.value.loadProblem, !messages.value.isEmpty || !pending.value.isEmpty {
                loadProblemBar(problem)
            }
            if let error = state.value.error {
                Text(errorText(error))
                    .font(.footnote)
                    .foregroundStyle(Brand.error)
                    .padding(.horizontal)
                    .onTapGesture { vm.dismissError() }
            }
            TypingLine(session: session, channelId: vm.channelId)
            if access.value?.send != false || state.value.editing != nil {
                Composer(
                    screen: screen,
                    state: state.value,
                    canAttach: access.value?.attach == true,
                    placeholder: L("chat_placeholder", title),
                    users: users.value,
                    emojiNames: emojiNames.value,
                    messages: messages.value,
                    everyoneAllowed: access.value?.mentionEveryone == true
                )
            }
        }
        // O fundo do tema, ou a imagem que o ambiente der à conversa (`chatBackdrop`): as mensagens não pintam fundo próprio.
        .background(ChatBackdropView())
        .environment(\.chatTransfers, transfers)
        .toolbar {
            ToolbarItem(placement: .principal) { titleView }
            ToolbarItemGroup(placement: .primaryAction) {
                Button { vm.showPinned() } label: { Image(systemName: "pin") }
                    .accessibilityLabel(L("chat_pinned"))
                    .accessibilityIdentifier("chat.pinned")
                if !ChatAssist.shared.isDm(session: session, channelId: vm.channelId) {
                    Button { showingMembers = true } label: { Image(systemName: "person.2") }
                        .accessibilityLabel(L("members_open"))
                        .accessibilityIdentifier("chat.members")
                    Button { showingSettings = true } label: { Image(systemName: "info.circle") }
                        .accessibilityLabel(L("channel_settings"))
                        .accessibilityIdentifier("chat.settings")
                }
            }
        }
        .sheet(isPresented: $showingSettings) {
            ChannelSettingsView(session: session, channelId: vm.channelId, onMembers: {
                showingSettings = false
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) { showingMembers = true }
            }, onClose: { showingSettings = false })
        }
        .sheet(isPresented: $showingMembers) {
            MembersView(session: session, channelId: vm.channelId, onProfile: { id in
                showingMembers = false
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) { profile = ProfileTarget(id: id) }
            }, onClose: { showingMembers = false })
        }
        .sheet(isPresented: $showingTopic) {
            TopicSheet(
                name: header.value?.title ?? title,
                topic: header.value?.topic ?? "",
                emojiNames: emojiNames.value,
                emojis: screen.emojiImages,
                onClose: { showingTopic = false }
            )
        }
        .sheet(isPresented: Binding(get: { state.value.pinnedList != nil }, set: { if !$0 { vm.hidePinned() } })) {
            PinnedList(
                session: session,
                messages: state.value.pinnedList ?? [],
                users: users.value,
                emojiNames: emojiNames.value,
                emojis: screen.emojiImages,
                canUnpin: access.value?.pin == true,
                onOpen: { message in
                    vm.hidePinned()
                    vm.showMessage(target: MessageTarget(id: message.id, createdAtIso: message.createdAtIso, approximate: false))
                },
                onUnpin: { vm.setPinned(message: $0, pinned: false) },
                onClose: { vm.hidePinned() }
            )
        }
        .sheet(item: $reactorsRequest) { request in
            // A folha acompanha a mensagem viva: se ela foi apagada, não há mais o que mostrar.
            if let message = messages.value.first(where: { $0.id == request.messageId }) {
                ReactorsView(session: session, message: message, first: request.first, users: users.value, emojis: screen.emojiImages) {
                    reactorsRequest = nil
                }
            } else {
                Color.clear.onAppear { reactorsRequest = nil }
            }
        }
        .sheet(item: $selecting) { message in
            SelectTextSheet(
                message: message,
                users: users.value,
                highlightEveryone: ChatAssist.shared.canEveryone(session: session, message: message),
                spoilers: screen.spoilers,
                onClose: { selecting = nil }
            )
        }
        // O arquivo baixado para levar a outro app. Com a imagem ou o player em tela cheia por cima, quem o apresenta é ele.
        .sheet(item: Binding(
            get: { (viewing == nil && playing == nil) ? transfers.sharing : nil },
            set: { if $0 == nil { transfers.sharing = nil } }
        )) { file in
            ShareSheet(items: [file.url]) { transfers.sharing = nil }
                .onDisappear { file.remove() }
        }
        .alert(L("chat_reply_not_reached"), isPresented: Binding(
            get: { state.value.replyNotReached != nil },
            set: { if !$0 { vm.dismissReplyNotReached() } }
        )) {
            Button(L("chat_reply_continue")) { vm.continueReplySearch() }
            Button(L("action_cancel"), role: .cancel) { vm.dismissReplyNotReached() }
        }
        .alert(L("chat_focus_missing"), isPresented: Binding(
            get: { state.value.targetMissing },
            set: { if !$0 { vm.dismissTargetMissing() } }
        )) {
            Button(L("action_close")) { vm.dismissTargetMissing() }
        }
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
            EmojiPicker(session: session, emojiNames: emojiNames.value, emojis: screen.emojiImages, onPick: { choice in
                switch choice {
                case let .unicode(char): vm.react(message: message, emojiId: nil, unicode: char)
                case let .server(id, _): vm.react(message: message, emojiId: id, unicode: nil)
                }
                reactingTo = nil
            }, onClose: { reactingTo = nil })
        }
    }

    // MARK: Barra

    /// O título: o nome e, embaixo, o status da outra pessoa (conversa direta, que o toque abre no perfil) ou a descrição do canal
    /// (que o toque mostra inteira).
    private var titleView: some View {
        let head = header.value
        let name = (head?.title).flatMap { $0.isEmpty ? nil : $0 } ?? title
        let peer = head?.dmUserId
        return HStack(spacing: 8) {
            if let peer {
                Avatar(session: session, user: users.value[peer], name: name, size: 28)
            }
            VStack(spacing: 0) {
                Text(name).font(.headline).lineLimit(1)
                if peer != nil {
                    Text(presenceText(head?.status)).font(.caption2).foregroundStyle(Brand.muted).lineLimit(1)
                } else if let topic = head?.topic {
                    PlainEmojiText(text: topic, emojiNames: emojiNames.value, emojis: screen.emojiImages)
                        .font(.caption2)
                        .foregroundStyle(Brand.muted)
                        .lineLimit(1)
                        .onTapGesture { showingTopic = true }
                        .accessibilityHint(L("channel_topic_open"))
                        .accessibilityAddTraits(.isButton)
                        .accessibilityIdentifier("chat.topic")
                }
            }
        }
        .contentShape(Rectangle())
        .onTapGesture {
            if let peer { profile = ProfileTarget(id: peer) }
        }
        .accessibilityElement(children: .contain)
        .accessibilityHint(peer != nil ? L("profile_open") : "")
    }

    private func presenceText(_ status: String?) -> String {
        switch status {
        case "online": return L("presence_online")
        case "away": return L("presence_away")
        case "busy": return L("presence_busy")
        default: return L("presence_offline")
        }
    }

    /// Aviso de que a lista mostra um trecho antigo, com o caminho de volta para o fim da conversa.
    private var olderHistoryBar: some View {
        let busy = state.value.loadingNewer || state.value.returning
        return HStack(spacing: 8) {
            Text(L("chat_viewing_older")).font(.footnote).foregroundStyle(Brand.muted).lineLimit(1)
            Spacer(minLength: 8)
            if busy { ProgressView().controlSize(.small) }
            Button(L("chat_go_to_latest")) { vm.goToLatest() }
                .font(.footnote.weight(.semibold))
                .disabled(busy)
                .accessibilityIdentifier("chat.latest")
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 6)
        .background(Brand.surfaceVariant)
    }

    /// A busca das mensagens recentes falhou com mensagens à vista: o aviso oferece "Tentar reconectar" (que também apressa o
    /// tempo real) ou "Tentar de novo", e o X o fecha. Sem nada à vista, quem avisa é o meio da tela.
    private func loadProblemBar(_ problem: UiError) -> some View {
        HStack(spacing: 8) {
            Text(errorText(problem)).font(.footnote).foregroundStyle(Brand.error)
            Spacer(minLength: 8)
            Button(problem is UiErrorNetwork ? L("chat_retry_connection") : L("action_retry")) { vm.retryLoad() }
                .font(.footnote.weight(.semibold))
                .disabled(state.value.reloading)
                .accessibilityIdentifier("chat.retry")
            Button { vm.dismissLoadProblem() } label: { Image(systemName: "xmark").font(.footnote) }
                .accessibilityLabel(L("action_close"))
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 6)
    }

    // MARK: Lista

    private var messageList: some View {
        // Mais antigas em cima, como numa conversa; o ViewModel as entrega da mais nova para a mais antiga.
        let ordered = Array(messages.value.reversed())
        let byId = Dictionary(ordered.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        let focus = state.value.focusId
        return ScrollViewReader { proxy in
          ScrollView {
            LazyVStack(alignment: .leading, spacing: 2) {
                if state.value.loadingOlder {
                    ProgressView().frame(maxWidth: .infinity).padding()
                }
                if ordered.isEmpty && state.value.loadedOnce && pending.value.isEmpty && state.value.loadProblem == nil {
                    Text(access.value?.send == false ? L("chat_empty_read_only") : L("chat_empty"))
                        .foregroundStyle(Brand.muted)
                        .frame(maxWidth: .infinity)
                        .padding(32)
                }
                ForEach(Array(ordered.enumerated()), id: \.element.id) { index, message in
                    let previous = index > 0 ? ordered[index - 1] : nil
                    let replied = message.replyTo.flatMap { byId[$0] }
                    if let day = ChatAssist.shared.dayBreak(older: previous, newer: message) {
                        DayDivider(day: day)
                    }
                    MessageRow(
                        session: session,
                        message: message,
                        previous: previous,
                        users: users.value,
                        emojiNames: emojiNames.value,
                        emojis: screen.emojiImages,
                        mine: message.authorId == session.userId,
                        onImage: { viewing = $0 },
                        onMedia: { playing = $0 },
                        onProfile: { profile = ProfileTarget(id: $0) },
                        onReact: { reaction in
                            vm.react(message: message, emojiId: reaction.emojiId, unicode: reaction.unicode)
                        },
                        onShowReactors: { reaction in
                            reactorsRequest = ReactorsRequest(messageId: message.id, first: reaction)
                        },
                        replied: replied,
                        replyMissing: message.replyTo.map { state.value.missingReplies.contains($0) } ?? false,
                        onOpenReply: { vm.openReply(message: message) },
                        pinned: ChatAssist.shared.isPinned(session: session, message: message),
                        addressedToMe: ChatAssist.shared.highlighted(session: session, message: message, replied: replied),
                        highlightEveryone: ChatAssist.shared.canEveryone(session: session, message: message),
                        spoilers: screen.spoilers
                    )
                    .background(focus == message.id ? Brand.accent.opacity(0.18) : Color.clear)
                    .modifier(SwipeToReply(enabled: access.value?.send == true) {
                        vm.startReply(message: message)
                        screen.syncDraft()
                    })
                    .onTapGesture(count: 2) { doubleTap(message) }
                    .contextMenu { actions(for: message) }
                    .onAppear {
                        if index == 0 && reachedBottom && !atBottom && !state.value.reachedStart && !state.value.loadingOlder {
                            vm.loadOlder()
                        }
                        if index == ordered.count - 1 && !detached.value { vm.markRead(message: message) }
                    }
                }
                ForEach(pending.value, id: \.localId) { item in
                    PendingRow(item: item, vm: vm)
                }
                Color.clear.frame(height: 4).id(ChatBottom.id)
                    .onAppear {
                        atBottom = true
                        unseen = 0
                        // Com a lista ainda vazia o fim aparece logo: só conta depois de haver mensagens.
                        if !ordered.isEmpty { reachedBottom = true }
                        // Lendo um trecho antigo, chegar ao fim dele carrega o que vem depois.
                        if detached.value && state.value.focusId == nil && !state.value.locating { vm.loadNewer() }
                    }
                    .onDisappear {
                        atBottom = false
                        leftBottomAt = Date()
                        // Com a lista parada, quem tirou o fim da vista foi o layout (o teclado, a caixa de texto ou um cartão
                        // que cresceu), não a pessoa: a lista volta ao fim, como a lista invertida do Compose.
                        if scrolling == false && reachedBottom && !detached.value && state.value.focusId == nil {
                            scrollToBottom(proxy)
                        }
                    }
            }
            .padding(.vertical, 8)
          }
          .modifier(AnchoredAtBottom())
          .modifier(ScrollActivity(scrolling: $scrolling))
          .scrollDismissesKeyboard(.interactively)
          .accessibilityIdentifier("chat.messages")
          .overlay { unloadedOverlay(empty: ordered.isEmpty && pending.value.isEmpty) }
          .overlay(alignment: .bottom) { floating(proxy) }
          // Como a lista invertida do Compose: quem está no fim continua no fim quando chega mensagem ou o teclado abre, e o
          // que a pessoa envia sempre aparece. Quem rolou para ler o histórico fica onde está.
          .onChange(of: ordered.last?.id) { _, _ in
              // Até chegar ao fim pela primeira vez (a primeira página chegando) a lista vai para ele, sem animar.
              if !reachedBottom { scrollToBottom(proxy, animated: false) } else if atBottom && !detached.value { scrollToBottom(proxy) }
          }
          // Quem não estava no fim fica sabendo do que chegou; num trecho antigo não há "novas" a contar.
          .onChange(of: messages.value.first?.id) { _, newest in
              defer { previousNewest = newest }
              guard !atBottom, reachedBottom, !detached.value, newest != previousNewest else { return }
              unseen += Int(ChatAssist.shared.arrivalsSince(session: session, previousNewestId: previousNewest, messages: messages.value))
          }
          .onChange(of: detached.value) { _, now in
              if now { unseen = 0 }
          }
          // Voltou do trecho antigo às mensagens recentes: a lista troca de conteúdo logo depois do aviso, então o fim fica
          // fixado por um instante.
          .onChange(of: state.value.latestTick) { _, _ in
              scrollToBottom(proxy, animated: false)
              for delay in [0.3, 0.8, 1.5] {
                  DispatchQueue.main.asyncAfter(deadline: .now() + delay) { scrollToBottom(proxy, animated: false) }
              }
          }
          // A primeira carga e os emojis do servidor (que chegam aos poucos e mudam a altura das linhas) não tiram do fim
          // quem estava nele.
          .onChange(of: state.value.loadedOnce) { _, loaded in
              if loaded { scrollToBottom(proxy, animated: false) }
          }
          .onChange(of: emojiNames.value.count) { _, _ in
              if atBottom { scrollToBottom(proxy, animated: false) }
          }
          // Ir para uma mensagem (a respondida, uma fixada): a lista rola até ela, que fica destacada por um momento.
          .onChange(of: focus) { _, id in
              guard let id else { return }
              DispatchQueue.main.async {
                  withAnimation { proxy.scrollTo(id, anchor: .center) }
              }
              DispatchQueue.main.asyncAfter(deadline: .now() + 2) { vm.clearFocus(id: id) }
          }
          .onChange(of: pending.value.count) { old, new in
              if new > old { scrollToBottom(proxy) }
          }
          .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { _ in
              keyboardFromBottom = atBottom || Date().timeIntervalSince(leftBottomAt) < 0.5
              if keyboardFromBottom { scrollToBottom(proxy) }
          }
          .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardDidShowNotification)) { _ in
              if atBottom || keyboardFromBottom { scrollToBottom(proxy) }
              keyboardFromBottom = false
          }
        }
    }

    /// Nada guardado no aparelho: buscando, ou sem como buscar. Diz por quê e oferece "Tentar reconectar".
    @ViewBuilder
    private func unloadedOverlay(empty: Bool) -> some View {
        if empty {
            let problem = state.value.loadProblem
            if problem != nil || (!state.value.loadedOnce && offline.value) {
                UnloadedConversation(problem: problem, reloading: state.value.reloading) { vm.retryLoad() }
            } else if !state.value.loadedOnce {
                ProgressView()
            }
        }
    }

    /// O que flutua sobre o pé da lista: o atalho para o fim (com a contagem do que chegou), o aviso de um download que terminou ou
    /// foi cancelado e o andamento do que baixa.
    private func floating(_ proxy: ScrollViewProxy) -> some View {
        VStack(alignment: .trailing, spacing: 8) {
            if !atBottom && reachedBottom && !detached.value && (unseen > 0 || messages.value.count > 10) {
                jumpPill(proxy)
                    .padding(.horizontal, 12)
            }
            if let notice = transfers.notice {
                Text(notice)
                    .font(.footnote)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(.regularMaterial, in: Capsule())
                    .padding(.horizontal, 12)
                    .task(id: notice) {
                        try? await Task.sleep(nanoseconds: 3_000_000_000)
                        if transfers.notice == notice { transfers.notice = nil }
                    }
            }
            TransferPopup(transfers: transfers)
        }
        .padding(.bottom, 8)
    }

    /// Atalho para o fim da conversa: com [unseen] a pílula conta o que chegou; sem nada novo, é só a seta.
    private func jumpPill(_ proxy: ScrollViewProxy) -> some View {
        let hasNew = unseen > 0
        return Button {
            unseen = 0
            scrollToBottom(proxy)
        } label: {
            HStack(spacing: 8) {
                Image(systemName: "arrow.down")
                if hasNew {
                    Text(Lp("chat_new_messages", unseen)).font(.subheadline.weight(.semibold))
                }
            }
            .padding(.horizontal, hasNew ? 16 : 12)
            .frame(minHeight: 44)
            .background(hasNew ? Brand.accent.opacity(0.25) : Brand.surfaceVariant, in: Capsule())
            .overlay(Capsule().stroke(Brand.muted.opacity(0.25), lineWidth: 1))
            .shadow(color: .black.opacity(0.2), radius: 3, y: 1)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(hasNew ? Lp("chat_new_messages", unseen) : L("chat_go_to_latest"))
        .accessibilityIdentifier("chat.jump")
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

    /// O toque duplo, pela escolha da pessoa em Ajustes: reagir (o Kotlin já reagiu), responder ou copiar.
    private func doubleTap(_ message: Message) {
        guard let graph else { return }
        switch ChatAssist.shared.doubleTap(graph: graph, session: session, viewModel: vm, message: message) {
        case DoubleTapAction.reply:
            vm.startReply(message: message)
            screen.syncDraft()
        case DoubleTapAction.theCopy:
            copy(message)
        default:
            break
        }
    }

    /// O texto como o autor o escreveu: `@nome` no lugar da menção do servidor.
    private func copy(_ message: Message) {
        guard !message.content.isEmpty else { return }
        UIPasteboard.general.string = ChatAssist.shared.copyable(content: message.content, users: users.value)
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
            Button { copy(message) } label: { Label(L("msg_copy"), systemImage: "doc.on.doc") }
            Button { selecting = message } label: { Label(L("msg_select"), systemImage: "text.cursor") }
        }
        let links = Array(MessageLinks.destinations(in: message.content, revealed: screen.spoilers.text(message)).prefix(8))
        if !links.isEmpty {
            // Segurar a mensagem mostra para onde cada link leva (o texto dele pode dar outro nome), com copiar e abrir.
            Menu {
                ForEach(links, id: \.self) { link in
                    Menu(link) {
                        Button { UIPasteboard.general.string = link } label: { Label(L("msg_link_copy"), systemImage: "doc.on.doc") }
                        Button {
                            if let url = URL(string: link), MessageLinks.allowed(url) { UIApplication.shared.open(url) }
                        } label: { Label(L("msg_link_open"), systemImage: "arrow.up.right.square") }
                    }
                }
            } label: { Label(L("msg_links"), systemImage: "link") }
        }
        if access.value?.pin == true {
            let pinned = ChatAssist.shared.isPinned(session: session, message: message)
            Button { vm.setPinned(message: message, pinned: !pinned) } label: {
                Label(pinned ? L("msg_unpin") : L("msg_pin"), systemImage: pinned ? "pin.slash" : "pin")
            }
        }
        if let first = message.reactions.first {
            Button { reactorsRequest = ReactorsRequest(messageId: message.id, first: first) } label: {
                Label(L("msg_reactors_label"), systemImage: "person.2")
            }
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

/// A conversa não tem nada guardado no aparelho e não há como buscá-la agora: diz por quê e oferece tentar de novo (e apressar o
/// tempo real). [problem] nil é a busca ainda em curso com o servidor fora de alcance.
private struct UnloadedConversation: View {
    let problem: UiError?
    let reloading: Bool
    let onRetry: () -> Void

    var body: some View {
        // Sem rede (ou ainda sem resposta) é o caso comum; um erro do servidor diz o que ele respondeu.
        let other: UiError? = {
            guard let problem, !(problem is UiErrorNetwork) else { return nil }
            return problem
        }()
        VStack(spacing: 16) {
            if other == nil {
                Image(systemName: "icloud.slash").font(.largeTitle).foregroundStyle(Brand.error)
            }
            Text(other.map { errorText($0) } ?? L("chat_offline_empty"))
                .foregroundStyle(Brand.muted)
                .multilineTextAlignment(.center)
            Button(action: onRetry) {
                HStack(spacing: 8) {
                    if reloading { ProgressView().controlSize(.small) }
                    Text(other == nil ? L("chat_retry_connection") : L("action_retry"))
                }
            }
            .buttonStyle(.bordered)
            .disabled(reloading)
            .accessibilityIdentifier("chat.reconnect")
        }
        .padding(32)
    }
}

/// A descrição do canal por inteiro (a da barra é cortada em uma linha), com o texto selecionável.
private struct TopicSheet: View {
    let name: String
    let topic: String
    let emojiNames: [String: String]
    @ObservedObject var emojis: EmojiImages
    let onClose: () -> Void

    var body: some View {
        NavigationStack {
            ScrollView {
                PlainEmojiText(text: topic, emojiNames: emojiNames, emojis: emojis)
                    .textSelection(.enabled)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(20)
            }
            .navigationTitle(name)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("action_close"), action: onClose) }
            }
        }
        .presentationDetents([.medium, .large])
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

/// Diz se a lista está rolando, no iOS 18; no iOS 17 o valor fica como veio.
private struct ScrollActivity: ViewModifier {
    @Binding var scrolling: Bool?

    func body(content: Content) -> some View {
        if #available(iOS 18.0, *) {
            content
                .onScrollPhaseChange { _, phase in scrolling = phase != .idle }
                .onAppear { if scrolling == nil { scrolling = false } }
        } else {
            content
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
            sending
        }
    }

    /// Na fila ou saindo: o andamento do envio dos arquivos, e "Cancelar envio", que tira da fila e, se já estava saindo, interrompe
    /// o envio (o que já subiu não vale: a mensagem não chega).
    private var sending: some View {
        VStack(alignment: .leading, spacing: 4) {
            if item.status is PendingStatusSending, !item.files.isEmpty, let progress = item.progress?.floatValue {
                ProgressView(value: Double(min(max(progress, 0), 1))).frame(maxWidth: 280)
            }
            HStack(spacing: 8) {
                if item.status is PendingStatusQueued {
                    Image(systemName: "clock").font(.footnote).foregroundStyle(Brand.muted)
                } else {
                    ProgressView().controlSize(.small)
                }
                Text(sendingText).font(.footnote).foregroundStyle(Brand.muted)
                Button(L("outbox_cancel_send"), role: .destructive) { vm.withdraw(localId: item.localId) }
                    .font(.footnote)
                    .accessibilityIdentifier("outbox.cancel")
            }
        }
    }

    private var sendingText: String {
        if item.status is PendingStatusQueued { return L("outbox_queued") }
        if !item.files.isEmpty, let progress = item.progress?.floatValue {
            return L("outbox_sending_progress", "\(Int(progress * 100))%")
        }
        return L("outbox_sending")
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

/// O separador de dia entre as mensagens: hoje, ontem ou a data.
private struct DayDivider: View {
    let day: DayBreak

    var body: some View {
        HStack(spacing: 12) {
            Rectangle().fill(Brand.muted.opacity(0.3)).frame(height: 1)
            Text(day.today ? L("chat_today") : day.yesterday ? L("chat_yesterday") : day.date)
                .font(.caption.weight(.medium))
                .foregroundStyle(Brand.muted)
                .fixedSize()
            Rectangle().fill(Brand.muted.opacity(0.3)).frame(height: 1)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
        .accessibilityElement(children: .combine)
    }
}

/// Quem está digitando, acima do compositor (a frase de digitação da pessoa, quando ela tem uma). O servidor não avisa
/// que alguém parou: o código comum expira o aviso sozinho.
private struct TypingLine: View {
    @StateObject private var typing: FlowStream<[User]>

    init(session: AccountSession, channelId: String) {
        _typing = StateObject(wrappedValue: FlowStream(ChatAssist.shared.typing(session: session, channelId: channelId), initial: []) {
            Kt.list($0)
        })
    }

    var body: some View {
        let users = typing.value
        if !users.isEmpty {
            Text(text(users))
                .font(.caption)
                .foregroundStyle(Brand.muted)
                .lineLimit(1)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 16)
                .padding(.vertical, 2)
                .accessibilityIdentifier("chat.typing")
        }
    }

    private func text(_ users: [User]) -> String {
        guard users.count == 1, let user = users.first else { return L("chat_typing_many") }
        if let phrase = user.typingPhrase, !phrase.trimmingCharacters(in: .whitespaces).isEmpty {
            return "\(user.displayName) \(phrase)"
        }
        return L("chat_typing_one", user.displayName)
    }
}

/// Deslizar a mensagem para a esquerda (o lado do fim da linha) responde, como no Android: ela acompanha o dedo até um
/// limite, mostra o ícone e, solta depois do limiar, responde. A rolagem vertical segue livre: só o arraste horizontal conta.
private struct SwipeToReply: ViewModifier {
    let enabled: Bool
    let onReply: () -> Void
    @State private var offset: CGFloat = 0
    @State private var armed = false

    private let threshold: CGFloat = 64
    private let maxPull: CGFloat = 96

    func body(content: Content) -> some View {
        content
            .offset(x: offset)
            .background(alignment: .trailing) {
                if offset < 0 {
                    Image(systemName: "arrowshape.turn.up.left.fill")
                        .foregroundStyle(armed ? Brand.accent : Brand.muted)
                        .padding(.trailing, 16)
                        .opacity(Double(min(1, -offset / threshold)))
                }
            }
            .simultaneousGesture(drag, including: enabled ? .all : .subviews)
    }

    private var drag: some Gesture {
        DragGesture(minimumDistance: 24)
            .onChanged { value in
                let dx = value.translation.width
                guard dx < 0, abs(dx) > abs(value.translation.height) * 2 else { return }
                offset = max(dx, -maxPull)
                let nowArmed = -offset >= threshold
                if nowArmed && !armed { UIImpactFeedbackGenerator(style: .light).impactOccurred() }
                armed = nowArmed
            }
            .onEnded { _ in
                if armed { onReply() }
                armed = false
                withAnimation(.spring(duration: 0.25)) { offset = 0 }
            }
    }
}

/// Liga o aspecto da conversa ao que a conta guarda (`chatAppearance`); sem o grafo do app no ambiente (uma prévia), nada muda.
private struct AccountChatAppearance: ViewModifier {
    let graph: AppGraph?
    let session: AccountSession

    func body(content: Content) -> some View {
        if let graph {
            content.chatAppearance(graph: graph, session: session)
        } else {
            content
        }
    }
}

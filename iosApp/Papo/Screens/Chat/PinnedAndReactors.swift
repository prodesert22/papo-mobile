import Combine
import Shared
import SwiftUI

/// As mensagens fixadas da conversa, com filtro; o toque leva até a mensagem e, com permissão, dá para desafixar.
struct PinnedList: View {
    let session: AccountSession
    let messages: [Message]
    let users: [String: User]
    let emojiNames: [String: String]
    @ObservedObject var emojis: EmojiImages
    let canUnpin: Bool
    let onOpen: (Message) -> Void
    let onUnpin: (Message) -> Void
    let onClose: () -> Void
    @State private var filter = ""

    private var shown: [Message] {
        let query = filter.trimmingCharacters(in: .whitespaces)
        guard !query.isEmpty else { return messages }
        // O filtro acha o que a prévia mostra: um spoiler fechado não se acha pelo texto que esconde.
        return messages.filter { message in
            let text = Markdown.shared.maskSpoilers(content: message.content, mask: Markdown.shared.SPOILER_MASK, cut: false)
            return text.localizedCaseInsensitiveContains(query) || name(of: message).localizedCaseInsensitiveContains(query)
        }
    }

    var body: some View {
        NavigationStack {
            List {
                if messages.isEmpty {
                    Text(L("chat_pinned_empty")).foregroundStyle(Brand.muted)
                } else if shown.isEmpty {
                    Text(L("chat_pinned_no_match")).foregroundStyle(Brand.muted)
                }
                ForEach(shown, id: \.id) { message in
                    Button { onOpen(message) } label: {
                        HStack(alignment: .top, spacing: 10) {
                            AuthorAvatar(session: session, message: message, user: message.authorId.flatMap { users[$0] }, name: name(of: message), size: 32)
                            VStack(alignment: .leading, spacing: 2) {
                                HStack {
                                    Text(name(of: message)).font(.subheadline.weight(.semibold))
                                    if message.webhookId != nil { AppBadge() }
                                    Text(Screens.shared.messageTime(message: message)).font(.caption).foregroundStyle(Brand.muted)
                                }
                                // A mesma prévia do Android: spoiler coberto, menção com nome, emoji do servidor como imagem.
                                PreviewLine(
                                    content: message.content,
                                    users: users,
                                    emojiNames: emojiNames,
                                    emojis: emojis,
                                    fallback: PreviewLine.fallbackName(of: message),
                                    lineLimit: 4
                                )
                                .font(.subheadline)
                                .foregroundStyle(.primary)
                            }
                        }
                    }
                    .swipeActions {
                        if canUnpin {
                            Button(role: .destructive) { onUnpin(message) } label: { Label(L("msg_unpin"), systemImage: "pin.slash") }
                        }
                    }
                }
            }
            .searchable(text: $filter, prompt: L("chat_pinned_filter"))
            .navigationTitle(L("chat_pinned"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("action_close"), action: onClose) }
            }
        }
    }

    private func name(of message: Message) -> String {
        if let external = message.externalAuthor, !external.name.isEmpty { return external.name }
        if let id = message.authorId, let user = users[id] { return user.displayName }
        return L("chat_unknown_user")
    }
}

/// Quem reagiu a uma mensagem, por emoji, como a folha do Android: o servidor só avisa a contagem, então a lista é lida
/// quando a folha abre, em páginas (`ReactorList`). Abre na reação [first] (a que se segurou), ou na primeira.
struct ReactorsView: View {
    let session: AccountSession
    let message: Message
    let users: [String: User]
    @ObservedObject var emojis: EmojiImages
    let onClose: () -> Void

    @StateObject private var model: ReactorsModel
    @State private var selected: Int

    init(
        session: AccountSession,
        message: Message,
        first: ReactionSummaryDto? = nil,
        users: [String: User],
        emojis: EmojiImages,
        onClose: @escaping () -> Void
    ) {
        self.session = session
        self.message = message
        self.users = users
        self.emojis = emojis
        self.onClose = onClose
        _model = StateObject(wrappedValue: ReactorsModel(session: session, message: message))
        let start = first.flatMap { wanted in message.reactions.firstIndex { $0.emojiId == wanted.emojiId && $0.unicode == wanted.unicode } }
        _selected = State(initialValue: start ?? 0)
    }

    var body: some View {
        let reactions = message.reactions
        let state = model.state.value
        NavigationStack {
            VStack(spacing: 0) {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack {
                        ForEach(Array(reactions.enumerated()), id: \.offset) { index, reaction in
                            Button {
                                selected = index
                                model.handle.reveal(emojiId: reaction.emojiId, unicode: reaction.unicode)
                            } label: {
                                HStack(spacing: 4) {
                                    emoji(reaction.emojiId, reaction.unicode)
                                    Text("\(reaction.count)").font(.caption)
                                }
                                .padding(.horizontal, 10)
                                .padding(.vertical, 6)
                                .background(selected == index ? Brand.accent.opacity(0.25) : Brand.surfaceVariant, in: Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding()
                }
                List {
                    if let current = reactions[safe: selected] {
                        let group = state?.groups.first { $0.emojiId == current.emojiId && $0.unicode == current.unicode }
                        let people = group?.users ?? []
                        ForEach(people, id: \.id) { reactor in
                            let user = users[reactor.userId]
                            HStack(spacing: 10) {
                                Avatar(session: session, user: user, name: user?.displayName ?? "?", size: 32)
                                VStack(alignment: .leading) {
                                    Text(user?.displayName ?? L("chat_unknown_user")).font(.subheadline.weight(.semibold))
                                    if let user { Text("@\(user.username)").font(.caption).foregroundStyle(Brand.muted) }
                                }
                            }
                        }
                        if people.isEmpty && state?.loading == false && state?.hasMore == false {
                            Text(L("reactors_empty")).foregroundStyle(Brand.muted)
                        }
                    }
                    if state?.loading == true {
                        ProgressView().frame(maxWidth: .infinity)
                    } else if state?.hasMore == true {
                        Button(L("reactors_load_more")) { model.handle.loadMore() }
                    }
                    if state?.error != nil {
                        Text(L("error_network")).font(.footnote).foregroundStyle(Brand.error)
                    }
                }
            }
            .navigationTitle(L("reactors_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("action_close"), action: onClose) }
            }
        }
        .onAppear {
            if let first = reactions[safe: selected] ?? reactions.first { model.handle.reveal(emojiId: first.emojiId, unicode: first.unicode) }
        }
    }

    @ViewBuilder
    private func emoji(_ id: String?, _ unicode: String?) -> some View {
        if let id, let image = emojis.image(id) {
            Image(uiImage: image).resizable().scaledToFit().frame(width: 20, height: 20)
        } else {
            Text(unicode ?? "⭐")
        }
    }
}

/// A lista de quem reagiu, com o escopo dela; fecha ao sair (regra 7).
@MainActor
final class ReactorsModel: ObservableObject {
    let handle: ReactorsHandle
    let state: FlowValue<ReactorsState?>
    private var watching: AnyCancellable?

    init(session: AccountSession, message: Message) {
        handle = ReactorsHandle(session: session, message: message)
        state = FlowValue(handle.state) { $0 as? ReactorsState }
        watching = state.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() }
    }

    deinit {
        handle.close()
    }
}

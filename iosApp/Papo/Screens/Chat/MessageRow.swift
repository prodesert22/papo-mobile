import Shared
import SwiftUI

/// Uma mensagem da conversa: autor e hora (só no começo de um grupo), texto, anexos e reações.
struct MessageRow: View {
    let session: AccountSession
    let message: Message
    let previous: Message?
    let users: [String: User]
    let emojiNames: [String: String]
    @ObservedObject var emojis: EmojiImages
    let mine: Bool
    let onImage: (ViewedImage) -> Void
    let onMedia: (ViewedMedia) -> Void
    let onProfile: (String) -> Void
    /// Toca numa reação: a pessoa entra ou sai dela (o `ChatViewModel.react` alterna).
    let onReact: (ReactionSummaryDto) -> Void
    /// A mensagem respondida, quando está carregada; senão a linha mostra o aviso e o toque a procura.
    var replied: Message? = nil
    /// O servidor disse que a respondida não existe mais.
    var replyMissing = false
    var onOpenReply: () -> Void = {}
    var pinned = false

    @State private var revealed: Set<Int> = []

    private var startsGroup: Bool {
        guard let previous else { return true }
        return !Screens.shared.continuesGroup(older: previous, newer: message)
    }

    var body: some View {
        HStack(alignment: .top, spacing: 10) {
            if startsGroup {
                Avatar(session: session, user: message.authorId.flatMap { users[$0] }, name: authorName)
                    .overlay(alignment: .bottomTrailing) {
                        if message.webhookId == nil, message.externalAuthor == nil, let id = message.authorId {
                            PresenceDot(session: session, userId: id)
                        }
                    }
                    .onTapGesture { openProfile() }
            } else {
                Color.clear.frame(width: 36, height: 1)
            }
            VStack(alignment: .leading, spacing: 4) {
                if message.replyTo != nil {
                    replyLine
                }
                if startsGroup {
                    HStack(alignment: .firstTextBaseline, spacing: 6) {
                        Text(authorName).font(.subheadline.weight(.semibold))
                            .onTapGesture { openProfile() }
                        Text(Screens.shared.messageTime(message: message))
                            .font(.caption)
                            .foregroundStyle(Brand.muted)
                        if pinned {
                            Image(systemName: "pin.fill")
                                .font(.caption2)
                                .foregroundStyle(Brand.muted)
                                .accessibilityLabel(L("msg_pinned"))
                        }
                    }
                }
                if !message.content.isEmpty && !IosEmbeds.shared.isOnlyGifLink(content: message.content, embeds: message.embeds) {
                    MessageBody(content: message.content, users: users, emojiNames: emojiNames, emojis: emojis, revealed: $revealed)
                }
                if message.edited {
                    Text(L("chat_edited")).font(.caption2).foregroundStyle(Brand.muted)
                }
                ForEach(message.attachments, id: \.id) { attachment in
                    AttachmentView(
                        session: session,
                        messageId: message.id,
                        attachment: attachment,
                        onImage: onImage,
                        onMedia: onMedia,
                        audioTrack: IosAudio.shared.isAudio(attachment: attachment)
                            ? IosAudio.shared.track(session: session, message: message, attachment: attachment)
                            : nil,
                        siblings: message.attachments.filter { $0.isImage && $0.mimeType != "image/svg+xml" }
                    )
                }
                ForEach(message.embeds, id: \.id) { embed in
                    EmbedCard(session: session, embed: embed)
                }
                if !message.reactions.isEmpty {
                    reactions
                }
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 12)
        .padding(.top, startsGroup ? 8 : 0)
        .accessibilityElement(children: .contain)
    }

    /// A mensagem respondida, numa linha acima desta: o autor e o começo do texto. O toque vai até ela.
    private var replyLine: some View {
        Button(action: onOpenReply) {
            HStack(spacing: 6) {
                Image(systemName: "arrowshape.turn.up.left.fill").font(.caption2)
                if let replied {
                    Text(name(of: replied)).font(.caption.weight(.semibold))
                    Text(replied.content.isEmpty ? L("notif_system_attachment") : replied.content)
                        .font(.caption)
                        .lineLimit(1)
                } else {
                    Text(replyMissing ? L("chat_reply_missing") : L("chat_reply_unloaded")).font(.caption).italic()
                }
            }
            .foregroundStyle(Brand.muted)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .buttonStyle(.plain)
        .disabled(replyMissing)
        .accessibilityLabel(L("chat_reply_open"))
    }

    private func name(of message: Message) -> String {
        if let external = message.externalAuthor, !external.name.isEmpty { return external.name }
        if let id = message.authorId, let user = users[id] { return user.displayName }
        return L("chat_unknown_user")
    }

    /// O emoji da reação: o Unicode, ou a imagem do emoji do servidor (o nome dele enquanto ela não chega).
    private func reactionLabel(_ reaction: ReactionSummaryDto) -> Text {
        let count = Text(verbatim: " \(reaction.count)")
        if let id = reaction.emojiId {
            if let image = emojis.image(id) { return Text(Image(uiImage: image)) + count }
            let name = emojiNames.first { $0.value == id }?.key
            return Text(verbatim: name.map { ":\($0):" } ?? "⭐") + count
        }
        return Text(verbatim: reaction.unicode ?? "⭐") + count
    }

    /// O perfil de quem escreveu; webhooks e autores de pontes não têm perfil no servidor.
    private func openProfile() {
        guard message.webhookId == nil, message.externalAuthor == nil, let id = message.authorId else { return }
        onProfile(id)
    }

    private var authorName: String {
        if let external = message.externalAuthor, !external.name.isEmpty { return external.name }
        if let id = message.authorId, let user = users[id] { return user.displayName }
        return L("chat_unknown_user")
    }

    private var reactions: some View {
        HStack(spacing: 6) {
            ForEach(Array(message.reactions.enumerated()), id: \.offset) { _, reaction in
                let mineReaction = message.reactedWith(reaction: reaction)
                Button { onReact(reaction) } label: {
                    reactionLabel(reaction)
                        .font(.caption)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(
                            mineReaction ? Brand.accent.opacity(0.25) : Brand.surfaceVariant,
                            in: Capsule()
                        )
                }
                .buttonStyle(.plain)
            }
        }
    }
}

/// A foto de perfil, do cache cifrado da conta; sem ela, a inicial do nome.
struct Avatar: View {
    let session: AccountSession
    let user: User?
    let name: String
    var size: CGFloat = 36
    @State private var image: UIImage?

    var body: some View {
        ZStack {
            Circle().fill(Brand.surfaceVariant)
            if let image {
                Image(uiImage: image).resizable().scaledToFill()
            } else {
                Text(String(name.prefix(1)).uppercased()).font(.subheadline.weight(.semibold)).foregroundStyle(Brand.muted)
            }
        }
        .frame(width: size, height: size)
        .clipShape(Circle())
        .accessibilityHidden(true)
        .task(id: user.map { "\($0.id)/\($0.avatarVersion)" }) {
            guard let user, user.avatarVersion > 0 else { return }
            if let data = try? await IosMedia.shared.avatar(session: session, userId: user.id, version: user.avatarVersion) {
                image = UIImage(data: data)
            }
        }
    }
}

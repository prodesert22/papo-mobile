import Shared
import SwiftUI

/// Uma mensagem da conversa: autor e hora (só no começo de um grupo), texto, anexos e reações.
struct MessageRow: View {
    let session: AccountSession
    let message: Message
    let previous: Message?
    let users: [String: User]
    let mine: Bool
    let onImage: (ViewedImage) -> Void

    @State private var revealed: Set<Int> = []

    private var startsGroup: Bool {
        guard let previous else { return true }
        return !Screens.shared.continuesGroup(older: previous, newer: message)
    }

    var body: some View {
        HStack(alignment: .top, spacing: 10) {
            if startsGroup {
                Avatar(session: session, user: message.authorId.flatMap { users[$0] }, name: authorName)
            } else {
                Color.clear.frame(width: 36, height: 1)
            }
            VStack(alignment: .leading, spacing: 4) {
                if startsGroup {
                    HStack(alignment: .firstTextBaseline, spacing: 6) {
                        Text(authorName).font(.subheadline.weight(.semibold))
                        Text(Screens.shared.messageTime(message: message))
                            .font(.caption)
                            .foregroundStyle(Brand.muted)
                    }
                }
                if !message.content.isEmpty {
                    MessageBody(content: message.content, users: users, revealed: $revealed)
                }
                if message.edited {
                    Text(L("chat_edited")).font(.caption2).foregroundStyle(Brand.muted)
                }
                ForEach(message.attachments, id: \.id) { attachment in
                    AttachmentView(session: session, messageId: message.id, attachment: attachment, onImage: onImage)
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

    private var authorName: String {
        if let external = message.externalAuthor, !external.name.isEmpty { return external.name }
        if let id = message.authorId, let user = users[id] { return user.displayName }
        return L("chat_unknown_user")
    }

    private var reactions: some View {
        HStack(spacing: 6) {
            ForEach(Array(message.reactions.enumerated()), id: \.offset) { _, reaction in
                let mineReaction = message.reactedWith(reaction: reaction)
                Text("\(reaction.unicode ?? "⭐") \(reaction.count)")
                    .font(.caption)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(
                        mineReaction ? Brand.accent.opacity(0.25) : Brand.surfaceVariant,
                        in: Capsule()
                    )
            }
        }
    }
}

/// A foto de perfil, do cache cifrado da conta; sem ela, a inicial do nome.
struct Avatar: View {
    let session: AccountSession
    let user: User?
    let name: String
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
        .frame(width: 36, height: 36)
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

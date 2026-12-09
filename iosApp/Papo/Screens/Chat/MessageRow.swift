import Shared
import SwiftUI

/// Os spoilers que a pessoa já mostrou nesta conversa. Moram no `ChatViewModel` (o `SpoilerReveals` do Android), e não na linha:
/// a lista preguiçosa descarta a linha ao rolar, e o spoiler voltaria a ficar escondido. Só vivem enquanto a conversa está aberta.
struct SpoilerMemory {
    let viewModel: ChatViewModel

    /// Os spoilers de texto já mostrados de [message] (vale só se o texto dela ainda é o mesmo).
    func text(_ message: Message) -> Set<Int> {
        Set(IosSpoilers.shared.text(viewModel: viewModel, messageId: message.id, content: message.content).map { $0.intValue })
    }

    func reveal(_ message: Message, spoiler: Int) {
        IosSpoilers.shared.revealText(viewModel: viewModel, messageId: message.id, content: message.content, spoiler: Int32(spoiler))
    }

    /// Os anexos de spoiler já mostrados de [message].
    func files(_ message: Message) -> Set<String> {
        IosSpoilers.shared.files(viewModel: viewModel, messageId: message.id)
    }

    func revealFile(_ message: Message, attachmentId: String) {
        IosSpoilers.shared.revealFile(viewModel: viewModel, messageId: message.id, attachmentId: attachmentId)
    }
}

/// Uma mensagem da conversa: autor e hora (só no começo de um grupo), texto, anexos e reações. As medidas (tamanho do texto, espaço,
/// hora, foto) vêm do ambiente (`messageMetrics`); a mensagem que menciona ou responde a quem usa a conta ([addressedToMe]) leva
/// o fundo de destaque e uma barra no começo da linha; a de webhook leva o selo APP e a foto do próprio webhook.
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
    /// Segura uma reação: quem reagiu com ela.
    var onShowReactors: (ReactionSummaryDto) -> Void = { _ in }
    /// A mensagem respondida, quando está carregada; senão a linha mostra o aviso e o toque a procura.
    var replied: Message? = nil
    /// O servidor disse que a respondida não existe mais.
    var replyMissing = false
    var onOpenReply: () -> Void = {}
    var pinned = false
    /// A mensagem é dirigida a quem usa a conta: a menciona, responde a ela ou é um `@everyone` de quem pode usá-lo.
    var addressedToMe = false
    /// O autor pode usar `@everyone`: só então esse trecho do texto sai em destaque.
    var highlightEveryone = false
    /// Onde a conversa guarda os spoilers já mostrados; nil, só valem enquanto esta linha existe.
    var spoilers: SpoilerMemory? = nil

    @Environment(\.messageMetrics) private var metrics
    @State private var revealed: Set<Int> = []
    @State private var revealedFiles: Set<String> = []

    private var startsGroup: Bool {
        guard let previous else { return true }
        return !Screens.shared.continuesGroup(older: previous, newer: message)
    }

    /// Os embeds que a mensagem mostra agora: a prévia de um link escondido num spoiler espera até ele ser mostrado.
    private var visibleEmbeds: [EmbedDto] {
        IosEmbeds.shared.visible(
            embeds: message.embeds,
            content: message.content,
            revealed: Set(revealed.map { KotlinInt(int: Int32($0)) })
        )
    }

    var body: some View {
        HStack(alignment: .top, spacing: 10) {
            if metrics.showAvatars {
                if startsGroup {
                    AuthorAvatar(session: session, message: message, user: message.authorId.flatMap { users[$0] }, name: authorName)
                        .overlay(alignment: .bottomTrailing) {
                            if message.webhookId == nil, message.externalAuthor == nil, let id = message.authorId {
                                PresenceDot(session: session, userId: id)
                            }
                        }
                        .onTapGesture { openProfile() }
                } else {
                    Color.clear.frame(width: 36, height: 1)
                }
            }
            VStack(alignment: .leading, spacing: 4) {
                if message.replyTo != nil {
                    replyLine
                }
                if startsGroup {
                    HStack(alignment: .firstTextBaseline, spacing: 6) {
                        Text(authorName).font(.subheadline.weight(.semibold))
                            .onTapGesture { openProfile() }
                        if message.webhookId != nil {
                            AppBadge()
                        }
                        if metrics.showTimestamps {
                            Text(Screens.shared.messageTime(message: message))
                                .font(.caption)
                                .foregroundStyle(Brand.muted)
                        }
                        if pinned {
                            Image(systemName: "pin.fill")
                                .font(.caption2)
                                .foregroundStyle(Brand.muted)
                                .accessibilityLabel(L("msg_pinned"))
                        }
                    }
                }
                if !message.content.isEmpty && !IosEmbeds.shared.isOnlyGifLink(content: message.content, embeds: message.embeds) {
                    MessageBody(
                        content: message.content,
                        users: users,
                        emojiNames: emojiNames,
                        emojis: emojis,
                        revealed: $revealed,
                        highlightEveryone: highlightEveryone,
                        onReveal: { spoiler in spoilers?.reveal(message, spoiler: spoiler) }
                    )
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
                        siblings: message.attachments.filter { $0.isImage && $0.mimeType != "image/svg+xml" },
                        spoilerShown: revealedFiles.contains(attachment.id),
                        onShowSpoiler: {
                            revealedFiles.insert(attachment.id)
                            spoilers?.revealFile(message, attachmentId: attachment.id)
                        }
                    )
                }
                ForEach(visibleEmbeds, id: \.id) { embed in
                    EmbedCard(session: session, messageId: message.id, embed: embed, onImage: onImage, onMedia: onMedia)
                }
                if !message.reactions.isEmpty {
                    reactions
                }
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 12)
        .padding(.top, startsGroup ? metrics.groupTop : metrics.followTop)
        .background(addressedToMe ? Brand.highlight : Color.clear)
        .overlay(alignment: .leading) {
            if addressedToMe {
                Rectangle().fill(Brand.accent).frame(width: 3)
            }
        }
        .accessibilityElement(children: .contain)
        .onAppear {
            // A linha volta ao aparecer depois de rolar: o que a pessoa já abriu continua aberto.
            guard let spoilers else { return }
            revealed.formUnion(spoilers.text(message))
            revealedFiles.formUnion(spoilers.files(message))
        }
    }

    /// A mensagem respondida, numa linha acima desta: o autor e o começo do texto, pela mesma prévia do Android (o spoiler
    /// coberto, a menção com o nome, o emoji do servidor como imagem). O toque vai até ela.
    private var replyLine: some View {
        Button(action: onOpenReply) {
            HStack(spacing: 6) {
                Image(systemName: "arrowshape.turn.up.left.fill").font(.caption2)
                if let replied {
                    PreviewLine(
                        content: replied.content,
                        users: users,
                        emojiNames: emojiNames,
                        emojis: emojis,
                        prefix: name(of: replied) + ": ",
                        fallback: PreviewLine.fallbackName(of: replied)
                    )
                    .font(.caption)
                } else {
                    Text(replyMissing ? L("chat_reply_missing") : L("chat_reply_unloaded")).font(.caption).italic()
                }
            }
            // Ainda não carregada: o texto tem cor de ação, porque tocar nele procura a mensagem.
            .foregroundStyle(replied == nil && !replyMissing ? Brand.accent : Brand.muted)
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

    /// O perfil de quem escreveu; webhooks e autores de pontes não têm perfil no servidor.
    private func openProfile() {
        guard message.webhookId == nil, message.externalAuthor == nil, let id = message.authorId else { return }
        onProfile(id)
    }

    private var authorName: String { name(of: message) }

    private var reactions: some View {
        HStack(spacing: 6) {
            ForEach(Array(message.reactions.enumerated()), id: \.offset) { _, reaction in
                let mineReaction = message.reactedWith(reaction: reaction)
                // Toque soma ou tira a reação; segurar mostra quem reagiu. Sem `Button`: ele também dispararia o toque ao soltar.
                ReactionLabel(reaction: reaction, emojiNames: emojiNames, emojis: emojis)
                    .font(.caption)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(
                        mineReaction ? Brand.accent.opacity(0.25) : Brand.surfaceVariant,
                        in: Capsule()
                    )
                    .contentShape(Capsule())
                    .onTapGesture { onReact(reaction) }
                    .onLongPressGesture(minimumDuration: 0.4) {
                        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                        onShowReactors(reaction)
                    }
                    .accessibilityAddTraits(.isButton)
                    .accessibilityAction(named: L("msg_reactors_label")) { onShowReactors(reaction) }
            }
        }
    }
}

/// O emoji da reação e a contagem: o Unicode, ou a imagem do emoji do servidor (animada, se ele é; o nome dele enquanto ela não chega).
private struct ReactionLabel: View {
    let reaction: ReactionSummaryDto
    let emojiNames: [String: String]
    @ObservedObject var emojis: EmojiImages

    var body: some View {
        if let id = reaction.emojiId {
            AnimatedEmojiText(animated: emojis.isAnimated(id)) { date in
                let count = Text(verbatim: " \(reaction.count)")
                if let image = emojis.frame(id, at: date) { return Text(Image(uiImage: image)) + count }
                let name = emojiNames.first { $0.value == id }?.key
                return Text(verbatim: name.map { ":\($0):" } ?? "⭐") + count
            }
        } else {
            Text(verbatim: (reaction.unicode ?? "⭐") + " \(reaction.count)")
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

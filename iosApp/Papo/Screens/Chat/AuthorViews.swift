import Shared
import SwiftUI

/// A foto de quem escreveu uma mensagem: a do webhook, se ela veio de um, senão a do usuário (`Avatar`). [name] é o nome
/// mostrado ao lado, de onde saem as iniciais de quem não tem imagem.
struct AuthorAvatar: View {
    let session: AccountSession
    let message: Message
    let user: User?
    let name: String
    var size: CGFloat = 36

    var body: some View {
        if let webhookId = message.webhookId {
            WebhookAvatar(session: session, webhookId: webhookId, avatarUrl: message.externalAuthor?.avatarUrl, name: name, size: size)
        } else {
            Avatar(session: session, user: user, name: name, size: size)
        }
    }
}

/// A foto do autor de uma mensagem de webhook, pelas mesmas regras do Android: a imagem vem do servidor da conta, quando o
/// endereço é o caminho do próprio webhook, ou de uma CDN da lista fixa, pelo cache cifrado da conta. Com qualquer outra coisa,
/// ou se a busca falha, ficam as iniciais do nome, para que autores de pontes continuem distinguíveis.
struct WebhookAvatar: View {
    let session: AccountSession
    let webhookId: String
    let avatarUrl: String?
    let name: String
    var size: CGFloat = 36
    @State private var image: UIImage?

    var body: some View {
        ZStack {
            Circle().fill(Brand.accent.opacity(0.3))
            if let image {
                Image(uiImage: image).resizable().scaledToFill()
            } else {
                Text(String(name.prefix(1)).uppercased()).font(.subheadline.weight(.bold)).foregroundStyle(Brand.muted)
            }
        }
        .frame(width: size, height: size)
        .clipShape(Circle())
        .accessibilityHidden(true)
        .task(id: webhookId + "|" + (avatarUrl ?? "")) {
            // Primeiro o que já está guardado, sem esperar a rede; depois a resposta do servidor desta sessão.
            if let cached = try? await IosAuthorAvatars.shared.cached(session: session, webhookId: webhookId, avatarUrl: avatarUrl) {
                image = UIImage(data: cached)
            }
            if let fresh = try? await IosAuthorAvatars.shared.load(session: session, webhookId: webhookId, avatarUrl: avatarUrl) {
                image = UIImage(data: fresh)
            }
        }
    }
}

/// O selo "APP" ao lado do nome de quem escreve por um webhook; o leitor de tela lê "Aplicativo".
struct AppBadge: View {
    var body: some View {
        Text(L("chat_app_badge"))
            .font(.caption2.weight(.bold))
            .foregroundStyle(Brand.onAccent)
            .lineLimit(1)
            .padding(.horizontal, 5)
            .padding(.vertical, 1)
            .background(Brand.accent, in: RoundedRectangle(cornerRadius: 4))
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(L("chat_app_badge_description"))
    }
}

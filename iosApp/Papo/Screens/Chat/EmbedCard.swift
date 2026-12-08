import Shared
import SwiftUI

/// O cartão de um link, como o `EmbedCard` do Android: a barra na cor do embed, site, autor, título com link, descrição,
/// campos, imagem e rodapé. Tudo é texto (regra 6) e só `http`/`https` vira link. A imagem é a que o servidor serve, pelo
/// cache cifrado, e segue o download automático de links; o GIF de um serviço de GIFs aparece só como a animação.
struct EmbedCard: View {
    let session: AccountSession
    let embed: EmbedDto

    @Environment(\.appGraph) private var graph
    @Environment(\.openURL) private var openURL
    @State private var image: UIImage?
    @State private var authorIcon: UIImage?
    @State private var waiting = false
    @State private var failed = false
    @State private var expanded = false
    /// O player do YouTube só existe depois do toque no ▶ (nada do YouTube carrega antes).
    @State private var playingYouTube = false

    var body: some View {
        if IosEmbeds.shared.isGif(embed: embed) {
            media.frame(maxWidth: 260)
        } else {
            card
        }
    }

    private var card: some View {
        HStack(spacing: 0) {
            Rectangle().fill(accent).frame(width: 4)
            VStack(alignment: .leading, spacing: 6) {
                if let site = embed.siteName ?? embed.provider, !site.isEmpty {
                    Text(site).font(.caption).foregroundStyle(Brand.muted)
                }
                if let author = embed.author, let name = author.name, !name.isEmpty {
                    HStack(spacing: 6) {
                        if let authorIcon {
                            Image(uiImage: authorIcon).resizable().scaledToFill().frame(width: 20, height: 20).clipShape(Circle())
                        }
                        link(name, IosEmbeds.shared.safeLink(url: author.url)).font(.caption.weight(.semibold))
                    }
                }
                if let title = embed.title, !title.isEmpty {
                    link(title, IosEmbeds.shared.safeLink(url: embed.url)).font(.subheadline.weight(.semibold))
                }
                if let description = embed.description_, !description.isEmpty {
                    Text(verbatim: description)
                        .font(.footnote)
                        .lineLimit(expanded ? nil : 6)
                    if description.count > 300 {
                        Button(expanded ? L("embed_show_less") : L("embed_show_more")) { expanded.toggle() }
                            .font(.caption)
                    }
                }
                fields
                if let videoId = IosYouTube.shared.videoId(embed: embed), playingYouTube {
                    YouTubePlayer(videoId: videoId)
                        .aspectRatio(16.0 / 9.0, contentMode: .fit)
                        .frame(maxWidth: 300)
                        .clipShape(RoundedRectangle(cornerRadius: 6))
                        .accessibilityLabel(L("embed_youtube_player"))
                } else if IosEmbeds.shared.hasImage(embed: embed) || IosYouTube.shared.videoId(embed: embed) != nil {
                    media
                }
                if let youTube = IosEmbeds.shared.youTubeWatchUrl(embed: embed), let url = URL(string: youTube) {
                    Button { openURL(url) } label: {
                        Label(L("embed_youtube_open"), systemImage: "play.rectangle.fill").font(.footnote)
                    }
                }
                if let footer = embed.footer?.text, !footer.isEmpty {
                    Text(verbatim: footer).font(.caption2).foregroundStyle(Brand.muted)
                }
            }
            .padding(10)
        }
        .frame(maxWidth: 320, alignment: .leading)
        .background(Brand.surfaceVariant, in: RoundedRectangle(cornerRadius: 8))
        .clipShape(RoundedRectangle(cornerRadius: 8))
        .task(id: embed.id) {
            guard IosEmbeds.shared.hasAuthorIcon(embed: embed), authorIcon == nil else { return }
            if let data = try? await IosEmbeds.shared.authorIcon(session: session, embed: embed) {
                authorIcon = UIImage(data: data)
            }
        }
    }

    @ViewBuilder
    private var fields: some View {
        let rows = IosEmbeds.shared.fieldRows(fields: embed.fields)
        if !rows.isEmpty {
            VStack(alignment: .leading, spacing: 6) {
                ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                    HStack(alignment: .top, spacing: 12) {
                        ForEach(Array(row.enumerated()), id: \.offset) { _, field in
                            VStack(alignment: .leading, spacing: 2) {
                                Text(verbatim: field.name).font(.caption.weight(.semibold))
                                Text(verbatim: field.value).font(.caption)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                        }
                    }
                }
            }
        }
    }

    /// A imagem: um quadro com a proporção do servidor, com "toque para baixar" fora da rede do download automático.
    private var media: some View {
        let aspect = CGFloat(IosEmbeds.shared.aspect(embed: embed))
        return ZStack {
            RoundedRectangle(cornerRadius: 6).fill(Brand.background.opacity(0.5))
            if let image {
                if image.images != nil {
                    AnimatedImageView(image: image)
                } else {
                    Image(uiImage: image).resizable().scaledToFill()
                }
            } else if waiting {
                VStack(spacing: 4) {
                    Image(systemName: "arrow.down.circle").font(.title3)
                    Text(L("media_tap_to_download")).font(.caption)
                }
                .foregroundStyle(Brand.muted)
            } else if failed {
                Image(systemName: "photo").foregroundStyle(Brand.muted)
            } else {
                ProgressView()
            }
            if IosYouTube.shared.videoId(embed: embed) != nil && !waiting {
                Image(systemName: "play.circle.fill")
                    .font(.system(size: 46))
                    .foregroundStyle(.white, .black.opacity(0.55))
                    .accessibilityLabel(L("embed_youtube_player"))
            }
        }
        .aspectRatio(aspect > 0 ? aspect : 16.0 / 9.0, contentMode: .fit)
        .frame(maxWidth: 300)
        .clipShape(RoundedRectangle(cornerRadius: 6))
        .contentShape(Rectangle())
        .onTapGesture {
            if waiting {
                waiting = false
                Task { await load() }
            } else if IosYouTube.shared.videoId(embed: embed) != nil {
                playingYouTube = true
            } else if let link = IosEmbeds.shared.safeLink(url: embed.url), let url = URL(string: link) {
                openURL(url)
            }
        }
        .accessibilityLabel(embed.title ?? embed.siteName ?? L("embed_image_open"))
        .task(id: embed.id) {
            guard image == nil, !waiting else { return }
            if let graph, !((try? await IosEmbeds.shared.mayLoad(graph: graph, session: session, embed: embed))?.boolValue ?? false) {
                waiting = true
                return
            }
            await load()
        }
    }

    private func load() async {
        failed = false
        if let data = try? await IosEmbeds.shared.image(session: session, embed: embed), let decoded = AnimatedImages.decode(data) {
            image = decoded
        } else {
            failed = true
        }
    }

    private var accent: Color {
        let value = Int(IosEmbeds.shared.color(embed: embed))
        guard value >= 0 else { return Brand.muted.opacity(0.5) }
        return Color(
            red: Double((value >> 16) & 0xFF) / 255,
            green: Double((value >> 8) & 0xFF) / 255,
            blue: Double(value & 0xFF) / 255
        )
    }

    @ViewBuilder
    private func link(_ text: String, _ address: String?) -> some View {
        if let address, let url = URL(string: address) {
            Button { openURL(url) } label: { Text(verbatim: text).foregroundStyle(Brand.accent).multilineTextAlignment(.leading) }
                .buttonStyle(.plain)
        } else {
            Text(verbatim: text)
        }
    }
}

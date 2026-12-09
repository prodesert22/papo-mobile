import Shared
import SwiftUI
import UniformTypeIdentifiers

/// Uma página do visualizador de imagens: a imagem de um anexo ou a de um embed (o servidor serve uma por embed).
struct ViewerPage: Identifiable {
    enum Source {
        case attachment(messageId: String, attachment: AttachmentDto)
        case embed(EmbedDto)
    }

    let source: Source

    var id: String {
        switch source {
        case let .attachment(_, attachment): return "attachment:" + attachment.id
        case let .embed(embed): return "embed:" + embed.id
        }
    }

    /// O nome para o leitor de tela.
    var name: String {
        switch source {
        case let .attachment(_, attachment): return attachment.displayName
        case let .embed(embed): return embed.title ?? embed.siteName ?? L("embed_image_open")
        }
    }
}

/// As imagens abertas no visualizador, na ordem em que se passa de uma para outra, e a primeira a mostrar.
struct ViewedImage: Identifiable {
    let pages: [ViewerPage]
    let start: String
    var id: String { start }

    /// Um anexo e as imagens da mesma mensagem, para passar de uma para outra.
    static func attachment(messageId: String, attachment: AttachmentDto, siblings: [AttachmentDto]) -> ViewedImage {
        let all = siblings.isEmpty ? [attachment] : siblings
        let pages = all.map { ViewerPage(source: .attachment(messageId: messageId, attachment: $0)) }
        let first = ViewerPage(source: .attachment(messageId: messageId, attachment: attachment))
        return ViewedImage(pages: pages, start: first.id)
    }

    /// A imagem de um embed (a de um link, o GIF de um serviço de GIFs).
    static func embed(_ embed: EmbedDto) -> ViewedImage {
        let page = ViewerPage(source: .embed(embed))
        return ViewedImage(pages: [page], start: page.id)
    }
}

/// Um anexo: a imagem em miniatura (a sensível e a marcada como spoiler ficam cobertas até o toque, regra 6), o vídeo que toca
/// dentro da mensagem (`InlineVideo`), o áudio (`AudioCard`) ou, para o resto, o arquivo para baixar e compartilhar. O que o
/// servidor não deu como imagem (um SVG, que o UIKit não desenha) fica como arquivo.
struct AttachmentView: View {
    let session: AccountSession
    let messageId: String
    let attachment: AttachmentDto
    let onImage: (ViewedImage) -> Void
    let onMedia: (ViewedMedia) -> Void
    /// A faixa do player de áudio quando o anexo é um áudio que toca.
    var audioTrack: AudioTrack? = nil
    /// As imagens da mensagem, para o visualizador passar de uma para outra.
    var siblings: [AttachmentDto] = []
    /// O spoiler já foi mostrado: a conversa guarda isso, e a lista rolar não o cobre de novo.
    var spoilerShown = false
    var onShowSpoiler: () -> Void = {}
    @Environment(\.audioPlayback) private var audioPlayback
    @Environment(\.appGraph) private var graph
    @Environment(\.chatTransfers) private var transfers

    @StateObject private var inline = InlineFetch()
    @State private var sensitiveRevealed = false
    @State private var preview: UIImage?
    @State private var failed = false
    /// O download automático não vale na rede de agora e a imagem não está no aparelho: espera o toque.
    @State private var waiting = false
    /// A miniatura está sendo baixada por um toque (sem o andamento do arquivo): só o anel e o cancelar.
    @State private var fetching = false
    @State private var fetchTask: Task<Void, Never>?

    private var spoilerCovered: Bool { attachment.isSpoiler && !spoilerShown }
    private var sensitiveCovered: Bool { attachment.isSensitive && !sensitiveRevealed }
    private var covered: Bool { spoilerCovered || sensitiveCovered }
    private var isImage: Bool { attachment.isImage && attachment.mimeType != "image/svg+xml" }
    private var isPlayable: Bool { attachment.isVideo || attachment.mimeType.hasPrefix("audio/") }

    var body: some View {
        if attachment.moderationStatus == "blocked" {
            Label(L("attachment_blocked"), systemImage: "nosign").font(.footnote).foregroundStyle(Brand.muted)
        } else if spoilerCovered && !isImage && !attachment.isVideo {
            // Áudio e arquivo: nem o nome aparece antes do toque.
            Button(action: onShowSpoiler) {
                HStack(spacing: 10) {
                    Image(systemName: "eye.slash")
                    Text(L("chat_spoiler_cover")).font(.subheadline)
                }
                .foregroundStyle(Brand.muted)
                .padding(10)
                .frame(maxWidth: 300, alignment: .leading)
                .background(Brand.surfaceVariant, in: RoundedRectangle(cornerRadius: 10))
            }
            .buttonStyle(.plain)
            .accessibilityLabel(L("chat_spoiler_cover"))
        } else if isImage {
            image
        } else if let audioTrack, let audioPlayback, !covered {
            VStack(alignment: .leading, spacing: 6) {
                AudioCard(session: session, audio: audioPlayback, track: audioTrack, attachment: attachment)
                FileAttachment(messageId: messageId, attachment: attachment)
            }
        } else if isPlayable {
            playable
        } else {
            FileAttachment(messageId: messageId, attachment: attachment)
        }
    }

    /// O que cobre um anexo que ainda não foi mostrado: o olho cortado e o aviso do motivo.
    private func coverContent(dark: Bool) -> some View {
        VStack(spacing: 6) {
            Image(systemName: "eye.slash")
            Text(spoilerCovered ? L("chat_spoiler_cover") : L("chat_sensitive"))
                .font(.footnote)
                .multilineTextAlignment(.center)
        }
        .foregroundStyle(dark ? Color.white : Brand.muted)
        .padding()
    }

    private func uncover() {
        if spoilerCovered { onShowSpoiler() } else { sensitiveRevealed = true }
    }

    private var image: some View {
        let size = displaySize
        return ZStack {
            RoundedRectangle(cornerRadius: 10).fill(Brand.surfaceVariant)
            if let preview, !covered {
                if preview.images != nil {
                    AnimatedImageView(image: preview)
                } else {
                    Image(uiImage: preview).resizable().scaledToFill()
                }
            } else if covered {
                coverContent(dark: false)
            } else if failed {
                Image(systemName: "exclamationmark.triangle").foregroundStyle(Brand.muted)
            } else if inline.active || fetching {
                ProgressRing(fraction: inline.fraction, onCancel: cancelDownload)
            } else if waiting {
                VStack(spacing: 4) {
                    Image(systemName: "arrow.down.circle").font(.title2)
                    Text(L("media_tap_to_download")).font(.footnote)
                    Text(ByteCountFormatter.string(fromByteCount: attachment.sizeBytes, countStyle: .file))
                        .font(.caption)
                        .foregroundStyle(Brand.muted)
                }
            } else {
                ProgressView()
            }
            if let preview, !covered, preview.images != nil {
                Text(L("attachment_gif_badge"))
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 6)
                    .padding(.vertical, 2)
                    .background(Color.black.opacity(0.6), in: RoundedRectangle(cornerRadius: 6))
                    .padding(6)
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomLeading)
                    .accessibilityHidden(true)
            }
        }
        .frame(width: size.width, height: size.height)
        .clipShape(RoundedRectangle(cornerRadius: 10))
        .contentShape(Rectangle())
        .onTapGesture {
            if covered {
                uncover()
            } else if waiting {
                download()
            } else if preview != nil {
                onImage(ViewedImage.attachment(messageId: messageId, attachment: attachment, siblings: siblings))
            }
        }
        .accessibilityLabel(attachment.displayName)
        .accessibilityAddTraits(.isButton)
        .task(id: covered) {
            // A imagem coberta não é baixada antes do toque.
            guard !covered, preview == nil, !waiting, !fetching, !inline.active else { return }
            // Fora da rede que o download automático permite, só aparece o que já está no aparelho.
            if let graph, !IosMediaRules.shared.photosAllowed(graph: graph) {
                let cached = (try? await IosMediaRules.shared.isCached(session: session, attachment: attachment))?.boolValue ?? false
                if !cached {
                    waiting = true
                    return
                }
            }
            await loadPreview()
        }
        .onDisappear { inline.cancel() }
    }

    /// A miniatura, ou o original de um GIF que a lista anima (como no Android).
    private func loadPreview() async {
        failed = false
        if IosMediaRules.shared.animatesInList(attachment: attachment),
           let data = try? await IosMedia.shared.attachmentOriginal(session: session, messageId: messageId, attachment: attachment),
           let decoded = AnimatedImages.decode(data) {
            if !Task.isCancelled { preview = decoded }
            return
        }
        if let data = try? await IosMedia.shared.attachmentPreview(session: session, messageId: messageId, attachment: attachment),
           let decoded = AnimatedImages.decode(data) {
            if !Task.isCancelled { preview = decoded }
        } else if !Task.isCancelled {
            failed = true
        }
    }

    /// O toque na imagem que esperava: sem miniatura o original vem com o andamento do arquivo; com ela, a miniatura é pequena
    /// e só o anel gira. Nos dois o X cancela, e o que chegar depois é ignorado.
    private func download() {
        waiting = false
        failed = false
        if attachment.thumbnailId == nil, let transfers {
            let id = messageId
            let file = attachment
            inline.start({ onProgress, onDone in
                transfers.fetcher.attachment(messageId: id, attachment: file, onProgress: onProgress, onDone: onDone)
            }, done: { data in
                if let data, let decoded = AnimatedImages.decode(data) { preview = decoded } else { failed = true }
            })
            return
        }
        fetching = true
        fetchTask = Task {
            await loadPreview()
            if !Task.isCancelled { fetching = false }
        }
    }

    private func cancelDownload() {
        inline.cancel()
        fetchTask?.cancel()
        fetchTask = nil
        fetching = false
        waiting = true
    }

    /// Vídeo e áudio: o vídeo toca dentro da mensagem (coberto até o toque quando é sensível ou spoiler) e o arquivo fica para baixar.
    @ViewBuilder
    private var playable: some View {
        if attachment.isVideo {
            VStack(alignment: .leading, spacing: 6) {
                if covered {
                    Button(action: uncover) {
                        ZStack {
                            RoundedRectangle(cornerRadius: 10).fill(Color.black.opacity(0.85))
                            coverContent(dark: true)
                        }
                        .frame(width: 240, height: 150)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(spoilerCovered ? L("chat_spoiler_cover") : L("chat_sensitive"))
                } else if let source = IosVideo.shared.attachment(session: session, attachment: attachment) {
                    // A caixa segue a proporção do vídeo (a lista não pula) e cabe em 280 x 320: um vídeo em pé fica estreito.
                    let aspect = CGFloat(IosVideo.shared.aspect(attachment: attachment))
                    InlineVideo(
                        session: session,
                        messageId: messageId,
                        attachment: attachment,
                        source: source,
                        aspect: aspect,
                        maxWidth: min(280, 320 * aspect),
                        onFullScreen: onMedia
                    )
                }
                FileAttachment(messageId: messageId, attachment: attachment)
            }
        } else {
            coveredPlayable
        }
    }

    private var coveredPlayable: some View {
        VStack(alignment: .leading, spacing: 6) {
            Button {
                if covered {
                    uncover()
                } else {
                    onMedia(ViewedMedia.attachment(messageId: messageId, attachment: attachment))
                }
            } label: {
                ZStack {
                    RoundedRectangle(cornerRadius: 10).fill(Color.black.opacity(0.85))
                    if covered {
                        coverContent(dark: true)
                    } else {
                        Image(systemName: "waveform.circle.fill")
                            .font(.system(size: 48))
                            .foregroundStyle(.white)
                    }
                }
                .frame(width: 240, height: 90)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(L("audio_play"))
            .accessibilityIdentifier("attachment.play")
            FileAttachment(messageId: messageId, attachment: attachment)
        }
    }

    /// O tamanho na conversa: a proporção do servidor, até 260 pontos no lado maior.
    private var displaySize: CGSize {
        let width = CGFloat(attachment.width?.intValue ?? 4)
        let height = CGFloat(attachment.height?.intValue ?? 3)
        let scale = 260 / max(width, height, 1)
        return CGSize(width: max(80, width * scale), height: max(80, height * scale))
    }
}

/// Um arquivo que não é imagem: o nome, o tamanho e o botão que baixa e abre a folha de compartilhar do sistema, com o andamento
/// e o cancelar num aviso flutuante sobre a conversa (`TransferPopup`). Fora de uma conversa (sem os downloads dela) o botão
/// não faz nada.
private struct FileAttachment: View {
    let messageId: String
    let attachment: AttachmentDto
    @Environment(\.chatTransfers) private var transfers

    var body: some View {
        if let transfers {
            FileCard(transfers: transfers, messageId: messageId, attachment: attachment)
        } else {
            FileCardBody(attachment: attachment, busy: false, onStart: {})
        }
    }
}

/// O cartão que acompanha os downloads da conversa: enquanto este arquivo baixa, o botão dá lugar ao giro.
private struct FileCard: View {
    @ObservedObject var transfers: ChatTransfers
    let messageId: String
    let attachment: AttachmentDto

    var body: some View {
        let key = "attachment:" + attachment.id
        let target = transfers
        let name = attachment.displayName
        let id = messageId
        let file = attachment
        FileCardBody(attachment: attachment, busy: transfers.isRunning(key)) {
            target.download(key: key, fileName: name, messageId: id, attachment: file) { [weak target] data in
                target?.share(data, name: name)
            }
        }
    }
}

private struct FileCardBody: View {
    let attachment: AttachmentDto
    let busy: Bool
    let onStart: () -> Void

    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: icon).font(.title3).foregroundStyle(Brand.accent)
            VStack(alignment: .leading, spacing: 2) {
                Text(attachment.displayName).lineLimit(1).truncationMode(.middle)
                Text(ByteCountFormatter.string(fromByteCount: attachment.sizeBytes, countStyle: .file))
                    .font(.caption)
                    .foregroundStyle(Brand.muted)
            }
            Spacer()
            if busy {
                ProgressView()
            } else {
                Button(action: onStart) { Image(systemName: "square.and.arrow.down") }
                    .accessibilityLabel(L("msg_download"))
            }
        }
        .padding(10)
        .frame(maxWidth: 300)
        .background(Brand.surfaceVariant, in: RoundedRectangle(cornerRadius: 10))
    }

    private var icon: String {
        if attachment.isVideo { return "film" }
        if attachment.mimeType.hasPrefix("audio/") { return "waveform" }
        return "doc"
    }
}

/// O arquivo que a pessoa pediu para levar a outro app. Fica numa pasta temporária só enquanto a folha está aberta e sai
/// quando ela fecha, ou, se o app morrer antes, na próxima abertura: o que o app guarda continua só no cache cifrado (regra 8).
struct SharedFile: Identifiable {
    let url: URL
    var id: URL { url }

    static func write(_ data: Data, name: String) -> SharedFile? {
        let folder = TemporaryMedia.shareFolder()
        // Só o nome, sem caminho: o nome vem do servidor.
        var safe = (name as NSString).lastPathComponent.replacingOccurrences(of: "/", with: "_")
        if safe.isEmpty || safe == "." || safe == ".." { safe = "arquivo" }
        let url = folder.appendingPathComponent(safe)
        do {
            try data.write(to: url, options: [.atomic, .completeFileProtection])
            return SharedFile(url: url)
        } catch {
            TemporaryMedia.releaseShare(folder)
            return nil
        }
    }

    func remove() {
        TemporaryMedia.releaseShare(url.deletingLastPathComponent())
    }
}

struct ShareSheet: UIViewControllerRepresentable {
    let items: [Any]
    let onComplete: () -> Void

    func makeUIViewController(context: Context) -> UIActivityViewController {
        let controller = UIActivityViewController(activityItems: items, applicationActivities: nil)
        controller.completionWithItemsHandler = { _, _, _, _ in onComplete() }
        return controller
    }

    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}

/// As imagens da mensagem em tela cheia, como o visualizador do Android: passar de uma para outra, pinça e toque duplo para
/// ampliar (até 5×), compartilhar e salvar em Fotos (só gravar, com a permissão "Adicionar fotos"). Serve também a imagem de um
/// embed.
struct ImageViewer: View {
    let session: AccountSession
    let image: ViewedImage
    let onClose: () -> Void

    @State private var selection: String
    @State private var loaded: [String: Data] = [:]
    @State private var shared: SharedFile?
    @State private var notice: String?

    init(session: AccountSession, image: ViewedImage, onClose: @escaping () -> Void) {
        self.session = session
        self.image = image
        self.onClose = onClose
        _selection = State(initialValue: image.start)
    }

    /// O nome com que a imagem da página aberta sai de Salvar e Compartilhar.
    private func fileName(_ page: ViewerPage, _ data: Data) -> String {
        switch page.source {
        case let .attachment(_, attachment): return attachment.displayName
        case let .embed(embed): return IosEmbeds.shared.imageFileName(embed: embed, bytes: data)
        }
    }

    var body: some View {
        NavigationStack {
            TabView(selection: $selection) {
                ForEach(image.pages) { page in
                    ZoomablePage(session: session, page: page) { data in
                        loaded[page.id] = data
                    }
                    .tag(page.id)
                }
            }
            .tabViewStyle(.page(indexDisplayMode: image.pages.count > 1 ? .automatic : .never))
            .background(Color.black.ignoresSafeArea())
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L("action_close"), action: onClose)
                }
                if image.pages.count > 1, let index = image.pages.firstIndex(where: { $0.id == selection }) {
                    ToolbarItem(placement: .principal) {
                        Text(L("viewer_counter", index + 1, image.pages.count)).foregroundStyle(.white)
                    }
                }
                ToolbarItemGroup(placement: .primaryAction) {
                    Button { save() } label: { Image(systemName: "square.and.arrow.down") }
                        .disabled(loaded[selection] == nil)
                        .accessibilityLabel(L("msg_download"))
                        .accessibilityIdentifier("viewer.save")
                    Button {
                        if let data = loaded[selection], let page = image.pages.first(where: { $0.id == selection }) {
                            shared = SharedFile.write(data, name: fileName(page, data))
                        }
                    } label: { Image(systemName: "square.and.arrow.up") }
                        .disabled(loaded[selection] == nil)
                }
            }
            .toolbarBackground(.visible, for: .navigationBar)
            .overlay(alignment: .bottom) {
                if let notice {
                    Text(notice)
                        .font(.footnote)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                        .background(.ultraThinMaterial, in: Capsule())
                        .padding(.bottom, 32)
                        .task {
                            try? await Task.sleep(nanoseconds: 2_500_000_000)
                            self.notice = nil
                        }
                }
            }
        }
        .sheet(item: $shared) { file in
            ShareSheet(items: [file.url]) { shared = nil }
                .onDisappear { file.remove() }
        }
    }

    /// Grava a imagem (o arquivo original, para um GIF continuar animado) em Fotos.
    private func save() {
        guard let data = loaded[selection] else { return }
        PhotoLibrary.save(data) { ok in
            notice = ok ? L("ios_viewer_saved") : L("viewer_save_failed")
        }
    }
}

/// Uma imagem do visualizador, com pinça e toque duplo para ampliar até 5× e arrastar quando ampliada.
private struct ZoomablePage: View {
    let session: AccountSession
    let page: ViewerPage
    let onLoaded: (Data) -> Void

    @State private var image: UIImage?
    @State private var failed = false
    @State private var scale: CGFloat = 1
    @State private var lastScale: CGFloat = 1
    @State private var offset: CGSize = .zero
    @State private var lastOffset: CGSize = .zero

    var body: some View {
        ZStack {
            Color.black
            if let image {
                Group {
                    if image.images != nil {
                        AnimatedImageView(image: image).aspectRatio(image.size, contentMode: .fit)
                    } else {
                        Image(uiImage: image).resizable().scaledToFit()
                    }
                }
                .scaleEffect(scale)
                .offset(offset)
                .gesture(zoom)
                // Sem zoom, o arrasto fica com o TabView, que passa para a imagem seguinte.
                .gesture(pan, including: scale > 1 ? .all : .subviews)
                .onTapGesture(count: 2) {
                    withAnimation {
                        scale = scale > 1 ? 1 : 2.5
                        lastScale = scale
                        offset = .zero
                        lastOffset = .zero
                    }
                }
                .accessibilityLabel(page.name)
            } else if failed {
                Image(systemName: "exclamationmark.triangle").foregroundStyle(.white)
            } else {
                ProgressView().tint(.white)
            }
        }
        .task {
            guard image == nil else { return }
            let data: Data?
            switch page.source {
            case let .attachment(messageId, attachment):
                data = try? await IosMedia.shared.attachmentOriginal(session: session, messageId: messageId, attachment: attachment)
            case let .embed(embed):
                data = try? await IosEmbeds.shared.image(session: session, embed: embed)
            }
            if let data, let decoded = AnimatedImages.decode(data, maxPixelSize: 2_400) {
                image = decoded
                onLoaded(data)
            } else {
                failed = true
            }
        }
    }

    private var zoom: some Gesture {
        MagnificationGesture()
            .onChanged { value in scale = min(max(lastScale * value, 1), 5) }
            .onEnded { _ in
                lastScale = scale
                if scale == 1 {
                    offset = .zero
                    lastOffset = .zero
                }
            }
    }

    private var pan: some Gesture {
        DragGesture()
            .onChanged { value in
                guard scale > 1 else { return }
                offset = CGSize(width: lastOffset.width + value.translation.width, height: lastOffset.height + value.translation.height)
            }
            .onEnded { _ in lastOffset = offset }
    }
}

import Shared
import SwiftUI
import UniformTypeIdentifiers

/// Uma imagem aberta no visualizador.
struct ViewedImage: Identifiable {
    let messageId: String
    let attachment: AttachmentDto
    /// As imagens da mesma mensagem, na ordem dela, para passar de uma para outra.
    var siblings: [AttachmentDto] = []
    var id: String { attachment.id }
}

/// Um anexo: a imagem em miniatura (a sensível e a marcada como spoiler ficam cobertas até o toque, regra 6) ou, para o resto
/// (vídeo, áudio, documento), o arquivo para baixar e compartilhar. O iOS ainda não toca vídeo nem áudio dentro do app.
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
    @Environment(\.audioPlayback) private var audioPlayback
    @Environment(\.appGraph) private var graph

    @State private var revealed = false
    @State private var preview: UIImage?
    @State private var failed = false
    /// O download automático não vale na rede de agora e a imagem não está no aparelho: espera o toque.
    @State private var waiting = false

    private var covered: Bool { (attachment.isSensitive || attachment.spoiler) && !revealed }
    private var isImage: Bool { attachment.isImage && attachment.mimeType != "image/svg+xml" }
    private var isPlayable: Bool { attachment.isVideo || attachment.mimeType.hasPrefix("audio/") }

    var body: some View {
        if attachment.moderationStatus == "blocked" {
            Label(L("attachment_blocked"), systemImage: "nosign").font(.footnote).foregroundStyle(Brand.muted)
        } else if isImage {
            image
        } else if let audioTrack, let audioPlayback, !covered {
            VStack(alignment: .leading, spacing: 6) {
                AudioCard(session: session, audio: audioPlayback, track: audioTrack, attachment: attachment)
                FileAttachment(session: session, messageId: messageId, attachment: attachment)
            }
        } else if isPlayable {
            playable
        } else {
            FileAttachment(session: session, messageId: messageId, attachment: attachment)
        }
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
                Text(attachment.isSensitive ? L("chat_sensitive") : L("chat_spoiler_cover"))
                    .font(.footnote)
                    .multilineTextAlignment(.center)
                    .padding()
            } else if failed {
                Image(systemName: "exclamationmark.triangle").foregroundStyle(Brand.muted)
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
        }
        .frame(width: size.width, height: size.height)
        .clipShape(RoundedRectangle(cornerRadius: 10))
        .contentShape(Rectangle())
        .onTapGesture {
            if covered {
                revealed = true
            } else if waiting {
                waiting = false
                Task { await loadPreview() }
            } else if preview != nil {
                onImage(ViewedImage(messageId: messageId, attachment: attachment, siblings: siblings.isEmpty ? [attachment] : siblings))
            }
        }
        .accessibilityLabel(attachment.fileName)
        .accessibilityAddTraits(.isButton)
        .task(id: covered) {
            // A imagem coberta não é baixada antes do toque.
            guard !covered, preview == nil, !waiting else { return }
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
    }

    /// A miniatura, ou o original de um GIF que a lista anima (como no Android).
    private func loadPreview() async {
        failed = false
        if IosMediaRules.shared.animatesInList(attachment: attachment),
           let data = try? await IosMedia.shared.attachmentOriginal(session: session, messageId: messageId, attachment: attachment),
           let decoded = AnimatedImages.decode(data) {
            preview = decoded
            return
        }
        if let data = try? await IosMedia.shared.attachmentPreview(session: session, messageId: messageId, attachment: attachment),
           let decoded = AnimatedImages.decode(data) {
            preview = decoded
        } else {
            failed = true
        }
    }

    /// Vídeo e áudio: um cartão que abre o player (coberto até o toque quando é sensível ou spoiler) e o arquivo para baixar.
    @ViewBuilder
    private var playable: some View {
        if attachment.isVideo && !covered {
            VStack(alignment: .leading, spacing: 6) {
                InlineVideo(session: session, messageId: messageId, attachment: attachment) {
                    onMedia(ViewedMedia(messageId: messageId, attachment: attachment))
                }
                FileAttachment(session: session, messageId: messageId, attachment: attachment)
            }
        } else {
            coveredPlayable
        }
    }

    private var coveredPlayable: some View {
        VStack(alignment: .leading, spacing: 6) {
            Button {
                if covered {
                    revealed = true
                } else {
                    onMedia(ViewedMedia(messageId: messageId, attachment: attachment))
                }
            } label: {
                ZStack {
                    RoundedRectangle(cornerRadius: 10).fill(Color.black.opacity(0.85))
                    if covered {
                        Text(attachment.isSensitive ? L("chat_sensitive") : L("chat_spoiler_cover"))
                            .font(.footnote)
                            .foregroundStyle(.white)
                            .multilineTextAlignment(.center)
                            .padding()
                    } else {
                        Image(systemName: attachment.isVideo ? "play.circle.fill" : "waveform.circle.fill")
                            .font(.system(size: 48))
                            .foregroundStyle(.white)
                    }
                }
                .frame(width: 240, height: attachment.isVideo ? 150 : 90)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(attachment.isVideo ? L("video_play") : L("audio_play"))
            .accessibilityIdentifier("attachment.play")
            FileAttachment(session: session, messageId: messageId, attachment: attachment)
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

/// Um arquivo que não é imagem: o nome, o tamanho e o botão que baixa e abre a folha de compartilhar do sistema.
private struct FileAttachment: View {
    let session: AccountSession
    let messageId: String
    let attachment: AttachmentDto
    @State private var busy = false
    @State private var shared: SharedFile?
    @State private var failed = false

    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: icon).font(.title3).foregroundStyle(Brand.accent)
            VStack(alignment: .leading, spacing: 2) {
                Text(attachment.fileName).lineLimit(1)
                Text(ByteCountFormatter.string(fromByteCount: attachment.sizeBytes, countStyle: .file))
                    .font(.caption)
                    .foregroundStyle(failed ? Brand.error : Brand.muted)
            }
            Spacer()
            if busy {
                ProgressView()
            } else {
                Button { Task { await download() } } label: { Image(systemName: "square.and.arrow.down") }
                    .accessibilityLabel(L("msg_download"))
            }
        }
        .padding(10)
        .frame(maxWidth: 300)
        .background(Brand.surfaceVariant, in: RoundedRectangle(cornerRadius: 10))
        .sheet(item: $shared) { file in
            ShareSheet(items: [file.url]) { shared = nil }
                .onDisappear { file.remove() }
        }
    }

    private var icon: String {
        if attachment.isVideo { return "film" }
        if attachment.mimeType.hasPrefix("audio/") { return "waveform" }
        return "doc"
    }

    private func download() async {
        busy = true
        defer { busy = false }
        guard let data = try? await IosMedia.shared.attachmentOriginal(session: session, messageId: messageId, attachment: attachment),
              let file = SharedFile.write(data, name: attachment.fileName) else {
            failed = true
            return
        }
        failed = false
        shared = file
    }
}

/// O arquivo que a pessoa pediu para levar a outro app. Fica numa pasta temporária só enquanto a folha está aberta e sai
/// quando ela fecha: o que o app guarda continua só no cache cifrado (regra 8).
struct SharedFile: Identifiable {
    let url: URL
    var id: URL { url }

    static func write(_ data: Data, name: String) -> SharedFile? {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("share-\(UUID().uuidString)", isDirectory: true)
        // Só o nome, sem caminho: o nome vem do servidor.
        let safe = (name as NSString).lastPathComponent.replacingOccurrences(of: "/", with: "_")
        let url = folder.appendingPathComponent(safe.isEmpty ? "arquivo" : safe)
        do {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            try data.write(to: url, options: [.atomic, .completeFileProtection])
            return SharedFile(url: url)
        } catch {
            return nil
        }
    }

    func remove() {
        try? FileManager.default.removeItem(at: url.deletingLastPathComponent())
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
/// ampliar (até 5×), compartilhar e salvar em Fotos (só gravar, com a permissão "Adicionar fotos").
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
        _selection = State(initialValue: image.attachment.id)
    }

    private var current: AttachmentDto {
        image.siblings.first { $0.id == selection } ?? image.attachment
    }

    var body: some View {
        NavigationStack {
            TabView(selection: $selection) {
                ForEach(image.siblings, id: \.id) { attachment in
                    ZoomablePage(session: session, messageId: image.messageId, attachment: attachment) { data in
                        loaded[attachment.id] = data
                    }
                    .tag(attachment.id)
                }
            }
            .tabViewStyle(.page(indexDisplayMode: image.siblings.count > 1 ? .automatic : .never))
            .background(Color.black.ignoresSafeArea())
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L("action_close"), action: onClose)
                }
                if image.siblings.count > 1, let index = image.siblings.firstIndex(where: { $0.id == selection }) {
                    ToolbarItem(placement: .principal) {
                        Text(L("viewer_counter", index + 1, image.siblings.count)).foregroundStyle(.white)
                    }
                }
                ToolbarItemGroup(placement: .primaryAction) {
                    Button { save() } label: { Image(systemName: "square.and.arrow.down") }
                        .disabled(loaded[selection] == nil)
                        .accessibilityLabel(L("msg_download"))
                        .accessibilityIdentifier("viewer.save")
                    Button {
                        if let data = loaded[selection] { shared = SharedFile.write(data, name: current.fileName) }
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
    let messageId: String
    let attachment: AttachmentDto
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
                .accessibilityLabel(attachment.fileName)
            } else if failed {
                Image(systemName: "exclamationmark.triangle").foregroundStyle(.white)
            } else {
                ProgressView().tint(.white)
            }
        }
        .task {
            guard image == nil else { return }
            if let data = try? await IosMedia.shared.attachmentOriginal(session: session, messageId: messageId, attachment: attachment),
               let decoded = AnimatedImages.decode(data, maxPixelSize: 2_400) {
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

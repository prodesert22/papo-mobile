import Shared
import SwiftUI
import UniformTypeIdentifiers

/// Uma imagem aberta no visualizador.
struct ViewedImage: Identifiable {
    let messageId: String
    let attachment: AttachmentDto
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

    @State private var revealed = false
    @State private var preview: UIImage?
    @State private var failed = false

    private var covered: Bool { (attachment.isSensitive || attachment.spoiler) && !revealed }
    private var isImage: Bool { attachment.isImage && attachment.mimeType != "image/svg+xml" }
    private var isPlayable: Bool { attachment.isVideo || attachment.mimeType.hasPrefix("audio/") }

    var body: some View {
        if attachment.moderationStatus == "blocked" {
            Label(L("attachment_blocked"), systemImage: "nosign").font(.footnote).foregroundStyle(Brand.muted)
        } else if isImage {
            image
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
                Image(uiImage: preview).resizable().scaledToFill()
            } else if covered {
                Text(attachment.isSensitive ? L("chat_sensitive") : L("chat_spoiler_cover"))
                    .font(.footnote)
                    .multilineTextAlignment(.center)
                    .padding()
            } else if failed {
                Image(systemName: "exclamationmark.triangle").foregroundStyle(Brand.muted)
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
            } else if preview != nil {
                onImage(ViewedImage(messageId: messageId, attachment: attachment))
            }
        }
        .accessibilityLabel(attachment.fileName)
        .accessibilityAddTraits(.isButton)
        .task(id: covered) {
            // A imagem coberta não é baixada antes do toque.
            guard !covered, preview == nil else { return }
            if let data = try? await IosMedia.shared.attachmentPreview(session: session, messageId: messageId, attachment: attachment),
               let decoded = UIImage(data: data) {
                preview = decoded
            } else {
                failed = true
            }
        }
    }

    /// Vídeo e áudio: um cartão que abre o player (coberto até o toque quando é sensível ou spoiler) e o arquivo para baixar.
    private var playable: some View {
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

/// A imagem inteira, com pinça e toque duplo para ampliar, e o botão de compartilhar.
struct ImageViewer: View {
    let session: AccountSession
    let image: ViewedImage
    let onClose: () -> Void

    @State private var loaded: UIImage?
    @State private var data: Data?
    @State private var failed = false
    @State private var scale: CGFloat = 1
    @State private var lastScale: CGFloat = 1
    @State private var offset: CGSize = .zero
    @State private var lastOffset: CGSize = .zero
    @State private var shared: SharedFile?

    var body: some View {
        NavigationStack {
            ZStack {
                Color.black.ignoresSafeArea()
                if let loaded {
                    Image(uiImage: loaded)
                        .resizable()
                        .scaledToFit()
                        .scaleEffect(scale)
                        .offset(offset)
                        .gesture(zoom.simultaneously(with: pan))
                        .onTapGesture(count: 2) {
                            withAnimation {
                                scale = scale > 1 ? 1 : 2.5
                                lastScale = scale
                                offset = .zero
                                lastOffset = .zero
                            }
                        }
                        .accessibilityLabel(image.attachment.fileName)
                } else if failed {
                    Image(systemName: "exclamationmark.triangle").foregroundStyle(.white)
                } else {
                    ProgressView().tint(.white)
                }
            }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L("action_close"), action: onClose)
                }
                ToolbarItem(placement: .primaryAction) {
                    Button {
                        if let data { shared = SharedFile.write(data, name: image.attachment.fileName) }
                    } label: { Image(systemName: "square.and.arrow.up") }
                        .disabled(data == nil)
                }
            }
            .toolbarBackground(.visible, for: .navigationBar)
        }
        .sheet(item: $shared) { file in
            ShareSheet(items: [file.url]) { shared = nil }
                .onDisappear { file.remove() }
        }
        .task {
            if let bytes = try? await IosMedia.shared.attachmentOriginal(
                session: session, messageId: image.messageId, attachment: image.attachment
            ), let decoded = UIImage(data: bytes) {
                data = bytes
                loaded = decoded
            } else {
                failed = true
            }
        }
    }

    private var zoom: some Gesture {
        MagnificationGesture()
            .onChanged { value in scale = min(max(lastScale * value, 1), 6) }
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

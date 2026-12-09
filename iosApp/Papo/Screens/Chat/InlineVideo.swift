import AVFoundation
import AVKit
import Shared
import SwiftUI

/// O grafo do app no ambiente das telas da conversa: a política de download automático lê a rede e a escolha dele.
private struct AppGraphKey: EnvironmentKey {
    static let defaultValue: AppGraph? = nil
}

extension EnvironmentValues {
    var appGraph: AppGraph? {
        get { self[AppGraphKey.self] }
        set { self[AppGraphKey.self] = newValue }
    }
}

/// O player de um vídeo ou áudio que o cartão da mensagem ou a tela cheia tem aberto. O vídeo do servidor toca pelo
/// `StreamingAsset` (lido enquanto baixa, pelo `PapoClient` da conta); o áudio de uma tela cheia é baixado inteiro para a
/// memória (pelo cache cifrado) e tocado de lá. Quem o cria o libera ao sair ([release]): o player, a leitura e os bytes saem.
@MainActor
final class InlinePlayer: ObservableObject {
    @Published private(set) var player: AVPlayer?
    /// O player existe e ainda não mostrou o primeiro quadro (o vídeo está chegando).
    @Published private(set) var loading = false
    /// O texto de por que não tocou, ou nil.
    @Published private(set) var problem: String?
    private var streaming: StreamingAsset?
    private var memory: MemoryAsset?
    private var adopted: PlayerHandoff?
    private var handedOff = false
    private var observation: NSKeyValueObservation?

    /// Começa a tocar o vídeo de [source], lido do servidor da conta enquanto baixa.
    func play(session: AccountSession, source: VideoSource) {
        guard player == nil, !loading else { return }
        problem = nil
        loading = true
        let stream = IosVideo.shared.open(session: session, source: source, budgetBytes: 0)
        let streaming = StreamingAsset(stream: stream, source: source)
        streaming.onFailure = { [weak self] key in
            MainActor.assumeIsolated { self?.fail(L(key)) }
        }
        self.streaming = streaming
        start(AVPlayerItem(asset: streaming.asset))
    }

    /// Toca o áudio [data] (baixado inteiro) pela memória.
    func playAudio(data: Data, fileName: String, mimeType: String) {
        guard player == nil else { return }
        let memory = MemoryAsset(data: data, fileName: fileName, mimeType: mimeType)
        self.memory = memory
        loading = true
        start(AVPlayerItem(asset: memory.asset))
    }

    /// Fica com o player que o cartão já tinha aberto: a tela cheia segue do mesmo ponto, sem baixar de novo.
    func adopt(_ handoff: PlayerHandoff) {
        adopted = handoff
        player = handoff.player
        loading = false
        problem = nil
    }

    /// Entrega o player ao que vai tocá-lo em tela cheia; o cartão o recebe de volta, parado, quando ela fecha.
    func handoff() -> PlayerHandoff? {
        guard let player, let streaming else { return nil }
        handedOff = true
        return PlayerHandoff(player: player, keepAlive: streaming)
    }

    private func start(_ item: AVPlayerItem) {
        observation = item.observe(\.status, options: [.new]) { [weak self] item, _ in
            let status = item.status
            DispatchQueue.main.async {
                MainActor.assumeIsolated { self?.statusChanged(status) }
            }
        }
        // Com o aparelho no silencioso o som também sai: é a pessoa que pediu para tocar.
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        try? AVAudioSession.sharedInstance().setActive(true)
        let player = AVPlayer(playerItem: item)
        self.player = player
        player.play()
    }

    private func statusChanged(_ status: AVPlayerItem.Status) {
        switch status {
        case .readyToPlay:
            loading = false
        case .failed:
            fail(L(streaming?.failure ?? (memory != nil ? "audio_failed_unsupported" : "video_failed_unsupported")))
        default:
            break
        }
    }

    private func fail(_ text: String) {
        release()
        problem = text
    }

    /// Volta à capa: o player para e sai, e com ele a leitura e a memória do vídeo.
    func release() {
        player?.pause()
        observation = nil
        player = nil
        streaming?.onFailure = nil
        // O que foi entregue à tela cheia a encerra sozinho quando ela o solta.
        if !handedOff { streaming?.close() }
        streaming = nil
        memory = nil
        adopted = nil
        loading = false
    }
}

/// Um vídeo tocado dentro da mensagem, como no Android: a capa (um quadro do vídeo, ou a imagem do embed) com o ▶ no meio, que
/// toca o vídeo ali mesmo enquanto ele baixa; tocar em outro ponto da capa, ou no botão do canto, abre a tela cheia. Em tela
/// cheia o mesmo player segue do mesmo ponto. Sai da tela, o player sai. O vídeo de um embed vem pelo relay do servidor da conta.
struct InlineVideo: View {
    let session: AccountSession
    let messageId: String
    /// O anexo, quando o vídeo é um (tem capa própria, tirada do vídeo); nil no vídeo de um embed.
    var attachment: AttachmentDto? = nil
    var embed: EmbedDto? = nil
    let source: VideoSource
    /// A capa que o cartão já tem (a imagem do embed).
    var externalCover: UIImage? = nil
    /// Largura sobre altura da caixa, e a maior largura que ela toma.
    var aspect: CGFloat = 16.0 / 9.0
    var maxWidth: CGFloat = 280
    let onFullScreen: (ViewedMedia) -> Void

    @Environment(\.appGraph) private var graph
    @StateObject private var inline = InlinePlayer()
    @State private var cover: UIImage?

    var body: some View {
        ZStack {
            Color.black.opacity(0.85)
            if let image = cover ?? externalCover {
                Image(uiImage: image).resizable().scaledToFit()
            }
            if let player = inline.player {
                VideoPlayer(player: player)
            }
            if inline.loading {
                ProgressView().tint(.white)
            } else if inline.player == nil {
                if let problem = inline.problem {
                    Text(problem)
                        .font(.footnote)
                        .foregroundStyle(.white)
                        .multilineTextAlignment(.center)
                        .padding(10)
                        .background(Color.black.opacity(0.6))
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
                playBadge
            }
        }
        .aspectRatio(aspect, contentMode: .fit)
        .frame(maxWidth: maxWidth)
        .clipShape(RoundedRectangle(cornerRadius: 10))
        .overlay(alignment: .topTrailing) {
            Button(action: openFullScreen) {
                Image(systemName: "arrow.up.left.and.arrow.down.right")
                    .font(.footnote.weight(.semibold))
                    .padding(8)
                    .background(.ultraThinMaterial, in: Circle())
            }
            .padding(6)
            .accessibilityLabel(L("video_open_fullscreen"))
        }
        .contentShape(Rectangle())
        .onTapGesture { if inline.player == nil && !inline.loading { openFullScreen() } }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("attachment.video")
        .task(id: source.key) { await loadCover() }
        .onDisappear { inline.release() }
    }

    /// O ▶: um disco escuro com o triângulo branco, legível sobre qualquer capa nos dois temas.
    private var playBadge: some View {
        Button { inline.play(session: session, source: source) } label: {
            Image(systemName: "play.fill")
                .font(.system(size: 22))
                .foregroundStyle(.white)
                .frame(width: 52, height: 52)
                .background(Color.black.opacity(0.6), in: Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(L("video_play"))
        .accessibilityIdentifier("attachment.play")
    }

    private func openFullScreen() {
        if let attachment {
            onFullScreen(ViewedMedia.attachment(messageId: messageId, attachment: attachment, player: inline.handoff()))
        } else if let embed {
            onFullScreen(ViewedMedia.embed(embed, player: inline.handoff()))
        }
    }

    /// A capa de um anexo: a miniatura do servidor, ou um quadro tirado do próprio vídeo. Sem o download automático de vídeos na
    /// rede de agora, só aparece a que já está no aparelho: tirá-la baixa o começo do vídeo. O ▶ toca do mesmo jeito.
    private func loadCover() async {
        guard let attachment, cover == nil else { return }
        let allowed = graph.map { IosMediaRules.shared.videosAllowed(graph: $0) } ?? true
        switch IosVideo.shared.posterKind(attachment: attachment, revealed: true) {
        case 1:
            if !allowed {
                let cached = (try? await IosMediaRules.shared.isCached(session: session, attachment: attachment))?.boolValue ?? false
                if !cached { return }
            }
            if let data = try? await IosMedia.shared.attachmentPreview(session: session, messageId: messageId, attachment: attachment) {
                cover = UIImage(data: data)
            }
        case 2:
            if let cached = await VideoCovers.shared.cached(session: session, attachment: attachment) {
                cover = cached
                return
            }
            guard allowed else { return }
            cover = await VideoCovers.shared.extract(session: session, attachment: attachment, source: source)
        default:
            break
        }
    }
}

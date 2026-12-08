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

/// Um vídeo tocado dentro da mensagem, como no Android: o toque baixa o vídeo para a memória (pelo cache cifrado) e toca
/// ali mesmo, com os controles do sistema; o botão do canto abre em tela cheia. Sai da tela, pausa.
struct InlineVideo: View {
    let session: AccountSession
    let messageId: String
    let attachment: AttachmentDto
    let onFullScreen: () -> Void

    @State private var player: AVPlayer?
    @State private var asset: MemoryAsset?
    @State private var loading = false
    @State private var problem: String?

    var body: some View {
        let size = Self.size(attachment)
        ZStack {
            RoundedRectangle(cornerRadius: 10).fill(Color.black.opacity(0.85))
            if let player {
                VideoPlayer(player: player)
            } else if loading {
                ProgressView().tint(.white)
            } else if let problem {
                Text(problem).font(.footnote).foregroundStyle(.white).multilineTextAlignment(.center).padding()
            } else {
                Image(systemName: "play.circle.fill").font(.system(size: 48)).foregroundStyle(.white)
            }
        }
        .frame(width: size.width, height: size.height)
        .clipShape(RoundedRectangle(cornerRadius: 10))
        .overlay(alignment: .topTrailing) {
            Button(action: onFullScreen) {
                Image(systemName: "arrow.up.left.and.arrow.down.right")
                    .font(.footnote.weight(.semibold))
                    .padding(8)
                    .background(.ultraThinMaterial, in: Circle())
            }
            .padding(6)
            .accessibilityLabel(L("video_play"))
        }
        .contentShape(Rectangle())
        .onTapGesture { if player == nil && !loading { Task { await load() } } }
        .accessibilityLabel(attachment.fileName)
        .accessibilityAddTraits(.isButton)
        .accessibilityIdentifier("attachment.video")
        .onDisappear { player?.pause() }
    }

    private func load() async {
        loading = true
        defer { loading = false }
        guard let data = try? await IosMedia.shared.attachmentOriginal(session: session, messageId: messageId, attachment: attachment) else {
            problem = L("video_failed_network")
            return
        }
        let memory = MemoryAsset(data: data, fileName: attachment.fileName, mimeType: attachment.mimeType)
        guard (try? await memory.asset.load(.isPlayable)) == true else {
            problem = L("video_failed_unsupported")
            return
        }
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        try? AVAudioSession.sharedInstance().setActive(true)
        asset = memory
        let player = AVPlayer(playerItem: AVPlayerItem(asset: memory.asset))
        self.player = player
        player.play()
    }

    /// O tamanho na conversa: a proporção do servidor (16:9 sem ela), até 260 pontos no lado maior.
    static func size(_ attachment: AttachmentDto) -> CGSize {
        let width = CGFloat(attachment.width?.intValue ?? 16)
        let height = CGFloat(attachment.height?.intValue ?? 9)
        let scale = 260 / max(width, height, 1)
        return CGSize(width: max(120, width * scale), height: max(90, height * scale))
    }
}

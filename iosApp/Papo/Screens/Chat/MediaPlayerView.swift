import AVFoundation
import AVKit
import Shared
import SwiftUI

/// Um vídeo ou áudio anexado, em tela cheia, com os controles do sistema. O arquivo é baixado inteiro para a memória (pelo
/// cache cifrado da conta) e tocado de lá. Formato que o iOS não toca (WebM, Ogg) mostra o aviso e o botão de baixar.
struct MediaPlayerView: View {
    let session: AccountSession
    let media: ViewedMedia
    let onClose: () -> Void

    @State private var player: AVPlayer?
    @State private var asset: MemoryAsset?
    @State private var data: Data?
    @State private var problem: String?
    @State private var shared: SharedFile?

    private var isAudio: Bool { media.attachment.mimeType.hasPrefix("audio/") }

    var body: some View {
        NavigationStack {
            ZStack {
                Color.black.ignoresSafeArea()
                if let player {
                    VideoPlayer(player: player) {
                        if isAudio {
                            VStack(spacing: 12) {
                                Image(systemName: "waveform").font(.system(size: 56))
                                Text(media.attachment.fileName).font(.headline).multilineTextAlignment(.center)
                            }
                            .foregroundStyle(.white)
                            .padding()
                        }
                    }
                    .accessibilityIdentifier("media.player")
                } else if let problem {
                    VStack(spacing: 16) {
                        Image(systemName: "exclamationmark.triangle").font(.largeTitle)
                        Text(problem).multilineTextAlignment(.center)
                        if data != nil {
                            Button(L("msg_download")) { share() }.buttonStyle(.borderedProminent)
                        }
                    }
                    .foregroundStyle(.white)
                    .padding(32)
                } else {
                    VStack(spacing: 12) {
                        ProgressView().tint(.white)
                        Text(isAudio ? L("audio_loading") : L("video_loading")).foregroundStyle(.white)
                    }
                }
            }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("action_close"), action: onClose) }
                ToolbarItem(placement: .primaryAction) {
                    Button { share() } label: { Image(systemName: "square.and.arrow.up") }
                        .disabled(data == nil)
                        .accessibilityLabel(L("msg_download"))
                }
            }
            .toolbarBackground(.visible, for: .navigationBar)
        }
        .sheet(item: $shared) { file in
            ShareSheet(items: [file.url]) { shared = nil }
                .onDisappear { file.remove() }
        }
        .task { await load() }
        .onDisappear {
            player?.pause()
            player = nil
            asset = nil
            data = nil
        }
    }

    private func load() async {
        guard let bytes = try? await IosMedia.shared.attachmentOriginal(
            session: session, messageId: media.messageId, attachment: media.attachment
        ) else {
            problem = isAudio ? L("audio_failed_network") : L("video_failed_network")
            return
        }
        data = bytes
        let memory = MemoryAsset(data: bytes, fileName: media.attachment.fileName, mimeType: media.attachment.mimeType)
        let playable = (try? await memory.asset.load(.isPlayable)) ?? false
        guard playable else {
            problem = isAudio ? L("audio_failed_unsupported") : L("video_failed_unsupported")
            return
        }
        asset = memory
        // Com o aparelho no silencioso o som também sai: é a pessoa que pediu para tocar.
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        try? AVAudioSession.sharedInstance().setActive(true)
        let item = AVPlayerItem(asset: memory.asset)
        let player = AVPlayer(playerItem: item)
        self.player = player
        player.play()
    }

    private func share() {
        guard let data else { return }
        shared = SharedFile.write(data, name: media.attachment.fileName)
    }
}

/// Um vídeo ou áudio aberto no player.
struct ViewedMedia: Identifiable {
    let messageId: String
    let attachment: AttachmentDto
    var id: String { attachment.id }
}

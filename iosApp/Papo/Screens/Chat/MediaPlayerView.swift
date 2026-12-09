import AVFoundation
import AVKit
import Shared
import SwiftUI

/// Um vídeo ou áudio aberto no player: um anexo, ou o vídeo de um embed (que o relay do servidor serve).
struct ViewedMedia: Identifiable {
    enum Source {
        case attachment(messageId: String, attachment: AttachmentDto)
        case embed(EmbedDto)
    }

    let source: Source
    /// O player do cartão, quando o vídeo já tocava nele: a tela cheia o assume e segue do mesmo ponto.
    var player: PlayerHandoff? = nil

    var id: String {
        switch source {
        case let .attachment(_, attachment): return "attachment:" + attachment.id
        case let .embed(embed): return "embed:" + embed.id
        }
    }

    static func attachment(messageId: String, attachment: AttachmentDto, player: PlayerHandoff? = nil) -> ViewedMedia {
        ViewedMedia(source: .attachment(messageId: messageId, attachment: attachment), player: player)
    }

    static func embed(_ embed: EmbedDto, player: PlayerHandoff? = nil) -> ViewedMedia {
        ViewedMedia(source: .embed(embed), player: player)
    }
}

/// Um vídeo ou áudio anexado, em tela cheia, com os controles do sistema. O vídeo vem do servidor enquanto toca (e, se já tocava
/// no cartão da mensagem, é o mesmo player, no mesmo ponto); o áudio é baixado inteiro para a memória (pelo cache cifrado da
/// conta) e tocado de lá. Formato que o iOS não toca (WebM, Ogg) mostra o aviso. O botão de baixar leva o arquivo à folha de
/// compartilhar do sistema, com o andamento e o cancelar num aviso flutuante.
struct MediaPlayerView: View {
    let session: AccountSession
    let media: ViewedMedia
    let onClose: () -> Void

    @Environment(\.chatTransfers) private var transfers
    @StateObject private var model = InlinePlayer()
    /// O áudio inteiro, depois de baixado: o botão de compartilhar o usa.
    @State private var audioData: Data?
    @State private var audioProblem: String?
    @State private var shared: SharedFile?

    private var attachment: AttachmentDto? {
        if case let .attachment(_, attachment) = media.source { return attachment }
        return nil
    }

    private var isAudio: Bool { attachment?.mimeType.hasPrefix("audio/") == true }

    private var problem: String? { audioProblem ?? model.problem }

    var body: some View {
        NavigationStack {
            ZStack {
                Color.black.ignoresSafeArea()
                if let player = model.player {
                    VideoPlayer(player: player) {
                        if isAudio {
                            VStack(spacing: 12) {
                                Image(systemName: "waveform").font(.system(size: 56))
                                Text(attachment?.displayName ?? "").font(.headline).multilineTextAlignment(.center)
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
                        if attachment != nil, transfers != nil || audioData != nil {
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
                if attachment != nil {
                    ToolbarItem(placement: .primaryAction) {
                        Button { share() } label: { Image(systemName: "square.and.arrow.up") }
                            .disabled(isAudio ? audioData == nil : transfers == nil)
                            .accessibilityLabel(L("msg_download"))
                    }
                }
            }
            .toolbarBackground(.visible, for: .navigationBar)
            .overlay(alignment: .bottom) {
                if let transfers {
                    TransferPopup(transfers: transfers).padding(.bottom, 24)
                }
            }
        }
        .sheet(item: $shared) { file in
            ShareSheet(items: [file.url]) { shared = nil }
                .onDisappear { file.remove() }
        }
        .task { await load() }
        .onDisappear {
            model.release()
            audioData = nil
        }
    }

    private func load() async {
        if let handoff = media.player {
            model.adopt(handoff)
            return
        }
        switch media.source {
        case let .attachment(messageId, attachment):
            if isAudio {
                await loadAudio(messageId: messageId, attachment: attachment)
            } else if let source = IosVideo.shared.attachment(session: session, attachment: attachment) {
                model.play(session: session, source: source)
            } else {
                audioProblem = L("video_failed_unsupported")
            }
        case let .embed(embed):
            if let source = IosVideo.shared.embed(session: session, embed: embed) {
                model.play(session: session, source: source)
            } else {
                audioProblem = L("video_failed_unsupported")
            }
        }
    }

    private func loadAudio(messageId: String, attachment: AttachmentDto) async {
        guard let bytes = try? await IosMedia.shared.attachmentOriginal(session: session, messageId: messageId, attachment: attachment) else {
            audioProblem = L("audio_failed_network")
            return
        }
        audioData = bytes
        model.playAudio(data: bytes, fileName: attachment.fileName, mimeType: attachment.mimeType)
        if model.player == nil { audioProblem = L("audio_failed_unsupported") }
    }

    /// O arquivo vai à folha de compartilhar do sistema: o áudio já está na memória; o vídeo baixa pelo aviso flutuante.
    private func share() {
        guard case let .attachment(messageId, attachment) = media.source else { return }
        if let audioData {
            shared = SharedFile.write(audioData, name: attachment.displayName)
            return
        }
        transfers?.download(key: "attachment:" + attachment.id, fileName: attachment.displayName, messageId: messageId, attachment: attachment) { bytes in
            shared = SharedFile.write(bytes, name: attachment.displayName)
        }
    }
}

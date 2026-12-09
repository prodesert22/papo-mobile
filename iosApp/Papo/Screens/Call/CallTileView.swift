import Shared
import SwiftUI

/// Um quadro da grade da chamada: uma pessoa (com a câmera ou com a foto) ou a tela que alguém transmite. Telas vêm antes das
/// pessoas, e a própria pessoa é a primeira das pessoas.
struct CallTile: Identifiable {
    let id: String
    let userId: String
    let isScreen: Bool
    let video: VideoTrackHandle?

    /// A proporção do quadro: a tela é 16:9, a câmera e a foto 4:3.
    var aspect: CGFloat { isScreen ? 16.0 / 9.0 : 4.0 / 3.0 }
}

/// O quadro de [CallTile], como o `ParticipantTile` do Android. Tocar num quadro com vídeo o amplia; sem vídeo, abre o volume da
/// pessoa; segurar abre o volume de qualquer quadro dos outros. O próprio quadro não tem volume.
struct CallTileView: View {
    let session: AccountSession
    let tile: CallTile
    let user: User?
    /// O nome já resolvido: "Você" no próprio quadro. É texto do servidor e só se mostra como texto.
    let name: String
    let mine: Bool
    let muted: Bool
    let speaking: Bool
    /// O volume que a pessoa escolheu para quem toca neste quadro (a voz, ou o áudio da tela), em %.
    let level: Int
    /// O áudio desta transmissão de tela está sendo ouvido.
    let listeningToScreenAudio: Bool
    let aspect: CGFloat
    let onFocus: () -> Void
    let onVolume: () -> Void

    private static let normalLevel = 100

    var body: some View {
        (tile.isScreen && tile.video != nil ? Color.black : Color.white.opacity(0.12))
            .aspectRatio(aspect, contentMode: .fit)
            .overlay { content }
            .overlay(alignment: .bottomLeading) { badge }
            .clipShape(RoundedRectangle(cornerRadius: 18))
            .overlay(RoundedRectangle(cornerRadius: 18).stroke(speaking ? Color.green : Color.clear, lineWidth: 2))
            .contentShape(RoundedRectangle(cornerRadius: 18))
            .onTapGesture {
                if tile.video != nil {
                    onFocus()
                } else if !mine {
                    onVolume()
                }
            }
            .onLongPressGesture {
                if !mine { onVolume() }
            }
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isButton)
            .modifier(VolumeAction(name: name, enabled: !mine, perform: onVolume))
    }

    @ViewBuilder
    private var content: some View {
        if let video = tile.video {
            RtcVideoView(handle: video, fill: !tile.isScreen)
        } else {
            Avatar(session: session, user: user, name: name, size: 72)
        }
    }

    private var badge: some View {
        HStack(spacing: 4) {
            if !tile.isScreen && muted {
                Image(systemName: "mic.slash.fill").font(.caption2).accessibilityLabel(L("call_muted"))
            }
            // Volume diferente do normal: um aviso discreto de que o som desta pessoa (ou da transmissão) foi ajustado.
            if !mine && level != Self.normalLevel {
                Image(systemName: levelSymbol).font(.caption2).accessibilityLabel(L("call_volume_adjusted"))
            }
            if tile.isScreen && listeningToScreenAudio {
                Image(systemName: "speaker.wave.2.fill").font(.caption2).accessibilityLabel(L("call_screen_audio_on"))
            }
            Text(tile.isScreen ? L("call_screen_of", name) : name).font(.caption).lineLimit(1)
        }
        .foregroundStyle(.white)
        .padding(.horizontal, 8)
        .padding(.vertical, 4)
        .background(Color.black.opacity(0.55), in: RoundedRectangle(cornerRadius: 10))
        .padding(8)
    }

    private var levelSymbol: String {
        if level == 0 { return "speaker.slash.fill" }
        return level < Self.normalLevel ? "speaker.wave.1.fill" : "speaker.wave.3.fill"
    }
}

/// A ação "Volume de fulano" para o leitor de tela, que não segura um quadro.
private struct VolumeAction: ViewModifier {
    let name: String
    let enabled: Bool
    let perform: () -> Void

    func body(content: Content) -> some View {
        if enabled {
            content.accessibilityAction(named: Text(verbatim: L("ios_call_volume_of", name)), perform)
        } else {
            content
        }
    }
}

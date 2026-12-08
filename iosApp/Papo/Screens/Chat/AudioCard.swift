import Shared
import SwiftUI

/// O player de áudio do app (o `AudioPlayback` da sessão), que a tela principal põe no ambiente para as mensagens.
private struct AudioPlaybackKey: EnvironmentKey {
    static let defaultValue: AudioPlayback? = nil
}

extension EnvironmentValues {
    var audioPlayback: AudioPlayback? {
        get { self[AudioPlaybackKey.self] }
        set { self[AudioPlaybackKey.self] = newValue }
    }
}

/// Um áudio anexado, tocado dentro da mensagem como no Android: tocar e pausar, a posição para arrastar, o tempo e a
/// velocidade. Uma gravação de voz em Opus (WebM, Ogg) toca depois de decodificada. Com o cartão fora da tela, a barra de
/// áudio no topo assume os controles.
struct AudioCard: View {
    let session: AccountSession
    let audio: AudioPlayback
    let track: AudioTrack
    let attachment: AttachmentDto
    @StateObject private var state: FlowStream<AudioState?>
    @StateObject private var speed: FlowValue<AudioSpeed?>
    @State private var dragging: Double?

    init(session: AccountSession, audio: AudioPlayback, track: AudioTrack, attachment: AttachmentDto) {
        self.session = session
        self.audio = audio
        self.track = track
        self.attachment = attachment
        _state = StateObject(wrappedValue: FlowStream(audio.stateOf(key: track.key), initial: nil) { $0 as? AudioState })
        _speed = StateObject(wrappedValue: FlowValue(audio.speed) { $0 as? AudioSpeed })
    }

    var body: some View {
        let current = state.value
        let playing = current?.playing == true
        let duration = Double(current?.durationMs?.int64Value ?? 0)
        let position = dragging ?? Double(current?.positionMs ?? 0)
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 10) {
                Button {
                    audio.toggle(track: track, client: session.client)
                } label: {
                    Image(systemName: playing ? "pause.circle.fill" : "play.circle.fill").font(.system(size: 36))
                }
                .accessibilityLabel(playing ? L("audio_pause") : L("audio_play"))
                .accessibilityIdentifier("audio.toggle")
                VStack(alignment: .leading, spacing: 2) {
                    Text(attachment.fileName.isEmpty ? L("audio_default_title") : attachment.fileName)
                        .font(.footnote)
                        .lineLimit(1)
                    if current?.buffering == true {
                        Text(L("audio_loading")).font(.caption).foregroundStyle(Brand.muted)
                    } else {
                        Text(L("audio_time", IosAudio.shared.clock(milliseconds: Int64(position)), IosAudio.shared.clock(milliseconds: Int64(duration))))
                            .font(.caption.monospacedDigit())
                            .foregroundStyle(Brand.muted)
                    }
                }
                Spacer()
                Button { audio.cycleSpeed() } label: {
                    Text(speedText).font(.caption.weight(.semibold)).padding(.horizontal, 8).padding(.vertical, 4)
                        .background(Brand.surfaceVariant, in: Capsule())
                }
                .accessibilityLabel(L("audio_speed_change", speedText))
            }
            if duration > 0 {
                Slider(
                    value: Binding(get: { min(position, duration) }, set: { dragging = $0 }),
                    in: 0...duration,
                    onEditingChanged: { editing in
                        if !editing, let target = dragging {
                            audio.seekTo(positionMs: Int64(target))
                            dragging = nil
                        }
                    }
                )
                .accessibilityLabel(L("audio_position"))
            }
            if let failure = current?.failure {
                Text(Self.failureText(failure)).font(.caption).foregroundStyle(Brand.error)
            }
        }
        .padding(10)
        .frame(maxWidth: 300)
        .background(Brand.surfaceVariant.opacity(0.6), in: RoundedRectangle(cornerRadius: 12))
        .onAppear { audio.cardShown(key: track.key) }
        .onDisappear { audio.cardHidden(key: track.key) }
    }

    private var speedText: String {
        switch speed.value {
        case AudioSpeed.fast: return L("audio_speed_fast")
        case AudioSpeed.faster: return L("audio_speed_faster")
        default: return L("audio_speed_normal")
        }
    }

    static func failureText(_ failure: PlaybackFailure) -> String {
        switch failure {
        case PlaybackFailure.sessionended: return L("audio_failed_session_ended")
        case PlaybackFailure.forbidden: return L("audio_failed_forbidden")
        case PlaybackFailure.notfound: return L("audio_failed_not_found")
        case PlaybackFailure.gone: return L("audio_failed_gone")
        case PlaybackFailure.ratelimited: return L("audio_failed_rate_limited")
        case PlaybackFailure.unavailable: return L("audio_failed_unavailable")
        case PlaybackFailure.unsupported: return L("audio_failed_unsupported")
        default: return L("audio_failed_network")
        }
    }
}

/// A barra de áudio no topo: aparece quando o áudio que toca saiu da tela (ou de outra conversa), com tocar e pausar e parar.
struct AudioBar: View {
    let audio: AudioPlayback
    @StateObject private var state: FlowValue<AudioState?>
    @StateObject private var onScreen: FlowValue<Set<String>>

    init(audio: AudioPlayback) {
        self.audio = audio
        _state = StateObject(wrappedValue: FlowValue(audio.state) { $0 as? AudioState })
        _onScreen = StateObject(wrappedValue: FlowValue(audio.cardsOnScreen) { value in
            Set((value as? Set<AnyHashable>)?.compactMap { $0 as? String } ?? [])
        })
    }

    var body: some View {
        if let current = state.value, let track = current.track, !onScreen.value.contains(track.key) {
            HStack(spacing: 12) {
                Button { audio.togglePause() } label: {
                    Image(systemName: current.playing ? "pause.fill" : "play.fill")
                }
                .accessibilityLabel(current.playing ? L("audio_pause") : L("audio_play"))
                Text(track.media.title.isEmpty ? L("audio_default_title") : track.media.title)
                    .font(.footnote)
                    .lineLimit(1)
                Spacer()
                Text(IosAudio.shared.clock(milliseconds: current.positionMs)).font(.caption.monospacedDigit()).foregroundStyle(Brand.muted)
                Button { audio.stop() } label: { Image(systemName: "xmark") }
                    .accessibilityLabel(L("audio_bar_stop"))
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 8)
            .background(.bar)
        }
    }
}

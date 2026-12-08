import Shared
import SwiftUI

/// A gravação de uma mensagem de voz no compositor, sobre o `VoiceRecording` do código comum (o mesmo do Android): gravar,
/// parar, ouvir a revisão, descartar e enviar. A gravação é desta conversa ([owner]); outra conversa não a vê.
struct VoiceBar: View {
    let voice: VoiceRecording
    let owner: String
    let onSend: () -> Void
    @StateObject private var state: FlowValue<VoiceRecordingState?>
    @StateObject private var problem: FlowValue<VoiceProblem?>
    @State private var dragging: Double?

    init(voice: VoiceRecording, owner: String, onSend: @escaping () -> Void) {
        self.voice = voice
        self.owner = owner
        self.onSend = onSend
        _state = StateObject(wrappedValue: FlowValue(voice.state) { $0 as? VoiceRecordingState })
        _problem = StateObject(wrappedValue: FlowValue(voice.problem) { $0 as? VoiceProblem })
    }

    /// Há gravação ou revisão desta conversa: o compositor dá lugar à barra.
    static func active(_ state: VoiceRecordingState?, owner: String) -> Bool {
        if let recording = state as? VoiceRecordingStateRecording { return recording.owner == owner }
        if let review = state as? VoiceRecordingStateReview { return review.owner == owner }
        return false
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            if let problem = problem.value {
                HStack {
                    Text(problemText(problem)).font(.footnote).foregroundStyle(Brand.error)
                    Spacer()
                    if problem == VoiceProblem.microphoneblocked {
                        Button(L("voice_open_settings")) { voice.openSettings() }.font(.footnote)
                    }
                    Button { voice.dismissProblem() } label: { Image(systemName: "xmark") }
                        .accessibilityLabel(L("action_close"))
                }
            }
            switch state.value {
            case let recording as VoiceRecordingStateRecording where recording.owner == owner:
                HStack(spacing: 12) {
                    Circle().fill(Brand.error).frame(width: 10, height: 10)
                    Text(L("voice_recording")).font(.subheadline)
                    Text(L("audio_time", IosAudio.shared.clock(milliseconds: recording.elapsedMs), IosAudio.shared.clock(milliseconds: recording.maxMs)))
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(Brand.muted)
                    Spacer()
                    Button { voice.discard(owner: owner) } label: { Image(systemName: "trash") }
                        .accessibilityLabel(L("voice_discard"))
                    Button { voice.stop() } label: { Image(systemName: "stop.circle.fill").font(.title2) }
                        .accessibilityLabel(L("voice_stop"))
                        .accessibilityIdentifier("voice.stop")
                }
            case let review as VoiceRecordingStateReview where review.owner == owner:
                let duration = Double(review.clip.durationMs)
                let position = dragging ?? Double(review.positionMs)
                HStack(spacing: 10) {
                    Button { voice.togglePlay() } label: {
                        Image(systemName: review.playing ? "pause.circle.fill" : "play.circle.fill").font(.title2)
                    }
                    .accessibilityLabel(review.playing ? L("audio_pause") : L("audio_play"))
                    if duration > 0 {
                        Slider(
                            value: Binding(get: { min(position, duration) }, set: { dragging = $0 }),
                            in: 0...duration,
                            onEditingChanged: { editing in
                                if !editing, let target = dragging {
                                    voice.seekTo(positionMs: Int64(target))
                                    dragging = nil
                                }
                            }
                        )
                        .accessibilityLabel(L("voice_review_position"))
                    }
                    Text(IosAudio.shared.clock(milliseconds: review.clip.durationMs)).font(.caption.monospacedDigit())
                    Button { voice.discard(owner: owner) } label: { Image(systemName: "trash") }
                        .accessibilityLabel(L("voice_discard"))
                    Button(action: onSend) { Image(systemName: "arrow.up.circle.fill").font(.title2) }
                        .accessibilityLabel(L("voice_send"))
                        .accessibilityIdentifier("voice.send")
                }
            default:
                EmptyView()
            }
        }
        .onAppear { voice.hostShown(owner: owner) }
        .onDisappear { voice.hostHidden(owner: owner) }
    }

    private func problemText(_ problem: VoiceProblem) -> String {
        switch problem {
        case VoiceProblem.microphonedenied: return L("voice_problem_denied")
        case VoiceProblem.microphoneblocked: return L("voice_problem_blocked")
        case VoiceProblem.incall: return L("voice_problem_in_call")
        case VoiceProblem.playbackfailed: return L("voice_problem_playback")
        default: return L("voice_problem_failed")
        }
    }
}

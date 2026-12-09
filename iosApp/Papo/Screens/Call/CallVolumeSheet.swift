import Shared
import SwiftUI

/// O volume de uma pessoa da chamada, só para quem ouve, como o `ParticipantSheet` do Android: a voz dela, o áudio da transmissão de
/// tela dela (se ela tem) e "Silenciar para mim". Os valores ficam no banco cifrado da conta (`VoiceVolumes`, do código comum) e não
/// vão ao servidor; o `CallController` aplica o ganho de cada faixa sozinho, a cada mudança. O nome vem do servidor e é só texto.
struct CallVolumeSheet: View {
    let session: AccountSession
    let userId: String
    let user: User?
    let name: String
    let hasScreenAudio: Bool

    @State private var voice: Double
    @State private var screen: Double

    init(session: AccountSession, userId: String, user: User?, name: String, hasScreenAudio: Bool) {
        self.session = session
        self.userId = userId
        self.user = user
        self.name = name
        self.hasScreenAudio = hasScreenAudio
        let levels = session.voiceVolumes.levels.value as? VolumeLevels
        _voice = State(initialValue: Double(levels?.voiceOf(userId: userId) ?? Self.normal))
        _screen = State(initialValue: Double(levels?.screenOf(userId: userId) ?? Self.normal))
    }

    /// 100 %, o volume normal (`DEFAULT_VOLUME_PERCENT`), e o máximo de 200 % (`MAX_VOLUME_PERCENT`).
    private static let normal: Int32 = 100
    private static let maximum: Double = 200

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 12) {
                Avatar(session: session, user: user, name: name, size: 40)
                Text(name).font(.title3.weight(.semibold)).lineLimit(1)
                Spacer(minLength: 0)
            }
            control(L("call_volume_voice", Int(voice)), $voice)
            if hasScreenAudio {
                control(L("call_volume_screen", Int(screen)), $screen)
            }
            Text(L("call_volume_distortion")).font(.footnote).foregroundStyle(.secondary)
            Button(voice == 0 ? L("call_volume_unmute") : L("call_volume_mute")) {
                voice = voice == 0 ? Double(Self.normal) : 0
            }
            .buttonStyle(.bordered)
            .accessibilityIdentifier("call.volume.mute")
        }
        .padding(20)
        .frame(maxWidth: .infinity, alignment: .leading)
        .presentationDetents([.medium])
        .onChange(of: voice) { _, now in
            session.voiceVolumes.setVoice(userId: userId, percent: Int32(now.rounded()))
        }
        .onChange(of: screen) { _, now in
            session.voiceVolumes.setScreen(userId: userId, percent: Int32(now.rounded()))
        }
        // O controle manda muitas mudanças e a gravação espera: fechar a folha grava o que faltou.
        .onDisappear { session.voiceVolumes.flush() }
    }

    private func control(_ label: String, _ value: Binding<Double>) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label).font(.subheadline.weight(.medium))
            Slider(value: value, in: 0...Self.maximum, step: 1)
        }
    }
}

/// A pessoa de quem a folha de volume está aberta.
struct CallVolumeTarget: Identifiable {
    let userId: String
    var id: String { userId }
}

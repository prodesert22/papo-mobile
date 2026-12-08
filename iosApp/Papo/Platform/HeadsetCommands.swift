import Foundation
import MediaPlayer

/// O botão do fone (gancho ou tocar/pausar) durante a chamada, pelos comandos remotos do sistema, sem biblioteca. Só existe
/// enquanto a chamada dura: `start` liga e `stop` solta. Chama `onPress` uma vez por aperto.
final class HeadsetCommands {
    private var registered: [(command: MPRemoteCommand, token: Any)] = []

    func start(onPress: @escaping () -> Void) {
        guard registered.isEmpty else { return }
        let center = MPRemoteCommandCenter.shared()
        // O fone manda um comando só por aperto, e qual deles depende do aparelho e do estado de reprodução que o sistema
        // enxerga: os três levam ao mesmo efeito.
        for command in [center.togglePlayPauseCommand, center.playCommand, center.pauseCommand] {
            command.isEnabled = true
            let token = command.addTarget { _ in
                onPress()
                return .success
            }
            registered.append((command, token))
        }
        // O sistema entrega o botão ao app que parece estar tocando: a chamada é áudio em andamento. Sem título nem imagem,
        // para a tela de bloqueio não mostrar de qual canal é a chamada.
        MPNowPlayingInfoCenter.default().playbackState = .playing
    }

    func stop() {
        guard !registered.isEmpty else { return }
        for entry in registered {
            entry.command.removeTarget(entry.token)
        }
        registered = []
        MPNowPlayingInfoCenter.default().playbackState = .stopped
    }
}

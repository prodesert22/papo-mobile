import SwiftUI
import UIKit

/// O que o iOS permite no lugar do FLAG_SECURE do Android. O sistema não deixa um app impedir capturas de tela, mas avisa quando a
/// tela está sendo gravada, espelhada (AirPlay, cabo) ou transmitida (`UIScreen.isCaptured`), e tira a prévia da lista de apps
/// quando o app deixa de estar ativo. Nos dois casos, com a opção ligada, o conteúdo fica coberto.
///
/// A capa é uma janela própria, acima de tudo: uma folha (os ajustes, o perfil) é apresentada por cima da raiz e uma capa
/// desenhada só na raiz não a cobriria.
enum ScreenCaptureState {
    /// Alguma tela do app está sendo gravada, espelhada ou transmitida agora.
    @MainActor
    static var isCaptured: Bool {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        return scenes.contains { $0.screen.isCaptured }
    }
}

/// A janela da capa. `show` a põe na tela e `hide` a tira; chamar `show` de novo só troca o aviso.
@MainActor
final class PrivacyCoverWindow {
    static let shared = PrivacyCoverWindow()

    private var window: UIWindow?

    func show(recording: Bool) {
        guard let scene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }).first else { return }
        let window = self.window ?? UIWindow(windowScene: scene)
        // O mesmo estilo (claro ou escuro) que o tema do app aplicou à janela principal: as cores do `Brand` dependem dele.
        if let main = scene.windows.first(where: { $0 !== window }) {
            window.overrideUserInterfaceStyle = main.overrideUserInterfaceStyle
        }
        window.windowLevel = .alert + 1
        window.rootViewController = UIHostingController(rootView: PrivacyCoverContent(recording: recording))
        window.isHidden = false
        self.window = window
    }

    func hide() {
        window?.isHidden = true
        window?.rootViewController = nil
        window = nil
    }
}

/// O que a capa mostra: o nome do app e, com a tela gravada ou espelhada, o motivo.
struct PrivacyCoverContent: View {
    let recording: Bool

    var body: some View {
        ZStack {
            Brand.background.ignoresSafeArea()
            VStack(spacing: 12) {
                Text(verbatim: "papo")
                    .font(.largeTitle.bold())
                    .foregroundStyle(Brand.accent)
                if recording {
                    Text(L("ios_privacy_recording"))
                        .font(.subheadline)
                        .foregroundStyle(Brand.muted)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 32)
                }
            }
        }
    }
}

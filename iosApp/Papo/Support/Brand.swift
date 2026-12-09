import Shared
import SwiftUI
import UIKit

/// As cores das telas, do tema do app (`AppThemeStore`, as mesmas predefinições e modos do Android). Antes de o tema ser
/// lido valem as cores do tema padrão (ui/theme/Theme.kt): manga no escuro, petróleo no claro.
enum Brand {
    static let accent = dynamic(\.accent, light: 0x0F4C5C, dark: 0xFFB238)
    static let onAccent = dynamic(\.onAccent, light: 0xFFFFFF, dark: 0x2B1B00)
    static let background = dynamic(\.background, light: 0xF2F6F5, dark: 0x0F1E24)
    static let surfaceVariant = dynamic(\.surfaceVariant, light: 0xE1EAE8, dark: 0x1D343C)
    static let muted = dynamic(\.muted, light: 0x4C6266, dark: 0x9DB3B5)
    static let error = dynamic(\.error, light: 0xB3261E, dark: 0xFF8A80)
    /// O fundo da mensagem que menciona quem usa a conta. A cor do tema leva transparência (a mesma `highlight` do Android).
    static let highlight = dynamic(\.highlight, light: 0xFFE7B8, dark: 0x3A3016)

    private static func dynamic(_ token: KeyPath<ThemePalette, Int32>, light: UInt32, dark: UInt32) -> Color {
        Color(uiColor: UIColor { traits in
            let isDark = traits.userInterfaceStyle == .dark
            if let palette = isDark ? ThemeRuntime.dark : ThemeRuntime.light {
                return UIColor(argb: UInt32(bitPattern: palette[keyPath: token]))
            }
            return UIColor(rgb: isDark ? dark : light)
        })
    }
}

/// O tema em uso: as duas paletas (aparelho claro e escuro) e o modo, aplicado à janela. Ao mudar, a janela troca de
/// estilo por um instante para o UIKit e o SwiftUI resolverem as cores de novo.
@MainActor
enum ThemeRuntime {
    nonisolated(unsafe) static var light: ThemePalette?
    nonisolated(unsafe) static var dark: ThemePalette?
    private static var style: UIUserInterfaceStyle = .unspecified
    private static var last: ThemeSpec?
    /// A tela da conta segue o tema dela (o próprio do servidor, se houver): o tema global só vale sem ela (o bloqueio).
    static var followsAccount = false

    /// O tema global do app, aplicado só quando nenhuma conta está na tela.
    static func applyGlobal(_ spec: ThemeSpec) {
        if !followsAccount { apply(spec) }
    }

    /// Reaplica o último tema (depois de editar uma cor, por exemplo).
    static func reapply() {
        if let last { apply(last) }
    }

    static func apply(_ spec: ThemeSpec) {
        last = spec
        light = IosTheme.shared.palette(spec: spec, systemDark: false)
        dark = IosTheme.shared.palette(spec: spec, systemDark: true)
        switch IosTheme.shared.style(spec: spec) {
        case 1: style = .light
        case 2: style = .dark
        default: style = .unspecified
        }
        refresh()
    }

    /// Reaplica o estilo às janelas (também às que abrem depois, como as folhas).
    static func refresh() {
        let windows = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.flatMap(\.windows)
        for window in windows {
            let current = window.traitCollection.userInterfaceStyle
            // Um estilo diferente e logo o certo: as cores dinâmicas são lidas de novo com a paleta nova.
            window.overrideUserInterfaceStyle = current == .dark ? .light : .dark
            window.overrideUserInterfaceStyle = style
        }
    }
}

extension UIColor {
    /// Uma cor ARGB do Kotlin, com a transparência dela (o `highlight` do tema é translúcido; as outras são opacas).
    convenience init(argb: UInt32) {
        self.init(
            red: CGFloat((argb >> 16) & 0xFF) / 255,
            green: CGFloat((argb >> 8) & 0xFF) / 255,
            blue: CGFloat(argb & 0xFF) / 255,
            alpha: CGFloat((argb >> 24) & 0xFF) / 255
        )
    }

    convenience init(rgb: UInt32) {
        self.init(
            red: CGFloat((rgb >> 16) & 0xFF) / 255,
            green: CGFloat((rgb >> 8) & 0xFF) / 255,
            blue: CGFloat(rgb & 0xFF) / 255,
            alpha: 1
        )
    }
}

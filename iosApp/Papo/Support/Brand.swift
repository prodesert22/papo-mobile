import SwiftUI

/// As cores do tema padrão do app (ui/theme/Theme.kt): a primária muda entre o tema escuro (manga) e o claro (petróleo).
enum Brand {
    static let accent = dynamic(light: 0x0F4C5C, dark: 0xFFB238)
    static let onAccent = dynamic(light: 0xFFFFFF, dark: 0x2B1B00)
    static let background = dynamic(light: 0xF2F6F5, dark: 0x0F1E24)
    static let surfaceVariant = dynamic(light: 0xE1EAE8, dark: 0x1D343C)
    static let muted = dynamic(light: 0x4C6266, dark: 0x9DB3B5)
    static let error = dynamic(light: 0xB3261E, dark: 0xFF8A80)
    /// O fundo da mensagem que menciona quem usa a conta.
    static let highlight = dynamic(light: 0xFFE7B8, dark: 0x3A3016)

    private static func dynamic(light: UInt32, dark: UInt32) -> Color {
        Color(uiColor: UIColor { traits in
            UIColor(rgb: traits.userInterfaceStyle == .dark ? dark : light)
        })
    }
}

extension UIColor {
    convenience init(rgb: UInt32) {
        self.init(
            red: CGFloat((rgb >> 16) & 0xFF) / 255,
            green: CGFloat((rgb >> 8) & 0xFF) / 255,
            blue: CGFloat(rgb & 0xFF) / 255,
            alpha: 1
        )
    }
}

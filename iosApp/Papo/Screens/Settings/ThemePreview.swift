import Shared
import SwiftUI

extension Color {
    /// Uma cor ARGB do Kotlin (`Int`), com a transparência que ela leva.
    init(argb: Int32) {
        let value = UInt32(bitPattern: argb)
        self.init(
            .sRGB,
            red: Double((value >> 16) & 0xFF) / 255,
            green: Double((value >> 8) & 0xFF) / 255,
            blue: Double(value & 0xFF) / 255,
            opacity: Double((value >> 24) & 0xFF) / 255
        )
    }
}

/// Uma miniatura da interface com as cores de [spec], como o `ThemePreview` do Android: a faixa de servidores, a lista com as abas,
/// duas mensagens (uma com menção) e o campo de texto. As cores vêm do mesmo tema resolvido que o Android usa (`previewColors`),
/// e não do `Brand` da tela de cima: ela reflete cada mudança sem depender do que está aplicado à janela. [systemDark] decide o
/// lado quando o modo de [spec] é "Sistema". Nada nela é lido pelo leitor de tela além da descrição.
struct ThemePreview: View {
    let spec: ThemeSpec
    let systemDark: Bool
    var height: CGFloat = 224

    var body: some View {
        let colors = PreviewPalette(IosTheme.shared.previewColors(spec: spec, systemDark: systemDark))
        let shape = RoundedRectangle(cornerRadius: 12)
        HStack(spacing: 0) {
            rail(colors)
            list(colors)
            chat(colors)
        }
        .frame(height: height)
        .background(colors.background)
        .clipShape(shape)
        .overlay(shape.stroke(colors.outlineVariant, lineWidth: 1))
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(L("theme_preview_description"))
    }

    private func rail(_ c: PreviewPalette) -> some View {
        VStack(spacing: 8) {
            ForEach(0..<3, id: \.self) { index in
                ZStack(alignment: .topTrailing) {
                    RoundedRectangle(cornerRadius: 9)
                        .fill(index == 0 ? c.accent : c.onRailMuted.opacity(0.4))
                        .frame(width: 26, height: 26)
                    if index == 1 {
                        Circle().fill(c.mention).frame(width: 9, height: 9)
                    }
                }
            }
            Spacer(minLength: 0)
        }
        .padding(.vertical, 10)
        .frame(width: 40)
        .frame(maxHeight: .infinity)
        .background(c.rail)
    }

    private func list(_ c: PreviewPalette) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: .top, spacing: 8) {
                tab(L("theme_preview_tab_channels"), selected: true, c)
                tab(L("theme_preview_tab_dms"), selected: false, c).frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.horizontal, 8)
            Rectangle().fill(c.outlineVariant).frame(height: 1)
            VStack(spacing: 4) {
                HStack {
                    line("# " + L("theme_preview_channel_general"), c.unreadName, bold: true)
                    Spacer(minLength: 0)
                    Circle().fill(c.accent).frame(width: 7, height: 7)
                }
                .padding(.horizontal, 8)
                .padding(.vertical, 6)
                .background(c.secondaryContainer, in: RoundedRectangle(cornerRadius: 8))
                HStack {
                    line("# " + L("theme_preview_channel_news"), c.onSurfaceVariant, bold: false)
                    Spacer(minLength: 0)
                    Text(verbatim: "2")
                        .font(.system(size: 9, weight: .bold))
                        .foregroundStyle(c.onMention)
                        .padding(.horizontal, 5)
                        .background(c.mention, in: Capsule())
                }
                .padding(.horizontal, 8)
                .padding(.vertical, 6)
            }
            .padding(6)
            Spacer(minLength: 0)
        }
        .frame(width: 132)
        .frame(maxHeight: .infinity)
        .background(c.surface)
    }

    private func tab(_ title: String, selected: Bool, _ c: PreviewPalette) -> some View {
        VStack(alignment: .leading, spacing: 5) {
            line(title, selected ? c.primary : c.onSurfaceVariant, bold: selected)
            Rectangle().fill(selected ? c.primary : c.surface).frame(height: 2)
        }
        .padding(.top, 8)
    }

    private func chat(_ c: PreviewPalette) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            VStack(alignment: .leading, spacing: 8) {
                message(L("theme_preview_author_1"), L("theme_preview_message_1"), addressed: false, c)
                message(L("theme_preview_author_2"), L("theme_preview_message_2"), addressed: true, c)
            }
            Spacer(minLength: 0)
            line(L("theme_preview_input"), c.onSurfaceVariant, bold: false)
                .padding(.horizontal, 8)
                .padding(.vertical, 7)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(c.surfaceContainerHigh, in: RoundedRectangle(cornerRadius: 10))
                .overlay(RoundedRectangle(cornerRadius: 10).stroke(c.outlineVariant, lineWidth: 1))
        }
        .padding(8)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(c.background)
    }

    private func message(_ author: String, _ text: String, addressed: Bool, _ c: PreviewPalette) -> some View {
        HStack(alignment: .top, spacing: 0) {
            if addressed { Rectangle().fill(c.highlightBar).frame(width: 2, height: 34) }
            VStack(alignment: .leading, spacing: 0) {
                line(author, c.primary, bold: true)
                line(text, c.onSurface, bold: false)
            }
            .padding(.horizontal, 4)
            .padding(.vertical, 2)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(addressed ? c.highlight : Color.clear)
    }

    /// Um texto de exemplo: pequeno, de uma linha só e de tamanho fixo (a prévia é um desenho, não acompanha o tamanho da letra).
    private func line(_ text: String, _ color: Color, bold: Bool) -> some View {
        Text(text)
            .font(.system(size: 10, weight: bold ? .bold : .regular))
            .foregroundStyle(color)
            .lineLimit(1)
    }
}

/// As cores da prévia já como `Color`.
private struct PreviewPalette {
    let rail: Color
    let onRailMuted: Color
    let accent: Color
    let mention: Color
    let onMention: Color
    let unreadName: Color
    let highlight: Color
    let highlightBar: Color
    let background: Color
    let surface: Color
    let surfaceContainerHigh: Color
    let secondaryContainer: Color
    let outlineVariant: Color
    let primary: Color
    let onSurface: Color
    let onSurfaceVariant: Color

    init(_ colors: ThemePreviewColors) {
        rail = Color(argb: colors.rail)
        onRailMuted = Color(argb: colors.onRailMuted)
        accent = Color(argb: colors.accent)
        mention = Color(argb: colors.mention)
        onMention = Color(argb: colors.onMention)
        unreadName = Color(argb: colors.unreadName)
        highlight = Color(argb: colors.highlight)
        highlightBar = Color(argb: colors.highlightBar)
        background = Color(argb: colors.background)
        surface = Color(argb: colors.surface)
        surfaceContainerHigh = Color(argb: colors.surfaceContainerHigh)
        secondaryContainer = Color(argb: colors.secondaryContainer)
        outlineVariant = Color(argb: colors.outlineVariant)
        primary = Color(argb: colors.primary)
        onSurface = Color(argb: colors.onSurface)
        onSurfaceVariant = Color(argb: colors.onSurfaceVariant)
    }
}

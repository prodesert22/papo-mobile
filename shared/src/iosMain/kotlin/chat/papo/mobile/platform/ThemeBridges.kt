package chat.papo.mobile.platform

import androidx.compose.ui.graphics.toArgb
import chat.papo.mobile.AppGraph
import chat.papo.mobile.ui.theme.ThemeMode
import chat.papo.mobile.ui.theme.ThemePresets
import chat.papo.mobile.ui.theme.ThemeSpec
import chat.papo.mobile.ui.theme.resolveTheme
import kotlinx.coroutines.flow.StateFlow

/** As cores que as telas do iOS usam, já resolvidas do tema do app (ARGB). */
class ThemePalette(
    val accent: Int,
    val onAccent: Int,
    val background: Int,
    val surface: Int,
    val surfaceVariant: Int,
    val text: Int,
    val muted: Int,
    val error: Int,
    val highlight: Int,
)

/** O tema do app do Android (modo e predefinição, `AppThemeStore`) para o SwiftUI. */
object IosTheme {
    fun spec(graph: AppGraph): StateFlow<ThemeSpec> = graph.theme.spec

    /** As cores de [spec] com o aparelho claro ou escuro; o modo do tema (claro, escuro, OLED) decide antes. */
    fun palette(spec: ThemeSpec, systemDark: Boolean): ThemePalette {
        val theme = resolveTheme(spec, systemDark)
        val scheme = theme.colorScheme
        return ThemePalette(
            accent = scheme.primary.toArgb(),
            onAccent = scheme.onPrimary.toArgb(),
            background = scheme.background.toArgb(),
            surface = scheme.surface.toArgb(),
            surfaceVariant = scheme.surfaceContainerHigh.toArgb(),
            text = scheme.onSurface.toArgb(),
            muted = scheme.onSurfaceVariant.toArgb(),
            error = scheme.error.toArgb(),
            highlight = theme.papo.highlight.toArgb(),
        )
    }

    /** O modo de [spec]: 0 segue o aparelho, 1 claro, 2 escuro (OLED também é escuro para o sistema). */
    fun style(spec: ThemeSpec): Int = when (spec.mode) {
        ThemeMode.System -> 0
        ThemeMode.Light -> 1
        ThemeMode.Dark, ThemeMode.Oled -> 2
    }

    fun modes(): List<ThemeMode> = ThemeMode.entries

    fun presetIds(): List<String> = ThemePresets.all.map { it.id }

    fun setMode(graph: AppGraph, mode: ThemeMode) = graph.theme.set(graph.theme.spec.value.withMode(mode))

    fun setPreset(graph: AppGraph, id: String) = graph.theme.set(graph.theme.spec.value.withPreset(id))
}

package chat.papo.mobile.platform

import androidx.compose.ui.graphics.toArgb
import chat.papo.mobile.AppGraph
import chat.papo.mobile.AppSession
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.account.ServerTheme
import chat.papo.mobile.ui.theme.QuickSwatches
import chat.papo.mobile.ui.theme.ThemeMode
import chat.papo.mobile.ui.theme.ThemePresets
import chat.papo.mobile.ui.theme.ThemeSpec
import chat.papo.mobile.ui.theme.ThemeToken
import chat.papo.mobile.ui.theme.accountThemeSpec
import chat.papo.mobile.ui.theme.affectsTextContrast
import chat.papo.mobile.ui.theme.effectiveColor
import chat.papo.mobile.ui.theme.formatHexColor
import chat.papo.mobile.ui.theme.hasOverride
import chat.papo.mobile.ui.theme.lowContrastTexts
import chat.papo.mobile.ui.theme.parseHexColor
import chat.papo.mobile.ui.theme.resolveTheme
import chat.papo.mobile.ui.theme.withPickedColor
import chat.papo.mobile.ui.theme.withRestoredColor
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest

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

/**
 * As cores da prévia do tema (ARGB), as mesmas que o `ThemePreview` do Android usa: a faixa de servidores, a lista com as abas, as
 * mensagens (uma com menção) e o campo de texto. `highlight` leva a transparência do tema.
 */
class ThemePreviewColors(
    val rail: Int,
    val onRailMuted: Int,
    val accent: Int,
    val mention: Int,
    val onMention: Int,
    val unreadName: Int,
    val highlight: Int,
    val highlightBar: Int,
    val background: Int,
    val surface: Int,
    val surfaceContainerHigh: Int,
    val secondaryContainer: Int,
    val outlineVariant: Int,
    val primary: Int,
    val onSurface: Int,
    val onSurfaceVariant: Int,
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

    /** As cores da prévia de [spec] com o aparelho claro ou escuro; o modo do tema decide antes, como em [palette]. */
    fun previewColors(spec: ThemeSpec, systemDark: Boolean): ThemePreviewColors {
        val theme = resolveTheme(spec, systemDark)
        val scheme = theme.colorScheme
        val papo = theme.papo
        return ThemePreviewColors(
            rail = papo.rail.toArgb(),
            onRailMuted = papo.onRailMuted.toArgb(),
            accent = papo.accent.toArgb(),
            mention = papo.mention.toArgb(),
            onMention = papo.onMention.toArgb(),
            unreadName = papo.unreadName.toArgb(),
            highlight = papo.highlight.toArgb(),
            highlightBar = papo.highlightBar.toArgb(),
            background = scheme.background.toArgb(),
            surface = scheme.surface.toArgb(),
            surfaceContainerHigh = scheme.surfaceContainerHigh.toArgb(),
            secondaryContainer = scheme.secondaryContainer.toArgb(),
            outlineVariant = scheme.outlineVariant.toArgb(),
            primary = scheme.primary.toArgb(),
            onSurface = scheme.onSurface.toArgb(),
            onSurfaceVariant = scheme.onSurfaceVariant.toArgb(),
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

/** Um tema em edição: o do app ([graph] `theme`) ou o próprio de um servidor (`ServerThemeStore` da sessão). */
class ThemeTarget internal constructor(
    private val read: () -> ThemeSpec,
    private val write: (ThemeSpec) -> Unit,
) {
    val spec: ThemeSpec get() = read()

    fun set(spec: ThemeSpec) = write(spec)
}

/** As cores próprias e o tema por servidor, com as regras do editor de cores do Android (`ThemeColorEdit.kt`). */
object IosThemeColors {
    fun appTarget(graph: AppGraph): ThemeTarget = ThemeTarget({ graph.theme.spec.value }, { graph.theme.set(it) })

    /** O tema próprio do servidor; ao ligar, começa como cópia do tema do app. */
    fun serverTarget(graph: AppGraph, session: AccountSession): ThemeTarget = ThemeTarget(
        read = { (session.theme.state.value as? ServerTheme.Own)?.spec ?: graph.theme.spec.value },
        write = { session.theme.set(ServerTheme.Own(it)) },
    )

    /** O servidor tem tema próprio (e não segue o do app). */
    fun serverOwn(session: AccountSession): StateFlow<ServerTheme?> = session.theme.state

    fun isOwn(theme: ServerTheme?): Boolean = theme is ServerTheme.Own

    fun useApp(session: AccountSession) = session.theme.set(ServerTheme.UseApp)

    fun useOwn(graph: AppGraph, session: AccountSession) {
        if (session.theme.state.value !is ServerTheme.Own) session.theme.set(ServerTheme.Own(graph.theme.spec.value))
    }

    fun tokens(): List<ThemeToken> = ThemeToken.entries

    /** A chave do nome do item (`theme_item_*`) e a da dica (`..._hint`). */
    fun labelKey(token: ThemeToken): String = "theme_item_" + snake(token.name)

    fun hintKey(token: ThemeToken): String = labelKey(token) + "_hint"

    fun color(spec: ThemeSpec, systemDark: Boolean, token: ThemeToken): Int = effectiveColor(spec, systemDark, token)

    fun changed(spec: ThemeSpec, systemDark: Boolean, token: ThemeToken): Boolean =
        spec.hasOverride(spec.variant(systemDark), token)

    fun picked(spec: ThemeSpec, systemDark: Boolean, token: ThemeToken, argb: Int): ThemeSpec =
        spec.withPickedColor(spec.variant(systemDark), token, argb)

    fun restored(spec: ThemeSpec, systemDark: Boolean, token: ThemeToken): ThemeSpec =
        spec.withRestoredColor(spec.variant(systemDark), token)

    /** O texto fica ilegível com [spec] (o aviso de contraste do Android; só informa). */
    fun lowContrast(spec: ThemeSpec, systemDark: Boolean, token: ThemeToken): Boolean =
        affectsTextContrast(token) && lowContrastTexts(resolveTheme(spec, systemDark)).isNotEmpty()

    /** O modo que está sendo editado (claro, escuro, OLED), para o "Editando no modo…". */
    fun variantName(spec: ThemeSpec, systemDark: Boolean): String = spec.variant(systemDark).name

    fun parseHex(text: String): Int? = parseHexColor(text)

    fun formatHex(argb: Int): String = formatHexColor(argb)

    fun swatches(): List<Int> = QuickSwatches

    /**
     * O tema que vale na tela: o da conta ativa, se ela tem um próprio, senão o do app com o modo que a conta guarda no
     * servidor (`accountThemeSpec`, a mesma regra do Android).
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun active(graph: AppGraph, app: AppSession): Flow<ThemeSpec> =
        combine(app.accounts.activeId, app.accounts.sessionMap) { id, sessions -> id?.let { sessions[it] } }
            .flatMapLatest { session ->
                if (session == null) {
                    graph.theme.spec
                } else {
                    combine(graph.theme.spec, session.theme.state, session.settings.config) { global, chosen, config ->
                        accountThemeSpec(global, chosen, config.theme)
                    }
                }
            }
            .distinctUntilChanged()

    private fun snake(name: String): String =
        name.fold(StringBuilder()) { out, c ->
            if (c.isUpperCase() && out.isNotEmpty()) out.append('_')
            out.append(c.lowercaseChar())
        }.toString()
}

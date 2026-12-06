package chat.papo.mobile.ui.chat

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.key
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.EmojiRef
import chat.papo.mobile.chat.KlipyClient
import chat.papo.mobile.chat.KlipyItem
import chat.papo.mobile.chat.KlipyKind
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.gif_tab_emoji
import chat.papo.mobile.resources.gif_tab_gifs
import chat.papo.mobile.resources.gif_tab_stickers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.max

/** Onde está a gaveta de emoji do compositor. */
enum class EmojiPanelMode {
    Hidden,
    Open,

    /** O teclado está subindo para ocupar o lugar da gaveta, que encolhe junto. */
    ToKeyboard,
}

/**
 * Contas de altura da gaveta, em pixels, sem Compose. "Recolhida" é a altura do teclado
 * (sem a barra de navegação); [extra] é quanto o usuário a puxou acima disso (negativo
 * quando a arrasta para baixo para fechar).
 */
object EmojiPanelMath {
    /**
     * Altura visível. Enquanto o teclado ainda ocupa [keyboardAboveNav] da tela, a gaveta
     * mostra só o que sobra até a altura dele, para o campo não pular na troca. Na busca
     * ela fica com pelo menos [searchHeight] acima do teclado.
     */
    fun visible(
        mode: EmojiPanelMode,
        collapsed: Float,
        extra: Float,
        keyboardAboveNav: Float,
        searching: Boolean,
        searchHeight: Float,
        max: Float,
    ): Float {
        if (mode == EmojiPanelMode.Hidden) return 0f
        val base = collapsed + extra - keyboardAboveNav
        val wanted = if (searching) max(searchHeight, base) else base
        return wanted.coerceIn(0f, max(max, 0f))
    }

    /**
     * Para onde a gaveta vai quando o dedo solta: fechada (`-collapsed`), recolhida (0) ou
     * aberta por inteiro ([expandedExtra]). Um arremesso decide pela direção; sem ele, vale o
     * ponto mais perto. [velocity] positiva é o dedo indo para baixo.
     */
    fun settleTarget(extra: Float, velocity: Float, collapsed: Float, expandedExtra: Float, flingThreshold: Float): Float =
        when {
            velocity < -flingThreshold -> if (extra < 0f) 0f else expandedExtra
            velocity > flingThreshold -> if (extra > 0f) 0f else -collapsed
            else -> listOf(-collapsed, 0f, expandedExtra).minBy { abs(it - extra) }
        }
}

/**
 * Estado da gaveta de emoji que ocupa o lugar do teclado. Abre na altura do teclado;
 * arrastar para cima (pela alça ou rolando a grade) abre por inteiro, e para baixo fecha.
 * Os limites ([collapsed], [expandedExtra]) são atualizados pela tela a cada composição.
 */
@Stable
class EmojiPanelState(private val scope: CoroutineScope) {
    var mode by mutableStateOf(EmojiPanelMode.Hidden)
        private set
    var extra by mutableFloatStateOf(0f)
        private set
    var searchFocused by mutableStateOf(false)

    var collapsed = 0f
    var expandedExtra = 0f
    var flingThreshold = 0f
    private var animation: Job? = null

    val isOpen get() = mode == EmojiPanelMode.Open

    /** Abre no lugar do teclado. Com o teclado fechado ela sobe deslizando. */
    fun open(keyboardVisible: Boolean) {
        animation?.cancel()
        mode = EmojiPanelMode.Open
        if (keyboardVisible) {
            extra = 0f // o teclado descendo já faz a gaveta aparecer aos poucos
        } else {
            extra = -collapsed
            animateTo(0f)
        }
    }

    /** O teclado vai voltar: a gaveta encolhe enquanto ele sobe e some quando ele chega. */
    fun toKeyboard() {
        if (mode == EmojiPanelMode.Hidden) return
        animation?.cancel()
        extra = 0f
        mode = EmojiPanelMode.ToKeyboard
    }

    /** O teclado terminou de subir (ou não vai subir): a gaveta some. */
    fun keyboardArrived() {
        if (mode == EmojiPanelMode.ToKeyboard) close()
    }

    /** Fecha descendo (voltar, arrastar para baixo). */
    fun hide() {
        if (mode == EmojiPanelMode.Hidden) return
        animateTo(-collapsed) { close() }
    }

    private fun close() {
        animation?.cancel()
        mode = EmojiPanelMode.Hidden
        extra = 0f
        searchFocused = false
    }

    /** Arraste de [fingerDelta] pixels (positivo = dedo para baixo). Devolve quanto foi usado. */
    fun dragBy(fingerDelta: Float): Float {
        if (mode != EmojiPanelMode.Open || searchFocused) return 0f
        animation?.cancel()
        val target = (extra - fingerDelta).coerceIn(-collapsed, expandedExtra)
        val used = extra - target
        extra = target
        return used
    }

    /** O dedo soltou com [velocity] (px/s, positiva para baixo): vai para fechada, recolhida ou aberta. */
    fun settle(velocity: Float) {
        if (mode != EmojiPanelMode.Open) return
        val target = EmojiPanelMath.settleTarget(extra, velocity, collapsed, expandedExtra, flingThreshold)
        if (target <= -collapsed) animateTo(-collapsed) { close() } else animateTo(target)
    }

    /** Parada num dos pontos de encaixe? Fora deles, um arremesso termina o arraste da gaveta. */
    private val atRest get() = extra == 0f || extra == expandedExtra

    private fun animateTo(target: Float, then: () -> Unit = {}) {
        animation?.cancel()
        animation = scope.launch {
            animate(extra, target, animationSpec = spring(stiffness = 600f)) { value, _ -> extra = value }
            then()
        }
    }

    /**
     * O arraste da grade em curso começou abrindo a gaveta: até o dedo soltar ele é todo dela, e a grade não rola. Sem isso,
     * o resto do mesmo arraste (e o arremesso no fim) rolaria a grade quando a gaveta chegasse ao topo.
     */
    private var dragOwnsPanel = false

    /**
     * A grade rola dentro da gaveta: puxar para cima com a gaveta ainda não aberta por inteiro a abre, e esse arraste fica
     * com ela até o dedo soltar (para baixo também a acompanha); a grade só rola num arraste seguinte. Puxar para baixo com a
     * grade no topo recolhe e depois fecha.
     */
    val nestedScroll = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput) return Offset.Zero
            if (!dragOwnsPanel) {
                if (mode != EmojiPanelMode.Open || searchFocused || available.y >= 0f || extra >= expandedExtra) return Offset.Zero
                dragOwnsPanel = true
            }
            dragBy(available.y)
            return Offset(0f, available.y)
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput || available.y <= 0f || extra <= -collapsed) return Offset.Zero
            return Offset(0f, -dragBy(available.y))
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            // O dedo soltou: o arraste seguinte decide de novo.
            val owned = dragOwnsPanel
            dragOwnsPanel = false
            if (mode != EmojiPanelMode.Open || (atRest && !owned)) return Velocity.Zero
            settle(available.y)
            return available
        }
    }
}

/** As abas da gaveta: emoji sempre; GIFs e figurinhas só com a busca da KLIPY. */
enum class EmojiPanelTab { Emoji, Gifs, Stickers }

/**
 * A gaveta em si, logo abaixo do campo de mensagem. [visibleHeightPx] é quanto dela aparece;
 * o conteúdo é montado com [contentHeightPx] e cortado, para a grade não se rearrumar a
 * cada quadro enquanto o teclado entra ou sai.
 *
 * Com [klipy] (a compilação tem a chave da KLIPY e a mensagem não está sendo editada) a gaveta ganha as abas de GIFs e de
 * figurinhas no alto, e o toque num item vai para [onPickKlipy]. Sem ele, é só o seletor de emoji, como sempre foi.
 */
@Composable
fun EmojiPanel(
    session: AccountSession,
    state: EmojiPanelState,
    visibleHeightPx: Float,
    contentHeightPx: Float,
    onPick: (EmojiRef) -> Unit,
    klipy: KlipyClient? = null,
    onPickKlipy: (KlipyItem) -> Unit = {},
) {
    val density = LocalDensity.current
    val drag = rememberDraggableState { delta -> state.dragBy(delta) }
    val dragModifier = Modifier.draggable(
        state = drag,
        orientation = Orientation.Vertical,
        onDragStopped = { velocity -> state.settle(velocity) },
    )
    var tab by rememberSaveable { mutableStateOf(EmojiPanelTab.Emoji) }
    val shown = if (klipy == null) EmojiPanelTab.Emoji else tab
    Box(
        Modifier
            .fillMaxWidth()
            .height(with(density) { visibleHeightPx.toDp() })
            .clipToBounds(),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .wrapContentHeight(Alignment.Top, unbounded = true)
                .height(with(density) { contentHeightPx.toDp() }),
        ) {
            if (klipy != null) PanelTabs(shown, onSelect = { tab = it }, modifier = dragModifier)
            val contentModifier = Modifier.fillMaxWidth().weight(1f)
            when (shown) {
                EmojiPanelTab.Emoji -> EmojiPickerContent(
                    session = session,
                    onPick = onPick,
                    // Com as abas, a alça fica em cima delas.
                    showHandle = klipy == null,
                    modifier = contentModifier,
                    headerModifier = dragModifier,
                    gridModifier = Modifier.nestedScroll(state.nestedScroll),
                    onSearchFocusChange = { state.searchFocused = it },
                )
                EmojiPanelTab.Gifs, EmojiPanelTab.Stickers -> if (klipy != null) key(shown) {
                    KlipyPicker(
                        session = session,
                        client = klipy,
                        kind = if (shown == EmojiPanelTab.Gifs) KlipyKind.Gifs else KlipyKind.Stickers,
                        onPick = onPickKlipy,
                        modifier = contentModifier,
                        gridModifier = Modifier.nestedScroll(state.nestedScroll),
                        onSearchFocusChange = { state.searchFocused = it },
                    )
                }
            }
        }
    }
}

/** A alça e as abas Emoji, GIFs e Figurinhas; a área toda arrasta a gaveta, como a alça do seletor de emoji. */
@Composable
private fun PanelTabs(selected: EmojiPanelTab, onSelect: (EmojiPanelTab) -> Unit, modifier: Modifier) {
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)),
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (tab in EmojiPanelTab.entries) {
                val active = tab == selected
                Box(
                    Modifier
                        .weight(1f)
                        .height(36.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        .selectable(selected = active, role = Role.Tab) { onSelect(tab) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(
                            when (tab) {
                                EmojiPanelTab.Emoji -> Res.string.gif_tab_emoji
                                EmojiPanelTab.Gifs -> Res.string.gif_tab_gifs
                                EmojiPanelTab.Stickers -> Res.string.gif_tab_stickers
                            },
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

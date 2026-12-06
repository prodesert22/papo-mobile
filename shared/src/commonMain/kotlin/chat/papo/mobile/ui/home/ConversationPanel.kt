package chat.papo.mobile.ui.home

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.AnchoredDraggableDefaults
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.TargetedFlingBehavior
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.gestures.snapTo
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.conversation_panel_resume
import chat.papo.mobile.resources.two_pane_empty
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** Os dois lugares do painel da conversa: [Open] com a conversa ocupando a tela, [Closed] com a lista de canais à vista. */
enum class PanelValue { Open, Closed }

/** Um pedido para o painel assentar em [target]; cada pedido é um objeto novo, e o mesmo destino pedido de novo vale outra vez. */
internal class PanelRequest(val target: PanelValue)

/**
 * Um pedido para a conversa [chat] de [accountId], que já está aberta nessa mesma mensagem, mostrá-la de novo. Abrir o
 * mesmo destino não muda [ConversationPanelState.chats], então a conversa não é recriada nem saberia do pedido; cada pedido é um objeto novo.
 */
internal class MessageRepeat(val accountId: String, val chat: ParkedChat)

/**
 * O painel da conversa por cima da lista de canais: a última conversa de cada conta ([chats]) e onde o painel está.
 * Vive acima da navegação, então abrir o perfil ou a busca por cima da tela principal e voltar o encontra como estava;
 * girar o aparelho guarda os dois ([Saver]). Quem trava o app o perde, e ao destravar a lista aparece, ou a conversa do
 * topo, que a abertura automática ([startup]) abre uma vez por abertura do app.
 */
@Stable
class ConversationPanelState internal constructor(
    chats: ParkedChats,
    open: Boolean,
    startup: StartupOpening = StartupOpening.Fresh,
) {
    constructor() : this(ParkedChats.Empty, open = false)

    var chats: ParkedChats by mutableStateOf(chats)
        private set

    /** Onde está a abertura automática; abrir ou fechar o painel a encerra, porque quem usa já mexeu. */
    internal var startup: StartupOpening by mutableStateOf(startup)

    internal val anchored = AnchoredDraggableState(if (open) PanelValue.Open else PanelValue.Closed)

    internal var request: PanelRequest? by mutableStateOf(null)
        private set

    internal var repeat: MessageRepeat? by mutableStateOf(null)
        private set

    /**
     * [chat] passa a ser a última conversa de [accountId] e o painel abre sobre ela. Se ela já era essa, aberta nessa mesma
     * mensagem, o pedido vai também em [repeat]: a conversa volta à mensagem e a destaca de novo.
     */
    fun open(accountId: String, chat: ParkedChat) {
        repeat = if (chat.target != null && chats[accountId] == chat) MessageRepeat(accountId, chat) else null
        chats = chats.opened(accountId, chat)
        request = PanelRequest(PanelValue.Open)
        startup = StartupOpening.Done
    }

    /**
     * O painel está parado fechado, com a lista à vista (ou ainda não foi medido). Pela posição, não pelo `settledValue`,
     * que não muda quando o arraste vem pela rolagem aninhada (ver [ConversationPanelHost]).
     */
    internal val isClosed: Boolean
        get() {
            val offset = anchored.offset
            val closed = anchored.anchors.positionOf(PanelValue.Closed)
            return if (offset.isNaN() || closed.isNaN()) anchored.settledValue == PanelValue.Closed else offset >= closed - 1f
        }

    /** Fecha o painel, deixando a lista à vista. */
    fun close() {
        request = PanelRequest(PanelValue.Closed)
        startup = StartupOpening.Done
    }

    /**
     * A conversa [channelId] deixou de existir para [accountId] (uma conversa direta fechada): se era a última dela, o
     * painel a esquece e volta a ser o de fechado, e o painel nunca volta a ela. Outra conversa não muda nada.
     */
    fun forget(accountId: String, channelId: String) {
        chats = chats.without(accountId, channelId)
    }

    /** As contas que saíram levam as conversas delas. */
    fun retain(accountIds: Set<String>) {
        chats = chats.retaining(accountIds)
    }

    internal fun consume(done: PanelRequest) {
        if (request === done) request = null
    }

    internal fun consumeRepeat(done: MessageRepeat) {
        if (repeat === done) repeat = null
    }

    companion object {
        val Saver: Saver<ConversationPanelState, Any> = listSaver(
            save = { state ->
                listOf<Any>(state.anchored.targetValue == PanelValue.Open, state.startup.encode()) + state.chats.encode()
            },
            restore = { saved ->
                ConversationPanelState(
                    chats = ParkedChats.decode(saved.drop(2).filterIsInstance<String>()),
                    open = saved.firstOrNull() == true,
                    startup = StartupOpening.decode(saved.getOrNull(1) as? String),
                )
            },
        )
    }
}

@Composable
fun rememberConversationPanelState(): ConversationPanelState =
    rememberSaveable(saver = ConversationPanelState.Saver) { ConversationPanelState() }

/*
 * O painel é sempre estacionado à direita da tela, inteiro fora dela, como as telas empilhadas entram e saem: por isso as
 * medidas daqui são absolutas (esquerda e direita), e não do começo e do fim, que se invertem nos idiomas da direita para
 * a esquerda.
 */

/** Quanto a lista anda para a esquerda enquanto o painel a cobre. */
private val ListParallax = 40.dp

/** Escurecimento da lista com o painel todo aberto. */
private const val ScrimAlpha = 0.32f

/** Quanto o painel precisa ter saído do canto para ter a sombra e os cantos arredondados inteiros. */
private val EdgeReveal = 48.dp
private val PanelCorner = 20.dp
private val PanelShadow = 12.dp

/** Até quantos pixels do canto aberto o painel é desenhado encostado nele, para nunca deixar uma fresta da lista à esquerda. */
private const val OPEN_EDGE_SNAP_PX = 4f

/** Quanto tempo o painel pode ficar parado entre aberto e fechado, sem dedo na tela, antes de terminar o caminho sozinho. */
private const val STUCK_MILLIS = 250L

/** O painel que anda sozinho (um toque, o voltar do sistema): o mesmo deslize das telas, 300 ms. */
private val PanelSlide = tween<Float>(durationMillis = 300, easing = FastOutSlowInEasing)

/** A metade do caminho: soltar antes dela volta ao lado de onde o painel saiu, depois dela segue para o outro. */
private val PanelThreshold: (Float) -> Float = { distance -> distance * 0.5f }

/** O que sobra do arrasto solto: uma mola, que herda a velocidade do dedo. */
private val PanelFling = spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)

/**
 * A tela principal ([home]: contas e lista de canais) com a conversa ([chat]) num painel por cima dela, como no Discord.
 * [parked] é a última conversa da conta que o [home] mostra; sem ela não há painel nem gesto.
 *
 * O painel acompanha o dedo nos dois sentidos, a qualquer momento, e solto assenta aberto ou fechado pelo ponto e pela
 * velocidade. Fechado, a conversa fica estacionada à direita, inteira fora da tela, e volta puxando a lista para a
 * esquerda (ou pela ação de acessibilidade da lista). O arraste começa em qualquer lugar (a lista, a conversa) e só assume depois da folga de toque no sentido horizontal; quem tem rolagem horizontal
 * própria, ou responde mensagens, fica com o arraste antes e só entrega o que sobra (rolagem aninhada).
 *
 * [chat] recebe a conversa e se ela está à vista (`active`): estacionada, ela não conta as mensagens novas como lidas.
 */
@Composable
fun ConversationPanelHost(
    panel: ConversationPanelState,
    parked: ParkedChat?,
    home: @Composable () -> Unit,
    chat: @Composable (chat: ParkedChat, active: Boolean) -> Unit,
) {
    // A lista e a conversa mudam de lugar ao girar a tela (ou abrir um dobrável) sem ser refeitas: a posição da conversa, a
    // gaveta aberta e o vídeo tocando seguem iguais. A atividade trata a rotação sozinha, então nada mais os restauraria.
    val currentHome by rememberUpdatedState(home)
    val currentChat by rememberUpdatedState(chat)
    val movableHome = remember { movableContentOf { currentHome() } }
    val movableChat = remember { movableContentOf { shown: ParkedChat, active: Boolean -> currentChat(shown, active) } }
    // Numa tela larga (tablet, celular deitado) cabem as duas: a lista à esquerda e a conversa ao lado, sem painel nem gesto.
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= TwoPaneMinWidth) {
            TwoPanes(parked, movableHome, movableChat)
        } else {
            SlidingPanel(panel, parked, movableHome, movableChat)
        }
    }
}

/** A largura a partir da qual lista e conversa ficam lado a lado (a classe "expandida" das diretrizes do Material). */
val TwoPaneMinWidth = 840.dp

/** A largura da coluna da lista (contas e canais) com as duas lado a lado. */
private val ListPaneWidth = 400.dp

/**
 * A conversa está ao lado da lista, não num painel por cima: ela não tem para onde voltar, e a seta de voltar some. Falso fora
 * desse arranjo.
 */
val LocalTwoPane = staticCompositionLocalOf { false }

@Composable
private fun TwoPanes(
    parked: ParkedChat?,
    home: @Composable () -> Unit,
    chat: @Composable (chat: ParkedChat, active: Boolean) -> Unit,
) {
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.width(ListPaneWidth).fillMaxHeight()) { home() }
        VerticalDivider()
        Box(Modifier.weight(1f).fillMaxHeight()) {
            if (parked != null) {
                CompositionLocalProvider(LocalTwoPane provides true) { chat(parked, true) }
            } else {
                Text(
                    stringResource(Res.string.two_pane_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center).padding(32.dp),
                )
            }
        }
    }
}

/** A conversa num painel por cima da lista, que desliza com o dedo: o arranjo das telas estreitas. */
@Composable
private fun SlidingPanel(
    panel: ConversationPanelState,
    parked: ParkedChat?,
    home: @Composable () -> Unit,
    chat: @Composable (chat: ParkedChat, active: Boolean) -> Unit,
) {
    val state = panel.anchored
    val scope = rememberCoroutineScope()
    var widthPx by remember { mutableIntStateOf(0) }
    // A posição decide se a conversa está estacionada, não o `settledValue`: o arraste que vem pela rolagem aninhada (sobre
    // as mensagens) anda por `dispatchRawDelta`, fora de um `anchoredDrag`, e o assentado ficaria "aberto" com o painel
    // já parado à direita, e a lista seguiria tratada como coberta.
    val open by remember(state) {
        derivedStateOf {
            val offset = state.offset
            val closed = state.anchors.positionOf(PanelValue.Closed)
            if (offset.isNaN() || closed.isNaN()) state.settledValue == PanelValue.Open else offset < closed - 1f
        }
    }

    // Passa do meio, ou da velocidade mínima de arremesso do Compose, e o painel segue para o lado que o dedo levava.
    val fling = AnchoredDraggableDefaults.flingBehavior(state = state, positionalThreshold = PanelThreshold, animationSpec = PanelFling)
    val connection = remember(state, fling) { PanelNestedScroll(state, fling) }

    // Os pedidos de quem abre e fecha o painel; esperam as medidas para ter por onde animar.
    LaunchedEffect(panel.request) {
        val request = panel.request ?: return@LaunchedEffect
        try {
            snapshotFlow { widthPx }.first { it > 0 }
            state.animateTo(request.target, PanelSlide)
        } finally {
            panel.consume(request)
        }
    }
    // Voltar à tela principal no meio de uma animação (a tela de cima saiu e levou o painel junto) termina o que ficou pela metade.
    LaunchedEffect(Unit) {
        if (panel.request != null) return@LaunchedEffect
        snapshotFlow { widthPx }.first { it > 0 }
        state.animateTo(state.targetValue, PanelSlide)
    }
    // Sem conversa na conta (outra conta, ou a sessão saiu), o painel volta a ser o de fechado: a próxima abre entrando.
    LaunchedEffect(parked == null) {
        if (parked != null) return@LaunchedEffect
        snapshotFlow { widthPx }.first { it > 0 }
        state.snapTo(PanelValue.Closed)
    }

    // Nada deve deixar o painel parado entre aberto e fechado, com uma faixa da lista à esquerda da conversa. Se ele ficar
    // assim, sem dedo na tela e sem andar, por um instante, termina o caminho até o lado mais perto. A animação sai do
    // `collectLatest` (que a cancelaria ao primeiro passo, porque a posição muda), e um arraste que a pegue no meio só a
    // interrompe.
    var pressed by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        snapshotFlow { pressed to state.offset }.collectLatest { (down, offset) ->
            val closed = state.anchors.positionOf(PanelValue.Closed)
            if (down || offset.isNaN() || closed.isNaN() || offset <= 1f || offset >= closed - 1f) return@collectLatest
            delay(STUCK_MILLIS)
            val target = if (offset < closed / 2) PanelValue.Open else PanelValue.Closed
            scope.launch { state.animateTo(target, PanelSlide) }
        }
    }

    // O voltar do sistema, botão ou gesto, com o painel aberto fecha o painel. Durante o gesto nada se mexe: o painel só
    // desliza para fora quando a volta é confirmada (o app não usa o gesto previsivo, ver `enableOnBackInvokedCallback`
    // no manifesto). A conversa pode ter os dela por cima (a gaveta de emoji, a de membros) e esses valem primeiro: são
    // registrados depois deste.
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = parked != null && open,
        onBackCompleted = { scope.launch { state.animateTo(PanelValue.Closed, PanelSlide) } },
    )

    // Quem sai da conversa (arrastando, ou pelo voltar) deixa o teclado: ele ficaria aberto sobre a lista.
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(state) {
        snapshotFlow { state.offset > 1f }.distinctUntilChanged().collect { away ->
            if (away) {
                keyboard?.hide()
                focus.clearFocus()
            }
        }
    }

    // 0 com o painel parado fechado, 1 com ele aberto; lido só nas camadas de desenho, então arrastar não recompõe nada.
    fun openFraction(): Float {
        val closed = state.anchors.maxPosition()
        return if (state.offset.isNaN() || closed.isNaN() || closed <= 0f) 0f else 1f - (state.offset / closed).coerceIn(0f, 1f)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .onSizeChanged { size ->
                widthPx = size.width
                state.updateAnchors(
                    DraggableAnchors {
                        PanelValue.Open at 0f
                        PanelValue.Closed at size.width.toFloat()
                    },
                )
            }
            // Se há dedo na tela, olhado antes de qualquer filho e sem consumir nada.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) pressed = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }
                }
            }
            .nestedScroll(connection)
            // Um toque parado com o painel deslizando não o agarra (o padrão do Compose agarra e para a animação ali): o toque
            // vai para a conversa (o campo de mensagem abre o teclado) e o deslize vai até o fim. Arrastar de fato ainda pega
            // o painel no meio, depois da folga de toque.
            .anchoredDraggable(
                state = state,
                orientation = Orientation.Horizontal,
                enabled = parked != null,
                startDragImmediately = false,
                flingBehavior = fling,
            ),
    ) {
        val resume = stringResource(Res.string.conversation_panel_resume)
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { translationX = -ListParallax.toPx() * openFraction() }
                // Coberta pelo painel, a lista não é lida nem percorrida pelo leitor de tela; com a conversa estacionada fora
                // da tela, quem não faz o gesto volta a ela pela ação da lista.
                .then(
                    when {
                        parked == null -> Modifier
                        open -> Modifier.clearAndSetSemantics {}
                        else -> Modifier.semantics {
                            customActions = listOf(
                                CustomAccessibilityAction(resume) {
                                    scope.launch { state.animateTo(PanelValue.Open, PanelSlide) }
                                    true
                                },
                            )
                        }
                    },
                ),
        ) { home() }

        if (parked != null) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = openFraction() * ScrimAlpha }.background(MaterialTheme.colorScheme.scrim))
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        // Uma animação ou um arremesso que termina uns poucos pixels antes do canto deixaria uma fresta da lista à
                        // esquerda do painel aberto; perto do canto o painel é desenhado encostado nele.
                        val offset = state.offset.let { if (it in 0f..OPEN_EDGE_SNAP_PX) 0f else it }
                        // Antes de medir não se sabe onde o painel está, e parado fechado ele está todo fora da tela: nada dele
                        // aparece, nem a sombra na borda.
                        alpha = if (offset.isNaN() || !open) 0f else 1f
                        translationX = if (offset.isNaN()) 0f else offset
                        // Sombra e cantos crescem com o quanto o painel saiu da borda: aberto, ele é a tela inteira.
                        val reveal = if (offset.isNaN()) 0f else (offset / EdgeReveal.toPx()).coerceIn(0f, 1f)
                        shadowElevation = PanelShadow.toPx() * reveal
                        val corner = CornerSize(PanelCorner.toPx() * reveal)
                        shape = if (reveal > 0f) AbsoluteRoundedCornerShape(topLeft = corner, topRight = CornerSize(0f), bottomRight = CornerSize(0f), bottomLeft = corner) else RectangleShape
                        clip = reveal > 0f
                    }
                    .background(MaterialTheme.colorScheme.background),
            ) {
                // Estacionada fora da tela, a conversa não é lida pelo leitor de tela.
                Box(Modifier.fillMaxSize().then(if (open) Modifier else Modifier.clearAndSetSemantics {})) {
                    chat(parked, open)
                }
            }
        }
    }
}

/**
 * Leva ao painel o arraste que um filho com rolagem própria não usou: as prévias de anexo no começo ou no fim, uma
 * mensagem puxada para o lado contrário ao de responder. A rolagem do filho vem antes; o painel anda com o que sobra.
 *
 * Só a soltura que veio depois de o painel andar o assenta: a rolagem de um filho que acaba no começo, sem arraste
 * sobrando, não deve fechar a conversa.
 */
private class PanelNestedScroll(
    private val state: AnchoredDraggableState<PanelValue>,
    private val fling: TargetedFlingBehavior,
) : NestedScrollConnection {
    private var moved = false

    private val scrollScope = object : ScrollScope {
        override fun scrollBy(pixels: Float): Float = state.dispatchRawDelta(pixels)
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || available.x == 0f || state.offset.isNaN()) return Offset.Zero
        val used = state.dispatchRawDelta(available.x)
        if (used != 0f) moved = true
        return Offset(used, 0f)
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        if (!moved) return Velocity.Zero
        moved = false
        val remaining = with(fling) { scrollScope.performFling(available.x) }
        return Velocity(available.x - remaining, 0f)
    }
}

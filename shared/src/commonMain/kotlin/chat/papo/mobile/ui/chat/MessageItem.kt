package chat.papo.mobile.ui.chat

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.EmojiCatalog
import chat.papo.mobile.chat.EmojiPiece
import chat.papo.mobile.chat.EmojiText
import chat.papo.mobile.chat.Markdown
import chat.papo.mobile.chat.MarkdownBlock
import chat.papo.mobile.chat.Message
import chat.papo.mobile.chat.TextSpan
import chat.papo.mobile.chat.UnicodeEmojiCatalog
import chat.papo.mobile.chat.User
import chat.papo.mobile.chat.hidesDestination
import chat.papo.mobile.chat.previewName
import chat.papo.mobile.chat.previewPieces
import chat.papo.mobile.chat.isOnlyGifLink
import chat.papo.mobile.chat.previewsHiddenLink
import chat.papo.mobile.core.formatTime
import chat.papo.mobile.data.api.AttachmentDto
import chat.papo.mobile.data.api.EmbedDto
import chat.papo.mobile.data.api.ReactionSummaryDto
import chat.papo.mobile.resources.Res
import chat.papo.mobile.resources.chat_edited
import chat.papo.mobile.resources.chat_reply_missing
import chat.papo.mobile.resources.chat_reply_open
import chat.papo.mobile.resources.notif_system_unknown_user
import chat.papo.mobile.chat.UNKNOWN_MENTION
import chat.papo.mobile.resources.chat_reply_unloaded
import chat.papo.mobile.resources.chat_unknown_user
import chat.papo.mobile.resources.msg_pinned
import chat.papo.mobile.resources.msg_reactors_label
import chat.papo.mobile.resources.msg_reply
import chat.papo.mobile.resources.msg_spoiler
import chat.papo.mobile.resources.msg_spoiler_show
import chat.papo.mobile.resources.profile_open
import chat.papo.mobile.ui.components.AppBadge
import chat.papo.mobile.ui.components.AuthorAvatar
import chat.papo.mobile.ui.components.parseHexColor
import chat.papo.mobile.ui.components.rememberMediaPainter
import chat.papo.mobile.ui.components.rememberedPainter
import chat.papo.mobile.ui.media.VideoHost
import chat.papo.mobile.ui.theme.LocalPapoColors
import org.jetbrains.compose.resources.stringResource

/** Um pedaço do corpo da mensagem: um texto (parágrafos ou um item de lista) ou uma régua entre textos. */
sealed interface MessagePart {
    /** [hidden] são os trechos de [text] que são spoilers ainda escondidos; quem desenha cobre cada um com a barra. */
    class Text(val text: AnnotatedString, val hidden: List<SpoilerRange> = emptyList()) : MessagePart

    data object Divider : MessagePart
}

/** O trecho de [start] até [end] de um texto é o spoiler de número [id] ([chat.papo.mobile.chat.TextSpan.spoiler]), escondido. */
class SpoilerRange(val id: Int, val start: Int, val end: Int)

/** A etiqueta do trecho de spoiler escondido, a que o toque nele responde. */
private const val SPOILER_TAG = "spoiler:"

/** Corpo já montado de uma mensagem e os emojis do servidor que ele pede como imagem. */
class MessageText(val parts: List<MessagePart>, val emojiIds: Set<String>) {
    /** Tem emoji como imagem? Então o `Text` precisa do `inlineContent` de [emojiContent]. */
    val hasImages: Boolean get() = emojiIds.isNotEmpty()
}

/**
 * Medidas das listas: [step] é o recuo de cada nível e [markerWidth] a largura do marcador com o
 * espaço que vem depois dele, onde o texto do item começa. Em `sp`, porque o recuo de um parágrafo
 * só aceita uma unidade por vez.
 */
class ListMetrics(val step: TextUnit, val markerWidth: (String) -> TextUnit)

private val DefaultListMetrics = ListMetrics(step = 24.sp, markerWidth = { 24.sp })

/** Espaço sem quebra entre o marcador e o texto do item: o marcador nunca fica sozinho no fim da linha. */
private const val MARKER_GAP = "\u00A0"

/**
 * Corpo da mensagem com Markdown, menções destacadas, links clicáveis e `:nome:` dos emojis
 * do servidor como imagem. [emojiIds] liga nome a id; dentro de código, de link e de menção
 * o `:nome:` continua texto. Cada item de lista é um texto com recuo pendente, e a régua separa dois textos.
 *
 * O `@everyone` só sai em destaque, como uma menção, com [highlightEveryone]: ele vale quando o autor pode
 * usá-lo (`authorCanEveryone`). Sem isso é texto comum, como qualquer outro.
 *
 * Um link cujo texto esconde o destino (`[banco](https://outro.example)`, ver [hidesDestination]) não abre sozinho com
 * [onConfirmLink]: o toque chama a função com o destino, para quem mostra pedir a confirmação. Sem ela, e para os links
 * que mostram o próprio destino, o toque abre o link direto.
 *
 * Um spoiler (`||texto||`, ver [Markdown]) fica escondido até o toque. Escondido, o texto sai transparente e
 * [MessagePart.Text.hidden] diz onde a barra vai (quem desenha a faz, ver [SpoilerBody]); o toque nele chama [onReveal]
 * com o número do spoiler, e nada dentro dele (link, menção, emoji) responde ao toque, porque o trecho vira só texto. Os de
 * [revealed] já foram mostrados: aparecem como o resto do texto, com o fundo [spoilerTint].
 */
fun messageText(
    content: String,
    nameOf: (String) -> String?,
    accent: Color,
    codeBackground: Color,
    muted: Color,
    emojiIds: Map<String, String> = emptyMap(),
    lists: ListMetrics = DefaultListMetrics,
    highlightEveryone: Boolean = false,
    revealed: Set<Int> = emptySet(),
    spoilerTint: Color = Color.Unspecified,
    onReveal: (Int) -> Unit = {},
    onConfirmLink: ((String) -> Unit)? = null,
): MessageText {
    val used = LinkedHashSet<String>()

    fun AnnotatedString.Builder.appendEmojis(text: String) = appendEmojiText(text, emojiIds, used)

    fun AnnotatedString.Builder.appendSpan(span: TextSpan) {
        val style = spanStyle(span, accent, codeBackground, muted)
        val plain = spanText(span, nameOf)
        when {
            span.link != null -> {
                val styles = TextLinkStyles(style)
                val annotation = if (onConfirmLink != null && span.hidesDestination()) {
                    LinkAnnotation.Clickable(span.link, styles) { onConfirmLink(span.link) }
                } else {
                    LinkAnnotation.Url(span.link, styles)
                }
                withLink(annotation) { append(plain) }
            }
            span.code || span.mentionUserId != null || span.everyone -> withStyle(style) { append(plain) }
            else -> withStyle(style) { appendEmojis(plain) }
        }
    }

    // Os trechos do mesmo spoiler vão juntos: escondidos, como um texto só que o toque mostra; mostrados, com o fundo.
    fun AnnotatedString.Builder.appendSpans(spans: List<TextSpan>, hidden: MutableList<SpoilerRange>) {
        // Sem o destaque o `@everyone` volta a ser texto comum, fundido ao vizinho: o que sobra com `everyone` é menção.
        val shown = if (highlightEveryone) spans else Markdown.withoutEveryone(spans)
        var from = 0
        while (from < shown.size) {
            val spoiler = shown[from].spoiler
            var to = from + 1
            while (to < shown.size && shown[to].spoiler == spoiler) to++
            val group = shown.subList(from, to)
            when {
                spoiler == null -> group.forEach { appendSpan(it) }
                spoiler in revealed -> withStyle(SpanStyle(background = spoilerTint)) { group.forEach { appendSpan(it) } }
                else -> {
                    val start = length
                    withLink(LinkAnnotation.Clickable(SPOILER_TAG + spoiler) { onReveal(spoiler) }) {
                        withStyle(SpanStyle(color = Color.Transparent)) { group.forEach { append(spanText(it, nameOf)) } }
                    }
                    hidden += SpoilerRange(spoiler, start, length)
                }
            }
            from = to
        }
    }

    // Cada linha do item é um texto à parte: a tabulação de um parágrafo vale só para a primeira linha dele (a quebra `\n`
    // abriria outra "primeira linha"), e assim o texto selecionado e lido pelo leitor de tela também traz uma quebra entre elas.
    // As linhas de continuação já começam no recuo do texto.
    fun textPart(build: AnnotatedString.Builder.(MutableList<SpoilerRange>) -> Unit): MessagePart.Text {
        val hidden = ArrayList<SpoilerRange>()
        return MessagePart.Text(buildAnnotatedString { build(hidden) }, hidden)
    }

    fun listItem(item: MarkdownBlock.ListItem): List<MessagePart> {
        val lead = lists.step * (item.level + 0.3f)
        val rest = (lead.value + lists.markerWidth(item.marker).value).sp
        return splitLines(item.spans).mapIndexed { index, spans ->
            val indent = if (index == 0) TextIndent(lead, rest) else TextIndent(rest, rest)
            textPart { hidden ->
                withStyle(ParagraphStyle(textIndent = indent)) {
                    if (index == 0) append(item.marker + MARKER_GAP)
                    appendSpans(spans, hidden)
                }
            }
        }
    }

    val parts = Markdown.blocks(content).flatMap { block ->
        when (block) {
            // Uma linha em branco entre dois blocos precisa de algo para ocupar a altura dela.
            is MarkdownBlock.Paragraph -> listOf(textPart { hidden -> if (block.spans.isEmpty()) append(" ") else appendSpans(block.spans, hidden) })
            is MarkdownBlock.ListItem -> listItem(block)
            MarkdownBlock.Rule -> listOf(MessagePart.Divider)
        }
    }
    return MessageText(parts, used)
}

private fun spanStyle(span: TextSpan, accent: Color, codeBackground: Color, muted: Color) = SpanStyle(
    fontWeight = if (span.bold || span.mentionUserId != null || span.everyone) FontWeight.SemiBold else null,
    fontStyle = if (span.italic) FontStyle.Italic else null,
    textDecoration = when {
        span.strike -> TextDecoration.LineThrough
        span.link != null -> TextDecoration.Underline
        else -> null
    },
    fontFamily = if (span.code) FontFamily.Monospace else null,
    background = if (span.code) codeBackground else Color.Unspecified,
    color = when {
        span.link != null || span.mentionUserId != null || span.everyone -> accent
        span.quote -> muted
        else -> Color.Unspecified
    },
)

/** O que o trecho mostra: a menção vira `@nome`, o `@everyone` fica como foi escrito, e a citação ganha a barra. */
private fun spanText(span: TextSpan, nameOf: (String) -> String?): String = when {
    span.mentionUserId != null -> "@" + (nameOf(span.mentionUserId) ?: UNKNOWN_MENTION)
    span.everyone -> span.text
    span.quote -> "▎ " + span.text
    else -> span.text
}

/** As linhas de um item de lista: o `\n` separa a linha do marcador das de continuação. */
private fun splitLines(spans: List<TextSpan>): List<List<TextSpan>> {
    val lines = arrayListOf(ArrayList<TextSpan>())
    for (span in spans) {
        span.text.split('\n').forEachIndexed { index, part ->
            if (index > 0) lines += ArrayList<TextSpan>()
            if (part.isNotEmpty()) lines.last() += span.copy(text = part)
        }
    }
    return lines
}

private fun emojiContentId(emojiId: String) = "emoji:$emojiId"

/**
 * Acrescenta [text] com cada `:nome:` de [idByName] como emoji em linha (o texto alternativo continua `:nome:`, o que a
 * cópia e o leitor de tela levam) e soma o id de cada um em [used], os que o `Text` precisa de [emojiContent].
 */
private fun AnnotatedString.Builder.appendEmojiText(text: String, idByName: Map<String, String>, used: MutableSet<String>) =
    appendEmojiPieces(EmojiText.split(text, idByName), used)

/** Como [appendEmojiText], para um texto que já foi separado em [pieces]. */
private fun AnnotatedString.Builder.appendEmojiPieces(pieces: List<EmojiPiece>, used: MutableSet<String>) {
    for (piece in pieces) {
        when (piece) {
            is EmojiPiece.Plain -> append(piece.text)
            is EmojiPiece.Custom -> {
                used += piece.id
                appendInlineContent(emojiContentId(piece.id), ":${piece.name}:")
            }
        }
    }
}

/**
 * Um texto simples (frase de status, descrição de perfil) com os `:nome:` dos emojis do servidor como imagem, no tamanho
 * do texto. Nada além disso: sem Markdown, menção nem link, e o que não é emoji do servidor aparece como foi escrito
 * (os emojis Unicode já são texto). [emojiIds] liga nome a id; vazio, ou sem `:` no texto, é um `Text` comum.
 */
@Composable
fun EmojiPlainText(
    session: AccountSession,
    text: String,
    emojiIds: Map<String, String>,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    // Só um texto com `:` depende da lista de emojis do servidor, que chega aos poucos na primeira leitura.
    val relevantIds = if (':' in text) emojiIds else emptyMap()
    val built = remember(text, relevantIds) {
        val used = LinkedHashSet<String>()
        buildAnnotatedString { appendEmojiText(text, relevantIds, used) } to used
    }
    val inlineContent = if (built.second.isEmpty()) emptyMap() else emojiContent(session, built.second, EMOJI_TEXT_PX)
    Text(built.first, modifier, color = color, style = style, maxLines = maxLines, overflow = overflow, inlineContent = inlineContent)
}

/**
 * A prévia de uma linha de uma mensagem (a respondida, ver [previewPieces]): `:nome:` dos emojis do servidor como imagem
 * no tamanho do texto e parados, menções como nomes, sem Markdown nem link. [prefix] vem antes do texto e [fallback] o
 * substitui quando [content] está em branco. Sem lugar, o fim vira reticências; [maxLines] deixa mais de uma linha.
 */
@Composable
fun MessagePreviewText(
    session: AccountSession,
    content: String,
    users: Map<String, User>,
    emojiIds: Map<String, String>,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    maxLines: Int = 1,
    prefix: String = "",
    fallback: String = "",
    cut: Boolean = false,
) {
    // Só o que usa a lista de emojis ou os nomes depende deles: as listas chegam e mudam aos poucos, e cada mudança
    // não refaz as prévias que não têm `:` nem menção.
    val relevantIds = if (':' in content) emojiIds else emptyMap()
    val relevantUsers = if ("@mention(" in content) users else emptyMap()
    val unknownUser = stringResource(Res.string.notif_system_unknown_user)
    val built = remember(content, prefix, fallback, cut, relevantUsers, relevantIds, unknownUser) {
        val used = LinkedHashSet<String>()
        val pieces = previewPieces(content, relevantIds, { relevantUsers[it]?.displayName ?: unknownUser }, prefix, fallback, cut)
        buildAnnotatedString { appendEmojiPieces(pieces, used) } to used
    }
    val inlineContent = if (built.second.isEmpty()) emptyMap() else emojiContent(session, built.second, EMOJI_TEXT_PX, animate = false)
    Text(
        built.first,
        modifier,
        color = color,
        style = style,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        inlineContent = inlineContent,
    )
}

/**
 * O `inlineContent` do `Text` para os emojis de [MessageText.emojiIds]; [maxPx] limita o lado da imagem decodificada.
 * Com [animate] falso, um emoji animado aparece parado, no primeiro quadro.
 */
@Composable
fun emojiContent(session: AccountSession, ids: Set<String>, maxPx: Int, animate: Boolean = true): Map<String, InlineTextContent> =
    remember(session.accountId, ids, maxPx, animate) {
        ids.associate { id ->
            emojiContentId(id) to InlineTextContent(
                Placeholder(1.25.em, 1.25.em, PlaceholderVerticalAlign.TextCenter),
            ) { EmojiImage(session, id, Modifier.fillMaxSize(), animate = animate, maxPx = maxPx) }
        }
    }

// Lado maior da imagem decodificada de um emoji: cobre 1,25 em de texto (e uma reação) e, com a
// mensagem só de emoji, o corpo maior. Mais pixels só gastariam memória em cada animação.
private const val EMOJI_TEXT_PX = 96
private const val EMOJI_JUMBO_PX = 128

/**
 * A imagem de um emoji do servidor, do cache cifrado. Enquanto carrega fica vazia, ou
 * mostra um círculo que pulsa com [placeholder] (lido só no desenho, sem recompor). Um emoji
 * animado anima com [animate]; sem ele (as sugestões depois do `:`) mostra o primeiro quadro.
 */
@Composable
fun EmojiImage(
    session: AccountSession,
    emojiId: String,
    modifier: Modifier = Modifier,
    placeholder: State<Float>? = null,
    animate: Boolean = true,
    maxPx: Int = EMOJI_TEXT_PX,
) {
    val image by rememberMediaPainter(session, EmojiCatalog.mediaKey(emojiId), maxPx, animate) { session.emojis.imageBytes(emojiId) }
    val loaded = image
    when {
        loaded != null -> Image(loaded.rememberedPainter(), contentDescription = null, modifier = modifier)
        placeholder != null -> {
            val color = MaterialTheme.colorScheme.onSurface
            Box(modifier.drawBehind { drawCircle(color.copy(alpha = placeholder.value)) })
        }
    }
}

/**
 * Uma mensagem. [compact] é a continuação de quem acabou de falar: sem avatar
 * nem nome, só o texto alinhado. Se ela responde a outra, a prévia mostra [repliedTo]
 * quando está carregada; senão avisa que [replyMissing] (o servidor não a tem mais) ou convida a
 * procurá-la com [onOpenReply].
 *
 * Gestos: deslizar para o lado do fim da linha chama [onReply], o toque duplo chama [onDoubleTap] (o que as configurações
 * escolheram) e o toque longo, [onLongPress]. Os dois primeiros também são ações de acessibilidade, a do toque duplo com
 * [doubleTapLabel] (sem ele, não há ação: a de responder já existe). Nulos (sem permissão para o que fariam), o gesto e a
 * ação de acessibilidade correspondentes não existem.
 *
 * [canReact] e [canRemoveOwnReaction] dizem quais bolinhas de reação respondem ao toque: com [canReact] todas;
 * sem ele, só a minha, e só com [canRemoveOwnReaction] (ver [reactionToggleable]). O toque longo numa bolinha chama
 * [onShowReactors] em qualquer uma, com ou sem essas permissões: ver quem reagiu só pede ler o canal.
 *
 * [addressedToMe] marca a mensagem dirigida a quem usa a conta, que a menciona, responde a ela ou é um `@everyone`
 * de quem pode usá-lo (a própria também, como no web): fundo dourado e uma barra no começo da linha.
 * [highlightEveryone] vale quando o autor pode usar `@everyone` e põe esse trecho do texto em destaque.
 * [onOpenAuthor] abre o perfil de quem escreveu: o toque no avatar ou no nome (o toque longo continua abrindo as ações
 * da mensagem). É nulo onde não há perfil, em mensagem de webhook e de autor que o app não conhece.
 * Mensagem de webhook leva o selo "APP" ao lado do nome e o avatar do webhook, quando ele tem um.
 * [highlighted] é o destaque fixo (a mensagem que se responde ou edita) e tem o fundo no lugar do dourado, que
 * continua na barra. [focusLight] é o da mensagem que se acabou de abrir: a intensidade (0 a 1) de um cinza
 * translúcido, por cima do que ela já tem, lida só ao desenhar (ver [FocusHighlight]). Toda mensagem [pinned] leva o
 * alfinete no fim da linha, também as agrupadas, que não têm cabeçalho.
 *
 * [videos] é de onde os cartões de vídeo da mensagem sabem qual toca na própria caixa e por onde abrem a tela cheia.
 * [onOpenImage] abre no visualizador a imagem de um anexo, e [onOpenEmbedImage] a de um embed.
 *
 * [spoilers] guarda quais spoilers da mensagem o usuário já mostrou, para a lista não os esconder de novo ao rolar. A prévia de
 * um link que só aparece dentro de um spoiler escondido espera até ele ser mostrado ([Markdown.hiddenLinks]).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MessageItem(
    session: AccountSession,
    message: Message,
    author: User?,
    users: Map<String, User>,
    emojiIds: Map<String, String>,
    unicodeEmojis: UnicodeEmojiCatalog?,
    repliedTo: Message?,
    replyMissing: Boolean,
    compact: Boolean,
    pinned: Boolean,
    addressedToMe: Boolean,
    highlightEveryone: Boolean,
    highlighted: Boolean,
    focusLight: State<Float>?,
    canReact: Boolean,
    canRemoveOwnReaction: Boolean,
    onOpenReply: () -> Unit,
    onReply: (() -> Unit)?,
    onDoubleTap: (() -> Unit)?,
    doubleTapLabel: String?,
    onLongPress: () -> Unit,
    onReact: (ReactionSummaryDto) -> Unit,
    onOpenImage: (AttachmentDto) -> Unit,
    onOpenEmbedImage: (EmbedDto) -> Unit,
    onShowReactors: (ReactionSummaryDto) -> Unit,
    videos: VideoHost,
    spoilers: SpoilerReveals,
    onOpenAuthor: (() -> Unit)? = null,
) {
    val authorName = message.externalAuthor?.name?.takeIf { it.isNotBlank() }
        ?: author?.displayName
        ?: stringResource(Res.string.chat_unknown_user)
    val isWebhook = message.webhookId != null
    val openLabel = stringResource(Res.string.profile_open)
    // O toque abre o perfil; o toque longo segue como o da linha, e o duplo e a deslizada ficam com o resto dela.
    val openAuthor = if (onOpenAuthor == null) {
        Modifier
    } else {
        Modifier.combinedClickable(onClickLabel = openLabel, role = Role.Button, onClick = onOpenAuthor, onLongClick = onLongPress)
    }
    // Recortado antes do toque: a ondulação acompanha o círculo do avatar.
    val openAvatar = Modifier.clip(CircleShape).then(openAuthor)
    val replyLabel = stringResource(Res.string.msg_reply)
    val papoColors = LocalPapoColors.current
    val background = when {
        highlighted -> MaterialTheme.colorScheme.surfaceContainerHigh
        addressedToMe -> papoColors.highlight
        else -> Color.Transparent
    }

    val display = LocalMessageDisplay.current
    SwipeToReply(onReply = { onReply?.invoke() }, modifier = Modifier.fillMaxWidth(), enabled = onReply != null) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(background)
                .then(if (focusLight != null) Modifier.focusFlash(MaterialTheme.colorScheme.onSurface.copy(alpha = FOCUS_FLASH_ALPHA), focusLight) else Modifier)
                .then(if (addressedToMe) Modifier.startBar(papoColors.highlightBar, HighlightBarWidth) else Modifier)
                .combinedClickable(onClick = {}, onLongClick = onLongPress, onDoubleClick = onDoubleTap)
                .semantics {
                    customActions = listOfNotNull(
                        onReply?.let { reply -> CustomAccessibilityAction(replyLabel) { reply(); true } },
                        onDoubleTap?.let { tap -> doubleTapLabel?.let { CustomAccessibilityAction(it) { tap(); true } } },
                    )
                }
                .padding(start = 12.dp, end = 12.dp, top = if (compact) display.followTop else display.groupTop, bottom = 1.dp),
        ) {
            // Sem as fotos (preferência da conta), o texto começa na margem.
            if (display.showAvatars) {
                Box(Modifier.width(40.dp)) {
                    if (!compact) {
                        AuthorAvatar(session, author, message.webhookId, message.externalAuthor?.avatarUrl, authorName, openAvatar, size = 40.dp)
                    }
                }
                Spacer(Modifier.width(10.dp))
            }
            Column(Modifier.weight(1f)) {
                if (message.replyTo != null) {
                    ReplyPreview(session, repliedTo, replyMissing, repliedTo?.authorId?.let { users[it] }, users, emojiIds, onOpenReply, onLongPress)
                }
                if (!compact) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            authorName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = parseHexColor(author?.roleColor) ?: MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false).then(openAuthor),
                        )
                        // O selo e a hora têm tamanho fixo: só o nome encolhe quando falta lugar.
                        if (isWebhook) {
                            Spacer(Modifier.width(6.dp))
                            AppBadge()
                        }
                        if (display.showTimestamps) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                message.createdAt?.formatTime().orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                val revealedText = spoilers.textOf(message.id, message.content)
                // Uma mensagem que é só o endereço de um GIF mostra só o GIF.
                val onlyGif = remember(message.content, message.embeds) { isOnlyGifLink(message.content, message.embeds) }
                if (message.content.isNotEmpty() && !onlyGif) {
                    MessageBodyText(
                        session, message.content, users, emojiIds, unicodeEmojis, highlightEveryone,
                        revealed = revealedText, onReveal = { spoilers.revealText(message.id, message.content, it) },
                    )
                }
                if (message.edited) {
                    Text(
                        stringResource(Res.string.chat_edited),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                message.attachments.forEach { attachment ->
                    Spacer(Modifier.height(6.dp))
                    MessageAttachment(session, message, attachment, onOpenImage, videos, spoilers)
                }
                val links = remember(message.content, revealedText, message.embeds.isEmpty()) {
                    if (message.embeds.isEmpty()) {
                        emptySet<String>() to emptyList()
                    } else {
                        Markdown.hiddenLinks(message.content, revealedText) to Markdown.linksIn(message.content, revealedText)
                    }
                }
                message.embeds.filterNot { it.previewsHiddenLink(links.first, links.second) }.forEach { embed ->
                    Spacer(Modifier.height(6.dp))
                    EmbedCard(session, message.id, embed, users, emojiIds, unicodeEmojis, videos, onOpenEmbedImage)
                }
                if (message.reactions.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    ReactionRow(session, message, canReact, canRemoveOwnReaction, onReact, onShowReactors)
                }
            }
            if (pinned) {
                Spacer(Modifier.width(8.dp))
                // Alinhado à primeira linha: a do nome (20 dp) nas mensagens com cabeçalho, a do texto (24 dp) nas agrupadas.
                Icon(
                    Icons.Filled.PushPin,
                    contentDescription = stringResource(Res.string.msg_pinned),
                    modifier = Modifier.padding(top = if (compact) 5.dp else 3.dp).size(14.dp),
                    tint = papoColors.accent,
                )
            }
        }
    }
}

/** Largura da barra de destaque no começo da linha. */
private val HighlightBarWidth = 3.dp

/**
 * Quanto da cor do texto do tema entra no fundo da mensagem em destaque: um cinza discreto, escuro no tema claro e claro no
 * escuro, que marca a mensagem sem tapar o texto.
 */
private const val FOCUS_FLASH_ALPHA = 0.14f

/** O fundo de [color] com a intensidade de [light] (0 a 1), lida só no desenho: acender e apagar não recompõem a linha. */
private fun Modifier.focusFlash(color: Color, light: State<Float>): Modifier = drawBehind {
    val intensity = light.value
    if (intensity > 0f) drawRect(color, alpha = intensity)
}

/** Uma barra de [width] no começo da linha, na altura toda: à esquerda, ou à direita em idiomas da direita para a esquerda. */
internal fun Modifier.startBar(color: Color, width: Dp): Modifier = drawBehind {
    val barWidth = width.toPx()
    val x = if (layoutDirection == LayoutDirection.Rtl) size.width - barWidth else 0f
    drawRect(color, Offset(x, 0f), Size(barWidth, size.height))
}

/**
 * Corpo de texto de uma mensagem: Markdown, listas, menções, links e `:nome:` dos emojis do
 * servidor como imagem. Mensagem só de emoji aparece maior. [highlightEveryone]: ver [messageText].
 *
 * Os spoilers escondidos ([revealed] são os já mostrados, e [onReveal] recebe o número do que o toque mostrou) levam uma barra
 * por cima do texto, que fica transparente. Sem [revealed], quem guarda o que foi mostrado é esta composição, e só enquanto
 * ela dura (a folha de seleção, o embed, a mensagem que ainda sai).
 */
@Composable
fun MessageBodyText(
    session: AccountSession,
    content: String,
    users: Map<String, User>,
    emojiIds: Map<String, String>,
    unicodeEmojis: UnicodeEmojiCatalog?,
    highlightEveryone: Boolean = false,
    revealed: Set<Int>? = null,
    onReveal: (Int) -> Unit = {},
) {
    val accent = MaterialTheme.colorScheme.primary
    val codeBackground = MaterialTheme.colorScheme.surfaceContainerHighest
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val onSurface = MaterialTheme.colorScheme.onSurface
    val spoilerTint = onSurface.copy(alpha = SPOILER_TINT_ALPHA)
    val spoilerBar = onSurface.copy(alpha = SPOILER_BAR_ALPHA)
    val scale = LocalMessageDisplay.current.textScale
    val base = MaterialTheme.typography.bodyLarge
    val style = if (scale == 1f) base else base.copy(fontSize = base.fontSize * scale, lineHeight = base.lineHeight * scale)
    val lists = rememberListMetrics(style)
    // Só mensagem com `:` depende da lista de emojis do servidor: as outras não refazem
    // o Markdown cada vez que a lista muda (ela chega aos poucos na primeira leitura).
    val relevantIds = if (':' in content) emojiIds else emptyMap()
    // O link que o texto esconde só abre depois de o usuário ver o destino.
    var pendingLink by remember { mutableStateOf<String?>(null) }
    // Quem o app não conhece aparece como `@usuário` no idioma da interface.
    val unknownUser = stringResource(Res.string.notif_system_unknown_user)
    val own = remember { mutableStateOf(emptySet<Int>()) }
    val shown = revealed ?: own.value
    // O texto montado guarda a função do toque; ela acompanha a composição sem refazê-lo.
    val revealOwn: (Int) -> Unit = { own.value += it }
    val reveal by rememberUpdatedState(if (revealed != null) onReveal else revealOwn)
    val text = remember(content, users, accent, codeBackground, muted, relevantIds, lists, highlightEveryone, unknownUser, shown, spoilerTint) {
        messageText(
            content, { users[it]?.displayName ?: unknownUser }, accent, codeBackground, muted, relevantIds, lists, highlightEveryone,
            revealed = shown, spoilerTint = spoilerTint, onReveal = { reveal(it) }, onConfirmLink = { pendingLink = it },
        )
    }
    pendingLink?.let { LinkConfirmDialog(it, onDismiss = { pendingLink = null }) }
    // Mensagem só de emoji aparece maior; as imagens acompanham o corpo do texto (em `em`).
    val jumbo = remember(content, relevantIds, unicodeEmojis) {
        EmojiText.isEmojiOnly(content, relevantIds, unicodeEmojis)
    }
    val bodyStyle = if (jumbo) style.copy(fontSize = 34.sp * scale, lineHeight = 44.sp * scale) else style
    val inlineContent = if (text.hasImages) emojiContent(session, text.emojiIds, if (jumbo) EMOJI_JUMBO_PX else EMOJI_TEXT_PX) else emptyMap()
    val single = text.parts.singleOrNull()
    if (single is MessagePart.Text) {
        SpoilerBody(single, bodyStyle, inlineContent, spoilerBar) { reveal(it) }
        return
    }
    Column {
        for (part in text.parts) {
            when (part) {
                is MessagePart.Text -> SpoilerBody(part, bodyStyle, inlineContent, spoilerBar) { reveal(it) }
                MessagePart.Divider -> HorizontalDivider(Modifier.padding(vertical = 6.dp))
            }
        }
    }
}

/** Opacidade, na cor do texto do tema, da barra que cobre um spoiler escondido: um cinza que se destaca do fundo nos dois temas. */
private const val SPOILER_BAR_ALPHA = 0.22f

/** Opacidade do fundo de um spoiler já mostrado, na cor do texto do tema: mais leve que a barra, só para marcar o trecho. */
private const val SPOILER_TINT_ALPHA = 0.10f

private val SPOILER_CORNER = 5.dp

/** Quanto a barra de uma linha fica menor que a linha em cima e embaixo, para as barras de linhas seguidas não se encostarem. */
private val SPOILER_INSET = 1.dp

/**
 * O texto de uma parte do corpo. Os spoilers escondidos de [part] levam uma barra arredondada de [barColor] por trás do texto,
 * que é transparente (a barra é o que se vê, o texto não aparece em lugar nenhum), uma por linha que o spoiler ocupa.
 * Para o leitor de tela o spoiler vira a palavra "spoiler" e um toque que o mostra, em vez do texto, e [onReveal] mostra
 * todos os da parte. Na folha de seleção ([SelectTextSheet]) a parte fica fora da seleção enquanto tem spoiler escondido: o
 * texto dele só está transparente, e selecionar e copiar o levaria junto. O toque na barra continua a mostrá-lo.
 */
@Composable
private fun SpoilerBody(part: MessagePart.Text, style: TextStyle, inlineContent: Map<String, InlineTextContent>, barColor: Color, onReveal: (Int) -> Unit) {
    if (part.hidden.isEmpty()) {
        Text(part.text, style = style, inlineContent = inlineContent)
        return
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val word = stringResource(Res.string.msg_spoiler)
    val showLabel = stringResource(Res.string.msg_spoiler_show)
    val spoken = remember(part, word) { spokenText(part.text.text, part.hidden, word) }
    DisableSelection {
        Text(
            part.text,
            modifier = Modifier
                .drawBehind { layout?.let { drawSpoilerBars(it, part.hidden, barColor, SPOILER_CORNER.toPx(), SPOILER_INSET.toPx()) } }
                .semantics {
                    contentDescription = spoken
                    onClick(showLabel) {
                        part.hidden.forEach { onReveal(it.id) }
                        true
                    }
                },
            style = style,
            inlineContent = inlineContent,
            onTextLayout = { layout = it },
        )
    }
}

/** O texto de uma parte como o leitor de tela o lê: cada trecho de [hidden] trocado por [word]. */
internal fun spokenText(text: String, hidden: List<SpoilerRange>, word: String): String {
    val out = StringBuilder(text.length)
    var from = 0
    for (range in hidden.sortedBy { it.start }) {
        val start = range.start.coerceIn(from, text.length)
        out.append(text, from, start).append(word)
        from = range.end.coerceIn(start, text.length)
    }
    return out.append(text, from, text.length).toString()
}

/**
 * Desenha a barra de cada spoiler de [hidden], uma por linha que ele ocupa: da primeira à última letra da linha que é dele,
 * com [corner] de raio e [inset] de folga em cima e embaixo. Um trecho sem largura (uma quebra de linha no fim da linha) não
 * ganha barra.
 */
private fun DrawScope.drawSpoilerBars(layout: TextLayoutResult, hidden: List<SpoilerRange>, color: Color, corner: Float, inset: Float) {
    val length = layout.layoutInput.text.length
    for (range in hidden) {
        val start = range.start.coerceIn(0, length)
        val end = range.end.coerceIn(0, length)
        if (end <= start) continue
        for (line in layout.getLineForOffset(start)..layout.getLineForOffset(end - 1)) {
            val from = maxOf(start, layout.getLineStart(line))
            val to = minOf(end, layout.getLineEnd(line, visibleEnd = true))
            if (to <= from) continue
            val first = layout.getBoundingBox(from)
            val last = layout.getBoundingBox(to - 1)
            val left = minOf(first.left, last.left)
            val right = maxOf(first.right, last.right)
            if (right - left < 1f) continue
            val top = layout.getLineTop(line) + inset
            drawRoundRect(
                color,
                topLeft = Offset(left, top),
                size = Size(right - left, layout.getLineBottom(line) - inset - top),
                cornerRadius = CornerRadius(corner),
            )
        }
    }
}

/**
 * As medidas das listas para o [style] do corpo. A largura de um marcador vem do texto medido
 * (número, bolinha e caixa de tarefa não têm a mesma largura), na primeira vez que uma lista
 * pede, e o recuo das linhas seguintes do item fica alinhado ao texto dele.
 */
@Composable
private fun rememberListMetrics(style: TextStyle): ListMetrics {
    val resolver = LocalFontFamilyResolver.current
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    return remember(resolver, density, direction, style) {
        val measurer by lazy(LazyThreadSafetyMode.NONE) { TextMeasurer(resolver, density, direction) }
        val widths = HashMap<String, TextUnit>()
        ListMetrics(
            // O recuo acompanha o corpo do texto; a conta com `Unspecified` falharia, então há um tamanho de reserva.
            step = (if (style.fontSize.isSpecified) style.fontSize else 16.sp) * 1.4f,
            markerWidth = { marker ->
                widths.getOrPut(marker) {
                    val measured = measurer.measure(marker + MARKER_GAP, style, softWrap = false, maxLines = 1)
                    with(density) { measured.size.width.toSp() }
                }
            },
        )
    }
}

/**
 * Prévia da mensagem respondida, em três estados: carregada (o conteúdo, e tocar vai até ela), ainda
 * não carregada (convida a procurá-la; tocar procura) e sabidamente apagada ([missing]; sem toque).
 * O toque longo continua abrindo as ações da mensagem, como no resto da linha.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReplyPreview(
    session: AccountSession,
    replied: Message?,
    missing: Boolean,
    author: User?,
    users: Map<String, User>,
    emojiIds: Map<String, String>,
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
) {
    val gone = replied == null && missing
    // Ainda não carregada: o texto tem cor de ação, porque tocar nele procura a mensagem.
    val unloaded = replied == null && !missing
    val color = if (unloaded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    val openLabel = stringResource(Res.string.chat_reply_open)
    Row(
        Modifier
            .padding(bottom = 2.dp)
            .clip(RoundedCornerShape(6.dp))
            .then(
                if (gone) {
                    Modifier
                } else {
                    Modifier.combinedClickable(onClickLabel = openLabel, role = Role.Button, onClick = onOpen, onLongClick = onLongPress)
                },
            )
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.AutoMirrored.Filled.Reply,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(4.dp))
        val style = MaterialTheme.typography.labelMedium
        if (replied != null) {
            val name = replied.externalAuthor?.name ?: author?.displayName ?: stringResource(Res.string.chat_unknown_user)
            MessagePreviewText(
                session, replied.content, users, emojiIds,
                style = style,
                color = color,
                prefix = "$name: ",
                fallback = replied.attachments.firstOrNull()?.previewName().orEmpty(),
            )
        } else {
            Text(
                stringResource(if (gone) Res.string.chat_reply_missing else Res.string.chat_reply_unloaded),
                style = style,
                color = color,
                fontStyle = if (gone) FontStyle.Italic else null,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun ReactionRow(
    session: AccountSession,
    message: Message,
    canReact: Boolean,
    canRemoveOwnReaction: Boolean,
    onReact: (ReactionSummaryDto) -> Unit,
    onShowReactors: (ReactionSummaryDto) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val showReactorsLabel = stringResource(Res.string.msg_reactors_label)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        message.reactions.forEach { reaction ->
            val mine = message.reactedWith(reaction)
            // Sem toque a bolinha continua mostrando a contagem; só deixa de somar ou tirar a reação.
            val toggleable = reactionToggleable(canReact, canRemoveOwnReaction, mine)
            val scheme = MaterialTheme.colorScheme
            Row(
                Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (mine) scheme.primaryContainer else scheme.surfaceContainerHigh)
                    .border(1.dp, if (mine) scheme.primary else Color.Transparent, RoundedCornerShape(14.dp))
                    .combinedClickable(
                        onClick = { if (toggleable) onReact(reaction) },
                        onLongClickLabel = showReactorsLabel,
                        onLongClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onShowReactors(reaction)
                        },
                    )
                    .padding(horizontal = 9.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReactionGlyph(session, reaction.emojiId, reaction.unicode)
                Spacer(Modifier.width(5.dp))
                Text(
                    reaction.count.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (mine) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Emoji unicode como texto, ou a imagem de um emoji próprio do servidor. */
@Composable
fun ReactionGlyph(session: AccountSession, emojiId: String?, unicode: String?) {
    if (emojiId == null) {
        Text(unicode.orEmpty(), style = MaterialTheme.typography.bodyLarge)
        return
    }
    Box(Modifier.size(20.dp)) { EmojiImage(session, emojiId, Modifier.fillMaxSize()) }
}

package chat.papo.mobile.platform

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import chat.papo.mobile.AppGraph
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.DoubleTapAction
import chat.papo.mobile.chat.doubleTapEmoji
import chat.papo.mobile.chat.EVERYONE_NAME
import chat.papo.mobile.chat.EmojiCompletion
import chat.papo.mobile.chat.EmojiPiece
import chat.papo.mobile.chat.EmojiSuggestion
import chat.papo.mobile.chat.LastRead
import chat.papo.mobile.chat.MarkdownFormat
import chat.papo.mobile.chat.Message
import chat.papo.mobile.chat.ReactorList
import chat.papo.mobile.chat.ReactorsState
import chat.papo.mobile.chat.User
import chat.papo.mobile.chat.authorCanEveryone
import chat.papo.mobile.chat.authorsByRecency
import chat.papo.mobile.chat.completeMention
import chat.papo.mobile.chat.emojiSuggestions
import chat.papo.mobile.chat.isFormatted
import chat.papo.mobile.chat.isHighlightedFor
import chat.papo.mobile.chat.mentionQueryAt
import chat.papo.mobile.chat.newArrivals
import chat.papo.mobile.chat.offersEveryone
import chat.papo.mobile.chat.previewName
import chat.papo.mobile.chat.previewPieces
import chat.papo.mobile.chat.suggestMentions
import chat.papo.mobile.chat.toggleFormat
import chat.papo.mobile.core.dayKey
import chat.papo.mobile.core.formatDate
import chat.papo.mobile.data.api.DisplayConfig
import chat.papo.mobile.ui.chat.ChatViewModel
import chat.papo.mobile.ui.chat.copyableText
import chat.papo.mobile.ui.chat.messageDisplayOf
import chat.papo.mobile.ui.components.showsOffline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

/** O texto do compositor depois de uma ação, com a seleção que fica (índices em UTF-16, os mesmos do `NSString`). */
class ComposerEdit(val text: String, val selectionStart: Int, val selectionEnd: Int)

/** O que o compositor sugere no cursor: as pessoas do `@`, o `@everyone` e os emojis do `:`. */
class ComposerSuggestions(val users: List<User>, val everyone: Boolean, val emojis: List<EmojiSuggestion>) {
    val isEmpty: Boolean get() = users.isEmpty() && !everyone && emojis.isEmpty()
}

/** Um separador de dia entre duas mensagens: hoje, ontem ou a data. */
class DayBreak(val today: Boolean, val yesterday: Boolean, val date: String)

/**
 * O que a barra de uma conversa mostra: o nome (o do canal, ou o da outra pessoa numa conversa direta), o status dela
 * ([status], só na conversa direta) e a descrição do canal ([topic], nula se vazia). [dmUserId] é a outra pessoa de uma conversa
 * direta, cujo perfil o título abre.
 */
data class ConversationHeader(val title: String, val dmUserId: String?, val status: String?, val topic: String?)

/**
 * As regras do compositor e da lista do Android (`ChatScreen`), para o Swift: o SwiftUI só desenha, e menção, emoji,
 * formatação e separadores de dia saem das mesmas funções comuns.
 */
object ChatAssist {
    /** O rascunho com a seleção que o campo do iOS informa. */
    fun setDraft(viewModel: ChatViewModel, text: String, selectionStart: Int, selectionEnd: Int) {
        val current = viewModel.draft
        val start = selectionStart.coerceIn(0, text.length)
        val end = selectionEnd.coerceIn(start, text.length)
        if (current.text == text && current.selection == TextRange(start, end)) return
        viewModel.onDraftChange(TextFieldValue(text, TextRange(start, end)))
    }

    fun selectionStart(viewModel: ChatViewModel): Int = viewModel.draft.selection.min

    fun selectionEnd(viewModel: ChatViewModel): Int = viewModel.draft.selection.max

    /** As sugestões no cursor (só com a seleção recolhida), na ordem do Android. */
    fun suggestions(
        session: AccountSession,
        viewModel: ChatViewModel,
        messages: List<Message>,
        everyoneAllowed: Boolean,
    ): ComposerSuggestions {
        val draft = viewModel.draft
        if (!draft.selection.collapsed) return ComposerSuggestions(emptyList(), false, emptyList())
        val cursor = draft.selection.start
        val text = draft.text
        val mention = mentionQueryAt(text, cursor)
        if (mention != null) {
            val participants = session.chat.dms.value.firstOrNull { it.id == viewModel.channelId }
                ?.let { setOf(session.userId, it.userId) }
            val users = suggestMentions(
                mention.text,
                session.chat.users.value.values,
                session.userId,
                authorsByRecency(messages),
                session.chat.presence.value,
                participants,
            ).take(MAX_MENTIONS)
            return ComposerSuggestions(users, offersEveryone(mention.text, everyoneAllowed), emptyList())
        }
        val emoji = EmojiCompletion.queryBefore(text, cursor)
            ?: return ComposerSuggestions(emptyList(), false, emptyList())
        return ComposerSuggestions(emptyList(), false, emojiSuggestions(emoji.text, IosEmojiCatalog.loaded, session.emojis.state.value))
    }

    /** Completa a menção no cursor com [user] (o `@everyone` quando é null) e a registra para o envio. */
    fun pickMention(viewModel: ChatViewModel, user: User?): ComposerEdit? {
        val draft = viewModel.draft
        val cursor = draft.selection.start
        val mention = mentionQueryAt(draft.text, cursor) ?: return null
        val edit = completeMention(draft.text, mention, cursor, user?.username ?: EVERYONE_NAME)
        // O `@everyone` é texto comum: o servidor o lê literal.
        if (user != null) viewModel.pickMention(user.username, user.id)
        return apply(viewModel, edit.text, edit.cursor, edit.cursor)
    }

    /** Troca o `:nome` digitado pela sugestão escolhida. */
    fun pickEmoji(viewModel: ChatViewModel, suggestion: EmojiSuggestion): ComposerEdit? {
        val draft = viewModel.draft
        val cursor = draft.selection.start
        val query = EmojiCompletion.queryBefore(draft.text, cursor) ?: return null
        val edit = EmojiCompletion.replace(draft.text, cursor, query, suggestion.insert)
        return apply(viewModel, edit.text, edit.cursor, edit.cursor)
    }

    /** Põe [text] (um emoji, um `:nome:`) no cursor, no lugar do que estiver selecionado. */
    fun insert(viewModel: ChatViewModel, text: String): ComposerEdit {
        val draft = viewModel.draft
        val start = draft.selection.min
        val out = draft.text.substring(0, start) + text + draft.text.substring(draft.selection.max)
        return apply(viewModel, out, start + text.length, start + text.length)
    }

    /**
     * Ao digitar o segundo `:` de um `:atalho:` do catálogo, troca o atalho pelo emoji (nome de emoji do servidor fica
     * texto), como o campo do Android. Null quando não há o que trocar.
     */
    fun closeShortcode(session: AccountSession, viewModel: ChatViewModel, previous: String): ComposerEdit? {
        val draft = viewModel.draft
        val edit = EmojiCompletion.closeTypedShortcode(
            previous,
            draft.text,
            draft.selection.start,
            draft.selection.end,
            composing = false,
            catalog = IosEmojiCatalog.loaded,
            serverNames = session.emojis.state.value.idByName.keys,
        ) ?: return null
        return apply(viewModel, edit.text, edit.cursor, edit.cursor)
    }

    fun formats(): List<MarkdownFormat> = MarkdownFormat.entries

    fun isFormatted(viewModel: ChatViewModel, format: MarkdownFormat): Boolean {
        val draft = viewModel.draft
        return isFormatted(format, draft.text, draft.selection.min, draft.selection.max)
    }

    /** Liga ou desliga [format] no trecho selecionado. */
    fun toggle(viewModel: ChatViewModel, format: MarkdownFormat): ComposerEdit? {
        val draft = viewModel.draft
        val edit = toggleFormat(format, draft.text, draft.selection.min, draft.selection.max) ?: return null
        return apply(viewModel, edit.text, edit.selectionStart, edit.selectionEnd)
    }

    private fun apply(viewModel: ChatViewModel, text: String, start: Int, end: Int): ComposerEdit {
        viewModel.onDraftChange(TextFieldValue(text, TextRange(start, end)))
        return ComposerEdit(text, start, end)
    }

    /** Quem está digitando na conversa agora, sem a própria pessoa. */
    fun typing(session: AccountSession, channelId: String): Flow<List<User>> =
        combine(session.chat.typing, session.chat.users) { typing, users ->
            typing[channelId].orEmpty().filter { it != session.userId }.mapNotNull { users[it] }.sortedBy { it.displayName }
        }.distinctUntilChanged()

    /** O separador de dia antes de [newer], quando [older] é de outro dia (ou não há [older]). */
    fun dayBreak(older: Message?, newer: Message): DayBreak? {
        val at = newer.createdAt ?: return null
        val before = older?.createdAt
        if (before != null && before.dayKey() == at.dayKey()) return null
        val now = Clock.System.now()
        val key = at.dayKey()
        return DayBreak(today = key == now.dayKey(), yesterday = key == (now - 1.days).dayKey(), date = at.formatDate())
    }

    /** O usuário está conectado (presença diferente de offline). */
    fun online(session: AccountSession, userId: String): Boolean = session.chat.presence.value[userId]?.online == true

    /** O status que o usuário escolheu (online, away, busy, offline), ou null. */
    fun status(session: AccountSession, userId: String): String? = session.chat.presence.value[userId]?.status

    /** Guarda a conversa aberta como a última da conta (banco cifrado da conta), para reabrir nela. */
    fun rememberOpen(session: AccountSession, channelId: String) = session.lastConversation.save(channelId)

    /**
     * A última conversa aberta na conta, quando a conta ainda a conhece (canal visível ou conversa direta); espera a leitura
     * do banco.
     */
    @Throws(kotlinx.coroutines.CancellationException::class)
    suspend fun lastConversation(session: AccountSession): String? {
        val known = session.lastConversation.state.first { it is LastRead.Known } as LastRead.Known
        val id = known.id ?: return null
        return id.takeIf { session.chat.channels.value.any { it.id == id } || session.chat.dms.value.any { it.id == id } }
    }

    /** A conversa é uma conversa direta (sem ajustes de canal nem lista de membros). */
    fun isDm(session: AccountSession, channelId: String): Boolean = session.chat.dms.value.any { it.id == channelId }

    /** As mensagens fixadas da conversa conhecidas agora (ids). */
    fun isPinned(session: AccountSession, message: Message): Boolean =
        session.chat.pinned.value[message.channelId]?.contains(message.id) == true

    /**
     * O toque duplo numa mensagem, pela escolha da pessoa em Ajustes (como no Android): reagir já acontece aqui, com o
     * emoji da conta, do app ou o padrão; responder e copiar a tela faz pelo que volta.
     */
    fun doubleTap(graph: AppGraph, session: AccountSession, viewModel: ChatViewModel, message: Message): DoubleTapAction {
        val choice = graph.doubleTap.choice.value
        val access = viewModel.access.value
        return when (choice.action) {
            DoubleTapAction.React -> {
                if (!access.react) return DoubleTapAction.Off
                val emoji = doubleTapEmoji(session.doubleTapEmoji.emoji.value, choice.emoji, session.emojis.state.value)
                viewModel.quickReact(message, emoji)
                DoubleTapAction.React
            }
            DoubleTapAction.Reply -> if (access.send) DoubleTapAction.Reply else DoubleTapAction.Off
            else -> choice.action
        }
    }

    /** O texto que "Copiar texto" leva à área de transferência: como o autor o escreveu, com `@nome` no lugar da menção do servidor. */
    fun copyable(content: String, users: Map<String, User>): String = copyableText(content, users)

    /**
     * A [message] destaca para quem usa a conta: menciona essa pessoa, responde a ela ou é um `@everyone` de quem pode usá-lo.
     * [replied] é a mensagem respondida, se já está carregada.
     */
    fun highlighted(session: AccountSession, message: Message, replied: Message?): Boolean =
        isHighlightedFor(session.userId, message, replied, canEveryone(session, message))

    /** O `@everyone` da [message] vale (o autor pode usá-lo): só então ele sai em destaque no texto. */
    fun canEveryone(session: AccountSession, message: Message): Boolean =
        authorCanEveryone(session.chat.access.value, message.authorId, message.webhookId)

    /**
     * Quantas mensagens de outras pessoas chegaram depois de [previousNewestId]. [messages] vem da mais nova para a mais
     * antiga, como o ViewModel as entrega.
     */
    fun arrivalsSince(session: AccountSession, previousNewestId: String?, messages: List<Message>): Int =
        newArrivals(previousNewestId, messages, session.userId)

    /** A barra da conversa [channelId], que se refaz quando o canal, a pessoa, a presença ou a descrição mudam. */
    fun header(session: AccountSession, channelId: String): Flow<ConversationHeader> =
        combine(session.chat.channels, session.chat.dms, session.chat.users, session.chat.presence) { channels, dms, users, presence ->
            val peer = dms.firstOrNull { it.id == channelId }?.let { users[it.userId] }
            val channel = channels.firstOrNull { it.id == channelId }
            ConversationHeader(
                title = channel?.name ?: peer?.displayName.orEmpty(),
                dmUserId = peer?.id,
                status = peer?.let { presence[it.id]?.status },
                topic = channel?.topic?.takeIf { it.isNotBlank() },
            )
        }.distinctUntilChanged()

    /** A conversa mostra um trecho antigo, que não chega às mensagens mais novas (aberta a partir de uma busca). */
    fun detached(session: AccountSession, channelId: String): Flow<Boolean> =
        session.chat.detached.map { channelId in it }.distinctUntilChanged()

    /** O tempo real está fora do ar há mais de [OFFLINE_GRACE_SECONDS]: abrir o app ou uma reconexão rápida não contam. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun offline(session: AccountSession): Flow<Boolean> =
        session.chat.connection.map { showsOffline(it) }.distinctUntilChanged().transformLatest { off ->
            if (off) {
                delay(OFFLINE_GRACE_SECONDS.seconds)
                emit(true)
            } else {
                emit(false)
            }
        }

    private const val MAX_MENTIONS = 8
    private const val OFFLINE_GRACE_SECONDS = 2
}

/** Os valores de [chat.papo.mobile.ui.chat.MessageDisplay] sem as unidades do Compose: pontos, para o SwiftUI. */
class MessageDisplayValues(
    val textScale: Float,
    val groupTop: Float,
    val followTop: Float,
    val showTimestamps: Boolean,
    val showAvatars: Boolean,
)

/** As preferências de exibição que o servidor guarda da conta, pela mesma regra do Android. */
object IosMessageDisplay {
    fun of(config: DisplayConfig): MessageDisplayValues {
        val display = messageDisplayOf(config)
        return MessageDisplayValues(display.textScale, display.groupTop.value, display.followTop.value, display.showTimestamps, display.showAvatars)
    }
}

/**
 * A prévia de uma linha de uma mensagem (a respondida, a fixada, a de uma busca ou da caixa de entrada), pela mesma função do
 * Android ([previewPieces]): spoilers viram a máscara, menções viram `@nome`, e o que o servidor tem de emoji vem como peça à
 * parte, para a tela desenhar a imagem.
 */
object IosPreview {
    /**
     * As peças da prévia de [content]. [prefix] vem antes, como está ("Fulano: "); [fallback] a substitui quando [content] está
     * em branco (o nome do arquivo de uma mensagem só com anexo). [unknownUser] é o nome de quem o app não conhece.
     */
    fun pieces(
        content: String,
        idByName: Map<String, String>,
        users: Map<String, User>,
        unknownUser: String,
        prefix: String,
        fallback: String,
    ): List<EmojiPiece> = previewPieces(content, idByName, { users[it]?.displayName ?: unknownUser }, prefix, fallback)

    /** O que fica no lugar do texto de uma mensagem sem texto: o nome do primeiro anexo (a máscara, se ele é spoiler). */
    fun fallback(message: Message): String = message.attachments.firstOrNull()?.previewName().orEmpty()
}

/** Os spoilers que a pessoa já mostrou nesta conversa, guardados no ViewModel para a lista rolar sem escondê-los de novo. */
object IosSpoilers {
    fun text(viewModel: ChatViewModel, messageId: String, content: String): Set<Int> = viewModel.spoilers.textOf(messageId, content)

    fun revealText(viewModel: ChatViewModel, messageId: String, content: String, spoiler: Int) =
        viewModel.spoilers.revealText(messageId, content, spoiler)

    fun files(viewModel: ChatViewModel, messageId: String): Set<String> = viewModel.spoilers.filesOf(messageId)

    fun revealFile(viewModel: ChatViewModel, messageId: String, attachmentId: String) =
        viewModel.spoilers.revealFile(messageId, attachmentId)
}

/** A lista de quem reagiu a uma mensagem, com o seu escopo; a tela a fecha ao sair (regra 7). */
class ReactorsHandle(session: AccountSession, message: Message) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val list = ReactorList(session.api, message.channelId, message.id, scope)

    val state: StateFlow<ReactorsState> get() = list.state

    fun reveal(emojiId: String?, unicode: String?) = list.reveal(emojiId, unicode)

    fun loadMore() = list.loadMore()

    fun close() = scope.cancel()
}

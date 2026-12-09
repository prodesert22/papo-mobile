package chat.papo.mobile.platform

import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.chat.EmojiCompletion
import chat.papo.mobile.chat.EmojiMarks
import chat.papo.mobile.chat.EmojiPickerModel
import chat.papo.mobile.chat.EmojiRef
import chat.papo.mobile.chat.EmojiSuggestion
import chat.papo.mobile.chat.PickerCell
import chat.papo.mobile.chat.ServerEmoji
import chat.papo.mobile.chat.ServerEmojis
import chat.papo.mobile.chat.UnicodeEmojiCatalog
import chat.papo.mobile.chat.UnicodeEmojis
import chat.papo.mobile.chat.emojiSuggestions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** O que o seletor muda na conta: os recentes, os favoritos e os ocultos (guardados no banco cifrado dela) e a lista do servidor. */
internal interface EmojiPickerActions {
    /** Há conta onde guardar favoritos e ocultos: sem ela as células não têm o menu de segurar. */
    val canMark: Boolean

    fun used(ref: EmojiRef)

    fun setFavorite(ref: EmojiRef, on: Boolean)

    fun setHidden(ref: EmojiRef, on: Boolean)

    fun reloadServer()
}

private object NoAccountActions : EmojiPickerActions {
    override val canMark = false

    override fun used(ref: EmojiRef) = Unit

    override fun setFavorite(ref: EmojiRef, on: Boolean) = Unit

    override fun setHidden(ref: EmojiRef, on: Boolean) = Unit

    override fun reloadServer() = Unit
}

private class SessionActions(private val session: AccountSession) : EmojiPickerActions {
    override val canMark = true

    override fun used(ref: EmojiRef) = session.recentEmojis.used(ref)

    override fun setFavorite(ref: EmojiRef, on: Boolean) = session.emojiMarks.setFavorite(ref, on)

    override fun setHidden(ref: EmojiRef, on: Boolean) = session.emojiMarks.setHidden(ref, on)

    override fun reloadServer() = session.emojis.start(force = true)
}

/**
 * O conteúdo do seletor de emoji, o mesmo do Android (`EmojiPickerContent`): [EmojiPickerModel.cells] sobre a lista do servidor,
 * os recentes, os favoritos e os ocultos da conta, refeito fora da thread da tela a cada mudança de uma delas ou da busca. Tem
 * o próprio escopo, que [close] cancela: a tela é a dona e fecha ao sair (regra 7).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EmojiPickerSource internal constructor(
    private val scope: CoroutineScope,
    worker: CoroutineDispatcher,
    server: StateFlow<ServerEmojis>,
    recents: StateFlow<List<EmojiRef>>,
    marks: StateFlow<EmojiMarks>,
    catalog: suspend () -> UnicodeEmojiCatalog,
    private val actions: EmojiPickerActions,
) {
    private val query = MutableStateFlow("")
    private val _cells = MutableStateFlow<List<PickerCell>?>(null)

    /** As células na ordem da grade, ou null enquanto o catálogo ainda não chegou. */
    val cells: StateFlow<List<PickerCell>?> = _cells.asStateFlow()

    /** A leitura dos emojis do servidor falhou: o seletor avisa e oferece [retryServer]. */
    val serverFailed: StateFlow<Boolean> = server.map { it.failed }.stateIn(scope, SharingStarted.Eagerly, server.value.failed)

    /** A pessoa pode favoritar e ocultar (há conta). */
    val canMark: Boolean get() = actions.canMark

    init {
        scope.launch {
            // Sem o arquivo só ficam os emojis do servidor, como no Android.
            val unicode = try {
                catalog()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                UnicodeEmojiCatalog(emptyList())
            }
            combine(query, server, recents, marks) { text, list, used, marked -> Inputs(text, list, used, marked) }
                .mapLatest { withContext(worker) { EmojiPickerModel.cells(it.query, unicode, it.server, it.recents, it.marks) } }
                .collect { _cells.value = it }
        }
    }

    private class Inputs(val query: String, val server: ServerEmojis, val recents: List<EmojiRef>, val marks: EmojiMarks)

    fun search(text: String) {
        query.value = text
    }

    /** A pessoa escolheu a célula: entra nos recentes da conta (um cabeçalho ou lugar reservado não conta). */
    fun used(cell: PickerCell) {
        refOf(cell)?.let(actions::used)
    }

    fun favorite(cell: PickerCell, on: Boolean) {
        refOf(cell)?.let { actions.setFavorite(it, on) }
    }

    fun hidden(cell: PickerCell, on: Boolean) {
        refOf(cell)?.let { actions.setHidden(it, on) }
    }

    fun retryServer() = actions.reloadServer()

    fun close() = scope.cancel()

    internal companion object {
        fun refOf(cell: PickerCell): EmojiRef? = when (cell) {
            is PickerCell.Unicode -> EmojiRef.Unicode(cell.emoji.char)
            is PickerCell.Server -> EmojiRef.Custom(cell.emoji.id)
            is PickerCell.Header, is PickerCell.Placeholder -> null
        }
    }
}

/** Abre o seletor de emoji do app iOS. */
object EmojiPickers {
    /** O seletor da conta de [session]: emojis do servidor, recentes, favoritos e ocultos dela, e os Unicode. */
    fun open(session: AccountSession): EmojiPickerSource {
        // Abrir o seletor relê a lista do servidor se ela estiver velha (a carga é espaçada).
        session.emojis.start()
        return EmojiPickerSource(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
            worker = Dispatchers.Default,
            server = session.emojis.state,
            recents = session.recentEmojis.items,
            marks = session.emojiMarks.marks,
            catalog = { UnicodeEmojis.get() },
            actions = SessionActions(session),
        )
    }

    /**
     * O seletor sem conta: só os Unicode e, se há, os emojis do servidor que a tela já conhece ([names], nome para id). Sem
     * recentes, favoritos nem ocultos, que moram na conta; é o que a escolha do app inteiro (todos os servidores) usa.
     */
    fun openWithoutAccount(names: Map<String, String>): EmojiPickerSource = EmojiPickerSource(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
        worker = Dispatchers.Default,
        server = MutableStateFlow(serverEmojisOf(names)),
        recents = MutableStateFlow(emptyList()),
        marks = MutableStateFlow(EmojiMarks.None),
        catalog = { UnicodeEmojis.get() },
        actions = NoAccountActions,
    )

    /** O nome da célula como se digita no campo: o `:atalho:` principal do Unicode (ou o nome dele) e o `:nome:` do servidor. */
    fun title(cell: PickerCell): String = when (cell) {
        is PickerCell.Unicode -> cell.emoji.shortcodes.firstOrNull()?.let { ":$it:" } ?: cell.emoji.name
        is PickerCell.Server -> ":${cell.emoji.name}:"
        is PickerCell.Header, is PickerCell.Placeholder -> ""
    }

    internal fun serverEmojisOf(names: Map<String, String>): ServerEmojis = ServerEmojis(
        list = names.entries.map { ServerEmoji(id = it.value, name = it.key) }.sortedBy { it.name },
        complete = true,
    )
}

/**
 * As regras do `:nome` de um campo de texto comum (a descrição e o status do perfil, o editor de embed), as mesmas do compositor
 * mas sem o rascunho de uma conversa: [text] e o cursor vêm do campo, que o Swift controla.
 */
object EmojiFieldAssist {
    /** As sugestões do `:abc` antes do cursor (só com a seleção recolhida); vazia se ali não se digita um atalho. */
    fun suggestions(session: AccountSession, text: String, selectionStart: Int, selectionEnd: Int): List<EmojiSuggestion> {
        if (selectionStart != selectionEnd || selectionStart !in 0..text.length) return emptyList()
        val query = EmojiCompletion.queryBefore(text, selectionStart) ?: return emptyList()
        return emojiSuggestions(query.text, IosEmojiCatalog.loaded, session.emojis.state.value)
    }

    /** O texto com o `:nome` do cursor trocado por [suggestion]; null se o cursor já não está num `:nome`. */
    fun pick(text: String, cursor: Int, suggestion: EmojiSuggestion): ComposerEdit? {
        if (cursor !in 0..text.length) return null
        val query = EmojiCompletion.queryBefore(text, cursor) ?: return null
        val edit = EmojiCompletion.replace(text, cursor, query, suggestion.insert)
        return ComposerEdit(edit.text, edit.cursor, edit.cursor)
    }

    /**
     * Ao digitar o segundo `:` de um `:atalho:` Unicode, o texto com o emoji no lugar (o nome de um emoji do servidor fica como
     * texto). Null quando não há o que trocar, no meio de uma composição do teclado ([composing]) ou com uma seleção.
     */
    fun closeShortcode(
        session: AccountSession,
        previous: String,
        text: String,
        selectionStart: Int,
        selectionEnd: Int,
        composing: Boolean,
    ): ComposerEdit? {
        val edit = EmojiCompletion.closeTypedShortcode(
            previous,
            text,
            selectionStart,
            selectionEnd,
            composing,
            IosEmojiCatalog.loaded,
            session.emojis.state.value.idByName.keys,
        ) ?: return null
        return ComposerEdit(edit.text, edit.cursor, edit.cursor)
    }
}

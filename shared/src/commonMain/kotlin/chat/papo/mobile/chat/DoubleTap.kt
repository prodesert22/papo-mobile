package chat.papo.mobile.chat

import chat.papo.mobile.data.db.account.MetaQueries
import chat.papo.mobile.security.AppPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** O que o toque duplo numa mensagem faz. */
enum class DoubleTapAction(internal val token: String) {
    /** Põe ou tira a reação do emoji escolhido: o da conta ([DoubleTapEmojiStore]) ou, sem ele, [DoubleTapChoice.emoji]. */
    React("react"),

    /** Começa a responder à mensagem, como deslizar a linha. */
    Reply("reply"),

    /** Copia o texto da mensagem, como "Copiar texto" no menu dela. */
    Copy("copy"),

    /** O toque duplo não faz nada. */
    Off("off"),
}

/**
 * A escolha do toque duplo no app: a [action] e o [emoji] da reação em todos os servidores, um emoji Unicode (os do servidor
 * são de uma conta só; cada conta pode ter o seu em [DoubleTapEmojiStore]). O emoji fica guardado também com outra ação, para
 * voltar a reagir com ele.
 */
data class DoubleTapChoice(val action: DoubleTapAction, val emoji: String) {
    companion object {
        /** Como era antes de haver a escolha: reagir com 👍. */
        val Default = DoubleTapChoice(DoubleTapAction.React, EmojiPickerModel.DEFAULT_REACTIONS.first())
    }
}

/** A escolha do toque duplo, do app (vale para todas as contas), nas preferências do app; sem escolha, [DoubleTapChoice.Default]. */
class DoubleTapSettings(private val prefs: AppPrefs) {
    private val _choice = MutableStateFlow(
        DoubleTapChoice(
            action = decodeDoubleTapAction(prefs.getString(ACTION_KEY)),
            emoji = prefs.getString(EMOJI_KEY)?.takeIf(::isStorableEmoji) ?: DoubleTapChoice.Default.emoji,
        ),
    )
    val choice: StateFlow<DoubleTapChoice> = _choice.asStateFlow()

    fun setAction(action: DoubleTapAction) {
        prefs.putString(ACTION_KEY, action.token)
        _choice.value = _choice.value.copy(action = action)
    }

    /** Troca o emoji da reação de todos os servidores e passa a reagir; um texto que não serve de emoji é ignorado. */
    fun setEmoji(emoji: String) {
        if (!isStorableEmoji(emoji)) return
        prefs.putString(EMOJI_KEY, emoji)
        prefs.putString(ACTION_KEY, DoubleTapAction.React.token)
        _choice.value = DoubleTapChoice(DoubleTapAction.React, emoji)
    }

    private companion object {
        const val ACTION_KEY = "messages.doubleTap"
        const val EMOJI_KEY = "messages.doubleTap.emoji"
    }
}

/** O mais que um emoji gravado pode ter, em unidades UTF-16: as sequências mais longas (famílias, bandeiras) cabem com folga. */
private const val MAX_EMOJI_LENGTH = 32

/** Um emoji que dá para gravar: não vazio, curto e sem espaço. */
internal fun isStorableEmoji(text: String): Boolean = text.isNotEmpty() && text.length <= MAX_EMOJI_LENGTH && text.none(Char::isWhitespace)

/** A ação gravada; o que não se reconhece (ou nada) é a do padrão. */
internal fun decodeDoubleTapAction(text: String?): DoubleTapAction =
    DoubleTapAction.entries.firstOrNull { it.token == text } ?: DoubleTapChoice.Default.action

/**
 * O emoji com que o toque duplo reage numa conta: o dela ([own]), se é Unicode ou um emoji do servidor que a lista [server]
 * ainda tem (ou que ela ainda não leu inteira); senão o do app ([app]). Um emoji do servidor apagado não vira um pedido que o
 * servidor recusaria.
 */
fun doubleTapEmoji(own: EmojiRef?, app: String, server: ServerEmojis): EmojiRef = when {
    own is EmojiRef.Unicode -> own
    own is EmojiRef.Custom && (own.id in server.byId || !server.complete) -> own
    else -> EmojiRef.Unicode(app)
}

/**
 * O emoji do toque duplo só nesta conta, que vale no lugar do [DoubleTapChoice.emoji] do app: pode ser um emoji do servidor
 * dela, que só existe aqui. Fica na tabela `meta` do banco cifrado da conta, como os favoritos (regra 8: nada da conta nas
 * preferências do app). Cada mudança entra numa fila aplicada por uma coroutine só, depois da leitura do que estava gravado.
 */
class DoubleTapEmojiStore(
    private val meta: MetaQueries,
    scope: CoroutineScope,
    io: CoroutineDispatcher,
) {
    private val _emoji = MutableStateFlow<EmojiRef?>(null)

    /** O emoji desta conta, ou nulo: vale o do app. */
    val emoji: StateFlow<EmojiRef?> = _emoji.asStateFlow()

    private val edits = Channel<(EmojiRef?) -> EmojiRef?>(Channel.UNLIMITED)

    init {
        scope.launch(io) {
            try {
                _emoji.value = EmojiRefCodec.decode(meta.get(KEY).executeAsOneOrNull(), 1).firstOrNull()
                for (edit in edits) apply(edit)
            } finally {
                edits.close()
            }
        }
    }

    /** Usa [ref] nesta conta; nulo volta ao emoji do app. */
    fun set(ref: EmojiRef?) {
        edits.trySend { ref }
    }

    /** Esquece o emoji do servidor que já não existe: [existing] são os ids da lista inteira que o servidor acabou de dar. */
    fun keepCustom(existing: Set<String>) {
        edits.trySend { current -> current.takeUnless { it is EmojiRef.Custom && it.id !in existing } }
    }

    private fun apply(edit: (EmojiRef?) -> EmojiRef?) {
        val before = _emoji.value
        val after = edit(before)
        if (after == before) return
        _emoji.value = after
        try {
            if (after == null) meta.remove(KEY) else meta.put(KEY, EmojiRefCodec.encode(listOf(after)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Sem gravar, a escolha vale até a conta fechar.
        }
    }

    internal companion object {
        const val KEY = "doubleTap.emoji"
    }
}

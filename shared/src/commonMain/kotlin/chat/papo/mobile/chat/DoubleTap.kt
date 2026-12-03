package chat.papo.mobile.chat

import chat.papo.mobile.security.AppPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** O que o toque duplo numa mensagem faz. */
enum class DoubleTapAction(internal val token: String) {
    /** Põe ou tira a reação [DoubleTapChoice.emoji] na mensagem. */
    React("react"),

    /** Começa a responder à mensagem, como deslizar a linha. */
    Reply("reply"),

    /** Copia o texto da mensagem, como "Copiar texto" no menu dela. */
    Copy("copy"),

    /** O toque duplo não faz nada. */
    Off("off"),
}

/**
 * A escolha do toque duplo: a [action] e o [emoji] da reação, um emoji Unicode (os do servidor são de uma conta só, e a
 * escolha vale para todas). O emoji fica guardado também com outra ação, para voltar a reagir com ele.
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

    /** Troca o emoji da reação e passa a reagir com ele; um texto que não serve de emoji é ignorado. */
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

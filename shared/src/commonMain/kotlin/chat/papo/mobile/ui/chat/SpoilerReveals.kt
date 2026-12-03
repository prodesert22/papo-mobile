package chat.papo.mobile.ui.chat

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Os spoilers de uma conversa que o usuário já mostrou, por mensagem. Mora na [ChatViewModel], e não na linha da lista: a
 * linha sai da composição ao rolar, e o spoiler voltaria a ficar escondido. Só vive enquanto a conversa está aberta
 * (nada vai para o disco) e nenhuma outra conversa o enxerga.
 */
@Stable
class SpoilerReveals {
    private var text by mutableStateOf<Map<String, Set<Int>>>(emptyMap())

    /** Os números ([chat.papo.mobile.chat.TextSpan.spoiler]) dos spoilers de texto já mostrados da mensagem [messageId]. */
    fun textOf(messageId: String): Set<Int> = text[messageId].orEmpty()

    fun revealText(messageId: String, spoiler: Int) {
        text = text + (messageId to textOf(messageId) + spoiler)
    }
}

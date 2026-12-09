package chat.papo.mobile.platform

import chat.papo.mobile.AppGraph
import chat.papo.mobile.account.AccountSession
import chat.papo.mobile.account.ChatBackground
import chat.papo.mobile.account.ChatBackgroundStore
import chat.papo.mobile.media.PREVIEW_MAX_BYTES
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * A imagem de fundo que uma conversa desenha: [image] já reduzida, [dim] (de 0 a [IosBackdrop.maxDim]) é quanto a cor do tema a
 * cobre, e [key] muda quando a imagem muda (não o escurecimento) e diz de qual loja ela veio: o fundo do app e o de uma conta
 * têm contadores de versão independentes, que se repetem.
 */
class Backdrop(val key: String, val image: ByteArray, val dim: Float)

/**
 * O fundo das conversas do Android (`ChatBackgroundStore`) para o Swift. Guarda cifrado, como lá: o do app no registro cifrado, o
 * de uma conta no banco dela. Aqui só se escolhe qual vale e se entregam as constantes; escolher, trocar e tirar a imagem vai
 * direto à loja.
 */
object IosBackdrop {
    /** O lado maior com que a imagem é guardada. */
    fun maxPx(): Int = ChatBackgroundStore.MAX_PX

    /** O máximo de escurecimento do controle. */
    fun maxDim(): Float = ChatBackgroundStore.MAX_DIM

    /** O maior arquivo lido na memória para reduzir (o mesmo teto do Android). */
    fun maxSourceBytes(): Long = PREVIEW_MAX_BYTES.toLong()

    /**
     * O fundo da conversa de [session]: o da conta ou, sem ele, o do app, como o `ChatScreen` do Android. Sem sessão aberta no
     * grafo vale só o da conta.
     */
    fun resolved(graph: AppGraph, session: AccountSession): Flow<Backdrop?> {
        val own = session.chatBackground.state
        val app = graph.currentSession()?.chatBackground?.state ?: return own.map { backdropOf("account", it) }
        return combine(own, app) { mine, shared -> backdropOf("account", mine) ?: backdropOf("app", shared) }
    }
}

internal fun backdropOf(source: String, background: ChatBackground?): Backdrop? =
    background?.let { Backdrop("$source/${it.version}", it.image, it.dim) }

package chat.papo.mobile.chat

import chat.papo.mobile.data.db.account.MetaQueries
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * O que a pessoa marcou no seletor de emoji: os favoritos, na ordem em que os marcou (o último marcado fica no fim), e os
 * ocultos, na ordem em que os ocultou. As listas são independentes: ocultar um favorito não o desfavorita, e mostrá-lo de novo
 * o devolve aos favoritos.
 */
data class EmojiMarks(
    val favorites: List<EmojiRef> = emptyList(),
    val hidden: List<EmojiRef> = emptyList(),
) {
    private val favoriteSet = favorites.toHashSet()
    private val hiddenSet = hidden.toHashSet()

    fun isFavorite(ref: EmojiRef): Boolean = ref in favoriteSet

    fun isHidden(ref: EmojiRef): Boolean = ref in hiddenSet

    /** Com [ref] nos favoritos ([on]) ou fora deles. Marcar de novo não muda a posição, e passado de [MAX] não entra mais nenhum. */
    fun withFavorite(ref: EmojiRef, on: Boolean): EmojiMarks {
        val next = toggled(favorites, ref, on)
        return if (next === favorites) this else copy(favorites = next)
    }

    /** Com [ref] entre os ocultos ([on]) ou fora deles, nas mesmas regras de [withFavorite]. */
    fun withHidden(ref: EmojiRef, on: Boolean): EmojiMarks {
        val next = toggled(hidden, ref, on)
        return if (next === hidden) this else copy(hidden = next)
    }

    /** Sem os emojis do servidor cujo id não está em [existing]: o emoji excluído no servidor não volta a aparecer nunca mais. */
    fun keepingCustom(existing: Set<String>): EmojiMarks {
        val favoritesLeft = favorites.filter { it !is EmojiRef.Custom || it.id in existing }
        val hiddenLeft = hidden.filter { it !is EmojiRef.Custom || it.id in existing }
        if (favoritesLeft.size == favorites.size && hiddenLeft.size == hidden.size) return this
        return EmojiMarks(favoritesLeft, hiddenLeft)
    }

    companion object {
        val None = EmojiMarks()

        /** Quantos favoritos, e quantos ocultos, a conta guarda: folga de sobra, só para o valor gravado não crescer sem limite. */
        const val MAX = 1000

        private fun toggled(list: List<EmojiRef>, ref: EmojiRef, on: Boolean): List<EmojiRef> = when {
            on -> if (ref in list || list.size >= MAX) list else list + ref
            else -> if (ref in list) list - ref else list
        }
    }
}

/**
 * Os favoritos e os ocultos de uma conta. Ficam na tabela `meta` do banco cifrado da conta, como os recentes, então não saem do
 * aparelho nem se misturam entre contas. Cada mudança entra numa fila e é aplicada por uma coroutine só, na ordem em que foi
 * pedida, depois da leitura do que estava gravado: nenhuma se perde nem passa na frente de outra.
 */
class EmojiMarkStore(
    private val meta: MetaQueries,
    scope: CoroutineScope,
    io: CoroutineDispatcher,
) {
    private val _marks = MutableStateFlow(EmojiMarks.None)
    val marks: StateFlow<EmojiMarks> = _marks.asStateFlow()

    private val edits = Channel<(EmojiMarks) -> EmojiMarks>(Channel.UNLIMITED)

    init {
        scope.launch(io) {
            try {
                _marks.value = EmojiMarks(read(FAVORITES_KEY), read(HIDDEN_KEY))
                for (edit in edits) applyEdit(edit)
            } finally {
                edits.close()
            }
        }
    }

    /** Põe [ref] nos favoritos ([on]) ou o tira. */
    fun setFavorite(ref: EmojiRef, on: Boolean) = enqueue { it.withFavorite(ref, on) }

    /** Esconde [ref] do seletor ([on]) ou o mostra de novo. */
    fun setHidden(ref: EmojiRef, on: Boolean) = enqueue { it.withHidden(ref, on) }

    /** Esquece os emojis do servidor que já não existem: [existing] são os ids da lista inteira que o servidor acabou de dar. */
    fun keepCustom(existing: Set<String>) = enqueue { it.keepingCustom(existing) }

    // Com a conta fechada a fila também fechou, e o pedido não tem mais para onde ir.
    private fun enqueue(edit: (EmojiMarks) -> EmojiMarks) {
        edits.trySend(edit)
    }

    private fun read(key: String): List<EmojiRef> = EmojiRefCodec.decode(meta.get(key).executeAsOneOrNull(), EmojiMarks.MAX)

    private fun applyEdit(edit: (EmojiMarks) -> EmojiMarks) {
        val before = _marks.value
        val after = edit(before)
        if (after == before) return
        _marks.value = after
        if (after.favorites != before.favorites) write(FAVORITES_KEY, after.favorites)
        if (after.hidden != before.hidden) write(HIDDEN_KEY, after.hidden)
    }

    private fun write(key: String, items: List<EmojiRef>) {
        try {
            if (items.isEmpty()) meta.remove(key) else meta.put(key, EmojiRefCodec.encode(items))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Sem gravar, a marca vale até a conta fechar; as seguintes continuam sendo aplicadas e gravadas.
        }
    }

    internal companion object {
        const val FAVORITES_KEY = "emoji.favorites"
        const val HIDDEN_KEY = "emoji.hidden"
    }
}

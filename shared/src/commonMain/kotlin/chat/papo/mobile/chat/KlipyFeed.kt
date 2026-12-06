package chat.papo.mobile.chat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** O que a aba de GIFs ou de figurinhas mostra. */
sealed interface KlipyFeedState {
    /** A primeira página da busca de agora ainda vem. */
    data object Loading : KlipyFeedState

    /** A primeira página falhou: a aba oferece tentar de novo. */
    data object Failed : KlipyFeedState

    /**
     * Os itens que chegaram até aqui. [hasNext] diz se há mais páginas; [loadingMore] que a próxima está vindo; [moreFailed]
     * que ela falhou (a aba para de pedir sozinha até alguém tocar em tentar de novo).
     */
    data class Ready(
        val items: List<KlipyItem>,
        val hasNext: Boolean,
        val loadingMore: Boolean = false,
        val moreFailed: Boolean = false,
    ) : KlipyFeedState
}

/**
 * A busca e a paginação de uma aba do seletor da KLIPY, fora da tela para poder ser testada. [load] traz a página (a primeira é
 * 1) de uma busca (em branco: os em alta). Uma busca nova cancela a anterior; a digitada espera [debounce] sem mudança antes de
 * sair, para não gastar o limite de pedidos da chave a cada letra. Nunca repete sozinha um pedido que falhou. Os pedidos correm em
 * [scope], de quem é dono da aba.
 */
class KlipyFeed(
    private val scope: CoroutineScope,
    private val debounce: Duration = DEBOUNCE,
    private val load: suspend (query: String, page: Int) -> KlipyPage,
) {
    private val _state = MutableStateFlow<KlipyFeedState>(KlipyFeedState.Loading)
    val state: StateFlow<KlipyFeedState> = _state.asStateFlow()

    private var query: String? = null
    private var page = 0
    private var job: Job? = null

    /** Mostra a busca por [text] (em branco: os em alta). A mesma busca de novo não pede nada. */
    fun search(text: String) {
        val q = text.trim()
        if (q == query) return
        val first = query == null
        query = q
        job?.cancel()
        page = 0
        _state.value = KlipyFeedState.Loading
        job = scope.launch {
            // Os em alta, ou a primeira busca ao abrir a aba, saem na hora; só a digitação espera.
            if (q.isNotEmpty() && !first) delay(debounce)
            fetchFirst(q)
        }
    }

    /** Pede a próxima página, se há uma e nada está vindo ou falhou. */
    fun more() {
        val ready = _state.value as? KlipyFeedState.Ready ?: return
        if (!ready.hasNext || ready.loadingMore || ready.moreFailed || job?.isActive == true) return
        fetchMore(ready)
    }

    /** Tenta de novo o que falhou: a primeira página ou a próxima. */
    fun retry() {
        val q = query ?: return
        when (val current = _state.value) {
            KlipyFeedState.Failed -> {
                job?.cancel()
                _state.value = KlipyFeedState.Loading
                job = scope.launch { fetchFirst(q) }
            }
            is KlipyFeedState.Ready -> if (current.moreFailed && job?.isActive != true) fetchMore(current.copy(moreFailed = false))
            KlipyFeedState.Loading -> Unit
        }
    }

    private suspend fun fetchFirst(q: String) {
        _state.value = try {
            val result = load(q, 1)
            page = 1
            KlipyFeedState.Ready(result.items, result.hasNext)
        } catch (e: CancellationException) {
            throw e
        } catch (_: KlipyException) {
            KlipyFeedState.Failed
        }
    }

    private fun fetchMore(ready: KlipyFeedState.Ready) {
        val q = query ?: return
        _state.value = ready.copy(loadingMore = true)
        job = scope.launch {
            _state.value = try {
                val result = load(q, page + 1)
                page += 1
                val seen = ready.items.mapTo(HashSet()) { it.slug }
                ready.copy(items = ready.items + result.items.filter { it.slug !in seen }, hasNext = result.hasNext, loadingMore = false)
            } catch (e: CancellationException) {
                throw e
            } catch (_: KlipyException) {
                ready.copy(loadingMore = false, moreFailed = true)
            }
        }
    }

    companion object {
        val DEBOUNCE = 400.milliseconds
    }
}

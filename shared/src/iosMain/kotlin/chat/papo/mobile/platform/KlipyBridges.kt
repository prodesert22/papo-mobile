package chat.papo.mobile.platform

import chat.papo.mobile.AppGraph
import chat.papo.mobile.AppSession
import chat.papo.mobile.chat.KlipyFeed
import chat.papo.mobile.chat.KlipyFeedState
import chat.papo.mobile.chat.KlipyItem
import chat.papo.mobile.chat.KlipyKeySave
import chat.papo.mobile.chat.KlipyKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import platform.Foundation.NSData
import platform.Foundation.NSLocale
import platform.Foundation.currentLocale
import platform.Foundation.languageCode

/**
 * Uma aba de GIFs ou figurinhas da KLIPY, com o seu escopo (fecha com a tela). Fala com a KLIPY direto do aparelho, fora do
 * `PapoClient`, pela exceção 5 da regra 8: só a busca, a página e o idioma; as prévias ficam só na memória do `KlipyClient`.
 */
class KlipyTab(private val graph: AppGraph, kind: KlipyKind) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val locale = NSLocale.currentLocale.languageCode
    private val feed = KlipyFeed(scope) { query, page -> graph.klipy.page(kind, query, page, locale) }

    val state: StateFlow<KlipyFeedState> get() = feed.state

    fun search(text: String) = feed.search(text)

    fun more() = feed.more()

    fun retry() = feed.retry()

    /** A prévia animada do item, da memória do cliente ou da KLIPY; null se não veio. */
    @Throws(CancellationException::class)
    suspend fun preview(item: KlipyItem): NSData? = try {
        graph.klipy.preview(item.previewUrl)?.toNSData()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** Avisa a KLIPY do envio (o contador de compartilhamentos que ela pede); uma falha não impede nada. */
    fun shared(item: KlipyItem) {
        scope.launch {
            try {
                graph.klipy.share(item)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    fun close() = scope.cancel()
}

/** A busca de GIFs do app: ligada só com uma chave (do build ou da pessoa), e a tela da chave própria. */
object Klipy {
    fun kinds(): List<KlipyKind> = KlipyKind.entries

    /** Há chave: as abas de GIFs e figurinhas aparecem. */
    fun enabled(graph: AppGraph): Boolean = graph.klipy.enabled

    fun available(graph: AppGraph): StateFlow<Boolean> = graph.klipy.available

    fun hasBuildKey(graph: AppGraph): Boolean = graph.klipy.hasBuildKey

    /** A pessoa usa a chave dela. */
    fun ownKey(app: AppSession): StateFlow<Boolean>? = app.klipyKey?.own

    /** Confere a chave com a KLIPY e a guarda no registro cifrado; o resultado diz o que mostrar. */
    @Throws(CancellationException::class)
    suspend fun saveKey(app: AppSession, raw: String): KlipyKeySave {
        val store = app.klipyKey ?: return KlipyKeySave.Unreachable
        return try {
            store.save(raw)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            KlipyKeySave.Unreachable
        }
    }

    /** Remove a chave da pessoa deste aparelho; false se não deu. */
    @Throws(CancellationException::class)
    suspend fun removeKey(app: AppSession): Boolean {
        val store = app.klipyKey ?: return false
        return try {
            store.remove()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }
}

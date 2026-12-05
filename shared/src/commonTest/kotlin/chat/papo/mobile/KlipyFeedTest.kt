package chat.papo.mobile

import chat.papo.mobile.chat.KlipyException
import chat.papo.mobile.chat.KlipyFeed
import chat.papo.mobile.chat.KlipyFeedState
import chat.papo.mobile.chat.KlipyItem
import chat.papo.mobile.chat.KlipyKind
import chat.papo.mobile.chat.KlipyPage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A busca e a paginação de uma aba do seletor da KLIPY, no relógio virtual. */
@OptIn(ExperimentalCoroutinesApi::class)
class KlipyFeedTest {
    private fun item(slug: String) = KlipyItem(KlipyKind.Gifs, slug, slug, "https://static.klipy.com/$slug.webp", 10, 10)

    /** Uma KLIPY falsa: guarda os pedidos e responde o que [answer] manda. */
    private class Source {
        val calls = mutableListOf<Pair<String, Int>>()
        var fail = false
        var answer: (String, Int) -> KlipyPage = { _, _ -> KlipyPage(emptyList(), false) }

        suspend fun load(query: String, page: Int): KlipyPage {
            calls += query to page
            if (fail) throw KlipyException(500)
            return answer(query, page)
        }
    }

    private fun TestScope.feed(source: Source) = KlipyFeed(backgroundScope, load = source::load)

    @Test
    fun trendingLoadsAtOnceAndTypingWaits() = runTest {
        val source = Source().apply { answer = { q, p -> KlipyPage(listOf(item("$q$p")), hasNext = true) } }
        val feed = feed(source)
        feed.search("")
        runCurrent()
        assertEquals(listOf("" to 1), source.calls)
        assertEquals(listOf("1"), (feed.state.value as KlipyFeedState.Ready).items.map { it.slug })

        feed.search("c")
        feed.search("ca")
        feed.search("cat ")
        assertEquals(KlipyFeedState.Loading, feed.state.value)
        advanceTimeBy(KlipyFeed.DEBOUNCE.inWholeMilliseconds - 1)
        runCurrent()
        assertEquals(1, source.calls.size)
        advanceTimeBy(2)
        runCurrent()
        assertEquals("cat" to 1, source.calls.last())
        assertEquals(2, source.calls.size)

        // A mesma busca (sem os espaços) não pede de novo.
        feed.search(" cat")
        advanceUntilIdle()
        assertEquals(2, source.calls.size)
    }

    @Test
    fun firstSearchWhenOpenedWithTextDoesNotWait() = runTest {
        val source = Source()
        val feed = feed(source)
        feed.search("dog")
        runCurrent()
        assertEquals(listOf("dog" to 1), source.calls)
        assertIs<KlipyFeedState.Ready>(feed.state.value)
    }

    @Test
    fun pagesAppendWithoutDuplicatesUntilTheEnd() = runTest {
        val source = Source().apply {
            answer = { _, p ->
                when (p) {
                    1 -> KlipyPage(listOf(item("a"), item("b")), hasNext = true)
                    2 -> KlipyPage(listOf(item("b"), item("c")), hasNext = false)
                    else -> error("page $p")
                }
            }
        }
        val feed = feed(source)
        feed.search("")
        runCurrent()
        feed.more()
        feed.more() // já vindo: não pede outra
        runCurrent()
        val ready = feed.state.value as KlipyFeedState.Ready
        assertEquals(listOf("a", "b", "c"), ready.items.map { it.slug })
        assertEquals(false, ready.hasNext)
        feed.more()
        runCurrent()
        assertEquals(listOf("" to 1, "" to 2), source.calls)
    }

    @Test
    fun failuresWaitForRetry() = runTest {
        val source = Source().apply { fail = true }
        val feed = feed(source)
        feed.search("")
        runCurrent()
        assertEquals(KlipyFeedState.Failed, feed.state.value)
        advanceUntilIdle()
        assertEquals(1, source.calls.size)

        source.fail = false
        source.answer = { _, p -> KlipyPage(listOf(item("p$p")), hasNext = true) }
        feed.retry()
        runCurrent()
        assertIs<KlipyFeedState.Ready>(feed.state.value)

        source.fail = true
        feed.more()
        runCurrent()
        val failed = feed.state.value as KlipyFeedState.Ready
        assertTrue(failed.moreFailed)
        feed.more() // não insiste sozinho
        runCurrent()
        assertEquals(3, source.calls.size)

        source.fail = false
        feed.retry()
        runCurrent()
        val ready = feed.state.value as KlipyFeedState.Ready
        assertEquals(listOf("p1", "p2"), ready.items.map { it.slug })
        assertEquals(false, ready.moreFailed)
    }

    @Test
    fun aNewSearchDropsTheOldAnswer() = runTest {
        val source = Source().apply { answer = { q, _ -> KlipyPage(listOf(item(q.ifEmpty { "trend" })), hasNext = true) } }
        val feed = feed(source)
        feed.search("")
        runCurrent()
        feed.more()
        feed.search("x") // cancela a próxima página dos em alta
        // O trabalho do `backgroundScope` não conta para `advanceUntilIdle`: o relógio anda até passar a espera da digitação.
        advanceTimeBy(KlipyFeed.DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
        val ready = feed.state.value as KlipyFeedState.Ready
        assertEquals(listOf("x"), ready.items.map { it.slug })
    }
}

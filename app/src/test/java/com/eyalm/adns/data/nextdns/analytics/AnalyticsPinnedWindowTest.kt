package com.eyalm.adns.data.nextdns.analytics

import com.eyalm.adns.data.nextdns.api.NextDnsApi
import com.eyalm.adns.domain.nextdns.ApiResult
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

/**
 * Issue #65 regression: every page of a ranking must be requested for the same time window.
 *
 * NextDNS documents that the cursor continues "with the same filters" and recommends fixed
 * `from` and `to` timestamps to keep the window the same across pages. A relative `from=-30d`
 * is evaluated again on each request. The server below imitates that: it ranks by a count that
 * depends on the window it is asked for, so a moving window shifts a domain across the page
 * boundary and it is returned twice with different counts. Synthetic data; it shows the
 * mechanism, not what the real account in issue #65 returned.
 */
class AnalyticsPinnedWindowTest {
    private lateinit var server: MockWebServer
    private lateinit var repository: NextDnsAnalyticsRepository
    private val card = StatsRegistry.cards.filterIsInstance<ListCard>().first { it.key == "domains.resolved" }
    private val scope = AnalyticsScope(AnalyticsPeriod.Days30)

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start() }
        val api = Retrofit.Builder().baseUrl(server.url("/"))
            .addConverterFactory(GsonConverterFactory.create()).build().create(NextDnsApi::class.java)
        repository = NextDnsAnalyticsRepository(api)
    }

    @After
    fun tearDown() = server.shutdown()

    private fun page(rows: List<Pair<String, Int>>, cursor: String?) = MockResponse().setBody(
        """{"data":[${rows.joinToString(",") { "{\"domain\":\"${it.first}\",\"queries\":${it.second}}" }}],""" +
            """"meta":{"pagination":{"cursor":${cursor?.let { "\"$it\"" } ?: "null"}}}}"""
    )

    @Test
    fun `a pinned window sends the same absolute from and to on every page`() = runTest {
        server.enqueue(page(listOf("a.example" to 5), "c1"))
        server.enqueue(page(listOf("b.example" to 4), null))
        val window = AnalyticsWindow(fromEpochMs = 1_700_000_000_000L, toEpochMs = 1_702_592_000_000L)

        repository.getExpandedCardData("p1", card, scope, cursor = null, limit = 100, window = window)
        repository.getExpandedCardData("p1", card, scope, cursor = "c1", limit = 100, window = window)

        val first = server.takeRequest().requestUrl!!
        val second = server.takeRequest().requestUrl!!
        for (url in listOf(first, second)) {
            assertEquals("1700000000000", url.queryParameter("from"))
            assertEquals("1702592000000", url.queryParameter("to"))
            assertEquals("default,allowed", url.queryParameter("status"))
        }
        assertNull(first.queryParameter("cursor"))
        assertEquals("c1", second.queryParameter("cursor"))
    }

    @Test
    fun `without a window the relative period is sent as before`() = runTest {
        server.enqueue(page(emptyList(), null))
        repository.getExpandedCardData("p1", card, scope, cursor = null, limit = 100)
        val url = server.takeRequest().requestUrl!!
        assertEquals("-30d", url.queryParameter("from"))
        assertNull(url.queryParameter("to"))
    }

    @Test
    fun `a moving window can skip a row at the page boundary, a pinned one does not`() {
        // Page size 2. Between the two requests "c.example" gained queries and overtook "b.example".
        val firstRequest = listOf("a.example" to 9, "b.example" to 5, "c.example" to 4, "d.example" to 1)
        val laterWindow = listOf("a.example" to 9, "c.example" to 6, "b.example" to 5, "d.example" to 1)
        fun pageOf(ranking: List<Pair<String, Int>>, index: Int) =
            ranking.drop(index * 2).take(2).map { StatRow(id = it.first, title = it.first, value = "${it.second}", rawQueries = it.second) }

        val moving = mergeAnalyticsPage(
            mergeAnalyticsPage(emptyList(), pageOf(firstRequest, 0), null, "c1").rows,
            pageOf(laterWindow, 1), "c1", null,
        ).rows.map { it.title }
        // The repeated b.example (same count) is dropped by the merge, but c.example is lost: the
        // moving window moved it onto page 1 after page 1 had already been read.
        assertEquals(listOf("a.example", "b.example", "d.example"), moving)

        val pinned = mergeAnalyticsPage(
            mergeAnalyticsPage(emptyList(), pageOf(firstRequest, 0), null, "c1").rows,
            pageOf(firstRequest, 1), "c1", null,
        ).rows.map { it.title }
        assertEquals(listOf("a.example", "b.example", "c.example", "d.example"), pinned)
    }

    @Test
    fun `periods pin to the expected absolute windows`() {
        val now = 1_767_225_600_000L // 2026-01-01T00:00:00Z
        assertEquals(now - 30 * 60_000L, AnalyticsPeriod.Minutes30.pinnedAt(now).fromEpochMs)
        assertEquals(now - 6 * 3_600_000L, AnalyticsPeriod.Hours6.pinnedAt(now).fromEpochMs)
        assertEquals(now - 24 * 3_600_000L, AnalyticsPeriod.Hours24.pinnedAt(now).fromEpochMs)
        assertEquals(now - 7 * 86_400_000L, AnalyticsPeriod.Days7.pinnedAt(now).fromEpochMs)
        assertEquals(now - 30 * 86_400_000L, AnalyticsPeriod.Days30.pinnedAt(now).fromEpochMs)
        // 2025-10-01T00:00:00Z
        assertEquals(1_759_276_800_000L, AnalyticsPeriod.Months3.pinnedAt(now).fromEpochMs)
        AnalyticsPeriod.entries.forEach {
            val w = it.pinnedAt(now)
            assertEquals(now, w.toEpochMs)
            assertTrue(w.fromEpochMs < w.toEpochMs)
            // Above 2147483647, so the API reads them as milliseconds.
            assertTrue(w.fromEpochMs > Int.MAX_VALUE)
        }
    }

    @Test
    fun `a successful page is still a success with the window`() = runTest {
        server.enqueue(page(listOf("a.example" to 1), null))
        val result = repository.getExpandedCardData(
            "p1", card, scope, cursor = null, limit = 100, window = AnalyticsPeriod.Days7.pinnedAt(1_767_225_600_000L),
        )
        assertTrue(result is ApiResult.Success)
    }
}

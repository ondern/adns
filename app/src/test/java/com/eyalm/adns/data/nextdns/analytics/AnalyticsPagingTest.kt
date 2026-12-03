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
 * How pages of an analytics ranking are added to the list shown.
 *
 * Limit: these tests use made-up responses. Whether NextDNS really returns repeated rows or a
 * repeated cursor for resolved domains could not be checked without a real response.
 */
class AnalyticsPagingTest {
    private fun row(domain: String, queries: Int = 1) = StatRow(
        id = domain,
        title = domain,
        value = queries.toString(),
        rawQueries = queries,
    )

    @Test
    fun `a new page is added after the rows already shown`() {
        val merged = mergeAnalyticsPage(
            shown = listOf(row("a.example"), row("b.example")),
            page = listOf(row("c.example"), row("d.example")),
            requestedCursor = "c1",
            returnedCursor = "c2",
        )

        assertEquals(
            listOf("a.example", "b.example", "c.example", "d.example"),
            merged.rows.map { it.id },
        )
        assertEquals("c2", merged.nextCursor)
    }

    @Test
    fun `a row identical to one already shown is not added again`() {
        val merged = mergeAnalyticsPage(
            shown = listOf(row("a.example", 5), row("b.example", 4)),
            page = listOf(row("b.example", 4), row("c.example", 3)),
            requestedCursor = "c1",
            returnedCursor = "c2",
        )

        assertEquals(listOf("a.example", "b.example", "c.example"), merged.rows.map { it.id })
        assertEquals("c2", merged.nextCursor)
    }

    @Test
    fun `the same domain with a different count is kept, not merged away`() {
        val merged = mergeAnalyticsPage(
            shown = listOf(row("a.example", 5)),
            page = listOf(row("a.example", 6), row("b.example", 4)),
            requestedCursor = "c1",
            returnedCursor = "c2",
        )

        assertEquals(
            listOf("a.example" to 5, "a.example" to 6, "b.example" to 4),
            merged.rows.map { it.id to it.rawQueries },
        )
    }

    @Test
    fun `an empty page ends paging even if the API still offers a cursor`() {
        val merged = mergeAnalyticsPage(
            shown = listOf(row("a.example")),
            page = emptyList(),
            requestedCursor = "c1",
            returnedCursor = "c2",
        )

        assertEquals(1, merged.rows.size)
        assertNull(merged.nextCursor)
    }

    @Test
    fun `a page that only repeats shown rows does not end paging while the cursor is new`() {
        // Seen with the real API: tied rows move between pages, so a page can be all repeats
        // while later pages still hold rows that were never shown.
        val shown = listOf(row("a.example", 5), row("b.example", 4))
        val merged = mergeAnalyticsPage(shown, shown, requestedCursor = "c1", returnedCursor = "c2")
        assertEquals(shown, merged.rows)
        assertEquals("c2", merged.nextCursor)
        assertEquals(1, merged.pagesWithoutNewRows)
    }

    @Test
    fun `paging ends after several pages in a row without a new row`() {
        val shown = listOf(row("a.example", 5))
        var streak = 0
        var cursor: String? = "c0"
        var pages = 0
        while (cursor != null && pages < 50) {
            val merged = mergeAnalyticsPage(shown, shown, cursor, "c${pages + 1}", pagesWithoutNewRows = streak)
            streak = merged.pagesWithoutNewRows
            cursor = merged.nextCursor
            pages++
        }
        assertEquals(MAX_PAGES_WITHOUT_NEW_ROWS, pages)
    }

    @Test
    fun `a new row resets the count of pages without new rows`() {
        val merged = mergeAnalyticsPage(
            listOf(row("a.example")), listOf(row("a.example"), row("b.example")), "c1", "c2",
            pagesWithoutNewRows = MAX_PAGES_WITHOUT_NEW_ROWS - 1,
        )
        assertEquals(0, merged.pagesWithoutNewRows)
        assertEquals("c2", merged.nextCursor)
    }

    @Test
    fun `a cursor that was used before ends paging`() {
        val merged = mergeAnalyticsPage(
            listOf(row("a.example")), listOf(row("b.example")), "c3", "c1", usedCursors = setOf("c1", "c2"),
        )
        assertNull(merged.nextCursor)
        assertEquals(listOf("a.example", "b.example"), merged.rows.map { it.id })
    }

    /**
     * Sanitized shape of a real read-only walk of /analytics/domains (status=default,allowed,
     * limit=10): domains replaced by pseudonyms, counts kept. Ties at count 4 crossed the page
     * boundary, so the second page repeated two rows of the first.
     */
    @Test
    fun `real API pattern - tied rows repeated on the next page are shown once`() {
        val page1 = listOf(row("d1", 8), row("d2", 8), row("d3", 6)) + (1..5).map { row("t$it", 5) } +
            listOf(row("d4", 4), row("d5", 4))
        val page2 = listOf(row("d6", 4), row("d7", 4), row("d4", 4), row("d5", 4)) + (1..6).map { row("u$it", 3) }
        val first = mergeAnalyticsPage(emptyList(), page1, null, "p2")
        val second = mergeAnalyticsPage(first.rows, page2, "p2", "p3")
        assertEquals(18, second.rows.size)
        assertEquals(second.rows.size, second.rows.toSet().size)
        assertEquals("p3", second.nextCursor)
    }

    @Test
    fun `a cursor that does not move forward ends paging`() {
        val merged = mergeAnalyticsPage(
            shown = listOf(row("a.example")),
            page = listOf(row("b.example")),
            requestedCursor = "c1",
            returnedCursor = "c1",
        )

        assertEquals(listOf("a.example", "b.example"), merged.rows.map { it.id })
        assertNull(merged.nextCursor)
    }

    @Test
    fun `no cursor from the API ends paging`() {
        val merged = mergeAnalyticsPage(emptyList(), listOf(row("a.example")), null, null)

        assertNull(merged.nextCursor)
        assertEquals(1, merged.rows.size)
    }

    @Test
    fun `the first page continues when a cursor is returned`() {
        val merged = mergeAnalyticsPage(emptyList(), listOf(row("a.example")), null, "c1")

        assertEquals("c1", merged.nextCursor)
    }

    @Test
    fun `a first page that repeats a row inside itself shows it once`() {
        val merged = mergeAnalyticsPage(
            shown = emptyList(),
            page = listOf(row("a.example", 5), row("a.example", 5), row("b.example", 4)),
            requestedCursor = null,
            returnedCursor = "c1",
        )

        assertEquals(listOf("a.example", "b.example"), merged.rows.map { it.id })
    }

    // --- through the real request and parsing code -------------------------------------------

    private lateinit var server: MockWebServer
    private lateinit var repository: NextDnsAnalyticsRepository

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start() }
        val api = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(NextDnsApi::class.java)
        repository = NextDnsAnalyticsRepository(api)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `a server that keeps returning the same page and cursor stops after one repeat`() = runTest {
        val page = """
            {"data":[{"domain":"a.example","queries":5},{"domain":"b.example","queries":4}],
             "meta":{"pagination":{"cursor":"same"}}}
        """.trimIndent()
        repeat(4) { server.enqueue(MockResponse().setResponseCode(200).setBody(page)) }
        val card = StatsRegistry.cards.first { it.key == "domains.resolved" } as ListCard
        val scope = AnalyticsScope()
        var shown = emptyList<StatRow>()
        var cursor: String? = null
        var requests = 0

        do {
            val result = repository.getExpandedCardData("profile", card, scope, cursor)
            requests++
            assertTrue(result is ApiResult.Success)
            val page1 = (result as ApiResult.Success).value
            val merged = mergeAnalyticsPage(shown, page1.rows, cursor, page1.cursor)
            shown = merged.rows
            cursor = merged.nextCursor
        } while (cursor != null && requests < 4)

        // First page: cursor "same" is new. Second request returns the same page and cursor.
        assertEquals(2, requests)
        assertEquals(listOf("a.example", "b.example"), shown.map { it.id })
        assertNull(cursor)
    }

    @Test
    fun `two all-repeat pages followed by new rows still reach the new rows`() {
        val pages = listOf(
            listOf(row("a", 9), row("b", 8)) to "c1",
            listOf(row("a", 9), row("b", 8)) to "c2",
            listOf(row("b", 8), row("a", 9)) to "c3",
            listOf(row("c", 7), row("d", 7)) to null,
        )
        var shown = emptyList<StatRow>()
        var requested: String? = null
        var streak = 0
        val used = mutableSetOf<String>()
        var index = 0
        while (index < pages.size) {
            val (page, returned) = pages[index]
            val merged = mergeAnalyticsPage(shown, page, requested, returned, used, streak)
            requested?.let(used::add)
            shown = merged.rows
            streak = merged.pagesWithoutNewRows
            requested = merged.nextCursor ?: break
            index++
        }
        assertEquals(listOf("a", "b", "c", "d"), shown.map { it.id })
        assertEquals(3, index)
    }
}

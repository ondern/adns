package com.eyalm.adns.data.nextdns.analytics

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bounded size and shape stress for the paging merge. Synthetic data, JVM only. */
class AnalyticsPagingStressTest {
    private fun row(domain: String, queries: Int) =
        StatRow(id = domain, title = domain, value = queries.toString(), rawQueries = queries)

    @Test
    fun `a long walk of pages keeps every distinct row once and terminates`() {
        val random = Random(7)
        var shown = emptyList<StatRow>()
        var cursor: String? = null
        val expected = LinkedHashSet<StatRow>()
        var pages = 0
        val started = System.nanoTime()
        do {
            // Pages of 1,000 rows (the size the app requests) overlap the previous page by up to
            // 200 rows, as tied rows moving across a boundary could.
            val start = (pages * 1000 - random.nextInt(0, 200)).coerceAtLeast(0)
            val page = (start until start + 1000).map { row("d$it.example", 100_000 - it % 99_991) }
            val returned = if (pages == 99) null else "c${pages + 1}"
            val merged = mergeAnalyticsPage(shown, page, cursor, returned)
            expected.addAll(page)
            shown = merged.rows
            cursor = merged.nextCursor
            pages++
        } while (cursor != null && pages < 5_000)
        val millis = (System.nanoTime() - started) / 1_000_000
        assertEquals(100, pages)
        assertEquals(expected.size, shown.size)
        assertEquals(shown.size, shown.toSet().size)
        println("paging stress: $pages pages, ${shown.size} rows, $millis ms")
        // Generous bound: this only catches a gross regression, not machine load.
        assertTrue("took $millis ms", millis < 60_000)
    }

    @Test
    fun `a stuck server that repeats one page and cursor is cut off after one repeat`() {
        val page = (0 until 100).map { row("d$it.example", it) }
        var shown = emptyList<StatRow>()
        var cursor: String? = null
        var requests = 0
        do {
            val merged = mergeAnalyticsPage(shown, page, cursor, "same")
            shown = merged.rows
            cursor = merged.nextCursor
            requests++
        } while (cursor != null && requests < 1000)
        assertTrue("requests=$requests", requests <= 2)
        assertEquals(100, shown.size)
    }

    @Test
    fun `a very large single page is merged quickly`() {
        val big = (0 until 200_000).map { row("d$it.example", it) }
        val started = System.nanoTime()
        val merged = mergeAnalyticsPage(emptyList(), big, null, "next")
        val millis = (System.nanoTime() - started) / 1_000_000
        println("large page merge: ${big.size} rows, $millis ms")
        assertEquals(200_000, merged.rows.size)
        assertTrue("took $millis ms", millis < 10_000)
    }
}
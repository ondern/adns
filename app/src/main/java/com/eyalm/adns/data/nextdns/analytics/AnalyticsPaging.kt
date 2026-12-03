package com.eyalm.adns.data.nextdns.analytics

/** The list after a page was added, and the cursor to ask for next, if there should be a next. */
data class AnalyticsPageMerge(
    val rows: List<StatRow>,
    val nextCursor: String?,
    /** Consecutive pages, up to and including this one, that added no new row. */
    val pagesWithoutNewRows: Int = 0,
)

/** Stop after this many pages in a row that only repeat rows already shown. */
const val MAX_PAGES_WITHOUT_NEW_ROWS = 3

/**
 * Adds one page of an analytics ranking (for example resolved domains) to what is already shown.
 *
 * Why rows repeat (issue #65): NextDNS ranks groups by query count, and groups with equal counts
 * can change order between requests (documented in the analytics overview, and observed with
 * read-only requests against a real profile: with small pages, 12 of 64 returned rows were
 * repeats of rows from earlier pages, all with the same domain and count, all within groups of
 * equal counts). Each page is cut from a freshly ordered ranking, so a tied row can appear on two
 * pages and another tied row on none. The app cannot recover rows the API skipped; it can avoid
 * showing a row twice.
 *
 * - A row identical to one already shown, in every field, is not added again. Rows that differ in
 *   any way, including the same domain with another count, are all kept.
 * - A page that only repeats shown rows does not end paging by itself, because later pages can
 *   still hold new rows. Paging ends on an empty page, no cursor, a cursor that was already used,
 *   or [MAX_PAGES_WITHOUT_NEW_ROWS] pages in a row without a new row. These keep a server that
 *   never advances from being asked forever.
 */
fun mergeAnalyticsPage(
    shown: List<StatRow>,
    page: List<StatRow>,
    requestedCursor: String?,
    returnedCursor: String?,
    usedCursors: Set<String> = emptySet(),
    pagesWithoutNewRows: Int = 0,
): AnalyticsPageMerge {
    val seen = HashSet<StatRow>(shown)
    val added = page.filter { seen.add(it) }
    val streak = if (added.isEmpty()) pagesWithoutNewRows + 1 else 0
    val noWayForward = page.isEmpty() ||
        returnedCursor == null ||
        returnedCursor == requestedCursor ||
        returnedCursor in usedCursors ||
        streak >= MAX_PAGES_WITHOUT_NEW_ROWS
    return AnalyticsPageMerge(
        rows = shown + added,
        nextCursor = if (noWayForward) null else returnedCursor,
        pagesWithoutNewRows = streak,
    )
}
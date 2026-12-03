package com.eyalm.adns.data.nextdns.analytics

enum class AnalyticsPeriod(
    val wireValue: String,
    val localeKey: String,
) {
    Minutes30("-30m", "30m"),
    Hours6("-6h", "6h"),
    Hours24("-24h", "24h"),
    Days7("-7d", "7d"),
    Days30("-30d", "30d"),
    Months3("-3M", "3M"),
}

/**
 * A fixed time window, as absolute millisecond timestamps.
 *
 * NextDNS pages a ranking with a cursor and asks callers to keep the filters, including the time
 * window, the same across pages. A relative `from` such as `-30d` with the default `to=now` is
 * evaluated again on every request, so each page would rank a slightly different window and a
 * domain near a page boundary can be returned on two pages with different counts. All pages of
 * one list therefore use the window pinned when its first page was requested.
 * See https://docs.nextdns.io/api-reference/analytics/overview (query parameters).
 */
data class AnalyticsWindow(
    val fromEpochMs: Long,
    val toEpochMs: Long,
)

/** The window this period covered at [nowEpochMs]. */
fun AnalyticsPeriod.pinnedAt(nowEpochMs: Long): AnalyticsWindow {
    val now = java.time.Instant.ofEpochMilli(nowEpochMs)
    val from = when (this) {
        AnalyticsPeriod.Minutes30 -> now.minus(java.time.Duration.ofMinutes(30))
        AnalyticsPeriod.Hours6 -> now.minus(java.time.Duration.ofHours(6))
        AnalyticsPeriod.Hours24 -> now.minus(java.time.Duration.ofHours(24))
        AnalyticsPeriod.Days7 -> now.minus(java.time.Duration.ofDays(7))
        AnalyticsPeriod.Days30 -> now.minus(java.time.Duration.ofDays(30))
        AnalyticsPeriod.Months3 -> now.atZone(java.time.ZoneOffset.UTC).minusMonths(3).toInstant()
    }
    return AnalyticsWindow(fromEpochMs = from.toEpochMilli(), toEpochMs = nowEpochMs)
}

data class AnalyticsScope(
    val period: AnalyticsPeriod = AnalyticsPeriod.Days30,
    val deviceId: String? = null,
)

data class AnalyticsPaginatedResult(
    val rows: List<StatRow>,
    val cursor: String? = null,
)

data class NamedSeries(
    val name: String,
    val points: List<Float>,
    val totalQueries: Int,
)

data class AnalyticsSeriesResult(
    val points: List<Float> = emptyList(),
    val totalQueries: Int = 0,
    val seriesList: List<NamedSeries> = emptyList(),
)


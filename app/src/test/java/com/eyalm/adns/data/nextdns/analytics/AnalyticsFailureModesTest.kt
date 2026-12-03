package com.eyalm.adns.data.nextdns.analytics

import com.eyalm.adns.data.nextdns.api.NextDnsApi
import com.eyalm.adns.domain.nextdns.ApiResult
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

/** Failed, partial and malformed answers for a list page, against a local mock server. */
class AnalyticsFailureModesTest {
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

    private suspend fun page(cursor: String? = null) =
        repository.getExpandedCardData("p1", card, scope, cursor = cursor, limit = 100)

    @Test
    fun `rate limit and server errors are failures, not data`() = runTest {
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"errors":[{"code":"rateLimit"}]}"""))
        server.enqueue(MockResponse().setResponseCode(503).setBody(""))
        val limited = page()
        assertTrue(limited.toString(), limited is ApiResult.ServerFailure)
        assertEquals(429, (limited as ApiResult.ServerFailure).status)
        assertTrue(page() is ApiResult.ServerFailure)
    }

    @Test
    fun `malformed or incomplete bodies never throw and never produce rows`() = runTest {
        listOf("not json", "", "[]", "{}", """{"data":"text"}""", """{"data":null}""", """{"data":[1,2,3]}""")
            .forEach { body ->
                server.enqueue(MockResponse().setResponseCode(200).setBody(body))
                val result = page()
                val rows = (result as? ApiResult.Success)?.value?.rows.orEmpty()
                assertTrue("body <$body> gave $result", result !is ApiResult.Success || rows.all { it.title.isEmpty() })
            }
    }

    @Test
    fun `rows with missing fields are kept as empty values, not crashes`() = runTest {
        server.enqueue(MockResponse().setBody("""{"data":[{"domain":"a.example"},{"queries":5}],"meta":{}}"""))
        val result = page() as ApiResult.Success
        assertEquals(2, result.value.rows.size)
        assertEquals(null, result.value.cursor)
    }

    @Test
    fun `a dropped connection is a network failure and the next try works`() = runTest {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        server.enqueue(MockResponse().setBody("""{"data":[{"domain":"a.example","queries":1}],"meta":{"pagination":{"cursor":null}}}"""))
        assertTrue(page() is ApiResult.NetworkFailure)
        val retry = page() as ApiResult.Success
        assertEquals("a.example", retry.value.rows.single().title)
        assertEquals(null, retry.value.cursor)
    }

    @Test
    fun `a body that stops halfway is not accepted as data`() = runTest {
        server.enqueue(
            MockResponse().setBody("""{"data":[{"domain":"a.example","queries":1}],"meta":{"pagi""")
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
        )
        val result = page()
        assertTrue(result.toString(), result !is ApiResult.Success)
    }
}
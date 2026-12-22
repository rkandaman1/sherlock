package org.sherlockproject.android.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class SherlockSearchEngineTest {
    private lateinit var server: MockWebServer

    @Before
    fun startServer() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun stopServer() {
        server.shutdown()
    }

    @Test
    fun messageMarkerMeansUsernameIsNotFound() = runBlocking {
        server.enqueue(MockResponse().setBody("<h1>profile does not exist</h1>"))
        val result = engine(
            rule = "message",
            errorMessages = listOf("profile does not exist")
        ).search("sample-user", settings).single()

        assertEquals(ResultStatus.NOT_FOUND, result.status)
        assertEquals(200, result.httpStatus)
        assertTrue(result.profileUrl.endsWith("/sample-user"))
        assertEquals("/users/sample-user", server.takeRequest().path)
    }

    @Test
    fun missingMessageMarkerIsAFoundResult() = runBlocking {
        server.enqueue(MockResponse().setBody("<h1>Welcome</h1>"))
        val result = engine(
            rule = "message",
            errorMessages = listOf("profile does not exist")
        ).search("sample-user", settings).single()

        assertEquals(ResultStatus.FOUND, result.status)
    }

    @Test
    fun regexRejectsUsernameWithoutMakingNetworkRequest() = runBlocking {
        val result = engine(regex = "^[a-z]{3,8}$").search("Bad!", settings).single()

        assertEquals(ResultStatus.INVALID_USERNAME, result.status)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun upstreamPythonOpenEndedRegexRangesAreSupported() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200))
        val result = engine(regex = "^[a-z]{,8}$").search("alice", settings).single()

        assertEquals(ResultStatus.FOUND, result.status)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun invalidSearchSettingsAreRejectedBeforeNetworkAccess() = runBlocking {
        val failure = runCatching {
            engine(rule = "status_code").search(
                "person",
                SearchSettings(timeoutSeconds = 15, maxConcurrentRequests = 21, delayMillis = 0)
            )
        }.exceptionOrNull()

        assertTrue(failure is IllegalArgumentException)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun httpErrorCodeMeansNotFoundForStatusRule() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404))
        val result = engine(rule = "status_code").search("person", settings).single()

        assertEquals(ResultStatus.NOT_FOUND, result.status)
        assertEquals(404, result.httpStatus)
        assertEquals("HEAD", server.takeRequest().method)
    }

    @Test
    fun forbiddenAndRateLimitedResponsesAreInconclusive() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(403))
        server.enqueue(MockResponse().setResponseCode(429))
        val searchEngine = engine(rule = "status_code")

        assertEquals(ResultStatus.INCONCLUSIVE, searchEngine.search("person", settings).single().status)
        assertEquals(ResultStatus.INCONCLUSIVE, searchEngine.search("person", settings).single().status)
    }

    @Test
    fun responseUrlRuleDoesNotFollowRedirectsForMissingProfiles() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/login"))
        val result = engine(rule = "response_url").search("person", settings).single()

        assertEquals(ResultStatus.NOT_FOUND, result.status)
        assertEquals(302, result.httpStatus)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun combinedSherlockRulesRetainUpstreamDetectionPrecedence() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("No profile"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("missing profile marker"))
        val searchEngine = engine(
            rule = "message",
            rules = listOf("message", "status_code"),
            errorMessages = listOf("missing profile marker")
        )

        assertEquals(ResultStatus.NOT_FOUND, searchEngine.search("alice", settings).single().status)
        assertEquals(ResultStatus.NOT_FOUND, searchEngine.search("bob", settings).single().status)
    }

    @Test
    fun timeoutBecomesAnErrorInsteadOfFalseMatch() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val client = OkHttpClient.Builder()
            .callTimeout(100, TimeUnit.MILLISECONDS)
            .readTimeout(100, TimeUnit.MILLISECONDS)
            .build()
        val result = engine(rule = "status_code", client = client)
            .search("person", settings).single()

        assertEquals(ResultStatus.ERROR, result.status)
    }

    @Test
    fun oversizedResponseIsInconclusiveRatherThanAFalsePositive() = runBlocking {
        server.enqueue(MockResponse().setBody("x".repeat(1_048_578)))
        val result = engine(rule = "message", errorMessages = listOf("not found"))
            .search("person", settings).single()

        assertEquals(ResultStatus.INCONCLUSIVE, result.status)
    }

    @Test
    fun invalidProfileUrlIsNeverRequested() = runBlocking {
        val result = engine(profileUrl = "file:///etc/passwd").search("person", settings).single()

        assertEquals(ResultStatus.INCONCLUSIVE, result.status)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun offlineConnectionFailureIsAnError() = runBlocking {
        val searchEngine = engine(rule = "status_code")
        server.shutdown()

        val result = searchEngine.search("person", settings).single()

        assertEquals(ResultStatus.ERROR, result.status)
    }

    @Test
    fun multipleUsernamesCanBeSearchedIndependently() = runBlocking {
        val bothRequestsArrived = CountDownLatch(2)
        val activeRequests = AtomicInteger()
        val maxActiveRequests = AtomicInteger()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val active = activeRequests.incrementAndGet()
                maxActiveRequests.updateAndGet { current -> maxOf(current, active) }
                bothRequestsArrived.countDown()
                bothRequestsArrived.await(2, TimeUnit.SECONDS)
                activeRequests.decrementAndGet()
                return if (request.path == "/users/alice") {
                    MockResponse().setBody("<h1>present</h1>")
                } else {
                    MockResponse().setBody("an active account")
                }
            }
        }
        val searchEngine = engine(rule = "message", errorMessages = listOf("present", "missing"))
        val bulkSettings = SearchSettings(timeoutSeconds = 1, maxConcurrentRequests = 2, delayMillis = 0)

        val progress = mutableListOf<Triple<String, Int, Int>>()
        val results = searchEngine.searchBulk(listOf("alice", "bob"), bulkSettings) { username, index, _, complete, total ->
            progress += Triple(username, index, complete)
            assertEquals(2, total)
        }

        assertEquals(listOf("alice", "bob"), results.map { it.username })
        assertEquals(listOf(ResultStatus.NOT_FOUND, ResultStatus.FOUND), results.map { it.status })
        assertEquals(listOf(1, 2), progress.map { it.third }.sorted())
        assertEquals(setOf("alice", "bob"), progress.map { it.first }.toSet())
        assertTrue("bulk usernames should be probed concurrently", maxActiveRequests.get() >= 2)
    }

    @Test(timeout = 30_000)
    fun cancellingSearchCancelsTheInFlightRequest() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val job = async(Dispatchers.IO) { engine(rule = "status_code").search("person", settings) }
        assertTrue("search request should reach MockWebServer", server.takeRequest(5, TimeUnit.SECONDS) != null)

        job.cancelAndJoin()

        assertTrue(job.isCancelled)
    }

    private fun engine(
        rule: String = "status_code",
        rules: List<String> = listOf(rule),
        errorMessages: List<String> = emptyList(),
        regex: String? = null,
        client: OkHttpClient? = null,
        profileUrl: String = server.url("/users/").toString() + "{}"
    ) = SherlockSearchEngine(
        listOf(
            SiteDefinition(
                name = "Mock",
                profileUrl = profileUrl,
                probeUrl = null,
                homeUrl = server.url("/").toString(),
                claimedUsername = "sample",
                errorType = rules,
                errorMessages = errorMessages,
                errorCodes = listOf(404),
                regexCheck = regex,
                requestMethod = null,
                requestPayload = null,
                headers = emptyMap(),
                isNsfw = false
            )
        ),
        clientFactory = { client ?: OkHttpClient.Builder().callTimeout(1, TimeUnit.SECONDS).build() }
    )

    private val settings = SearchSettings(timeoutSeconds = 1, maxConcurrentRequests = 1, delayMillis = 0)
}

package org.sherlockproject.android.data

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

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
    fun httpErrorCodeMeansNotFoundForStatusRule() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404))
        val result = engine(rule = "status_code").search("person", settings).single()

        assertEquals(ResultStatus.NOT_FOUND, result.status)
        assertEquals(404, result.httpStatus)
        assertEquals("HEAD", server.takeRequest().method)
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
        server.enqueue(MockResponse().setBody("<h1>present</h1>"))
        server.enqueue(MockResponse().setBody("an active account"))
        val searchEngine = engine(rule = "message", errorMessages = listOf("present", "missing"))

        val progress = mutableListOf<Triple<String, Int, Int>>()
        val results = searchEngine.searchBulk(listOf("alice", "bob"), settings) { username, index, _, complete, total ->
            progress += Triple(username, index, complete)
            assertEquals(2, total)
        }

        assertEquals(listOf("alice", "bob"), results.map { it.username })
        assertEquals(listOf(ResultStatus.NOT_FOUND, ResultStatus.FOUND), results.map { it.status })
        assertEquals(listOf(Triple("alice", 0, 1), Triple("bob", 1, 2)), progress)
    }

    private fun engine(
        rule: String = "status_code",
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
                errorType = listOf(rule),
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

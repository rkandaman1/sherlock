package org.sherlockproject.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

class SherlockSearchEngine(
    private val catalog: List<SiteDefinition>,
    private val clientFactory: (SearchSettings) -> OkHttpClient = { defaultClient(it) }
) {
    private val globalRequestSemaphore = Semaphore(20)
    val siteCount: Int get() = catalog.size

    suspend fun searchBulk(
        usernames: List<String>,
        settings: SearchSettings,
        onResult: suspend (username: String, usernameIndex: Int, result: ProbeResult, completed: Int, total: Int) -> Unit =
            { _, _, _, _, _ -> }
    ): List<ProbeResult> = coroutineScope {
        require(usernames.isNotEmpty()) { "Enter at least one username." }
        runJobs(usernames, settings, onResult)
    }

    suspend fun search(
        username: String,
        settings: SearchSettings,
        onResult: suspend (ProbeResult, completed: Int, total: Int) -> Unit = { _, _, _ -> }
    ): List<ProbeResult> = coroutineScope {
        runJobs(listOf(username), settings) { _, _, result, completed, total ->
            onResult(result, completed, total)
        }
    }

    private suspend fun runJobs(
        usernames: List<String>,
        settings: SearchSettings,
        onResult: suspend (
            username: String,
            usernameIndex: Int,
            result: ProbeResult,
            completed: Int,
            total: Int
        ) -> Unit
    ): List<ProbeResult> = coroutineScope {
        validateSettings(settings)
        require(usernames.all(String::isNotBlank)) { "Enter at least one username." }
        val total = siteCount * usernames.size
        val jobs = Channel<ProbeJob>(capacity = settings.maxConcurrentRequests)
        val orderedResults = arrayOfNulls<ProbeResult>(total)
        val callbackMutex = Mutex()
        val requestPacer = RequestPacer(settings.delayMillis)
        val client = clientFactory(settings)
        var completed = 0

        val workers = List(settings.maxConcurrentRequests) {
            launch(Dispatchers.IO) {
                for (job in jobs) {
                    currentCoroutineContext().ensureActive()
                    globalRequestSemaphore.acquire()
                    try {
                        requestPacer.waitForTurn()
                        val result = probe(job.site, job.username, client)
                        orderedResults[job.resultIndex] = result
                        callbackMutex.lock()
                        try {
                            completed++
                            onResult(job.username, job.usernameIndex, result, completed, total)
                        } finally {
                            callbackMutex.unlock()
                        }
                    } finally {
                        globalRequestSemaphore.release()
                    }
                }
            }
        }

        usernames.forEachIndexed { usernameIndex, username ->
            catalog.forEachIndexed { siteIndex, site ->
                currentCoroutineContext().ensureActive()
                jobs.send(
                    ProbeJob(
                        username = username,
                        usernameIndex = usernameIndex,
                        site = site,
                        resultIndex = usernameIndex * siteCount + siteIndex
                    )
                )
            }
        }
        jobs.close()
        workers.joinAll()
        orderedResults.map { it ?: error("A site check did not produce a result.") }
    }

    private data class ProbeJob(
        val username: String,
        val usernameIndex: Int,
        val site: SiteDefinition,
        val resultIndex: Int
    )

    private fun validateSettings(settings: SearchSettings) {
        settings.validationError()?.let { throw IllegalArgumentException(it) }
    }

    private suspend fun probe(
        site: SiteDefinition,
        username: String,
        client: OkHttpClient
    ): ProbeResult {
        val now = System.currentTimeMillis()
        val encodedUsername = URLEncoder.encode(username, StandardCharsets.UTF_8.name())
            .replace("+", "%20")
        val profileUrl = site.profileUrl.replace("{}", encodedUsername)
        if (site.regexCheck != null && !runCatching {
                SiteManifestParser.compileUsernamePattern(site.regexCheck).matcher(username).find()
            }.getOrDefault(false)
        ) {
            return ProbeResult(username, site.name, profileUrl, ResultStatus.INVALID_USERNAME, null, now)
        }

        val url = site.probeUrl?.replace("{}", encodedUsername) ?: profileUrl
        if (!isHttpUrl(url)) {
            return ProbeResult(username, site.name, profileUrl, ResultStatus.INCONCLUSIVE, null, now, "Invalid probe URL")
        }
        if (!isHttpUrl(profileUrl)) {
            return ProbeResult(username, site.name, profileUrl, ResultStatus.INCONCLUSIVE, null, now, "Invalid profile URL")
        }
        val method = site.requestMethod ?: if (
            site.errorType == listOf("status_code")
        ) "HEAD" else "GET"
        if (method !in SUPPORTED_METHODS) {
            return ProbeResult(
                username, site.name, profileUrl, ResultStatus.INCONCLUSIVE, null, now,
                "Unsupported request method: $method"
            )
        }
        val payload = site.requestPayload?.let { interpolate(it, username) }
        val body = payload?.let {
            toJson(it).toRequestBody("application/json; charset=utf-8".toMediaType())
        } ?: if (method == "POST" || method == "PUT") {
            ByteArray(0).toRequestBody(null)
        } else null
        val requestBuilder = Request.Builder().url(url)
            .header("User-Agent", USER_AGENT)
        site.headers.forEach(requestBuilder::header)
        val request = runCatching {
            requestBuilder.method(method, if (method == "GET" || method == "HEAD") null else body).build()
        }.getOrElse {
            return ProbeResult(username, site.name, profileUrl, ResultStatus.INCONCLUSIVE, null, now, it.message)
        }
        val requestClient = if ("response_url" in site.errorType) {
            client.newBuilder().followRedirects(false).followSslRedirects(false).build()
        } else {
            client
        }

        return try {
            requestClient.newCall(request).awaitResponse().use { response ->
                val source = response.body?.source()
                val hasMoreThanLimit = source?.request(MAX_RESPONSE_BYTES + 1L) ?: false
                val bytesToRead = minOf(source?.buffer?.size ?: 0L, MAX_RESPONSE_BYTES + 1L)
                val responseBytes = source?.buffer?.readByteArray(bytesToRead) ?: ByteArray(0)
                val truncated = hasMoreThanLimit || responseBytes.size > MAX_RESPONSE_BYTES
                val text = responseBytes.copyOf(minOf(responseBytes.size, MAX_RESPONSE_BYTES))
                    .toString(StandardCharsets.UTF_8)
                val status = classify(site, response.code, text, truncated)
                ProbeResult(
                    username, site.name, profileUrl, status, response.code, now,
                    if (status == ResultStatus.INCONCLUSIVE) {
                        "The website response could not be classified reliably (HTTP ${response.code})."
                    } else null
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            ProbeResult(username, site.name, profileUrl, ResultStatus.ERROR, null, now, error.message ?: "Network request failed")
        }
    }

    private fun classify(site: SiteDefinition, httpStatus: Int, body: String, truncated: Boolean): ResultStatus {
        if (truncated || WAF_MARKERS.any(body::contains) ||
            site.errorType.any { it !in SUPPORTED_RULES } ||
            httpStatus in AMBIGUOUS_HTTP_STATUSES
        ) return ResultStatus.INCONCLUSIVE

        var status: ResultStatus? = null
        if ("message" in site.errorType) {
            status = if (site.errorMessages.any(body::contains)) {
                ResultStatus.NOT_FOUND
            } else {
                ResultStatus.FOUND
            }
        }
        if ("status_code" in site.errorType && status != ResultStatus.NOT_FOUND) {
            status = if (httpStatus in site.errorCodes || httpStatus !in 200..299) {
                ResultStatus.NOT_FOUND
            } else {
                ResultStatus.FOUND
            }
        }
        if ("response_url" in site.errorType && status != ResultStatus.NOT_FOUND) {
            status = if (httpStatus in 200..299) ResultStatus.FOUND else ResultStatus.NOT_FOUND
        }
        return status ?: ResultStatus.INCONCLUSIVE
    }

    private fun isHttpUrl(value: String): Boolean = runCatching {
        val uri = URI(value)
        (uri.scheme == "https" || uri.scheme == "http") && !uri.host.isNullOrBlank()
    }.getOrDefault(false)

    private fun interpolate(value: Any, username: String): Any = when (value) {
        is String -> value.replace("{}", username)
        is JSONObject -> JSONObject().also { output ->
            value.keys().forEach { key -> output.put(key, interpolate(value.get(key), username)) }
        }
        is JSONArray -> JSONArray().also { output ->
            (0 until value.length()).forEach { output.put(interpolate(value.get(it), username)) }
        }
        else -> value
    }

    private fun toJson(value: Any): String = when (value) {
        is JSONObject, is JSONArray -> value.toString()
        else -> JSONObject.wrap(value)?.toString() ?: "null"
    }

    private class RequestPacer(private val delayMillis: Long) {
        private val mutex = Mutex()
        private var nextRequestNanos = 0L

        suspend fun waitForTurn() {
            if (delayMillis == 0L) return
            mutex.lock()
            try {
                val waitNanos = nextRequestNanos - System.nanoTime()
                if (waitNanos > 0) delay(waitNanos / 1_000_000L)
                nextRequestNanos = System.nanoTime() + delayMillis * 1_000_000L
            } finally {
                mutex.unlock()
            }
        }
    }

    private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, error: IOException) {
                if (continuation.isActive) continuation.resumeWithException(error)
            }

            override fun onResponse(call: Call, response: Response) {
                if (continuation.isActive) continuation.resume(response) else response.close()
            }
        })
    }

    companion object {
        private val SUPPORTED_RULES = setOf("message", "status_code", "response_url")
        private val SUPPORTED_METHODS = setOf("GET", "HEAD", "POST", "PUT")
        private val AMBIGUOUS_HTTP_STATUSES = setOf(401, 403, 408, 429) + (500..599)
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36"
        private const val MAX_RESPONSE_BYTES = 1_048_576
        private val WAF_MARKERS = listOf(
            ".loading-spinner{visibility:hidden}body.no-js .challenge-running{display:none}",
            "<span id=\"challenge-error-text\">",
            "AwsWafIntegration.forceRefreshToken",
            "perimeterxIdentifiers",
            "{return l.onPageView}}),Object.defineProperty(r,\"perimeterxIdentifiers\",{enumerable:"
        )

        private fun defaultClient(settings: SearchSettings) = OkHttpClient.Builder()
            .callTimeout(settings.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .connectTimeout(settings.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .readTimeout(settings.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }
}

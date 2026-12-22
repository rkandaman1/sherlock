package org.sherlockproject.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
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
import java.util.regex.Pattern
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
        val total = siteCount * usernames.size
        val callbackMutex = Semaphore(1)
        val requestPacer = RequestPacer(settings.delayMillis)
        val client = clientFactory(settings)
        var completed = 0
        val results = ArrayList<ProbeResult>(total)
        usernames.forEachIndexed { usernameIndex, username ->
            currentCoroutineContext().ensureActive()
            results += searchInternal(username, settings, requestPacer, client) { result, _, _ ->
                callbackMutex.acquire()
                try {
                    completed++
                    onResult(username, usernameIndex, result, completed, total)
                } finally {
                    callbackMutex.release()
                }
            }
        }
        results
    }

    suspend fun search(
        username: String,
        settings: SearchSettings,
        onResult: suspend (ProbeResult, completed: Int, total: Int) -> Unit = { _, _, _ -> }
    ): List<ProbeResult> = searchInternal(
        username, settings, RequestPacer(settings.delayMillis), clientFactory(settings), onResult
    )

    private suspend fun searchInternal(
        username: String,
        settings: SearchSettings,
        requestPacer: RequestPacer,
        client: OkHttpClient,
        onResult: suspend (ProbeResult, completed: Int, total: Int) -> Unit
    ): List<ProbeResult> = coroutineScope {
        require(username.isNotBlank()) { "Enter at least one username." }
        require(settings.timeoutSeconds in 1..120) { "Timeout must be between 1 and 120 seconds." }
        require(settings.maxConcurrentRequests in 1..20) { "Concurrency must be between 1 and 20." }
        require(settings.delayMillis in 0L..10_000L) { "Delay must be between 0 and 10000 milliseconds." }

        val semaphore = Semaphore(settings.maxConcurrentRequests)
        var completed = 0
        val results = catalog.map { site ->
            async(Dispatchers.IO) {
                globalRequestSemaphore.acquire()
                try {
                    semaphore.acquire()
                    try {
                        requestPacer.waitForTurn()
                        val result = probe(site, username, client)
                        synchronized(this@coroutineScope) { ++completed }
                        onResult(result, completed, catalog.size)
                        result
                    } finally {
                        semaphore.release()
                    }
                } finally {
                    globalRequestSemaphore.release()
                }
            }
        }.awaitAll()
        results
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
                Pattern.compile(site.regexCheck).matcher(username).find()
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
        val method = site.requestMethod ?: if ("status_code" in site.errorType) "HEAD" else "GET"
        val payload = site.requestPayload?.let { interpolate(it, username) }
        val body = payload?.let {
            toJson(it).toRequestBody("application/json; charset=utf-8".toMediaType())
        }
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
                val status = when {
                    truncated -> ResultStatus.INCONCLUSIVE
                    WAF_MARKERS.any(text::contains) -> ResultStatus.INCONCLUSIVE
                    site.errorType.any { it !in SUPPORTED_RULES } -> ResultStatus.INCONCLUSIVE
                    "message" in site.errorType ->
                        if (site.errorMessages.any(text::contains)) ResultStatus.NOT_FOUND else ResultStatus.FOUND
                    "status_code" in site.errorType ->
                        if (response.code in site.errorCodes || response.code !in 200..299) {
                            ResultStatus.NOT_FOUND
                        } else ResultStatus.FOUND
                    "response_url" in site.errorType ->
                        if (response.code in 200..299) ResultStatus.FOUND else ResultStatus.NOT_FOUND
                    else -> ResultStatus.INCONCLUSIVE
                }
                ProbeResult(
                    username, site.name, profileUrl, status, response.code, now,
                    if (status == ResultStatus.INCONCLUSIVE) "The website response could not be classified reliably." else null
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            ProbeResult(username, site.name, profileUrl, ResultStatus.ERROR, null, now, error.message ?: "Network request failed")
        }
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

package org.sherlockproject.android.data

data class SiteDefinition(
    val name: String,
    val profileUrl: String,
    val probeUrl: String?,
    val homeUrl: String,
    val claimedUsername: String,
    val errorType: List<String>,
    val errorMessages: List<String>,
    val errorCodes: List<Int>,
    val regexCheck: String?,
    val requestMethod: String?,
    val requestPayload: Any?,
    val headers: Map<String, String>,
    val isNsfw: Boolean
)

enum class ResultStatus {
    FOUND, NOT_FOUND, ERROR, INCONCLUSIVE, INVALID_USERNAME
}

data class ProbeResult(
    val username: String,
    val siteName: String,
    val profileUrl: String,
    val status: ResultStatus,
    val httpStatus: Int?,
    val searchedAt: Long,
    val details: String? = null
)

data class SearchSettings(
    val timeoutSeconds: Int = 15,
    val maxConcurrentRequests: Int = 8,
    val delayMillis: Long = 100
) {
    fun validationError(): String? = when {
        timeoutSeconds !in 1..120 -> "Timeout must be between 1 and 120 seconds."
        maxConcurrentRequests !in 1..20 -> "Concurrency must be between 1 and 20."
        delayMillis !in 0L..10_000L -> "Delay must be between 0 and 10000 milliseconds."
        else -> null
    }
}

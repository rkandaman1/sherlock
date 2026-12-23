package org.sherlockproject.android.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.regex.Pattern

object SiteManifestParser {
    const val MAX_MANIFEST_BYTES = 2 * 1024 * 1024
    const val MAX_SITE_COUNT = 2_000

    fun parse(source: String): List<SiteDefinition> {
        require(source.toByteArray(StandardCharsets.UTF_8).size in 1..MAX_MANIFEST_BYTES) {
            "The site database is empty or too large."
        }
        val json = JSONObject(source)
        val names = json.keys().asSequence().filterNot { it.startsWith('$') }.toList()
        require(names.isNotEmpty() && names.size <= MAX_SITE_COUNT) {
            "The site database has an invalid number of entries."
        }
        return names.map { name ->
            require(name.isNotBlank() && name.length <= 200) { "Invalid site name." }
            val site = json.optJSONObject(name)
                ?: throw IllegalArgumentException("Invalid definition for $name.")
            val profileUrl = site.getString("url")
            val homeUrl = site.getString("urlMain")
            val probeUrl = site.optString("urlProbe").takeIf(String::isNotBlank)
            requireHttpUrl(profileUrl, "profile URL", name)
            requireHttpUrl(homeUrl, "home URL", name)
            probeUrl?.let { requireHttpUrl(it, "probe URL", name) }

            val errorType = site.getStringOrArray("errorType")
            require(errorType.isNotEmpty()) { "Missing detection rule for $name." }
            val regex = site.optString("regexCheck").takeIf(String::isNotBlank)
            regex?.let {
                try {
                    compileUsernamePattern(it)
                } catch (error: Exception) {
                    throw IllegalArgumentException("Invalid username rule for $name.", error)
                }
            }
            val method = site.optString("request_method").takeIf(String::isNotBlank)
            require(method == null || method in SUPPORTED_METHODS) {
                "Unsupported request method for $name."
            }

            SiteDefinition(
                name = name,
                profileUrl = profileUrl,
                probeUrl = probeUrl,
                homeUrl = homeUrl,
                claimedUsername = site.getString("username_claimed"),
                errorType = errorType,
                errorMessages = site.getStringOrArray("errorMsg"),
                errorCodes = site.getIntOrArray("errorCode"),
                regexCheck = regex,
                requestMethod = method,
                requestPayload = site.opt("request_payload")?.takeUnless { it === JSONObject.NULL },
                headers = site.optJSONObject("headers")?.let(::stringMap).orEmpty(),
                isNsfw = site.optBoolean("isNSFW", false)
            )
        }
    }

    fun version(source: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(source.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(Locale.ROOT, it) }
            .take(12)

    fun compileUsernamePattern(regex: String): Pattern =
        Pattern.compile(PYTHON_OPEN_RANGE.replace(regex) { match ->
            "{0,${match.groupValues[1]}}"
        })

    private fun requireHttpUrl(value: String, description: String, site: String) {
        val parsed = try {
            URI(value.replace("{}", "sherlock-user"))
        } catch (error: Exception) {
            throw IllegalArgumentException("Invalid $description for $site.", error)
        }
        require(
            (parsed.scheme == "https" || parsed.scheme == "http") &&
                !parsed.host.isNullOrBlank() &&
                parsed.userInfo == null
        ) { "Invalid $description for $site." }
    }

    private fun JSONObject.getStringOrArray(key: String): List<String> {
        if (!has(key) || isNull(key)) return emptyList()
        return when (val value = get(key)) {
            is JSONArray -> (0 until value.length()).map(value::getString)
            else -> listOf(value.toString())
        }
    }

    private fun JSONObject.getIntOrArray(key: String): List<Int> {
        if (!has(key) || isNull(key)) return emptyList()
        return when (val value = get(key)) {
            is JSONArray -> (0 until value.length()).map(value::getInt)
            is Number -> listOf(value.toInt())
            else -> throw IllegalArgumentException("Invalid HTTP error code.")
        }
    }

    private fun stringMap(value: JSONObject): Map<String, String> =
        value.keys().asSequence().associateWith { value.getString(it) }

    private val SUPPORTED_METHODS = setOf("GET", "HEAD", "POST", "PUT")
    private val PYTHON_OPEN_RANGE = Regex("\\{,(\\d+)\\}")
}

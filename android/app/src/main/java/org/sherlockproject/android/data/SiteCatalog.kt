package org.sherlockproject.android.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class SiteCatalog(private val context: Context) {
    fun load(): List<SiteDefinition> {
        val source = context.assets.open("data.json").bufferedReader().use { it.readText() }
        val json = JSONObject(source)
        return json.keys().asSequence()
            .filterNot { it.startsWith('$') }
            .map { name ->
                val site = json.getJSONObject(name)
                SiteDefinition(
                    name = name,
                    profileUrl = site.getString("url"),
                    probeUrl = site.optString("urlProbe").takeIf(String::isNotBlank),
                    homeUrl = site.getString("urlMain"),
                    claimedUsername = site.getString("username_claimed"),
                    errorType = site.getStringOrArray("errorType"),
                    errorMessages = site.getStringOrArray("errorMsg"),
                    errorCodes = site.getIntOrArray("errorCode"),
                    regexCheck = site.optString("regexCheck").takeIf(String::isNotBlank),
                    requestMethod = site.optString("request_method").takeIf(String::isNotBlank),
                    requestPayload = site.opt("request_payload")?.takeUnless { it === JSONObject.NULL },
                    headers = site.optJSONObject("headers")?.let(::stringMap).orEmpty(),
                    isNsfw = site.optBoolean("isNSFW", false)
                )
            }
            .toList()
    }

    private fun JSONObject.getStringOrArray(key: String): List<String> {
        if (!has(key)) return emptyList()
        return when (val value = get(key)) {
            is JSONArray -> (0 until value.length()).map(value::getString)
            else -> listOf(value.toString())
        }
    }

    private fun JSONObject.getIntOrArray(key: String): List<Int> {
        if (!has(key)) return emptyList()
        return when (val value = get(key)) {
            is JSONArray -> (0 until value.length()).map(value::getInt)
            else -> listOf((value as Number).toInt())
        }
    }

    private fun stringMap(value: JSONObject): Map<String, String> =
        value.keys().asSequence().associateWith { value.getString(it) }
}

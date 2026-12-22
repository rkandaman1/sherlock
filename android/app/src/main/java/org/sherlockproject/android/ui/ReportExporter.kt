package org.sherlockproject.android.ui

import org.json.JSONArray
import org.json.JSONObject
import org.sherlockproject.android.data.InvestigationEntity
import org.sherlockproject.android.data.ProbeResultEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object ReportExporter {
    fun render(format: String, investigation: InvestigationEntity, results: List<ProbeResultEntity>): String {
        val usernames = JSONArray(investigation.usernames)
        val date = SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.ROOT)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date(investigation.startedAt))
        return when (format.lowercase(Locale.ROOT)) {
            "json" -> JSONObject().apply {
                put("searchDate", date)
                put("usernames", usernames)
                put("websitesChecked", results.size)
                put("findings", results.count { it.status == "FOUND" })
                put("results", JSONArray().also { array ->
                    results.forEach { result ->
                        array.put(JSONObject().apply {
                            put("username", result.username)
                            put("website", result.siteName)
                            put("profileUrl", result.profileUrl)
                            put("status", result.status)
                            put("httpStatus", result.httpStatus ?: JSONObject.NULL)
                            put("searchedAt", result.searchedAt)
                            put("details", result.details ?: JSONObject.NULL)
                        })
                    }
                })
                put("identificationWarning", IDENTIFICATION_WARNING)
            }.toString(2)
            "csv" -> buildString {
                val checked = results.size
                val findings = results.count { it.status == "FOUND" }
                appendLine("search_date,websites_checked,findings,username,website,profile_url,status,http_status,searched_at,details,identification_warning")
                results.forEach { result ->
                    appendLine(listOf(date, checked.toString(), findings.toString(), result.username, result.siteName, result.profileUrl,
                        result.status, result.httpStatus?.toString().orEmpty(), result.searchedAt.toString(),
                        result.details.orEmpty(), IDENTIFICATION_WARNING).joinToString(",") { csv(it) })
                }
            }
            "html" -> buildString {
                appendLine("<!doctype html><html><head><meta charset=\"utf-8\"><title>Sherlock report</title></head><body>")
                appendLine("<h1>Sherlock username investigation</h1><p>Search date: ${html(date)}</p>")
                appendLine("<p>Usernames: ${html((0 until usernames.length()).joinToString { usernames.getString(it) })}</p>")
                appendLine("<p>Websites checked: ${results.size}; findings: ${results.count { it.status == "FOUND" }}</p>")
                appendLine("<p>${html(IDENTIFICATION_WARNING)}</p><table><thead><tr><th>Username</th><th>Website</th><th>Status</th><th>Profile</th><th>HTTP</th><th>Searched at (UTC epoch ms)</th><th>Details</th></tr></thead><tbody>")
                results.forEach { result ->
                    appendLine("<tr><td>${html(result.username)}</td><td>${html(result.siteName)}</td><td>${html(result.status)}</td><td><a href=\"${html(result.profileUrl)}\">${html(result.profileUrl)}</a></td><td>${result.httpStatus ?: ""}</td><td>${result.searchedAt}</td><td>${html(result.details.orEmpty())}</td></tr>")
                }
                appendLine("</tbody></table></body></html>")
            }
            else -> buildString {
                appendLine("Sherlock username investigation")
                appendLine("Search date: $date")
                appendLine("Usernames: ${(0 until usernames.length()).joinToString { usernames.getString(it) }}")
                appendLine("Websites checked: ${results.size}")
                appendLine("Findings: ${results.count { it.status == "FOUND" }}")
                appendLine(IDENTIFICATION_WARNING)
                results.forEach {
                    appendLine(
                        "${it.username} | ${it.siteName} | ${it.status} | ${it.profileUrl} | " +
                            "HTTP ${it.httpStatus ?: "-"} | ${it.searchedAt} | ${it.details.orEmpty()}"
                    )
                }
            }
        }
    }

    private fun csv(value: String): String = "\"${value.replace("\"", "\"\"")}\""
    private fun html(value: String): String = value
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&#39;")

    const val IDENTIFICATION_WARNING =
        "A username match does not establish that profiles belong to the same person."
}

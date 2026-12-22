package org.sherlockproject.android.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import org.sherlockproject.android.data.InvestigationEntity
import org.sherlockproject.android.data.ProbeResultEntity

class ReportExporterTest {
    @Test
    fun csvQuotesFieldsAndIncludesTheIdentificationWarning() {
        val report = ReportExporter.render("csv", investigation(), listOf(result(siteName = "Site, Inc.")))

        assertTrue(report.contains("\"Site, Inc.\""))
        assertTrue(report.contains(ReportExporter.IDENTIFICATION_WARNING))
    }

    @Test
    fun htmlEscapesUserControlledTextAndLinksToTheProfile() {
        val report = ReportExporter.render(
            "html",
            investigation(),
            listOf(result(username = "<img src=x>", profileUrl = "https://example.test/a?x=1&y=2"))
        )

        assertTrue(report.contains("&lt;img src=x&gt;"))
        assertTrue(report.contains("https://example.test/a?x=1&amp;y=2"))
        assertTrue(!report.contains("<img src=x>"))
    }

    @Test
    fun jsonIncludesStatusAndHttpCode() {
        val report = ReportExporter.render("json", investigation(), listOf(result()))

        assertTrue(report.contains("\"status\": \"FOUND\""))
        assertTrue(report.contains("\"httpStatus\": 200"))
    }

    @Test
    fun everyReportFormatIncludesSearchMetadataAndPerResultDetails() {
        val results = listOf(
            result(),
            result(
                username = "bob",
                siteName = "Site, Inc.",
                profileUrl = "https://example.test/bob",
                status = "INCONCLUSIVE",
                httpStatus = 429,
                searchedAt = 1234L,
                details = "Rate limited"
            )
        )

        listOf("txt", "csv", "json", "html").forEach { format ->
            val report = ReportExporter.render(format, investigation(), results)
            assertTrue("$format should include both usernames", report.contains("alice") && report.contains("bob"))
            assertTrue("$format should include the checked count", report.contains("2"))
            assertTrue("$format should include the profile URL", report.contains("https://example.test/bob"))
            assertTrue("$format should include the status and HTTP code", report.contains("INCONCLUSIVE") && report.contains("429"))
            assertTrue("$format should include the per-result timestamp", report.contains("1234"))
            assertTrue("$format should include error details", report.contains("Rate limited"))
            assertTrue("$format should include the identity warning", report.contains(ReportExporter.IDENTIFICATION_WARNING))
        }
    }

    private fun investigation() = InvestigationEntity(
        id = "test",
        usernames = "[\"alice\"]",
        startedAt = 0L
    )

    private fun result(
        username: String = "alice",
        siteName: String = "Example",
        profileUrl: String = "https://example.test/alice",
        status: String = "FOUND",
        httpStatus: Int? = 200,
        searchedAt: Long = 0L,
        details: String? = null
    ) = ProbeResultEntity(
        investigationId = "test",
        username = username,
        siteName = siteName,
        profileUrl = profileUrl,
        status = status,
        httpStatus = httpStatus,
        searchedAt = searchedAt,
        details = details
    )
}

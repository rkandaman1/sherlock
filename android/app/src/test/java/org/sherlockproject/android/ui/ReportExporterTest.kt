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

    private fun investigation() = InvestigationEntity(
        id = "test",
        usernames = "[\"alice\"]",
        startedAt = 0L
    )

    private fun result(
        username: String = "alice",
        siteName: String = "Example",
        profileUrl: String = "https://example.test/alice"
    ) = ProbeResultEntity(
        investigationId = "test",
        username = username,
        siteName = siteName,
        profileUrl = profileUrl,
        status = "FOUND",
        httpStatus = 200,
        searchedAt = 0L,
        details = null
    )
}

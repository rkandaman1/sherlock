package org.sherlockproject.android.data

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SiteDefinitionUpdaterTest {
    @Test
    fun bundledManifestMatchesTheExpectedUpstreamSiteSet() {
        val source = File("src/main/assets/data.json").readText()
        assertEquals(481, SiteManifestParser.parse(source).size)
    }

    @Test
    fun validUpstreamManifestIsInstalledAndVersioned() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val initial = manifest("Old")
            val updated = manifest("New")
            server.enqueue(MockResponse().setBody(updated))
            val store = MemoryStore(initial)

            val result = SiteDefinitionUpdater(
                store = store,
                manifestUrl = server.url("/data.json").toString()
            ).update()

            assertTrue(result.changed)
            assertEquals(100, result.info.siteCount)
            assertEquals(SiteManifestParser.version(updated), result.info.version)
            assertEquals(updated, store.source)
            assertEquals(1, store.installCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun invalidOrIncompleteUpdateDoesNotReplaceTheInstalledManifest() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val original = manifest("Original")
            server.enqueue(MockResponse().setBody(manifest("Tiny", count = 2)))
            val store = MemoryStore(original)

            val failure = runCatching {
                SiteDefinitionUpdater(
                    store = store,
                    manifestUrl = server.url("/data.json").toString()
                ).update()
            }.exceptionOrNull()

            assertTrue(failure is java.io.IOException)
            assertEquals(original, store.source)
            assertEquals(0, store.installCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun unchangedUpstreamManifestIsReportedWithoutReinstalling() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val existing = manifest("Same")
            server.enqueue(MockResponse().setBody(existing))
            val store = MemoryStore(existing)

            val result = SiteDefinitionUpdater(
                store = store,
                manifestUrl = server.url("/data.json").toString()
            ).update()

            assertFalse(result.changed)
            assertEquals(0, store.installCount)
        } finally {
            server.shutdown()
        }
    }

    private fun manifest(prefix: String, count: Int = 100): String = JSONObject().apply {
        put("\$schema", "https://example.test/data.schema.json")
        repeat(count) { index ->
            put(
                "$prefix$index",
                JSONObject()
                    .put("errorType", "status_code")
                    .put("url", "https://example.test/profile/{}")
                    .put("urlMain", "https://example.test/")
                    .put("username_claimed", "example")
            )
        }
    }.toString()

    private class MemoryStore(var source: String) : SiteManifestStore {
        var installCount = 0
            private set

        override fun currentInfo(): SiteDatabaseInfo =
            SiteDatabaseInfo(
                version = SiteManifestParser.version(source),
                siteCount = SiteManifestParser.parse(source).size,
                updatedAt = null,
                isBundled = true
            )

        override fun install(source: String): SiteDatabaseInfo {
            val count = SiteManifestParser.parse(source).size
            this.source = source
            installCount++
            return SiteDatabaseInfo(
                version = SiteManifestParser.version(source),
                siteCount = count,
                updatedAt = 1L,
                isBundled = false
            )
        }
    }
}

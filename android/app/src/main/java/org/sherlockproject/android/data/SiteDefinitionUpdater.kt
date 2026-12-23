package org.sherlockproject.android.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

data class SiteUpdateResult(
    val changed: Boolean,
    val info: SiteDatabaseInfo
)

class SiteDefinitionUpdater(
    private val store: SiteManifestStore,
    private val client: OkHttpClient = defaultClient(),
    private val manifestUrl: String = UPSTREAM_MANIFEST_URL
) {
    suspend fun update(): SiteUpdateResult = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(manifestUrl)
            .header("Accept", "application/json")
            .header("User-Agent", "Sherlock-Android")
            .build()
        val source = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Site database update failed with HTTP ${response.code}.")
            }
            val body = response.body ?: throw IOException("The upstream site database was empty.")
            if (body.contentLength() > SiteManifestParser.MAX_MANIFEST_BYTES) {
                throw IOException("The upstream site database is too large.")
            }
            val responseSource = body.source()
            responseSource.request(SiteManifestParser.MAX_MANIFEST_BYTES + 1L)
            val bytes = responseSource.buffer.readByteArray(
                minOf(responseSource.buffer.size, SiteManifestParser.MAX_MANIFEST_BYTES + 1L)
            )
            if (bytes.size > SiteManifestParser.MAX_MANIFEST_BYTES) {
                throw IOException("The upstream site database is too large.")
            }
            bytes.toString(StandardCharsets.UTF_8)
        }

        val count = try {
            SiteManifestParser.parse(source).size
        } catch (error: Exception) {
            throw IOException("The upstream site database is invalid.", error)
        }
        if (count < MINIMUM_UPSTREAM_SITE_COUNT) {
            throw IOException("The upstream site database contains too few site definitions.")
        }

        val previousInfo = store.currentInfo()
        val version = SiteManifestParser.version(source)
        if (version == previousInfo.version) {
            return@withContext SiteUpdateResult(changed = false, info = previousInfo)
        }
        val info = store.install(source)
        SiteUpdateResult(changed = true, info = info)
    }

    companion object {
        const val UPSTREAM_MANIFEST_URL =
            "https://raw.githubusercontent.com/sherlock-project/sherlock/master/sherlock_project/resources/data.json"
        private const val MINIMUM_UPSTREAM_SITE_COUNT = 100

        private fun defaultClient() = OkHttpClient.Builder()
            .callTimeout(30, TimeUnit.SECONDS)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
    }
}

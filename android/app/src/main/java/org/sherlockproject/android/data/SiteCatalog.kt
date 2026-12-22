package org.sherlockproject.android.data

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class SiteDatabaseInfo(
    val version: String,
    val siteCount: Int,
    val updatedAt: Long?,
    val isBundled: Boolean
)

interface SiteManifestStore {
    fun currentInfo(): SiteDatabaseInfo
    fun install(source: String): SiteDatabaseInfo
}

class SiteCatalog(private val context: Context) : SiteManifestStore {
    private val installedFile = File(context.filesDir, "site-data.json")
    @Volatile
    private var cachedInfo: SiteDatabaseInfo? = null

    fun load(): List<SiteDefinition> = SiteManifestParser.parse(readActiveSource())

    override fun currentInfo(): SiteDatabaseInfo = cachedInfo ?: synchronized(this) {
        cachedInfo ?: readActiveSource().let { source ->
            SiteDatabaseInfo(
                version = SiteManifestParser.version(source),
                siteCount = SiteManifestParser.parse(source).size,
                updatedAt = installedFile.takeIf(File::exists)?.lastModified(),
                isBundled = !installedFile.exists()
            ).also { cachedInfo = it }
        }
    }

    override fun install(source: String): SiteDatabaseInfo {
        val definitions = SiteManifestParser.parse(source)
        val temporaryFile = File(context.filesDir, "site-data.json.tmp")
        try {
            FileOutputStream(temporaryFile).use { output ->
                output.write(source.toByteArray(StandardCharsets.UTF_8))
                output.fd.sync()
            }
            Files.move(
                temporaryFile.toPath(),
                installedFile.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        } finally {
            if (temporaryFile.exists()) temporaryFile.delete()
        }
        return SiteDatabaseInfo(
            version = SiteManifestParser.version(source),
            siteCount = definitions.size,
            updatedAt = installedFile.lastModified(),
            isBundled = false
        ).also { cachedInfo = it }
    }

    private fun readActiveSource(): String =
        if (installedFile.exists()) {
            installedFile.readText(StandardCharsets.UTF_8)
        } else {
            context.assets.open("data.json").bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
        }
}

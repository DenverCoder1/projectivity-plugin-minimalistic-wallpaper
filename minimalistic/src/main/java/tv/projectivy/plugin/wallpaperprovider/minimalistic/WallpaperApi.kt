package tv.projectivy.plugin.wallpaperprovider.minimalistic

import android.util.Log
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import tv.projectivy.plugin.wallpaperprovider.api.Wallpaper
import tv.projectivy.plugin.wallpaperprovider.api.WallpaperType

private const val WALLPAPER_API_BASE_URL = "https://minimalistic-wallpaper.demolab.com/"
private const val WALLPAPER_COLLECTION_URL =
    "https://cdn.jsdelivr.net/gh/DenverCoder1/minimalistic-wallpaper-collection@main/api/generated/images.json"
private const val WALLPAPER_PAGE_PREFIX = "https://minimalistic-wallpaper.demolab.com/#"
private val wallpaperApiJson = Json { ignoreUnknownKeys = true }

@Serializable
internal data class WallpaperApiResponse(val wallpapers: List<WallpaperApiEntry>)

@Serializable
internal data class WallpaperApiEntry(
    val filename: String,
    val author: String,
    val title: String,
    @SerialName("source_url") val sourceUrl: String
)

@Serializable
internal data class FallbackWallpaper(
    val name: String,
    @SerialName("download_url") val downloadUrl: String
)

internal fun loadRandomWallpapers(
    count: Int,
    showActionButton: Boolean,
    onPrimaryFailure: (IOException) -> Unit = {
        Log.w("WallpaperProvider", "Wallpaper API failed; using collection fallback", it)
    },
    fetchJson: (URL) -> String = ::fetchWallpaperJson
): List<Wallpaper> {
    require(count > 0)
    val requestUrl = URL(
        "$WALLPAPER_API_BASE_URL?random=${UUID.randomUUID()}&response=json&count=$count"
    )
    val primaryFailure = try {
        val response = wallpaperApiJson.decodeFromString<WallpaperApiResponse>(fetchJson(requestUrl))
        val wallpapers = response.wallpapers
            .distinctBy { it.sourceUrl }
            .take(count)
            .map { it.toWallpaper(showActionButton) }
        if (wallpapers.size != count) {
            throw IOException("Wallpaper API returned only ${wallpapers.size} unique wallpapers for count $count")
        }
        return wallpapers
    } catch (e: SerializationException) {
        IOException("Invalid wallpaper API response", e)
    } catch (e: IOException) {
        e
    }
    onPrimaryFailure(primaryFailure)

    return try {
        val fallbackWallpapers = wallpaperApiJson
            .decodeFromString<List<FallbackWallpaper>>(fetchJson(URL(WALLPAPER_COLLECTION_URL)))
            .shuffled()
            .distinctBy { it.downloadUrl }
            .take(count)
            .map { it.toWallpaper(showActionButton) }
        if (fallbackWallpapers.isEmpty()) {
            throw IOException("Wallpaper collection fallback returned no wallpapers")
        }
        fallbackWallpapers
    } catch (e: SerializationException) {
        throw IOException("Invalid wallpaper collection fallback response", e).also {
            it.addSuppressed(primaryFailure)
        }
    } catch (e: IOException) {
        throw e.also { it.addSuppressed(primaryFailure) }
    }
}

private fun FallbackWallpaper.toWallpaper(showActionButton: Boolean): Wallpaper =
    createWallpaper(
        filename = name,
        imageUrl = downloadUrl,
        sourceUrl = downloadUrl,
        title = name,
        author = "minimalistic-wallpaper.demolab.com",
        showActionButton = showActionButton
    )

private fun WallpaperApiEntry.toWallpaper(showActionButton: Boolean): Wallpaper {
    val encodedFilename = URLEncoder.encode(filename, Charsets.UTF_8.name()).replace("+", "%20")
    val wallpaperPage = "$WALLPAPER_PAGE_PREFIX$encodedFilename"
    return createWallpaper(
        filename = filename,
        imageUrl = sourceUrl,
        sourceUrl = wallpaperPage,
        title = title,
        author = author,
        showActionButton = showActionButton
    )
}

private fun createWallpaper(
    filename: String,
    imageUrl: String,
    sourceUrl: String,
    title: String,
    author: String,
    showActionButton: Boolean
): Wallpaper {
    val imageUri = validateWallpaperUrl(filename, imageUrl)
    validateWallpaperUrl(filename, sourceUrl)
    return Wallpaper(
        uri = imageUri.toASCIIString(),
        type = WallpaperType.IMAGE,
        source = sourceUrl,
        title = title,
        author = author
    ).withActionButton(showActionButton)
}

private fun validateWallpaperUrl(filename: String, url: String): URI {
    val uri = try {
        URI(url)
    } catch (e: URISyntaxException) {
        throw IOException("Invalid wallpaper URL: $url", e)
    }
    if (uri.scheme !in listOf("http", "https") || uri.host.isNullOrEmpty() || filename.isBlank()) {
        throw IOException("Invalid wallpaper details: $filename, $url")
    }
    return uri
}

internal fun fetchWallpaperJson(requestUrl: URL): String {
    val connection = requestUrl.openConnection() as HttpURLConnection
    try {
        connection.requestMethod = "GET"
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000

        val status = connection.responseCode
        if (status !in 200..299) {
            throw IOException("Unexpected wallpaper API response: HTTP $status")
        }
        return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    } finally {
        connection.disconnect()
    }
}

package tv.projectivy.plugin.wallpaperprovider.minimalistic

import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.os.IBinder
import android.util.Log
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import kotlinx.serialization.SerialName
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tv.projectivy.plugin.wallpaperprovider.api.Event
import tv.projectivy.plugin.wallpaperprovider.api.IWallpaperProviderService
import tv.projectivy.plugin.wallpaperprovider.api.Wallpaper
import tv.projectivy.plugin.wallpaperprovider.api.WallpaperType

private val wallpaperApiJson = Json { ignoreUnknownKeys = true }
private const val WALLPAPER_PAGE_PREFIX = "https://minimalistic-wallpaper.demolab.com/#"

class WallpaperProviderService : Service() {
    private lateinit var cache: WallpaperCache
    private lateinit var cacheStorage: SharedPreferences

    override fun onCreate() {
        super.onCreate()
        PreferencesManager.init(this)
        cacheStorage = getSharedPreferences(CACHE_PREFERENCES, MODE_PRIVATE)
        cache = WallpaperCache(
            read = { cacheStorage.getString("wallpapers", null) },
            write = { cacheStorage.edit().putString("wallpapers", it).apply() },
            now = System::currentTimeMillis,
            fetch = { count -> loadRandomWallpapers(count, false) }
        )
    }

    override fun onBind(intent: Intent): IBinder = binder

    private val binder = object : IWallpaperProviderService.Stub() {
        override fun getWallpapers(event: Event?): List<Wallpaper> {
            if (event !is Event.TimeElapsed) return emptyList()

            val showActionButton = PreferencesManager[
                PreferencesManager.SHOW_ACTION_BUTTON,
                PreferencesManager.DEFAULT_SHOW_ACTION_BUTTON
            ]
            val wallpaperCount = PreferencesManager.wallpaperCount
            val forceRefresh = cacheStorage.getBoolean(FORCE_REFRESH_KEY, false)
            val wallpapers = try {
                cache.get(wallpaperCount, PreferencesManager.cacheDurationHours, forceRefresh)
            } catch (e: IOException) {
                if (forceRefresh) {
                    recordManualFetchResult(0, wallpaperCount)
                }
                throw e
            }
            if (forceRefresh) {
                recordManualFetchResult(wallpapers.size, wallpaperCount)
            }
            return wallpapers
                .map { it.withActionButton(showActionButton) }
        }

        override fun getPreferences(): String = PreferencesManager.export()

        override fun setPreferences(params: String) {
            PreferencesManager.import(params)
        }
    }

    private fun recordManualFetchResult(fetchedCount: Int, requestedCount: Int) {
        cacheStorage.edit()
            .remove(FORCE_REFRESH_KEY)
            .putString(FETCH_RESULT_KEY, "$fetchedCount:$requestedCount")
            .apply()
    }

    internal companion object {
        const val CACHE_PREFERENCES = "wallpaper_cache"
        const val FORCE_REFRESH_KEY = "force_refresh"
        const val FETCH_RESULT_KEY = "manual_fetch_result"
    }
}

internal fun Wallpaper.withActionButton(showActionButton: Boolean): Wallpaper =
    copy(actionUri = if (showActionButton) source ?: uri else null)

@Serializable
internal data class CachedWallpaper(
    val uri: String,
    val title: String?,
    val source: String? = null,
    val author: String? = null
)

@Serializable
internal data class CachedWallpapers(val fetchedAt: Long, val wallpapers: List<CachedWallpaper>)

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

internal class WallpaperCache(
    private val read: () -> String?,
    private val write: (String?) -> Unit,
    private val now: () -> Long,
    private val fetch: (Int) -> List<Wallpaper>
) {
    @Synchronized
    fun get(count: Int, durationHours: Int, forceRefresh: Boolean = false): List<Wallpaper> {
        require(count in 1..PreferencesManager.MAX_WALLPAPER_COUNT)
        require(durationHours in PreferencesManager.MIN_CACHE_DURATION_HOURS..PreferencesManager.MAX_CACHE_DURATION_HOURS)
        val currentTime = now()
        val cached = read()?.let {
            try {
                Json.decodeFromString<CachedWallpapers>(it)
            } catch (e: SerializationException) {
                Log.e("WallpaperCache", "Invalid cached wallpapers", e)
                null
            } catch (e: IllegalArgumentException) {
                Log.e("WallpaperCache", "Invalid cached wallpapers", e)
                null
            }
        }
        if (!forceRefresh && cached != null && cached.wallpapers.size == count &&
            currentTime >= cached.fetchedAt &&
            currentTime - cached.fetchedAt < durationHours * 3_600_000L
        ) {
            val normalizedWallpapers = cached.wallpapers.map {
                if (it.uri.startsWith(WALLPAPER_PAGE_PREFIX) && it.source != null) {
                    it.copy(uri = it.source, source = it.uri)
                } else {
                    it
                }
            }
            if (normalizedWallpapers != cached.wallpapers) {
                write(Json.encodeToString(cached.copy(wallpapers = normalizedWallpapers)))
            }
            return normalizedWallpapers.map {
                Wallpaper(
                    uri = it.uri,
                    title = it.title,
                    source = it.source ?: it.uri,
                    author = it.author ?: "minimalistic-wallpaper.demolab.com"
                )
            }
        }

        val wallpapers = fetch(count)
        if (wallpapers.size == count) {
            val entry = CachedWallpapers(
                now(),
                wallpapers.map { CachedWallpaper(it.uri, it.title, it.source, it.author) }
            )
            write(Json.encodeToString(entry))
        }
        return wallpapers
    }
}

internal fun loadRandomWallpapers(
    count: Int,
    showActionButton: Boolean,
    onPrimaryFailure: (IOException) -> Unit = {
        Log.w("WallpaperProvider", "Wallpaper API failed; using collection fallback", it)
    },
    fetchJson: (URL) -> String = ::fetchWallpaperJson
): List<Wallpaper> {
    require(count > 0)
    val url = URL(
        "https://minimalistic-wallpaper.demolab.com/?random=${UUID.randomUUID()}&response=json&count=$count"
    )
    val primaryFailure = try {
        val response = wallpaperApiJson.decodeFromString<WallpaperApiResponse>(fetchJson(url))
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
        val fallbackUrl = URL(
            "https://cdn.jsdelivr.net/gh/DenverCoder1/minimalistic-wallpaper-collection@main/api/generated/images.json"
        )
        val fallbackWallpapers = wallpaperApiJson.decodeFromString<List<FallbackWallpaper>>(fetchJson(fallbackUrl))
        val wallpapers = fallbackWallpapers
            .shuffled()
            .distinctBy { it.downloadUrl }
            .take(count)
            .map { it.toWallpaper(showActionButton) }
        if (wallpapers.isEmpty()) {
            throw IOException("Wallpaper collection fallback returned no wallpapers")
        }
        wallpapers
    } catch (e: SerializationException) {
        val error = IOException("Invalid wallpaper collection fallback response", e)
        error.addSuppressed(primaryFailure)
        throw error
    } catch (e: IOException) {
        e.addSuppressed(primaryFailure)
        throw e
    }
}

private fun FallbackWallpaper.toWallpaper(showActionButton: Boolean): Wallpaper =
    toWallpaper(name, downloadUrl, showActionButton)

private fun WallpaperApiEntry.toWallpaper(showActionButton: Boolean): Wallpaper {
    validateWallpaperDetails(filename, sourceUrl)
    val encodedFilename = URLEncoder.encode(filename, Charsets.UTF_8.name()).replace("+", "%20")
    val wallpaperPage = "$WALLPAPER_PAGE_PREFIX$encodedFilename"
    return Wallpaper(
        uri = sourceUrl,
        type = WallpaperType.IMAGE,
        source = wallpaperPage,
        title = title,
        author = author
    ).withActionButton(showActionButton)
}

private fun toWallpaper(filename: String, sourceUrl: String, showActionButton: Boolean): Wallpaper {
    val uri = validateWallpaperDetails(filename, sourceUrl)
    val wallpaperUrl = uri.toASCIIString()
    return Wallpaper(
        uri = wallpaperUrl,
        type = WallpaperType.IMAGE,
        source = wallpaperUrl,
        title = filename,
        author = "minimalistic-wallpaper.demolab.com"
    ).withActionButton(showActionButton)
}

private fun validateWallpaperDetails(filename: String, sourceUrl: String): URI {
    val uri = try {
        URI(sourceUrl)
    } catch (e: URISyntaxException) {
        throw IOException("Invalid wallpaper URL: $sourceUrl", e)
    }
    if (uri.scheme !in listOf("http", "https") || uri.host.isNullOrEmpty() || filename.isBlank()) {
        throw IOException("Invalid wallpaper details: $filename, $sourceUrl")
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

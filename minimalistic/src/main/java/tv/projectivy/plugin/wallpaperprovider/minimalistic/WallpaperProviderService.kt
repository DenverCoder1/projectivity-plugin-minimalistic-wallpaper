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
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tv.projectivy.plugin.wallpaperprovider.api.Event
import tv.projectivy.plugin.wallpaperprovider.api.IWallpaperProviderService
import tv.projectivy.plugin.wallpaperprovider.api.Wallpaper
import tv.projectivy.plugin.wallpaperprovider.api.WallpaperType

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
            fetch = { count -> loadRandomWallpapers(count, false, ::resolveWallpaper) }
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
                .map { it.copy(actionUri = if (showActionButton) it.uri else null) }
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

@Serializable
internal data class CachedWallpaper(val uri: String, val title: String?)

@Serializable
internal data class CachedWallpapers(val fetchedAt: Long, val wallpapers: List<CachedWallpaper>)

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
            return cached.wallpapers.map {
                Wallpaper(uri = it.uri, title = it.title, source = it.uri, author = "minimalistic-wallpaper.demolab.com")
            }
        }

        val wallpapers = fetch(count)
        if (wallpapers.size == count) {
            val entry = CachedWallpapers(now(), wallpapers.map { CachedWallpaper(it.uri, it.title) })
            write(Json.encodeToString(entry))
        }
        return wallpapers
    }
}

internal fun loadRandomWallpapers(
    count: Int,
    showActionButton: Boolean,
    resolver: (URL) -> Pair<String, String>
): List<Wallpaper> {
    require(count > 0)
    val executor = Executors.newFixedThreadPool(count)
    try {
        val futures = List(count) {
            executor.submit(Callable<Wallpaper?> {
                try {
                    val url = URL(
                        "https://minimalistic-wallpaper.demolab.com/?random=${UUID.randomUUID()}"
                    )
                    val (uri, title) = resolver(url)
                    Wallpaper(
                        uri = uri,
                        type = WallpaperType.IMAGE,
                        source = uri,
                        title = title,
                        author = "minimalistic-wallpaper.demolab.com",
                        actionUri = if (showActionButton) uri else null
                    )
                } catch (e: IOException) {
                    Log.e("WallpaperProvider", "Failed to resolve random wallpaper", e)
                    null
                }
            })
        }
        return futures.mapNotNull { it.get() }
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        throw IOException("Interrupted while resolving random wallpapers", e)
    } finally {
        executor.shutdownNow()
    }
}

internal fun resolveWallpaper(requestUrl: URL): Pair<String, String> {
    val connection = requestUrl.openConnection() as HttpURLConnection
    try {
        connection.requestMethod = "HEAD"
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000

        val status = connection.responseCode
        if (status !in listOf(301, 302, 303, 307, 308)) {
            throw IOException("Unexpected wallpaper response: HTTP $status")
        }
        val location = connection.getHeaderField("Location")
            ?: throw IOException("Wallpaper redirect has no Location header")
        val uri = try {
            requestUrl.toURI().resolve(URI(location))
        } catch (e: URISyntaxException) {
            throw IOException("Invalid wallpaper redirect URL", e)
        } catch (e: IllegalArgumentException) {
            throw IOException("Invalid wallpaper redirect URL", e)
        }
        if (uri.scheme !in listOf("http", "https") || uri.host.isNullOrEmpty()) {
            throw IOException("Invalid wallpaper redirect URL: $uri")
        }
        val path = uri.path
        if (path.isNullOrEmpty() || path.endsWith('/')) {
            throw IOException("Wallpaper redirect URL has no filename: $uri")
        }
        return uri.toASCIIString() to path.substringAfterLast('/')
    } finally {
        connection.disconnect()
    }
}

package tv.projectivy.plugin.wallpaperprovider.minimalistic

import android.util.Log
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import tv.projectivy.plugin.wallpaperprovider.api.Wallpaper

private const val WALLPAPER_PAGE_PREFIX = "https://minimalistic-wallpaper.demolab.com/#"

@Serializable
internal data class CachedWallpaper(
    val uri: String,
    val title: String?,
    val source: String? = null,
    val author: String? = null
)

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
        require(
            durationHours in PreferencesManager.MIN_CACHE_DURATION_HOURS..
                PreferencesManager.MAX_CACHE_DURATION_HOURS
        )

        val currentTime = now()
        val cached = readCached()
        if (!forceRefresh && cached != null && cached.isFresh(currentTime, count, durationHours)) {
            return cached.wallpapers
                .map(CachedWallpaper::normalizeLegacyUrls)
                .also { normalized ->
                    if (normalized != cached.wallpapers) {
                        write(Json.encodeToString(cached.copy(wallpapers = normalized)))
                    }
                }
                .map(CachedWallpaper::toWallpaper)
        }

        return fetch(count).also { wallpapers ->
            if (wallpapers.size == count) {
                write(
                    Json.encodeToString(
                        CachedWallpapers(
                            fetchedAt = now(),
                            wallpapers = wallpapers.map(Wallpaper::toCachedWallpaper)
                        )
                    )
                )
            }
        }
    }

    private fun readCached(): CachedWallpapers? =
        read()?.let { serialized ->
            try {
                Json.decodeFromString<CachedWallpapers>(serialized)
            } catch (e: SerializationException) {
                Log.e("WallpaperCache", "Invalid cached wallpapers", e)
                null
            } catch (e: IllegalArgumentException) {
                Log.e("WallpaperCache", "Invalid cached wallpapers", e)
                null
            }
        }
}

private fun CachedWallpapers.isFresh(
    currentTime: Long,
    count: Int,
    durationHours: Int
): Boolean =
    wallpapers.size == count &&
        currentTime >= fetchedAt &&
        currentTime - fetchedAt < durationHours * 3_600_000L

private fun CachedWallpaper.normalizeLegacyUrls(): CachedWallpaper =
    if (uri.startsWith(WALLPAPER_PAGE_PREFIX) && source != null) {
        copy(uri = source, source = uri)
    } else {
        this
    }

private fun CachedWallpaper.toWallpaper(): Wallpaper =
    Wallpaper(
        uri = uri,
        title = title,
        source = source ?: uri,
        author = author ?: "minimalistic-wallpaper.demolab.com"
    )

private fun Wallpaper.toCachedWallpaper(): CachedWallpaper =
    CachedWallpaper(uri = uri, title = title, source = source, author = author)

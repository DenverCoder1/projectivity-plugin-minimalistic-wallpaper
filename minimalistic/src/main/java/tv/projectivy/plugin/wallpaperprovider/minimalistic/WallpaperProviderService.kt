package tv.projectivy.plugin.wallpaperprovider.minimalistic

import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.os.IBinder
import java.io.IOException
import tv.projectivy.plugin.wallpaperprovider.api.Event
import tv.projectivy.plugin.wallpaperprovider.api.IWallpaperProviderService
import tv.projectivy.plugin.wallpaperprovider.api.Wallpaper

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

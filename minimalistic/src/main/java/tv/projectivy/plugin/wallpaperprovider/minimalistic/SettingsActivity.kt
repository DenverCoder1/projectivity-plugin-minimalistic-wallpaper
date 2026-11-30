package tv.projectivy.plugin.wallpaperprovider.minimalistic

import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import androidx.leanback.app.GuidedStepSupportFragment
import tv.projectivy.plugin.wallpaperprovider.api.WallpaperProviderContract

class SettingsActivity : FragmentActivity() {
    private val cacheStorage by lazy {
        getSharedPreferences(WallpaperProviderService.CACHE_PREFERENCES, MODE_PRIVATE)
    }

    private val fetchResultListener = SharedPreferences.OnSharedPreferenceChangeListener { preferences, key ->
        if (key == WallpaperProviderService.FETCH_RESULT_KEY) {
            preferences.getString(WallpaperProviderService.FETCH_RESULT_KEY, null)?.let(::showFetchResult)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PreferencesManager.init(this)

        if (!packageManager.isApplicationInstalled(PROJECTIVY_PACKAGE_ID)) {
            Toast.makeText(this, R.string.projectivy_not_installed, Toast.LENGTH_LONG).show()
        }

        val fragment: GuidedStepSupportFragment = SettingsFragment()
        if (savedInstanceState == null) {
            GuidedStepSupportFragment.addAsRoot(this, fragment, android.R.id.content)
        }
    }

    override fun onStart() {
        super.onStart()
        cacheStorage.registerOnSharedPreferenceChangeListener(fetchResultListener)
    }

    override fun onStop() {
        cacheStorage.unregisterOnSharedPreferenceChangeListener(fetchResultListener)
        super.onStop()
    }

    private fun showFetchResult(result: String) {
        val (fetchedCount, requestedCount) = result.split(':').let { parts ->
            val fetched = parts.getOrNull(0)?.toIntOrNull() ?: return
            val requested = parts.getOrNull(1)?.toIntOrNull() ?: return
            fetched to requested
        }
        val message = when {
            fetchedCount == requestedCount && requestedCount > 0 -> getString(R.string.fetch_new_wallpapers_success)
            fetchedCount > 0 -> getString(R.string.fetch_new_wallpapers_incomplete, fetchedCount, requestedCount)
            else -> getString(R.string.fetch_new_wallpapers_failed)
        }
        runOnUiThread {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
    }


    // Call this method to inform Projectivy that it needs to request new wallpapers because the settings have changed
    // Note : if the settings have been opened from Projectivy Settings>Appearance>Wallpaper, this call is not needed.
    fun requestWallpaperUpdate(forceRefresh: Boolean = false) {
        if (forceRefresh) {
            cacheStorage.edit()
                .remove(WallpaperProviderService.FETCH_RESULT_KEY)
                .putBoolean(WallpaperProviderService.FORCE_REFRESH_KEY, true)
                .apply()
        }

        val intent = Intent(WallpaperProviderContract.ACTION_WALLPAPER_PROVIDER_UPDATED).apply {
            `package` = PROJECTIVY_PACKAGE_ID

            putExtra(WallpaperProviderContract.EXTRA_PROVIDER_ID, getString(R.string.plugin_uuid))
            putExtra(WallpaperProviderContract.EXTRA_UPDATE_REASON, WallpaperProviderContract.UpdateReason.PREFS_CHANGED)
        }

        sendBroadcast(intent)
    }

    fun PackageManager.isApplicationInstalled(packageName: String): Boolean {
        return try {
            getApplicationInfo(packageName, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    companion object {
        private const val PROJECTIVY_PACKAGE_ID = "com.spocky.projengmenu"
    }
}
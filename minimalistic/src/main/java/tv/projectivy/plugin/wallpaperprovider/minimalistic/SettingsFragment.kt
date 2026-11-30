package tv.projectivy.plugin.wallpaperprovider.minimalistic


import android.os.Bundle
import android.text.InputType
import android.widget.Toast
import androidx.appcompat.content.res.AppCompatResources
import androidx.leanback.app.GuidedStepSupportFragment
import androidx.leanback.widget.GuidedAction
import androidx.leanback.widget.GuidanceStylist.Guidance

class SettingsFragment : GuidedStepSupportFragment() {
    override fun onCreateGuidance(savedInstanceState: Bundle?): Guidance {
        return Guidance(
            getString(R.string.plugin_name),
            "v${BuildConfig.VERSION_NAME}\n\n${getString(R.string.plugin_description)}",
            getString(R.string.settings),
            AppCompatResources.getDrawable(requireActivity(), R.drawable.ic_plugin)
        )
    }

    override fun onCreateActions(actions: MutableList<GuidedAction>, savedInstanceState: Bundle?) {
        actions.add(numberAction(WALLPAPER_COUNT_ID, R.string.wallpaper_count, PreferencesManager.wallpaperCount))
        actions.add(numberAction(CACHE_DURATION_ID, R.string.cache_duration, PreferencesManager.cacheDurationHours))
        actions.add(
            GuidedAction.Builder(requireContext())
                .id(SHOW_ACTION_BUTTON_ID)
                .title(R.string.show_action_button)
                .checkSetId(GuidedAction.CHECKBOX_CHECK_SET_ID)
                .checked(
                    PreferencesManager[
                        PreferencesManager.SHOW_ACTION_BUTTON,
                        PreferencesManager.DEFAULT_SHOW_ACTION_BUTTON
                    ]
                )
                .build()
        )
        actions.add(
            GuidedAction.Builder(requireContext())
                .id(FETCH_NEW_WALLPAPERS_ID)
                .title(R.string.fetch_new_wallpapers)
                .description(R.string.fetch_new_wallpapers_description)
                .build()
        )
    }

    private fun numberAction(id: Long, title: Int, value: Int): GuidedAction =
        GuidedAction.Builder(requireContext())
            .id(id)
            .title(title)
            .description(value.toString())
            .editDescription(value.toString())
            .descriptionEditable(true)
            .descriptionEditInputType(InputType.TYPE_CLASS_NUMBER)
            .build()

    override fun onGuidedActionClicked(action: GuidedAction) {
        when (action.id) {
            SHOW_ACTION_BUTTON_ID -> {
                PreferencesManager[PreferencesManager.SHOW_ACTION_BUTTON] = action.isChecked
                (requireActivity() as SettingsActivity).requestWallpaperUpdate()
            }
            FETCH_NEW_WALLPAPERS_ID -> (requireActivity() as SettingsActivity).requestWallpaperUpdate(forceRefresh = true)
        }
    }

    override fun onGuidedActionEditedAndProceed(action: GuidedAction): Long {
        val (key, previous, range, error) = when (action.id) {
            WALLPAPER_COUNT_ID -> Setting(
                PreferencesManager.WALLPAPER_COUNT, PreferencesManager.wallpaperCount,
                1..PreferencesManager.MAX_WALLPAPER_COUNT, R.string.invalid_wallpaper_count
            )
            CACHE_DURATION_ID -> Setting(
                PreferencesManager.CACHE_DURATION_HOURS, PreferencesManager.cacheDurationHours,
                PreferencesManager.MIN_CACHE_DURATION_HOURS..PreferencesManager.MAX_CACHE_DURATION_HOURS, R.string.invalid_cache_duration
            )
            else -> return super.onGuidedActionEditedAndProceed(action)
        }
        val value = action.editDescription?.toString()?.toIntOrNull()
        if (value == null || value !in range) {
            Toast.makeText(requireContext(), error, Toast.LENGTH_LONG).show()
            action.description = previous.toString()
            action.editDescription = previous.toString()
        } else {
            PreferencesManager[key] = value
            action.description = value.toString()
            action.editDescription = value.toString()
            if (value != previous) (requireActivity() as SettingsActivity).requestWallpaperUpdate()
        }
        notifyActionChanged(findActionPositionById(action.id))
        return GuidedAction.ACTION_ID_CURRENT
    }

    private data class Setting(val key: String, val previous: Int, val range: IntRange, val error: Int)

    private companion object {
        const val SHOW_ACTION_BUTTON_ID = 1L
        const val WALLPAPER_COUNT_ID = 2L
        const val CACHE_DURATION_ID = 3L
        const val FETCH_NEW_WALLPAPERS_ID = 4L
    }
}

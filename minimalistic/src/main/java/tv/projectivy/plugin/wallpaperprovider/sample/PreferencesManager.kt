package tv.projectivy.plugin.wallpaperprovider.minimalistic

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.preference.PreferenceManager
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import kotlin.collections.all
import kotlin.collections.component1
import kotlin.collections.component2
import kotlin.collections.forEach
import kotlin.collections.mapTo

object PreferencesManager {
    const val SHOW_ACTION_BUTTON = "show_action_button"
    const val DEFAULT_SHOW_ACTION_BUTTON = true
    const val WALLPAPER_COUNT = "wallpaper_count"
    const val DEFAULT_WALLPAPER_COUNT = 6
    const val MAX_WALLPAPER_COUNT = 100
    const val CACHE_DURATION_HOURS = "cache_duration_hours"
    const val MIN_CACHE_DURATION_HOURS = 1
    const val DEFAULT_CACHE_DURATION_HOURS = 1
    const val MAX_CACHE_DURATION_HOURS = 8760

    lateinit var preferences: SharedPreferences

    fun init(context: Context) {
        preferences = PreferenceManager.getDefaultSharedPreferences(context)
    }

    val wallpaperCount: Int
        get() = boundedInt(WALLPAPER_COUNT, DEFAULT_WALLPAPER_COUNT, 1..MAX_WALLPAPER_COUNT)

    val cacheDurationHours: Int
        get() = boundedInt(CACHE_DURATION_HOURS, DEFAULT_CACHE_DURATION_HOURS, MIN_CACHE_DURATION_HOURS..MAX_CACHE_DURATION_HOURS)

    private fun boundedInt(key: String, default: Int, range: IntRange): Int {
        val value = try {
            preferences.getInt(key, default)
        } catch (e: ClassCastException) {
            Log.e("PreferencesManager", "Invalid type for $key", e)
            return default
        }
        if (value !in range) {
            Log.e("PreferencesManager", "Invalid value for $key: $value")
            return default
        }
        return value
    }

    private val json by lazy {
        Json {
            ignoreUnknownKeys = true
            isLenient = true
            allowTrailingComma = true
        }
    }

    private inline fun SharedPreferences.edit(operation: (SharedPreferences.Editor) -> Unit) {
        val editor = this.edit()
        operation(editor)
        editor.apply()
    }

    operator fun set(key: String, value: Any?) =
        when (value) {
            is String? -> preferences.edit { it.putString(key, value) }
            is Int -> preferences.edit { it.putInt(key, value) }
            is Boolean -> preferences.edit { it.putBoolean(key, value) }
            is Float -> preferences.edit { it.putFloat(key, value) }
            is Long -> preferences.edit { it.putLong(key, value) }
            else -> throw UnsupportedOperationException("Not yet implemented")
        }

    inline operator fun <reified T : Any> get(
        key: String,
        defaultValue: T? = null
    ): T =
        when (T::class) {
            String::class -> preferences.getString(key, defaultValue as String? ?: "") as T
            Int::class -> preferences.getInt(key, defaultValue as? Int ?: -1) as T
            Boolean::class -> preferences.getBoolean(key, defaultValue as? Boolean ?: false) as T
            Float::class -> preferences.getFloat(key, defaultValue as? Float ?: -1f) as T
            Long::class -> preferences.getLong(key, defaultValue as? Long ?: -1) as T
            else -> throw UnsupportedOperationException("Not yet implemented")
        }

    fun export(): String {
        return convertSharedPreferencesToJson(preferences)
    }

    fun import(prefs: String): Boolean {
        try {
            importPreferencesFromJson(preferences, prefs)
        } catch (e: Exception) {
            Log.e("import", "Error importing preferences", e)
            return false
        }
        return true
    }

    private fun convertSharedPreferencesToJson(sharedPreferences: SharedPreferences): String {
        val prefsJsonObject = buildJsonObject {
            sharedPreferences.all.forEach { (key, value) ->
                when (value) {
                    is Int -> put(key, JsonPrimitive(value))
                    is Long -> put(key, JsonPrimitive(value))
                    is Float -> put(key, JsonPrimitive(value))
                    is Boolean -> put(key, JsonPrimitive(value))
                    is String -> put(key, JsonPrimitive(value))
                    is Set<*> -> if (value.all { it is String }) {
                        put(key, JsonArray(value.map { JsonPrimitive(it as String) }))
                    } else {
                        throw IllegalArgumentException("Unsupported set type")
                    }
                    else -> throw IllegalArgumentException("Unsupported preference type ${value?.javaClass} for key $key")
                }
            }
        }
        return prefsJsonObject.toString()
    }

    private fun importPreferencesFromJson(sharedPreferences: SharedPreferences, jsonString: String) {
        val jsonElement = json.parseToJsonElement(jsonString)

        if (jsonElement is JsonObject) {
            val editor = sharedPreferences.edit()
            jsonElement.forEach { (key, value) ->
                val range = when (key) {
                    WALLPAPER_COUNT -> 1..MAX_WALLPAPER_COUNT
                    CACHE_DURATION_HOURS -> MIN_CACHE_DURATION_HOURS..MAX_CACHE_DURATION_HOURS
                    else -> null
                }
                if (range != null) {
                    val number = (value as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
                    require(number != null && number in range) { "Invalid value for $key" }
                }
                when (value) {
                    is JsonPrimitive -> {
                        when {
                            value.isString -> editor.putString(key, value.content)
                            value.booleanOrNull != null -> editor.putBoolean(key, value.boolean)
                            value.intOrNull != null -> editor.putInt(key, value.int)
                            value.floatOrNull != null -> editor.putFloat(key, value.float)
                            value.longOrNull != null -> editor.putLong(key, value.long)
                        }
                    }

                    is JsonArray if value.all { it is JsonPrimitive && it.isString } -> {
                        val set = value.mapTo(mutableSetOf()) { it.jsonPrimitive.content }
                        editor.putStringSet(key, set)
                    }

                    else -> throw IllegalArgumentException("Unsupported JSON element type for key $key")
                }
            }
            editor.apply()
        } else {
            throw IllegalArgumentException("Expected JSON object for preferences import")
        }
    }
}
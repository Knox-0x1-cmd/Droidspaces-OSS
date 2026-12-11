package com.droidspaces.app.util

import android.content.Context
import android.content.SharedPreferences
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/**
 * The app's SharedPreferences, one slot per property. Writes use apply().
 *
 * This fork only keeps the settings the PRoot screens read: setup progress,
 * theme, terminal appearance and the rootfs repository list. Everything the
 * native backend cached (root status, SELinux, host capabilities, container
 * OS info) is gone with the backend.
 */
class PreferencesManager private constructor(context: Context) {
    val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** A slot whose type follows its default. */
    @Suppress("UNCHECKED_CAST")
    private fun <T> pref(key: String, default: T) = object : ReadWriteProperty<Any?, T> {
        override fun getValue(thisRef: Any?, property: KProperty<*>): T = when (default) {
            is Boolean -> prefs.getBoolean(key, default) as T
            is Int -> prefs.getInt(key, default) as T
            is String -> (prefs.getString(key, default) ?: default) as T
            else -> prefs.getString(key, null) as T
        }

        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            prefs.edit().apply {
                when (value) {
                    is Boolean -> putBoolean(key, value)
                    is Int -> putInt(key, value)
                    is String -> putString(key, value)
                    else -> remove(key)
                }
            }.apply()
        }
    }

    var isSetupCompleted: Boolean by pref(KEY_SETUP_COMPLETED, false)

    // Theme preferences
    var followSystemTheme: Boolean by pref(KEY_FOLLOW_SYSTEM_THEME, true)

    var darkTheme: Boolean by pref(KEY_DARK_THEME, false)

    var amoledMode: Boolean by pref(KEY_AMOLED_MODE, false)

    var useDynamicColor: Boolean by pref(KEY_USE_DYNAMIC_COLOR, true)

    var themePalette: String by pref(KEY_THEME_PALETTE, "default")

    // Terminal preferences
    var terminalFontSizePx: Int by pref(KEY_TERMINAL_FONT_SIZE, 30)

    var terminalFontFile: String by pref(KEY_TERMINAL_FONT_FILE, "")

    var terminalDarkTheme: Boolean by pref(KEY_TERMINAL_DARK_THEME, true)

    var terminalConfirmClose: Boolean by pref(KEY_TERMINAL_CONFIRM_CLOSE, true)

    var terminalTapKeyboard: Boolean by pref(KEY_TERMINAL_TAP_KEYBOARD, true)

    var terminalKeyboardButtonLeft: Boolean by pref(KEY_TERMINAL_KEYBOARD_LEFT, false)

    // Rootfs catalogs. A 32-bit userspace on a 64-bit kernel can run arm64 images.
    var treatAs64Bit: Boolean by pref(KEY_TREAT_AS_64BIT, false)

    fun getCustomRepos(): List<Pair<String, String>> {
        val raw = prefs.getString(KEY_CUSTOM_REPOS, null) ?: return emptyList()
        return try {
            val arr = org.json.JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(obj.optString("name", "") to obj.optString("url", ""))
                }
            }.filter { it.first.isNotBlank() && it.second.isNotBlank() }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun addCustomRepo(name: String, url: String) {
        // Only HTTPS repos, the rootfs manifest and payload must not be MITM-able.
        if (!url.startsWith("https://", ignoreCase = true)) return
        val current = getCustomRepos().toMutableList()
        if (current.any { it.second == url }) return
        current.add(name to url)
        saveCustomRepos(current)
    }

    fun removeCustomRepo(url: String) {
        saveCustomRepos(getCustomRepos().filter { it.second != url })
    }

    private fun saveCustomRepos(repos: List<Pair<String, String>>) {
        val arr = org.json.JSONArray()
        repos.forEach { (name, url) ->
            arr.put(org.json.JSONObject().apply {
                put("name", name)
                put("url", url)
            })
        }
        prefs.edit().putString(KEY_CUSTOM_REPOS, arr.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "droidspaces_prefs"
        private const val KEY_SETUP_COMPLETED = "setup_completed"
        private const val KEY_FOLLOW_SYSTEM_THEME = "follow_system_theme"
        private const val KEY_DARK_THEME = "dark_theme"
        private const val KEY_AMOLED_MODE = "amoled_mode"
        private const val KEY_USE_DYNAMIC_COLOR = "use_dynamic_color"
        private const val KEY_TERMINAL_DARK_THEME = "terminal_dark_theme"
        private const val KEY_TERMINAL_FONT_SIZE = "terminal_font_size_px"
        private const val KEY_TERMINAL_FONT_FILE = "terminal_font_file"
        private const val KEY_TERMINAL_CONFIRM_CLOSE = "terminal_confirm_close"
        private const val KEY_TERMINAL_TAP_KEYBOARD = "terminal_tap_keyboard"
        private const val KEY_TERMINAL_KEYBOARD_LEFT = "terminal_keyboard_button_left"
        private const val KEY_THEME_PALETTE = "theme_palette"
        private const val KEY_TREAT_AS_64BIT = "treat_as_64bit"
        private const val KEY_CUSTOM_REPOS = "custom_rootfs_repos"

        // Double-checked locking: the first caller constructs, the rest read.
        @Volatile
        private var INSTANCE: PreferencesManager? = null

        @JvmStatic
        fun getInstance(context: Context): PreferencesManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: PreferencesManager(context.applicationContext).also {
                    INSTANCE = it
                }
            }
        }
    }
}

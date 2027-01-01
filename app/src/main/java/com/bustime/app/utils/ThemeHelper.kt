package com.bustime.app.utils

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

/**
 * Persists and applies the user's app theme preference:
 * - [MODE_SYSTEM] (default): follows the device's automatic Day/Night setting.
 * - [MODE_LIGHT]: always Light mode.
 * - [MODE_DARK]: always Dark mode.
 */
object ThemeHelper {
    private const val KEY_THEME_MODE = "app_theme_mode"

    const val MODE_SYSTEM = "system"
    const val MODE_LIGHT = "light"
    const val MODE_DARK = "dark"

    fun current(context: Context): String {
        val saved = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_THEME_MODE, MODE_SYSTEM)
        return when (saved) {
            MODE_LIGHT, MODE_DARK, MODE_SYSTEM -> saved
            else -> MODE_SYSTEM
        }
    }

    fun apply(context: Context) {
        applyMode(current(context))
    }

    fun setMode(context: Context, mode: String) {
        val safeMode = when (mode) {
            MODE_LIGHT, MODE_DARK, MODE_SYSTEM -> mode
            else -> MODE_SYSTEM
        }
        context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME_MODE, safeMode)
            .apply()
        applyMode(safeMode)
    }

    private fun applyMode(mode: String) {
        val nightMode = when (mode) {
            MODE_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            MODE_DARK -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        if (AppCompatDelegate.getDefaultNightMode() != nightMode) {
            AppCompatDelegate.setDefaultNightMode(nightMode)
        }
    }
}

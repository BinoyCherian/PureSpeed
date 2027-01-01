package com.binoycherian.purespeed

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.graphics.toArgb

/** Dark, the default, or light. Saved on this phone. */
internal object Appearance {
    private const val PREFS = "appearance"
    private const val KEY = "dark"

    var dark = true
        private set

    fun load(context: Context) {
        dark = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, true)
    }

    /** The screen is built again, so that the map and the dialogs change too. */
    fun choose(activity: Activity, dark: Boolean) {
        activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, dark).apply()
        this.dark = dark
        activity.recreate()
    }

    /** Draws behind the system bars in both appearances, with icons that show on each. */
    fun applyTo(activity: ComponentActivity) {
        val bars = if (dark) SystemBarStyle.dark(Color.TRANSPARENT)
            else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        activity.window.setBackgroundDrawable(ColorDrawable(Night.toArgb()))
    }
}

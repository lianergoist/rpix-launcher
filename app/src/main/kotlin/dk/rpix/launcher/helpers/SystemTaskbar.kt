package dk.rpix.launcher.helpers

import android.content.Context
import android.content.Intent

/**
 * The taskbar of a tablet belongs to the system's own launcher, whichever launcher is the home
 * screen, and no other app may turn it on or off. Some systems have a page for it in their
 * settings, which can be opened from here.
 */
object SystemTaskbar {
    // Lenovo ZUI: Settings > Taskbar
    private val SETTINGS_ACTIONS = listOf("com.zui.settings.navigation_settings")

    /** The intent that opens the system's taskbar settings, or null where there is none. */
    fun settingsIntent(context: Context): Intent? = SETTINGS_ACTIONS
        .map { Intent(it) }
        .firstOrNull { it.resolveActivity(context.packageManager) != null }
}

package dk.rpix.launcher.helpers

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.core.content.edit
import org.fossify.commons.helpers.BaseConfig
import dk.rpix.launcher.R

class Config(context: Context) : BaseConfig(context) {
    companion object {
        fun newInstance(context: Context) = Config(context)
    }

    var wasHomeScreenInit: Boolean
        get() = prefs.getBoolean(WAS_HOME_SCREEN_INIT, false)
        set(wasHomeScreenInit) = prefs.edit().putBoolean(WAS_HOME_SCREEN_INIT, wasHomeScreenInit).apply()

    var homeColumnCount: Int
        get() = prefs.getInt(HOME_COLUMN_COUNT, COLUMN_COUNT)
        set(homeColumnCount) = prefs.edit().putInt(HOME_COLUMN_COUNT, homeColumnCount).apply()

    var homeRowCount: Int
        get() = prefs.getInt(HOME_ROW_COUNT, ROW_COUNT)
        set(homeRowCount) = prefs.edit().putInt(HOME_ROW_COUNT, homeRowCount).apply()

    // until either orientation is changed, landscape has as many rows and columns as portrait,
    // so updating hides nothing
    var landscapeHomeRowCount: Int
        get() = prefs.getInt(LANDSCAPE_HOME_ROW_COUNT, homeRowCount)
        set(count) = prefs.edit { putInt(LANDSCAPE_HOME_ROW_COUNT, count) }

    var landscapeHomeColumnCount: Int
        get() = prefs.getInt(LANDSCAPE_HOME_COLUMN_COUNT, homeColumnCount)
        set(count) = prefs.edit { putInt(LANDSCAPE_HOME_COLUMN_COUNT, count) }

    /** The package of the icon pack whose icons are shown, or empty for the system's icons. */
    var iconPack: String
        get() = prefs.getString(ICON_PACK, "")!!
        set(iconPack) = prefs.edit { putString(ICON_PACK, iconPack) }

    /** True once landscape has counts of its own, instead of those of portrait. */
    val hasLandscapeGrid: Boolean
        get() = prefs.contains(LANDSCAPE_HOME_ROW_COUNT) || prefs.contains(LANDSCAPE_HOME_COLUMN_COUNT)

    /** Makes landscape use the counts of portrait again. */
    fun clearLandscapeGrid() = prefs.edit {
        remove(LANDSCAPE_HOME_ROW_COUNT)
        remove(LANDSCAPE_HOME_COLUMN_COUNT)
    }

    /** Stores the counts landscape has now, so that a change to portrait no longer carries over to it. */
    fun keepLandscapeGrid() {
        val rows = landscapeHomeRowCount
        val columns = landscapeHomeColumnCount
        prefs.edit {
            putInt(LANDSCAPE_HOME_ROW_COUNT, rows)
            putInt(LANDSCAPE_HOME_COLUMN_COUNT, columns)
        }
    }

    /** The rows and columns of the home screen in portrait, or in landscape. */
    fun homeGrid(landscape: Boolean) = if (landscape) {
        GridProfile(rows = landscapeHomeRowCount, columns = landscapeHomeColumnCount)
    } else {
        GridProfile(rows = homeRowCount, columns = homeColumnCount)
    }

    /** Off: the home screen stays in portrait, as launchers do on phones. On: it follows the system's auto-rotate. */
    var allowRotation: Boolean
        get() = prefs.getBoolean(ALLOW_ROTATION, false)
        set(allowRotation) = prefs.edit { putBoolean(ALLOW_ROTATION, allowRotation) }

    /** The home screen was seen in landscape while it asked for portrait: this system decides the rotation. */
    var orientationLockIgnored: Boolean
        get() = prefs.getBoolean(ORIENTATION_LOCK_IGNORED, false)
        set(orientationLockIgnored) = prefs.edit { putBoolean(ORIENTATION_LOCK_IGNORED, orientationLockIgnored) }

    var drawerColumnCount: Int
        get() = prefs.getInt(DRAWER_COLUMN_COUNT, context.resources.getInteger(R.integer.portrait_column_count))
        set(drawerColumnCount) = prefs.edit().putInt(DRAWER_COLUMN_COUNT, drawerColumnCount).apply()

    /**
     * The number of columns in the app drawer in portrait. Unless one was chosen, its default
     * depends on the screen width, so in landscape it is read as it would be in portrait.
     */
    val portraitDrawerColumnCount: Int
        get() = prefs.getInt(DRAWER_COLUMN_COUNT, portraitResources().getInteger(R.integer.portrait_column_count))

    private fun portraitResources(): Resources {
        val current = context.resources.configuration
        if (current.orientation != Configuration.ORIENTATION_LANDSCAPE) {
            return context.resources
        }

        val portrait = Configuration(current).apply {
            orientation = Configuration.ORIENTATION_PORTRAIT
            screenWidthDp = current.screenHeightDp
            screenHeightDp = current.screenWidthDp
        }
        return context.createConfigurationContext(portrait).resources
    }

    var showSearchBar: Boolean
        get() = prefs.getBoolean(SHOW_SEARCH_BAR, true)
        set(showSearchBar) = prefs.edit().putBoolean(SHOW_SEARCH_BAR, showSearchBar).apply()

    var closeAppDrawer: Boolean
        get() = prefs.getBoolean(CLOSE_APP_DRAWER, false)
        set(closeAppDrawer) = prefs.edit().putBoolean(CLOSE_APP_DRAWER, closeAppDrawer).apply()

    var autoShowKeyboardInAppDrawer: Boolean
        get() = prefs.getBoolean(AUTO_SHOW_KEYBOARD_IN_APP_DRAWER, false)
        set(autoShowKeyboardInAppDrawer) = prefs.edit()
            .putBoolean(AUTO_SHOW_KEYBOARD_IN_APP_DRAWER, autoShowKeyboardInAppDrawer).apply()

    var showDrawerAppLabels: Boolean
        get() = prefs.getBoolean(SHOW_DRAWER_APP_LABELS, true)
        set(showDrawerAppLabels) = prefs.edit().putBoolean(SHOW_DRAWER_APP_LABELS, showDrawerAppLabels).apply()

    var showHomeAppLabels: Boolean
        get() = prefs.getBoolean(SHOW_HOME_APP_LABELS, true)
        set(showHomeAppLabels) = prefs.edit().putBoolean(SHOW_HOME_APP_LABELS, showHomeAppLabels).apply()
}

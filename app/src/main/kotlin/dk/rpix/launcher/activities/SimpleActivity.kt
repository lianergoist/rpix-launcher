package dk.rpix.launcher.activities

import android.os.Bundle
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.extensions.baseConfig
import org.fossify.commons.extensions.getSharedPrefs
import org.fossify.commons.extensions.isAutoTheme
import org.fossify.commons.extensions.isSystemInDarkMode
import org.fossify.commons.helpers.IS_SYSTEM_THEME_ENABLED
import org.fossify.commons.helpers.isSPlus
import org.fossify.commons.R as CommonsR
import dk.rpix.launcher.R
import dk.rpix.launcher.helpers.REPOSITORY_NAME

open class SimpleActivity : BaseSimpleActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        followSystemThemeBeforeAndroid12()
        super.onCreate(savedInstanceState)
    }

    /**
     * Before Android 12, Commons turns its system theme off by default, which leaves its dark default
     * colors whatever the phone uses. Unless the user has chosen a theme, the colors follow the
     * phone's light or dark mode instead, as Commons' auto theme does. A launcher seldom starts
     * through its splash screen, where Commons sets those colors, so they are set here; a change of
     * the phone's mode recreates the activity.
     */
    private fun followSystemThemeBeforeAndroid12() {
        if (isSPlus()) {
            return
        }

        baseConfig.apply {
            val hasChosenTheme = getSharedPrefs().contains(IS_SYSTEM_THEME_ENABLED) ||
                textColor != getColor(CommonsR.color.default_text_color) ||
                backgroundColor != getColor(CommonsR.color.default_background_color)
            if (!hasChosenTheme) {
                isSystemThemeEnabled = true
            }

            if (isAutoTheme()) {
                if (isSystemInDarkMode()) {
                    textColor = getColor(CommonsR.color.theme_dark_text_color)
                    backgroundColor = getColor(CommonsR.color.theme_dark_background_color)
                } else {
                    textColor = getColor(CommonsR.color.theme_light_text_color)
                    backgroundColor = getColor(CommonsR.color.theme_light_background_color)
                }
            }
        }
    }

    override fun getAppIconIDs() = arrayListOf(
        R.mipmap.ic_launcher_red,
        R.mipmap.ic_launcher_pink,
        R.mipmap.ic_launcher_purple,
        R.mipmap.ic_launcher_deep_purple,
        R.mipmap.ic_launcher_indigo,
        R.mipmap.ic_launcher_blue,
        R.mipmap.ic_launcher_light_blue,
        R.mipmap.ic_launcher_cyan,
        R.mipmap.ic_launcher_teal,
        R.mipmap.ic_launcher,
        R.mipmap.ic_launcher_light_green,
        R.mipmap.ic_launcher_lime,
        R.mipmap.ic_launcher_yellow,
        R.mipmap.ic_launcher_amber,
        R.mipmap.ic_launcher_orange,
        R.mipmap.ic_launcher_deep_orange,
        R.mipmap.ic_launcher_brown,
        R.mipmap.ic_launcher_blue_grey,
        R.mipmap.ic_launcher_grey_black
    )

    override fun getAppLauncherName() = getString(R.string.app_launcher_name)

    override fun getRepositoryName() = REPOSITORY_NAME
}

package dk.rpix.launcher.extensions

import android.app.role.RoleManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.Size
import androidx.annotation.RequiresApi
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.drawable.toDrawable
import org.fossify.commons.extensions.realScreenSize
import org.fossify.commons.helpers.isQPlus
import org.fossify.commons.helpers.isSPlus
import dk.rpix.launcher.R
import dk.rpix.launcher.databases.AppsDatabase
import android.content.res.Configuration
import dk.rpix.launcher.helpers.AppIconCache
import dk.rpix.launcher.helpers.GridProfile
import dk.rpix.launcher.helpers.OWN_USER
import dk.rpix.launcher.helpers.PackageUser
import dk.rpix.launcher.helpers.Profiles
import dk.rpix.launcher.helpers.Config
import dk.rpix.launcher.interfaces.AppLaunchersDao
import dk.rpix.launcher.interfaces.HiddenIconsDao
import dk.rpix.launcher.interfaces.HomeScreenGridItemsDao
import kotlin.math.ceil
import kotlin.math.max

val Context.config: Config get() = Config.newInstance(applicationContext)

val Context.isLandscape: Boolean
    get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

/**
 * Whether the system may ignore the app's orientation lock: Android 16 can do so on large screens
 * (smallest width 600dp and up) for apps that target it, so the home screen may turn to landscape
 * even while rotation is not allowed. Some systems still keep the lock while auto-rotate is off.
 */
val Context.ignoresOrientationLock: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA &&
        applicationInfo.targetSdkVersion >= Build.VERSION_CODES.BAKLAVA &&
        resources.configuration.smallestScreenWidthDp >= LARGE_SCREEN_MIN_WIDTH_DP

private const val LARGE_SCREEN_MIN_WIDTH_DP = 600

/** The rows and columns of the home screen in the current orientation. */
val Context.homeGrid: GridProfile get() = config.homeGrid(isLandscape)

val Context.launchersDB: AppLaunchersDao
    get() = AppsDatabase.getInstance(applicationContext).AppLaunchersDao()

val Context.homeScreenGridItemsDB: HomeScreenGridItemsDao
    get() = AppsDatabase.getInstance(
        applicationContext
    ).HomeScreenGridItemsDao()

val Context.hiddenIconsDB: HiddenIconsDao
    get() = AppsDatabase.getInstance(applicationContext).HiddenIconsDao()

@get:RequiresApi(Build.VERSION_CODES.Q)
val Context.roleManager: RoleManager
    get() = getSystemService(RoleManager::class.java)

fun Context.getDrawableForPackageName(packageName: String, userSerial: Long = OWN_USER): Drawable? {
    var drawable: Drawable? = null
    try {
        // try getting the properly colored launcher icons
        val launcher = getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
        val user = Profiles.userOf(this, userSerial)
        if (user != null) {
            drawable = launcher.getActivityList(packageName, user)[0].getBadgedIcon(0)
        }
    } catch (e: Exception) {
    } catch (e: Error) {
    }

    if (drawable == null && userSerial == OWN_USER) {
        drawable = try {
            packageManager.getApplicationIcon(packageName)
        } catch (ignored: Exception) {
            null
        }
    }

    return drawable
}

/**
 * True while the package is installed for its user, also when it is disabled or sits on an
 * unmounted SD card. Only an app for which this is false is really gone, and its home screen
 * items may be deleted.
 *
 * An app in a work profile that is paused or locked counts as installed, because it cannot be
 * asked about then; one in a profile that was removed does not.
 */
fun Context.isAppInstalled(app: PackageUser): Boolean {
    if (app.userSerial != OWN_USER) {
        val user = Profiles.userOf(this, app.userSerial) ?: return false
        if (!Profiles.isAvailable(this, user)) {
            return true
        }
        return try {
            val info = getSystemService(LauncherApps::class.java)
                .getApplicationInfo(app.packageName, PackageManager.MATCH_UNINSTALLED_PACKAGES, user)
            info != null && info.flags and ApplicationInfo.FLAG_INSTALLED != 0
        } catch (_: PackageManager.NameNotFoundException) {
            false
        } catch (_: Exception) {
            // when in doubt, keep the home screen items
            true
        }
    }

    val packageName = app.packageName
    return try {
        // MATCH_UNINSTALLED_PACKAGES also finds apps on unmounted storage; FLAG_INSTALLED then
        // tells them apart from apps that were uninstalled with their data kept
        val info = packageManager.getApplicationInfo(
            packageName,
            PackageManager.MATCH_UNINSTALLED_PACKAGES
        )
        info.flags and ApplicationInfo.FLAG_INSTALLED != 0
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }
}

/**
 * True when the package has a launcher activity that can be started now. An app in a paused work
 * profile counts as available: starting it asks the user to turn the work apps on.
 */
fun Context.isAppAvailable(packageName: String, userSerial: Long = OWN_USER): Boolean {
    return try {
        val user = Profiles.userOf(this, userSerial) ?: return false
        if (!Profiles.isAvailable(this, user)) {
            return true
        }
        val launcherApps = getSystemService(LauncherApps::class.java)
        launcherApps.getActivityList(packageName, user).isNotEmpty()
    } catch (_: Exception) {
        false
    }
}

/**
 * The icon for an app on the home screen. An app that is disabled or on an unmounted SD card gets
 * a faded grey icon, so that it is kept, but visibly cannot be opened.
 */
fun Context.getHomeIconDrawable(packageName: String, activityName: String, userSerial: Long = OWN_USER): Drawable? {
    val size = homeIconLoadSize
    AppIconCache.load(this, packageName, activityName, userSerial, size)?.let {
        return it.toDrawable(resources)
    }

    val icon = getDrawableForPackageName(packageName, userSerial) ?: packageManager.defaultActivityIcon
    return icon.toUnavailableIcon(this, size)
}

/** Home screen icons are loaded at the largest size they are drawn at, so they are never scaled up. */
val Context.homeIconLoadSize: Int
    get() = resources.getDimensionPixelSize(R.dimen.max_home_icon_size)

/** The size of the icons in the app drawer. */
val Context.drawerIconLoadSize: Int
    get() = resources.getDimensionPixelSize(R.dimen.launcher_icon_size)

/**
 * The width of a column in the app drawer in portrait, where the screen is as wide as its shorter
 * side. In landscape the drawer icons keep this size, with more room around them.
 */
val Context.portraitDrawerColumnWidth: Int
    get() = realScreenSize.let { minOf(it.x, it.y) } / config.portraitDrawerColumnCount

// Baked into a bitmap, because the grid draws copies made from the drawable's constant state,
// which leave out a color filter
private fun Drawable.toUnavailableIcon(context: Context, size: Int): Drawable {
    val width = size
    val height = size
    val source = toBitmap(width, height)
    val faded = createBitmap(width, height)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        alpha = 110
    }
    Canvas(faded).drawBitmap(source, 0f, 0f, paint)
    return faded.toDrawable(context.resources)
}

fun Context.getInitialCellSize(
    info: AppWidgetProviderInfo,
    fallbackWidth: Int,
    fallbackHeight: Int
): Size {
    return if (isSPlus() && info.targetCellWidth != 0 && info.targetCellHeight != 0) {
        Size(info.targetCellWidth, info.targetCellHeight)
    } else {
        val widthCells = getCellCount(fallbackWidth)
        val heightCells = getCellCount(fallbackHeight)
        Size(widthCells, heightCells)
    }
}

fun Context.getCellCount(size: Int): Int {
    val tiles = ceil(((size / resources.displayMetrics.density) - 30) / 70.0).toInt()
    return max(tiles, 1)
}

fun Context.isDefaultLauncher(): Boolean {
    return if (isQPlus()) {
        with(roleManager) {
            isRoleAvailable(RoleManager.ROLE_HOME) && isRoleHeld(RoleManager.ROLE_HOME)
        }
    } else {
        val filters = ArrayList<IntentFilter>()
        val activities = ArrayList<ComponentName>()
        @Suppress("DEPRECATION")
        packageManager.getPreferredActivities(filters, activities, null)
        return activities.indices.any { i ->
            activities[i].packageName == packageName &&
                    filters[i].hasAction(Intent.ACTION_MAIN) &&
                    filters[i].hasCategory(Intent.CATEGORY_HOME)
        }
    }
}

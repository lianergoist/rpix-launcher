package dk.rpix.launcher.helpers

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.pm.LauncherApps
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.LruCache
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.drawable.toDrawable
import java.util.concurrent.Executors

/**
 * App icons, loaded at the size they are drawn and kept in a cache bounded by bytes.
 *
 * Before, every app kept a bitmap at the icon's full size (often 108dp) for as long as the
 * process lived, and the home screen loaded its icons again on every refresh.
 */
object AppIconCache {
    private var cache: LruCache<String, Bitmap>? = null
    private val executor = Executors.newFixedThreadPool(2)
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun cache(context: Context): LruCache<String, Bitmap> {
        cache?.let { return it }
        synchronized(this) {
            cache?.let { return it }
            val appContext = context.applicationContext
            val memoryClass = appContext.getSystemService(ActivityManager::class.java).memoryClass
            // an eighth of the app's heap, like other launchers use for icons
            val maxBytes = memoryClass * 1024 * 1024 / 8
            val newCache = object : LruCache<String, Bitmap>(maxBytes) {
                override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
            }

            appContext.registerComponentCallbacks(object : ComponentCallbacks2 {
                override fun onTrimMemory(level: Int) {
                    @Suppress("DEPRECATION")
                    when {
                        level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE -> newCache.evictAll()
                        level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ->
                            newCache.trimToSize(newCache.maxSize() / 2)
                    }
                }

                // the icon shape, theme or density can change with the configuration
                override fun onConfigurationChanged(newConfig: Configuration) = newCache.evictAll()

                @Deprecated("Deprecated in Java")
                override fun onLowMemory() = newCache.evictAll()
            })

            cache = newCache
            return newCache
        }
    }

    private fun key(packageName: String, activityName: String, userSerial: Long, sizePx: Int) =
        "$userSerial:$packageName/$activityName#$sizePx"

    fun getCached(context: Context, packageName: String, activityName: String, userSerial: Long, sizePx: Int): Bitmap? =
        cache(context).get(key(packageName, activityName, userSerial, sizePx))

    /**
     * Loads the icon on the calling thread, which must not be the main thread. An app in a work
     * profile gets the profile's badge.
     */
    fun load(context: Context, packageName: String, activityName: String, userSerial: Long, sizePx: Int): Bitmap? {
        val key = key(packageName, activityName, userSerial, sizePx)
        cache(context).get(key)?.let { return it }

        val bitmap = try {
            val user = Profiles.userOf(context, userSerial) ?: return null
            val launcherApps = context.getSystemService(LauncherApps::class.java)
            val activities = launcherApps.getActivityList(packageName, user)
            val info = activities.firstOrNull { it.componentName.className == activityName }
                ?: activities.firstOrNull()
                ?: return null
            val className = info.componentName.className
            // an icon the user chose for the app goes before the pack's
            val themed = CustomIcons.get(context, packageName, className, userSerial)
                ?.let { IconPacks.bitmapOf(context, it, sizePx) }
                ?: IconPacks.iconFor(context, packageName, className, sizePx) { info.getIcon(0) }
            if (themed == null) {
                info.getBadgedIcon(0).toBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            } else if (user == Process.myUserHandle()) {
                themed
            } else {
                // a pack's icon gets the badge of the work profile too
                context.packageManager.getUserBadgedIcon(themed.toDrawable(context.resources), user)
                    .toBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            }
        } catch (_: Exception) {
            return null
        }

        cache(context).put(key, bitmap)
        return bitmap
    }

    /** Loads the icon in the background and passes it to [callback] on the main thread. */
    fun loadAsync(
        context: Context,
        packageName: String,
        activityName: String,
        userSerial: Long,
        sizePx: Int,
        callback: (Bitmap?) -> Unit
    ) {
        val appContext = context.applicationContext
        executor.execute {
            val bitmap = load(appContext, packageName, activityName, userSerial, sizePx)
            mainHandler.post { callback(bitmap) }
        }
    }

    /** Forgets every icon, e.g. when another icon pack was chosen. */
    fun clear() {
        cache?.evictAll()
    }

    /** Forgets the icons of a package, e.g. after it was updated with a new icon. */
    fun evict(app: PackageUser) {
        val cache = cache ?: return
        val prefix = "${app.userSerial}:${app.packageName}/"
        cache.snapshot().keys.filter { it.startsWith(prefix) }.forEach { cache.remove(it) }
    }

    /** Forgets every icon of a profile, e.g. when an app of the private space changed. */
    fun evictUser(userSerial: Long) {
        val cache = cache ?: return
        cache.snapshot().keys.filter { it.startsWith("$userSerial:") }.forEach { cache.remove(it) }
    }
}

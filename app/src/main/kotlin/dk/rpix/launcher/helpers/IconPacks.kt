package dk.rpix.launcher.helpers

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.util.Log
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toBitmap
import dk.rpix.launcher.extensions.config
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.util.concurrent.ConcurrentHashMap

/** An installed icon pack, as the settings list it. */
data class IconPackInfo(val packageName: String, val label: String)

/**
 * Icon packs in the format of ADW and Nova, which nearly every pack ships (step 5.4 of the plan).
 * The pack chosen in the settings is read once and kept until it changes or is updated.
 */
object IconPacks {
    private const val TAG = "IconPacks"

    /** The intents icon packs answer to; packs list several of them, so they are merged. */
    private val ACTIONS = listOf(
        "org.adw.launcher.THEMES",
        "com.novalauncher.THEME",
        "com.teslacoilsw.launcher.THEME",
        "com.anddoes.launcher.THEME",
        "com.gau.go.launcherex.theme",
    )

    private class Loaded(val packageName: String, val resources: Resources, val filter: IconPackFilter)

    @Volatile
    private var loaded: Loaded? = null

    /** The resources of packs that single icons were taken from, by package name. */
    private val packResources = ConcurrentHashMap<String, Resources>()

    fun installed(context: Context): List<IconPackInfo> {
        val pm = context.packageManager
        return ACTIONS
            .flatMap { action -> pm.queryIntentActivities(Intent(action), PackageManager.GET_META_DATA) }
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != context.packageName }
            .map { IconPackInfo(it.packageName, it.loadLabel(pm).toString()) }
            .sortedBy { it.label.lowercase() }
    }

    /**
     * True when the icons shown are out of date, since another pack was chosen or the pack was
     * updated or uninstalled; the home screen reads them again on its next resume or app change.
     */
    @Volatile
    var iconsChanged = false

    /** Shows the icons of [packageName], or the system's with an empty one. */
    fun choose(context: Context, packageName: String) {
        if (context.config.iconPack == packageName) return
        context.config.iconPack = packageName
        packChanged()
    }

    /** Forgets the pack read and the icons made from it, e.g. after the pack was updated. */
    fun packChanged() {
        loaded = null
        packResources.clear()
        AppIconCache.clear()
        iconsChanged = true
    }

    /**
     * The pack's icon for an activity, [sizePx] square, or null without a pack or when the pack
     * neither has an icon for it nor fits other apps. [original] is the app's own, unbadged icon.
     */
    fun iconFor(context: Context, packageName: String, activityName: String, sizePx: Int, original: () -> Drawable): Bitmap? {
        val pack = current(context) ?: return null
        val filter = pack.filter
        filter.drawableFor(packageName, activityName)?.let { name ->
            drawable(pack.resources, pack.packageName, name)?.let { return it.toBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888) }
        }
        if (!filter.themesOthers) return null
        return compose(pack, filter, packageName, activityName, sizePx, original())
    }

    private fun current(context: Context): Loaded? {
        val packageName = context.config.iconPack
        if (packageName.isEmpty()) return null
        loaded?.takeIf { it.packageName == packageName }?.let { return it }

        synchronized(this) {
            loaded?.takeIf { it.packageName == packageName }?.let { return it }
            val pack = try {
                val resources = context.packageManager.getResourcesForApplication(packageName)
                Loaded(packageName, resources, readFilter(resources, packageName))
            } catch (e: Exception) {
                // uninstalled meanwhile, or a broken pack: the system icons are used
                Log.w(TAG, "Cannot read icon pack $packageName", e)
                return null
            }
            loaded = pack
            return pack
        }
    }

    @SuppressLint("DiscouragedApi")
    private fun readFilter(resources: Resources, packageName: String): IconPackFilter {
        val filter = IconPackFilter()
        val xmlId = resources.getIdentifier("appfilter", "xml", packageName)
        if (xmlId != 0) {
            resources.getXml(xmlId).use { readTags(it, filter) }
        } else {
            resources.assets.open("appfilter.xml").use { input ->
                val parser = XmlPullParserFactory.newInstance().newPullParser()
                parser.setInput(input, null)
                readTags(parser, filter)
            }
        }
        return filter
    }

    private fun readTags(parser: XmlPullParser, filter: IconPackFilter) {
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                filter.addTag(parser.name) { parser.getAttributeValue(null, it) }
            }
            event = parser.next()
        }
    }

    private fun resourcesOf(context: Context, pack: String): Resources? {
        packResources[pack]?.let { return it }
        return try {
            context.packageManager.getResourcesForApplication(pack).also { packResources[pack] = it }
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }

    /** One icon of a pack, [sizePx] square, or null when the pack or the icon is gone. */
    fun bitmapOf(context: Context, icon: PackIcon, sizePx: Int): Bitmap? {
        val resources = resourcesOf(context, icon.pack) ?: return null
        return drawable(resources, icon.pack, icon.drawable)?.toBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    }

    /**
     * The names of every icon [pack] offers, from its `drawable.xml`, or from its `appfilter.xml`
     * when it has none. Call off the main thread.
     */
    @SuppressLint("DiscouragedApi")
    fun iconNames(context: Context, pack: String): List<String> {
        val resources = resourcesOf(context, pack) ?: return emptyList()
        val listed = try {
            readXml(resources, pack, "drawable") { parser, names ->
                if (parser.name == "item") parser.getAttributeValue(null, "drawable")?.takeIf { it.isNotBlank() }?.let(names::add)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Cannot read the icon list of $pack", e)
            emptyList()
        }
        val names = listed.ifEmpty { filterOf(resources, pack)?.drawableNames?.toList().orEmpty() }
        return names.distinct().filter { resources.getIdentifier(it, "drawable", pack) != 0 }
    }

    /** The name of [pack]'s own icon for an activity, or null when it has none. */
    fun packIconFor(context: Context, pack: String, packageName: String, activityName: String): String? {
        val resources = resourcesOf(context, pack) ?: return null
        return filterOf(resources, pack)?.drawableFor(packageName, activityName)
    }

    private fun filterOf(resources: Resources, pack: String): IconPackFilter? = try {
        readFilter(resources, pack)
    } catch (e: Exception) {
        Log.w(TAG, "Cannot read the app filter of $pack", e)
        null
    }

    /** The values that [onTag] collects from the pack's XML file [name], as a resource or else an asset. */
    @SuppressLint("DiscouragedApi")
    private fun readXml(
        resources: Resources,
        packageName: String,
        name: String,
        onTag: (XmlPullParser, MutableList<String>) -> Unit,
    ): List<String> {
        val values = ArrayList<String>()
        fun read(parser: XmlPullParser) {
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) onTag(parser, values)
                event = parser.next()
            }
        }

        val xmlId = resources.getIdentifier(name, "xml", packageName)
        if (xmlId != 0) {
            resources.getXml(xmlId).use(::read)
        } else {
            resources.assets.open("$name.xml").use { input ->
                read(XmlPullParserFactory.newInstance().newPullParser().apply { setInput(input, null) })
            }
        }
        return values
    }

    @SuppressLint("DiscouragedApi")
    private fun drawable(resources: Resources, packageName: String, name: String): Drawable? {
        val id = resources.getIdentifier(name, "drawable", packageName)
        if (id == 0) return null
        return try {
            ResourcesCompat.getDrawable(resources, id, null)
        } catch (_: Resources.NotFoundException) {
            null
        }
    }

    /**
     * The app's own icon, cut by the pack's mask, on the pack's background and under its frame.
     * The background goes behind afterwards, so that the mask only cuts the icon.
     */
    private fun compose(
        pack: Loaded,
        filter: IconPackFilter,
        packageName: String,
        activityName: String,
        sizePx: Int,
        original: Drawable,
    ): Bitmap {
        val bitmap = createBitmap(sizePx, sizePx)
        val canvas = Canvas(bitmap)
        val whole = Rect(0, 0, sizePx, sizePx)

        val inset = ((sizePx - sizePx * filter.scale) / 2f).toInt()
        original.toBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).let { icon ->
            canvas.drawBitmap(icon, null, Rect(inset, inset, sizePx - inset, sizePx - inset), Paint(Paint.FILTER_BITMAP_FLAG))
        }

        filter.mask?.let { drawable(pack.resources, pack.packageName, it) }?.let { mask ->
            // the mask's opaque pixels cut the icon away, as in ADW
            val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }
            canvas.drawBitmap(mask.toBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888), null, whole, paint)
        }

        filter.backFor(packageName, activityName)?.let { drawable(pack.resources, pack.packageName, it) }?.let { back ->
            val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OVER) }
            canvas.drawBitmap(back.toBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888), null, whole, paint)
        }

        filter.front?.let { drawable(pack.resources, pack.packageName, it) }?.apply {
            bounds = whole
            draw(canvas)
        }
        return bitmap
    }
}

package dk.rpix.launcher.helpers

import android.content.Context
import androidx.core.content.edit

/** An icon of an icon pack: [drawable] in the pack with package name [pack]. */
data class PackIcon(val pack: String, val drawable: String)

/** The icon chosen for one app of one user. */
data class CustomIconEntry(val packageName: String, val activityName: String, val userSerial: Long, val icon: PackIcon)

/**
 * Icons the user chose for single apps, from any installed icon pack. They are shown in place of
 * the app's own icon and of the chosen pack's, until the user goes back to the default icon.
 * When the pack is gone, the app gets its usual icon again.
 */
object CustomIcons {
    private const val PREFS = "custom_icons"

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(packageName: String, activityName: String, userSerial: Long) = "$userSerial:$packageName/$activityName"

    private fun encode(icon: PackIcon) = "${icon.pack}/${icon.drawable}"

    private fun decode(value: String): PackIcon? {
        val slash = value.indexOf('/')
        if (slash <= 0 || slash == value.lastIndex) return null
        return PackIcon(value.substring(0, slash), value.substring(slash + 1))
    }

    fun get(context: Context, packageName: String, activityName: String, userSerial: Long): PackIcon? =
        prefs(context).getString(key(packageName, activityName, userSerial), null)?.let(::decode)

    /** Chooses [icon] for the app, or goes back to its default icon with null. */
    fun set(context: Context, packageName: String, activityName: String, userSerial: Long, icon: PackIcon?) {
        prefs(context).edit {
            val key = key(packageName, activityName, userSerial)
            if (icon == null) remove(key) else putString(key, encode(icon))
        }
    }

    fun all(context: Context): List<CustomIconEntry> = prefs(context).all.mapNotNull { (key, value) ->
        val colon = key.indexOf(':')
        val slash = key.indexOf('/', colon + 1)
        if (colon <= 0 || slash <= colon + 1 || value !is String) return@mapNotNull null
        val userSerial = key.substring(0, colon).toLongOrNull() ?: return@mapNotNull null
        val icon = decode(value) ?: return@mapNotNull null
        CustomIconEntry(key.substring(colon + 1, slash), key.substring(slash + 1), userSerial, icon)
    }

    /** Puts [entries] in place of every chosen icon, e.g. from a backup. */
    fun replaceAll(context: Context, entries: List<CustomIconEntry>) {
        prefs(context).edit {
            clear()
            entries.forEach { putString(key(it.packageName, it.activityName, it.userSerial), encode(it.icon)) }
        }
    }

    /** The icon packs that some chosen icon comes from. */
    fun packsInUse(context: Context): Set<String> =
        prefs(context).all.values.mapNotNull { (it as? String)?.let(::decode)?.pack }.toSet()
}

package dk.rpix.launcher.helpers

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.net.Uri
import androidx.core.net.toUri

/** An installed app store to look for icon packs in. */
data class IconPackStore(val label: String, val icon: Drawable, val intent: Intent, val takesSearch: Boolean)

/** The app stores on the phone: those that can search for icon packs open with the search, the others only open. */
object IconPackStores {
    private const val QUERY = "icon pack"

    private val marketSearch = "market://search?q=${Uri.encode(QUERY)}&c=apps".toUri()

    /** Any app that opens market://details links is an app store. */
    private val marketDetails = "market://details?id=dk.rpix.launcher".toUri()

    /** Free app stores that may not open market:// links. */
    private val knownStores = listOf(
        "org.fdroid.fdroid", // F-Droid
        "org.fdroid.basic", // F-Droid Basic
        "com.looker.droidify", // Droid-ify
        "com.machiav3lli.fdroid", // Neo Store
        "nya.kitsunyan.foxydroid", // Foxy Droid
        "com.aurora.store", // Aurora Store
        "app.accrescent.client", // Accrescent
    )

    fun find(context: Context): List<IconPackStore> {
        val pm = context.packageManager
        val own = context.packageName

        val searching = pm.queryIntentActivities(Intent(Intent.ACTION_VIEW, marketSearch), 0)
            .filter { it.activityInfo.packageName != own }
            .distinctBy { it.activityInfo.packageName }
            .map {
                val intent = Intent(Intent.ACTION_VIEW, marketSearch)
                    .setClassName(it.activityInfo.packageName, it.activityInfo.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                IconPackStore(it.loadLabel(pm).toString(), it.loadIcon(pm), intent, takesSearch = true)
            }
        val searchingPackages = searching.mapNotNull { it.intent.component?.packageName }.toSet()

        val stores = pm.queryIntentActivities(Intent(Intent.ACTION_VIEW, marketDetails), 0)
            .map { it.activityInfo.packageName } + knownStores
        val opening = stores
            .distinct()
            .filter { it != own && it !in searchingPackages }
            .mapNotNull { packageName ->
                val intent = pm.getLaunchIntentForPackage(packageName) ?: return@mapNotNull null
                val info = runCatching { pm.getApplicationInfo(packageName, 0) }.getOrNull() ?: return@mapNotNull null
                IconPackStore(info.loadLabel(pm).toString(), info.loadIcon(pm), intent, takesSearch = false)
            }

        return (searching + opening).sortedBy { it.label.lowercase() }
    }
}

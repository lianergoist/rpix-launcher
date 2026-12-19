package dk.rpix.launcher.helpers

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.net.Uri
import androidx.core.net.toUri

/** A place to look for icon packs: an installed app store, or a store's website in a browser. */
data class IconPackStore(val label: String, val icon: Drawable?, val intent: Intent, val isWebsite: Boolean)

/** The app stores on the phone that can search for icon packs, and the websites when their app is missing. */
object IconPackStores {
    private const val QUERY = "icon pack"
    private const val PLAY_PACKAGE = "com.android.vending"
    private const val F_DROID_PACKAGE = "org.fdroid.fdroid"
    private const val F_DROID_BASIC_PACKAGE = "org.fdroid.basic"

    private val marketSearch = "market://search?q=${Uri.encode(QUERY)}&c=apps".toUri()

    private class Website(val label: String, val url: String, val appPackages: Set<String>)

    private val websites = listOf(
        Website("F-Droid", "https://search.f-droid.org/?q=${Uri.encode(QUERY)}", setOf(F_DROID_PACKAGE, F_DROID_BASIC_PACKAGE)),
        Website("Google Play", "https://play.google.com/store/search?q=${Uri.encode(QUERY)}&c=apps", setOf(PLAY_PACKAGE)),
    )

    fun find(context: Context): List<IconPackStore> {
        val pm = context.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_VIEW, marketSearch), 0)
            .filter { it.activityInfo.packageName != context.packageName }
            .distinctBy { it.activityInfo.packageName }
            .map {
                val intent = Intent(Intent.ACTION_VIEW, marketSearch)
                    .setClassName(it.activityInfo.packageName, it.activityInfo.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                it.activityInfo.packageName to IconPackStore(it.loadLabel(pm).toString(), it.loadIcon(pm), intent, false)
            }
            .sortedBy { it.second.label.lowercase() }

        val installed = apps.map { it.first }.toSet()
        val webIntent = Intent(Intent.ACTION_VIEW, websites.first().url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
        val hasBrowser = pm.queryIntentActivities(webIntent, 0).isNotEmpty()
        // The default browser's icon; none when the phone asks each time which browser to use.
        val browserIcon = pm.resolveActivity(webIntent, 0)
            ?.takeIf { it.activityInfo.packageName != "android" }
            ?.loadIcon(pm)
        val sites = if (!hasBrowser) {
            emptyList()
        } else {
            websites
                .filter { site -> site.appPackages.none { it in installed } }
                .map {
                    val intent = Intent(Intent.ACTION_VIEW, it.url.toUri())
                        .addCategory(Intent.CATEGORY_BROWSABLE)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    IconPackStore(it.label, browserIcon, intent, true)
                }
        }

        return apps.map { it.second } + sites
    }
}

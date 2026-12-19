package dk.rpix.launcher.helpers

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.net.Uri
import androidx.core.net.toUri

/** A place to look for icon packs: an installed app store, or a store's website in a browser. */
data class IconPackStore(val label: String, val icon: Drawable?, val intent: Intent, val kind: Kind) {
    enum class Kind {
        /** The store opens with a search for icon packs. */
        SEARCH,

        /** The store cannot be given a search, e.g. F-Droid 2, so it only opens. */
        OPENS_APP,

        /** The store's website, with the search, in the browser. */
        WEBSITE,
    }
}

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
                it.activityInfo.packageName to IconPackStore(it.loadLabel(pm).toString(), it.loadIcon(pm), intent, IconPackStore.Kind.SEARCH)
            }

        val installed = apps.map { it.first }.toSet()

        // Known stores that take no search: F-Droid 2 answers neither market://search nor a search action.
        val appsWithoutSearch = websites.flatMap { it.appPackages }
            .filter { it !in installed }
            .mapNotNull { packageName ->
                val intent = pm.getLaunchIntentForPackage(packageName) ?: return@mapNotNull null
                val info = runCatching { pm.getApplicationInfo(packageName, 0) }.getOrNull() ?: return@mapNotNull null
                IconPackStore(info.loadLabel(pm).toString(), info.loadIcon(pm), intent, IconPackStore.Kind.OPENS_APP)
            }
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
                    IconPackStore(it.label, browserIcon, intent, IconPackStore.Kind.WEBSITE)
                }
        }

        return (apps.map { it.second } + appsWithoutSearch).sortedBy { it.label.lowercase() } + sites
    }
}

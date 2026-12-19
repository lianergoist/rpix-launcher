package dk.rpix.launcher.helpers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Process
import android.util.Base64
import dk.rpix.launcher.extensions.config
import dk.rpix.launcher.extensions.hiddenIconsDB
import dk.rpix.launcher.extensions.homeScreenGridItemsDB
import dk.rpix.launcher.extensions.isAppInstalled
import dk.rpix.launcher.models.HomeScreenGridItem
import dk.rpix.launcher.views.MyAppWidgetHost
import java.io.ByteArrayOutputStream
import java.time.LocalDate

/** Writes and reads [LayoutBackup] files; call off the UI thread. */
object LayoutBackups {
    fun suggestedFileName() = "rpix-launcher-home-${LocalDate.now()}.json"

    fun export(context: Context, uri: Uri) {
        val config = context.config
        val grid = LayoutBackup.Grid(
            rows = config.homeRowCount,
            columns = config.homeColumnCount,
            landscapeRows = config.landscapeHomeRowCount.takeIf { config.hasLandscapeGrid },
            landscapeColumns = config.landscapeHomeColumnCount.takeIf { config.hasLandscapeGrid },
        )
        val backup = LayoutBackup.of(
            grid = grid,
            items = context.homeScreenGridItemsDB.getAllItems(),
            hiddenIcons = context.hiddenIconsDB.getHiddenIcons(),
            encodeIcon = ::encode,
            customIcons = CustomIcons.all(context).filterNot { Profiles.isPrivateSpace(context, it.userSerial) },
        )
        val output = context.contentResolver.openOutputStream(uri, "wt") ?: error("Cannot write $uri")
        output.use { it.write(backup.toJson().toByteArray()) }
    }

    fun read(context: Context, uri: Uri): LayoutBackup {
        val input = context.contentResolver.openInputStream(uri) ?: error("Cannot read $uri")
        return LayoutBackup.fromJson(input.use { it.readBytes().decodeToString() })
    }

    /**
     * Puts [backup] in place of the current home screen and hidden icons, and applies its grid.
     * Returns how many items were left out.
     */
    fun restore(context: Context, backup: LayoutBackup): Int {
        val workSerial = Profiles.all(context)
            .firstOrNull { it != Process.myUserHandle() }
            ?.let { Profiles.serialOf(context, it) }
        val restored = backup.restore(
            workSerial = workSerial,
            isInstalled = { context.isAppInstalled(it) },
            decodeIcon = ::decode,
        )

        // the widgets of the current home screen are not needed any more
        val host = MyAppWidgetHost(context, WIDGET_HOST_ID)
        context.homeScreenGridItemsDB.getAllItems()
            .filter { it.type == ITEM_TYPE_WIDGET && it.widgetId != -1 }
            .forEach { host.deleteAppWidgetId(it.widgetId) }

        val config = context.config
        config.homeRowCount = backup.grid.rows
        config.homeColumnCount = backup.grid.columns
        val landscapeRows = backup.grid.landscapeRows
        val landscapeColumns = backup.grid.landscapeColumns
        if (landscapeRows != null && landscapeColumns != null) {
            config.landscapeHomeRowCount = landscapeRows
            config.landscapeHomeColumnCount = landscapeColumns
        } else {
            config.clearLandscapeGrid()
        }
        // the default apps must not be added on top of the restored ones
        config.wasHomeScreenInit = true

        val items: List<HomeScreenGridItem> = restored.items
        context.homeRepository.write { replaceAll(items) }
        context.hiddenIconsDB.replaceAll(restored.hiddenIcons)
        // a backup has no private space, so its chosen icons are kept
        val privateSpaceIcons = CustomIcons.all(context).filter { Profiles.isPrivateSpace(context, it.userSerial) }
        CustomIcons.replaceAll(context, restored.customIcons + privateSpaceIcons)
        IconPacks.packChanged()

        // the app drawer is read again, without the apps hidden now
        IconCache.clear()
        AppChangeMonitor.fullRefreshNeeded = true
        return restored.skipped
    }

    private fun encode(bitmap: Bitmap): String? {
        val bytes = ByteArrayOutputStream()
        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes)) return null
        return Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
    }

    private fun decode(text: String): Bitmap? = try {
        val bytes = Base64.decode(text, Base64.NO_WRAP)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    } catch (_: IllegalArgumentException) {
        null
    }
}

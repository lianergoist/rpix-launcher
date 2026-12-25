package dk.rpix.launcher.models

import android.appwidget.AppWidgetProviderInfo
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Point
import android.graphics.drawable.Drawable
import androidx.room.*
import dk.rpix.launcher.helpers.ITEM_TYPE_ICON
import dk.rpix.launcher.helpers.ORIENTATION_PORTRAIT
import dk.rpix.launcher.helpers.OWN_USER
import dk.rpix.launcher.helpers.userSuffix

// grid cells are from 0-5 by default. Icons and shortcuts occupy 1 slot only, widgets can be bigger
@Entity(tableName = "home_screen_grid_items", indices = [(Index(value = ["id"], unique = true))])
data class HomeScreenGridItem(
    @PrimaryKey(autoGenerate = true) var id: Long?,
    @ColumnInfo(name = "left") var left: Int,
    @ColumnInfo(name = "top") var top: Int,
    @ColumnInfo(name = "right") var right: Int,
    @ColumnInfo(name = "bottom") var bottom: Int,
    @ColumnInfo(name = "page") var page: Int,
    @ColumnInfo(name = "package_name") var packageName: String,
    @ColumnInfo(name = "activity_name") var activityName: String,   // needed at apps that create multiple icons at install, not just the launcher
    @ColumnInfo(name = "title") var title: String,
    @ColumnInfo(name = "type") var type: Int,
    @ColumnInfo(name = "class_name") var className: String,
    @ColumnInfo(name = "widget_id") var widgetId: Int,
    @ColumnInfo(name = "shortcut_id") var shortcutId: String,   // used at pinned shortcuts at startLauncher call
    @ColumnInfo(name = "icon") var icon: Bitmap? = null,        // store images of pinned shortcuts, those cannot be retrieved after creating
    @ColumnInfo(name = "docked") var docked: Boolean = false,   // special flag, meaning that page, top and bottom don't matter for this item, it is always at the bottom of the screen
    @ColumnInfo(name = "parent_id") var parentId: Long? = null, // id of folder this item is in (if it is in any)

    @Ignore var drawable: Drawable? = null,
    @Ignore var providerInfo: AppWidgetProviderInfo? = null,    // used at widgets
    @Ignore var activityInfo: ActivityInfo? = null,             // used at shortcuts
    @Ignore var widthCells: Int = 1,
    @Ignore var heightCells: Int = 1,
    // the user the app or shortcut belongs to, see OWN_USER
    @ColumnInfo(name = "user_serial", defaultValue = "0") var userSerial: Long = OWN_USER,

    // the cells above are those in portrait. Outside folders an item has cells of its own in
    // landscape; see HomeLayout and WidgetPlacement
    @ColumnInfo(name = "landscape_left", defaultValue = "-1") var landscapeLeft: Int = -1,
    @ColumnInfo(name = "landscape_top", defaultValue = "-1") var landscapeTop: Int = -1,
    @ColumnInfo(name = "landscape_right", defaultValue = "-1") var landscapeRight: Int = -1,
    @ColumnInfo(name = "landscape_bottom", defaultValue = "-1") var landscapeBottom: Int = -1,
    @ColumnInfo(name = "landscape_page", defaultValue = "0") var landscapePage: Int = 0,
    // the orientations the item was placed in by the user, and those a widget was removed from
    @ColumnInfo(name = "placed_in", defaultValue = "$ORIENTATION_PORTRAIT") var placedIn: Int = ORIENTATION_PORTRAIT,
    @ColumnInfo(name = "removed_from", defaultValue = "0") var removedFrom: Int = 0,
    @ColumnInfo(name = "landscape_docked", defaultValue = "0") var landscapeDocked: Boolean = false,
) {
    constructor() : this(null, -1, -1, -1, -1, 0, "", "", "", ITEM_TYPE_ICON, "", -1, "", null, false, null, null, null, null, 1, 1)

    fun getWidthInCells() = if (right == -1 || left == -1) {
        widthCells
    } else {
        right - left + 1
    }

    fun getHeightInCells() = if (bottom == -1 || top == -1) {
        heightCells
    } else {
        bottom - top + 1
    }

    fun getDockAdjustedTop(rowCount: Int): Int {
        return if (!docked) {
            top
        } else {
            rowCount - 1
        }
    }

    fun getDockAdjustedBottom(rowCount: Int): Int {
        return if (!docked) {
            bottom
        } else {
            rowCount - 1
        }
    }

    fun getItemIdentifier() = "$packageName/$activityName${userSuffix(userSerial)}"

    fun getTopLeft(rowCount: Int) = Point(left, getDockAdjustedTop(rowCount))

}

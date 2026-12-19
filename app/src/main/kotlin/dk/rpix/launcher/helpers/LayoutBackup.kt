package dk.rpix.launcher.helpers

import android.graphics.Bitmap
import dk.rpix.launcher.models.HiddenIcon
import dk.rpix.launcher.models.HomeScreenGridItem
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A backup of the home screen, as a JSON file the user saves or opens (step 5.3 of the plan).
 *
 * It holds what is needed to lay the home screen out again, on this device or another one: the
 * grid, every item with its position, the hidden icons and the icons chosen for single apps. It
 * does not hold widget IDs, which
 * belong to this installation: a restored widget is bound again (see [WidgetSync]). An item of a
 * work profile is marked as such, since its profile's serial number means nothing elsewhere.
 *
 * Kept free of Android views so it can be tested on the JVM.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class LayoutBackup(
    /** Raised when a reader of an older format could not read the file correctly; always written. */
    @EncodeDefault
    val format: Int = FORMAT,
    val grid: Grid,
    val items: List<Item>,
    val hiddenIcons: List<Hidden> = emptyList(),
    val customIcons: List<Custom> = emptyList(),
) {
    @Serializable
    data class Grid(
        val rows: Int,
        val columns: Int,
        // null while landscape uses the counts of portrait
        val landscapeRows: Int? = null,
        val landscapeColumns: Int? = null,
    )

    @Serializable
    data class Item(
        val id: Long,
        val type: Type,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val page: Int,
        val docked: Boolean = false,
        val parentId: Long? = null,
        val packageName: String = "",
        val activityName: String = "",
        val title: String = "",
        val className: String = "",
        val shortcutId: String = "",
        val work: Boolean = false,
        /** The icon of a pinned shortcut, as Base64 PNG: Android cannot give it again. */
        val icon: String? = null,
        /** The cells of a widget in landscape, null while it was never placed there; see WidgetPlacement. */
        val landscape: Cells? = null,
        /** False for a widget added in landscape and never placed in portrait. */
        val placedInPortrait: Boolean = true,
        val removedFromPortrait: Boolean = false,
        val removedFromLandscape: Boolean = false,
    )

    @Serializable
    data class Cells(val left: Int, val top: Int, val right: Int, val bottom: Int, val page: Int)

    @Serializable
    enum class Type(val itemType: Int) {
        @SerialName("icon") ICON(ITEM_TYPE_ICON),
        @SerialName("widget") WIDGET(ITEM_TYPE_WIDGET),
        @SerialName("shortcut") SHORTCUT(ITEM_TYPE_SHORTCUT),
        @SerialName("folder") FOLDER(ITEM_TYPE_FOLDER);

        companion object {
            fun of(itemType: Int) = entries.firstOrNull { it.itemType == itemType }
        }
    }

    @Serializable
    data class Hidden(
        val packageName: String,
        val activityName: String,
        val title: String = "",
        val work: Boolean = false,
    )

    /** An icon chosen for one app: [drawable] of the icon pack [pack]. */
    @Serializable
    data class Custom(
        val packageName: String,
        val activityName: String,
        val pack: String,
        val drawable: String,
        val work: Boolean = false,
    )

    /** The home screen made again from a backup: [skipped] items were left out, e.g. of apps that are not installed. */
    data class Restored(
        val items: List<HomeScreenGridItem>,
        val hiddenIcons: List<HiddenIcon>,
        val skipped: Int,
        val customIcons: List<CustomIconEntry> = emptyList(),
    )

    fun toJson(): String = json.encodeToString(serializer(), this)

    /**
     * The items and hidden icons to store instead of the current ones.
     *
     * @param workSerial the serial number of the work profile here, or null when there is none:
     * then the items of a work profile are left out
     * @param isInstalled whether the app is installed for that user; an item of another app is left out
     * @param decodeIcon makes the bitmap of a pinned shortcut; a shortcut without one is left out
     */
    fun restore(
        workSerial: Long?,
        isInstalled: (PackageUser) -> Boolean,
        decodeIcon: (String) -> Bitmap?,
    ): Restored {
        fun userOf(work: Boolean) = if (work) workSerial else OWN_USER

        var skipped = 0
        val kept = items.mapNotNull { item ->
            val restored = restoreItem(item, userOf(item.work), isInstalled, decodeIcon)
            if (restored == null) skipped++
            restored
        }.toMutableList()

        // an item in a folder that is gone, or in no folder at all, cannot be shown
        val folderIds = kept.filter { it.type == ITEM_TYPE_FOLDER }.mapNotNull { it.id }.toSet()
        val orphans = kept.filter { it.parentId != null && it.parentId !in folderIds }
        skipped += orphans.size
        kept.removeAll(orphans)

        // a folder that lost apps is tidied as after an uninstall
        for (folderId in folderIds) {
            val folder = kept.first { it.id == folderId }
            val children = kept.filter { it.parentId == folderId }
            when (val tidy = FolderRules.tidy(children.map { FolderChild(it.id!!, it.left) })) {
                FolderTidy.Remove -> kept.remove(folder)
                is FolderTidy.Dissolve -> {
                    kept.remove(folder)
                    kept.first { it.id == tidy.childId }.apply {
                        parentId = null
                        left = folder.left
                        top = folder.top
                        right = folder.right
                        bottom = folder.bottom
                        page = folder.page
                        docked = folder.docked
                    }
                }

                is FolderTidy.Renumber -> tidy.places.forEach { (id, place) ->
                    kept.first { it.id == id }.apply {
                        left = place
                        right = place
                    }
                }
            }
        }

        val hidden = hiddenIcons.mapNotNull { icon ->
            val userSerial = userOf(icon.work) ?: return@mapNotNull null
            HiddenIcon(null, icon.packageName, icon.activityName, icon.title, null, userSerial)
        }
        val custom = customIcons.mapNotNull { icon ->
            val userSerial = userOf(icon.work) ?: return@mapNotNull null
            CustomIconEntry(icon.packageName, icon.activityName, userSerial, PackIcon(icon.pack, icon.drawable))
        }
        return Restored(items = kept, hiddenIcons = hidden, skipped = skipped, customIcons = custom)
    }

    private fun restoreItem(
        item: Item,
        userSerial: Long?,
        isInstalled: (PackageUser) -> Boolean,
        decodeIcon: (String) -> Bitmap?,
    ): HomeScreenGridItem? {
        if (userSerial == null) return null
        if (item.type != Type.FOLDER && !isInstalled(PackageUser(item.packageName, userSerial))) return null
        val icon = if (item.type == Type.SHORTCUT) item.icon?.let(decodeIcon) ?: return null else null

        return HomeScreenGridItem(
            id = item.id,
            left = item.left,
            top = item.top,
            right = item.right,
            bottom = item.bottom,
            page = item.page,
            packageName = item.packageName,
            activityName = item.activityName,
            title = item.title,
            type = item.type.itemType,
            className = item.className,
            // bound again, see WidgetSync
            widgetId = -1,
            shortcutId = item.shortcutId,
            icon = icon,
            docked = item.docked,
            parentId = item.parentId,
            userSerial = userSerial,
        ).apply {
            placedIn = if (item.placedInPortrait) ORIENTATION_PORTRAIT else 0
            item.landscape?.let { placeIn(landscape = true, PageCells(it.page, it.left, it.top, it.right, it.bottom)) }
            removedFrom = (if (item.removedFromPortrait) ORIENTATION_PORTRAIT else 0) or
                (if (item.removedFromLandscape) ORIENTATION_LANDSCAPE else 0)
        }
    }

    companion object {
        const val FORMAT = 1
        const val MIME_TYPE = "application/json"

        private val json = Json {
            prettyPrint = true
            ignoreUnknownKeys = true
        }

        /** Reads a backup; throws if the text is not one, or of a newer format than this version knows. */
        fun fromJson(text: String): LayoutBackup {
            val backup = json.decodeFromString(serializer(), text)
            require(backup.format <= FORMAT) { "Backup format ${backup.format} is newer than this version of the app" }
            return backup
        }

        /**
         * A backup of [items] and [hiddenIcons]. Items of other profiles than the own one count as
         * work profile items; a private space never has any.
         */
        fun of(
            grid: Grid,
            items: List<HomeScreenGridItem>,
            hiddenIcons: List<HiddenIcon>,
            customIcons: List<CustomIconEntry> = emptyList(),
            encodeIcon: (Bitmap) -> String?,
        ) = LayoutBackup(
            grid = grid,
            items = items.mapNotNull { item ->
                val type = Type.of(item.type) ?: return@mapNotNull null
                Item(
                    id = item.id ?: return@mapNotNull null,
                    type = type,
                    left = item.left,
                    top = item.top,
                    right = item.right,
                    bottom = item.bottom,
                    page = item.page,
                    docked = item.docked,
                    parentId = item.parentId,
                    packageName = item.packageName,
                    activityName = item.activityName,
                    title = item.title,
                    className = item.className,
                    shortcutId = item.shortcutId,
                    work = item.userSerial != OWN_USER,
                    icon = item.icon?.let(encodeIcon),
                    landscape = item.ownCells(landscape = true)?.let {
                        Cells(it.left, it.top, it.right, it.bottom, it.page)
                    },
                    placedInPortrait = item.placedIn and ORIENTATION_PORTRAIT != 0,
                    removedFromPortrait = item.removedFrom and ORIENTATION_PORTRAIT != 0,
                    removedFromLandscape = item.removedFrom and ORIENTATION_LANDSCAPE != 0,
                )
            },
            hiddenIcons = hiddenIcons.map {
                Hidden(it.packageName, it.activityName, it.title, work = it.userSerial != OWN_USER)
            },
            customIcons = customIcons.map {
                Custom(it.packageName, it.activityName, it.icon.pack, it.icon.drawable, work = it.userSerial != OWN_USER)
            },
        )
    }
}

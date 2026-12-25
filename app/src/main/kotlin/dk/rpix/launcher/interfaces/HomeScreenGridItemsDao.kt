package dk.rpix.launcher.interfaces

import androidx.room.*
import dk.rpix.launcher.helpers.FolderChild
import dk.rpix.launcher.helpers.FolderRules
import dk.rpix.launcher.helpers.FolderTidy
import dk.rpix.launcher.helpers.ITEM_TYPE_FOLDER
import dk.rpix.launcher.helpers.ORIENTATION_LANDSCAPE
import dk.rpix.launcher.helpers.ORIENTATION_PORTRAIT
import dk.rpix.launcher.helpers.OWN_USER
import dk.rpix.launcher.helpers.PageCells
import dk.rpix.launcher.helpers.orientationBit
import dk.rpix.launcher.helpers.takePlaceOf
import dk.rpix.launcher.models.HomeScreenGridItem

@Dao
interface HomeScreenGridItemsDao {
    @Query("SELECT * FROM home_screen_grid_items")
    fun getAllItems(): List<HomeScreenGridItem>

    @Query("SELECT * FROM home_screen_grid_items WHERE parent_id = :folderId")
    fun getFolderItems(folderId: Long): List<HomeScreenGridItem>

    @Query("SELECT * FROM home_screen_grid_items WHERE id = :id")
    fun getItem(id: Long): HomeScreenGridItem?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(item: HomeScreenGridItem): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertAll(items: List<HomeScreenGridItem>)

    @Query("UPDATE home_screen_grid_items SET title = :title WHERE package_name = :packageName")
    fun updateAppTitle(title: String, packageName: String)

    @Query("UPDATE home_screen_grid_items SET title = :title WHERE id = :id")
    fun updateItemTitle(title: String, id: Long): Int

    /** Puts the item into the folder [parentId] at [place]. There it has one place, and none on the home screen. */
    @Query(
        "UPDATE home_screen_grid_items SET `left` = :place, `right` = :place, docked = 0, parent_id = :parentId, " +
            "placed_in = $ORIENTATION_PORTRAIT WHERE id = :id"
    )
    fun putInFolder(id: Long, parentId: Long, place: Int)

    @Query("UPDATE home_screen_grid_items SET parent_id = NULL, placed_in = 0 WHERE id = :id")
    fun takeOutOfFolder(id: Long)

    @Update
    fun update(item: HomeScreenGridItem)

    @Query("UPDATE home_screen_grid_items SET widget_id = :widgetId WHERE id = :id")
    fun updateWidgetId(widgetId: Int, id: Long): Int

    @Query("DELETE FROM home_screen_grid_items WHERE id = :id")
    fun deleteItemById(id: Long)

    @Query("DELETE FROM home_screen_grid_items")
    fun deleteAll()

    /** The whole home screen at once, e.g. from a backup (LayoutBackup). */
    @Transaction
    fun replaceAll(items: List<HomeScreenGridItem>) {
        deleteAll()
        insertAll(items)
    }

    @Query("DELETE FROM home_screen_grid_items WHERE parent_id = :id")
    fun deleteItemsWithParentId(id: Long)

    @Transaction
    fun deleteById(id: Long) {
        deleteItemById(id)
        deleteItemsWithParentId(id)
    }

    // A folder keeps the package name of the app it was made from, so folders are left out here:
    // uninstalling that app deleted the folder with all the apps in it
    @Query("DELETE FROM home_screen_grid_items WHERE package_name = :packageName AND user_serial = :userSerial AND type != $ITEM_TYPE_FOLDER")
    fun deleteItemByPackageName(packageName: String, userSerial: Long)

    @Query("SELECT DISTINCT parent_id FROM home_screen_grid_items WHERE package_name = :packageName AND user_serial = :userSerial AND parent_id IS NOT NULL AND type != $ITEM_TYPE_FOLDER")
    fun getFolderIdsOfPackage(packageName: String, userSerial: Long): List<Long>

    @Query("UPDATE home_screen_grid_items SET `left` = :place, `right` = :place WHERE id = :id")
    fun updateFolderPlace(id: Long, place: Int)

    @Query("UPDATE home_screen_grid_items SET `page` = `page` + :shiftBy WHERE `page` > :shiftFrom")
    fun shiftPortraitPage(shiftFrom: Int, shiftBy: Int)

    @Query(
        "UPDATE home_screen_grid_items SET landscape_page = landscape_page + :shiftBy " +
            "WHERE landscape_page > :shiftFrom AND placed_in & $ORIENTATION_LANDSCAPE != 0"
    )
    fun shiftLandscapePage(shiftFrom: Int, shiftBy: Int)

    /** Moves the items on the pages after [shiftFrom] by [shiftBy] pages, in both orientations. */
    @Transaction
    fun shiftPage(shiftFrom: Int, shiftBy: Int) {
        shiftPortraitPage(shiftFrom, shiftBy)
        shiftLandscapePage(shiftFrom, shiftBy)
    }

    @Query(
        "UPDATE home_screen_grid_items SET `left` = :left, `top` = :top, `right` = :right, " +
            "`bottom` = :bottom, `page` = :page, docked = :docked, placed_in = placed_in | $ORIENTATION_PORTRAIT WHERE id = :id"
    )
    fun updatePortraitCells(left: Int, top: Int, right: Int, bottom: Int, page: Int, docked: Boolean, id: Long)

    @Query(
        "UPDATE home_screen_grid_items SET landscape_left = :left, landscape_top = :top, " +
            "landscape_right = :right, landscape_bottom = :bottom, landscape_page = :page, " +
            "landscape_docked = :docked, placed_in = placed_in | $ORIENTATION_LANDSCAPE WHERE id = :id"
    )
    fun updateLandscapeCells(left: Int, top: Int, right: Int, bottom: Int, page: Int, docked: Boolean, id: Long)

    /** Stores [cells] as the item's own in the orientation. */
    fun updateCells(id: Long, cells: PageCells, landscape: Boolean) = with(cells) {
        if (landscape) {
            updateLandscapeCells(left, top, right, bottom, page, docked, id)
        } else {
            updatePortraitCells(left, top, right, bottom, page, docked, id)
        }
    }

    /**
     * Moves an app, shortcut or folder to [cells] in one orientation only. While it has no place
     * of its own in the other one it is shown there from this one, so it gets [otherCells], where
     * it is shown now, as its own: else it would move there too. An item that comes out of a
     * folder had no place in either, and the other orientation starts from [cells].
     */
    @Transaction
    fun moveItem(id: Long, cells: PageCells, landscape: Boolean, otherCells: PageCells?) {
        val item = getItem(id) ?: return
        if (item.parentId != null) {
            takeOutOfFolder(id)
        } else if (otherCells != null && item.placedIn and orientationBit(!landscape) == 0) {
            updateCells(id, otherCells, !landscape)
        }
        updateCells(id, cells, landscape)
    }

    /** Makes a folder called [title] in the places of the item [targetId], which goes into it. */
    @Transaction
    fun makeFolder(targetId: Long, title: String): HomeScreenGridItem? {
        val target = getItem(targetId) ?: return null
        // without the app's package name: an item with it is deleted when that app is uninstalled
        val folder = target.copy(
            id = null,
            type = ITEM_TYPE_FOLDER,
            title = title,
            packageName = "",
            activityName = "",
            userSerial = OWN_USER,
        )
        val folderId = insert(folder)
        putInFolder(targetId, folderId, place = 0)
        return folder.copy(id = folderId)
    }

    @Query("UPDATE home_screen_grid_items SET removed_from = removed_from | :orientation WHERE id = :id")
    fun removeFromOrientation(id: Long, orientation: Int)

    /** Deletes the app [packageName] of the user [userSerial] from the home screen, and tidies the folders it was in. */
    @Transaction
    fun deleteByPackageName(packageName: String, userSerial: Long) {
        val folderIds = getFolderIdsOfPackage(packageName, userSerial)
        deleteItemByPackageName(packageName, userSerial)
        folderIds.forEach { tidyFolder(it) }
    }

    /** Puts the items of [folderId] in [order]; IDs that are not in the folder are skipped. */
    @Transaction
    fun setFolderOrder(folderId: Long, order: List<Long>) {
        FolderRules.placesFor(order, getFolderChildren(folderId)).forEach { (id, place) -> updateFolderPlace(id, place) }
    }

    /**
     * After an item left [folderId]: an empty folder is deleted, the last item takes the place of
     * its folder, and otherwise the gap is closed. See [FolderRules.tidy].
     */
    @Transaction
    fun tidyFolder(folderId: Long) {
        val folder = getItem(folderId)?.takeIf { it.type == ITEM_TYPE_FOLDER } ?: return
        when (val tidy = FolderRules.tidy(getFolderChildren(folderId))) {
            FolderTidy.Remove -> deleteItemById(folderId)
            is FolderTidy.Dissolve -> {
                getItem(tidy.childId)?.let { child ->
                    child.takePlaceOf(folder)
                    update(child)
                }
                deleteItemById(folderId)
            }

            is FolderTidy.Renumber -> tidy.places.forEach { (id, place) -> updateFolderPlace(id, place) }
        }
    }

    private fun getFolderChildren(folderId: Long) =
        getFolderItems(folderId).mapNotNull { child -> child.id?.let { FolderChild(it, child.left) } }
}

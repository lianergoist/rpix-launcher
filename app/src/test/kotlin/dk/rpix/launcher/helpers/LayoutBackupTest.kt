package dk.rpix.launcher.helpers

import dk.rpix.launcher.models.HiddenIcon
import dk.rpix.launcher.models.HomeScreenGridItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutBackupTest {
    private val grid = LayoutBackup.Grid(rows = 6, columns = 5)

    private fun item(
        id: Long,
        type: Int = ITEM_TYPE_ICON,
        pkg: String = "pkg.$id",
        left: Int = 0,
        top: Int = 0,
        parentId: Long? = null,
        userSerial: Long = OWN_USER,
        widgetId: Int = -1,
    ) = HomeScreenGridItem(
        id = id, left = left, top = top, right = left, bottom = top, page = 0,
        packageName = pkg, activityName = "Main", title = "App $id", type = type,
        className = if (type == ITEM_TYPE_WIDGET) "$pkg.Widget" else "", widgetId = widgetId,
        shortcutId = "", parentId = parentId, userSerial = userSerial
    )

    private fun backupOf(vararg items: HomeScreenGridItem, hidden: List<HiddenIcon> = emptyList()) =
        LayoutBackup.of(grid, items.toList(), hidden) { "png" }

    private fun LayoutBackup.restoreAll(workSerial: Long? = null, notInstalled: Set<String> = emptySet()) =
        restore(workSerial, isInstalled = { it.packageName !in notInstalled }, decodeIcon = { null })

    @Test
    fun aBackupReadsBackTheSame() {
        val backup = backupOf(item(1), item(2, type = ITEM_TYPE_FOLDER, pkg = ""), item(3, parentId = 2))
        assertEquals(backup, LayoutBackup.fromJson(backup.toJson()))
    }

    @Test
    fun aRestoredLayoutKeepsPositionsAndFolders() {
        val restored = backupOf(
            item(1, left = 2, top = 3),
            item(2, type = ITEM_TYPE_FOLDER, pkg = "", left = 1),
            item(3, parentId = 2, left = 0),
            item(4, parentId = 2, left = 1),
        ).restoreAll()

        assertEquals(0, restored.skipped)
        assertEquals(listOf(1L, 2L, 3L, 4L), restored.items.map { it.id })
        assertEquals(2 to 3, restored.items[0].left to restored.items[0].top)
        assertEquals(listOf(2L, 2L), restored.items.filter { it.parentId != null }.map { it.parentId })
    }

    @Test
    fun aWidgetIsRestoredWithoutItsIdSoItIsBoundAgain() {
        val restored = backupOf(item(1, type = ITEM_TYPE_WIDGET, widgetId = 42)).restoreAll()
        assertEquals(-1, restored.items.single().widgetId)
        assertEquals("pkg.1.Widget", restored.items.single().className)
    }

    @Test
    fun aWidgetKeepsItsPlacesInBothOrientations() {
        val widget = item(1, type = ITEM_TYPE_WIDGET, widgetId = 42, left = 0, top = 0).apply {
            right = 2
            bottom = 1
            placeIn(landscape = true, PageCells(page = 1, left = 4, top = 0, right = 7, bottom = 2))
            removedFrom = ORIENTATION_PORTRAIT
        }
        val backup = backupOf(widget)
        val restored = LayoutBackup.fromJson(backup.toJson()).restoreAll().items.single()

        assertEquals(PageCells(0, 0, 0, 2, 1), restored.portraitCells())
        assertEquals(PageCells(1, 4, 0, 7, 2), restored.ownCells(landscape = true))
        assertEquals(ORIENTATION_BOTH, restored.placedIn)
        assertEquals(ORIENTATION_PORTRAIT, restored.removedFrom)
    }

    @Test
    fun anIconKeepsItsPlacesInBothOrientations() {
        val icon = item(1, left = 2, top = 3).apply {
            placeIn(landscape = true, PageCells(page = 0, left = 5, top = 6, right = 5, bottom = 6, docked = true))
        }
        val restored = LayoutBackup.fromJson(backupOf(icon).toJson()).restoreAll().items.single()

        assertEquals(icon.ownCells(landscape = false), restored.ownCells(landscape = false))
        assertEquals(PageCells(0, 5, 6, 5, 6, docked = true), restored.ownCells(landscape = true))
        assertEquals(false, restored.docked)
    }

    @Test
    fun aWidgetOfAnOlderBackupCountsAsPlacedInPortrait() {
        val restored = backupOf(item(1, type = ITEM_TYPE_WIDGET, widgetId = 42)).restoreAll().items.single()
        assertEquals(ORIENTATION_PORTRAIT, restored.placedIn)
        assertEquals(0, restored.removedFrom)
    }

    @Test
    fun appsThatAreNotInstalledAreLeftOut() {
        val restored = backupOf(item(1), item(2)).restoreAll(notInstalled = setOf("pkg.2"))
        assertEquals(listOf(1L), restored.items.map { it.id })
        assertEquals(1, restored.skipped)
    }

    @Test
    fun aFolderLeftWithOneAppIsDissolvedIntoItsPlace() {
        val restored = backupOf(
            item(2, type = ITEM_TYPE_FOLDER, pkg = "", left = 3, top = 1),
            item(3, parentId = 2, left = 0),
            item(4, parentId = 2, left = 1),
        ).restoreAll(notInstalled = setOf("pkg.3"))

        val app = restored.items.single()
        assertEquals(4L, app.id)
        assertNull(app.parentId)
        assertEquals(3 to 1, app.left to app.top)
    }

    @Test
    fun aFolderThatLostAppsClosesTheGap() {
        val restored = backupOf(
            item(2, type = ITEM_TYPE_FOLDER, pkg = ""),
            item(3, parentId = 2, left = 0),
            item(4, parentId = 2, left = 1),
            item(5, parentId = 2, left = 2),
        ).restoreAll(notInstalled = setOf("pkg.3"))

        assertEquals(mapOf(4L to 0, 5L to 1), restored.items.filter { it.parentId == 2L }.associate { it.id to it.left })
    }

    @Test
    fun workProfileItemsGoToTheWorkProfileHereOrAreLeftOut() {
        val backup = backupOf(item(1), item(2, userSerial = 10))
        assertTrue(backup.items.single { it.id == 2L }.work)

        assertEquals(listOf(OWN_USER, 17L), backup.restoreAll(workSerial = 17).items.map { it.userSerial })

        val withoutProfile = backup.restoreAll(workSerial = null)
        assertEquals(listOf(1L), withoutProfile.items.map { it.id })
        assertEquals(1, withoutProfile.skipped)
    }

    @Test
    fun aShortcutWhoseIconCannotBeMadeIsLeftOut() {
        val restored = backupOf(item(1, type = ITEM_TYPE_SHORTCUT)).restoreAll()
        assertTrue(restored.items.isEmpty())
    }

    @Test
    fun hiddenIconsAreRestored() {
        val hidden = listOf(HiddenIcon(7, "pkg.h", "Main", "Hidden", null, OWN_USER))
        val restored = backupOf(item(1), hidden = hidden).restoreAll()
        assertEquals(listOf("pkg.h/Main"), restored.hiddenIcons.map { it.getIconIdentifier() })
    }

    @Test
    fun chosenIconsAreRestoredForTheirProfile() {
        val chosen = listOf(
            CustomIconEntry("pkg.a", "Main", OWN_USER, PackIcon("icons.pack", "app_a")),
            CustomIconEntry("pkg.w", "Main", 10L, PackIcon("icons.pack", "app_w")),
        )
        val backup = LayoutBackup.of(grid, listOf(item(1)), emptyList(), chosen) { "png" }
        assertEquals(backup, LayoutBackup.fromJson(backup.toJson()))

        val withWork = backup.restoreAll(workSerial = 11L).customIcons
        assertEquals(listOf(OWN_USER, 11L), withWork.map { it.userSerial })
        assertEquals(PackIcon("icons.pack", "app_w"), withWork[1].icon)

        val withoutWork = backup.restoreAll(workSerial = null).customIcons
        assertEquals(listOf("pkg.a"), withoutWork.map { it.packageName })
    }

    @Test
    fun aBackupWithoutChosenIconsRestoresNone() {
        val json = backupOf(item(1)).toJson()
        assertTrue("customIcons" !in json)
        assertTrue(LayoutBackup.fromJson(json).restoreAll().customIcons.isEmpty())
    }

    @Test
    fun theFormatIsAlwaysWritten() {
        assertTrue(backupOf(item(1)).toJson().contains("\"format\": ${LayoutBackup.FORMAT}"))
    }

    @Test
    fun aNewerFormatIsRefused() {
        val newer = LayoutBackup(format = LayoutBackup.FORMAT + 1, grid = grid, items = emptyList()).toJson()
        assertThrows(IllegalArgumentException::class.java) { LayoutBackup.fromJson(newer) }
    }

    @Test
    fun unknownFieldsOfALaterVersionAreIgnored() {
        val text = """{"format":1,"grid":{"rows":4,"columns":4,"dock":"x"},"items":[],"theme":"dark"}"""
        assertEquals(4, LayoutBackup.fromJson(text).grid.rows)
    }
}

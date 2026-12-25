package dk.rpix.launcher.databases

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dk.rpix.launcher.helpers.ITEM_TYPE_FOLDER
import dk.rpix.launcher.helpers.PageCells
import dk.rpix.launcher.helpers.ownCells
import dk.rpix.launcher.helpers.placeIn
import dk.rpix.launcher.models.HomeScreenGridItem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** The places an item has in portrait and in landscape, as the database keeps them. */
@RunWith(AndroidJUnit4::class)
class HomeScreenGridItemsDaoTest {
    private val db = Room.inMemoryDatabaseBuilder(
        InstrumentationRegistry.getInstrumentation().targetContext, AppsDatabase::class.java
    ).allowMainThreadQueries().build()
    private val dao = db.HomeScreenGridItemsDao()

    @After
    fun close() = db.close()

    private fun cell(left: Int, top: Int, docked: Boolean = false) = PageCells(0, left, top, left, top, docked)

    private fun insert(cells: PageCells, landscape: PageCells? = null) = dao.insert(
        HomeScreenGridItem().apply {
            packageName = "org.example"
            placeIn(landscape = false, cells)
            landscape?.let { placeIn(landscape = true, it) }
        }
    )

    private fun places(id: Long) = dao.getItem(id)!!.let { it.ownCells(landscape = false) to it.ownCells(landscape = true) }

    @Test
    fun movingInLandscapeKeepsPortrait() {
        val id = insert(cell(1, 1))
        dao.moveItem(id, cell(5, 6, docked = true), landscape = true, otherCells = cell(1, 1))
        assertEquals(cell(1, 1) to cell(5, 6, docked = true), places(id))
    }

    @Test
    fun movingInPortraitKeepsWhereLandscapeShowsIt() {
        val id = insert(cell(1, 1))
        dao.moveItem(id, cell(3, 2), landscape = false, otherCells = cell(1, 1))
        assertEquals(cell(3, 2) to cell(1, 1), places(id))

        // from then on landscape has a place of its own, which wins
        dao.moveItem(id, cell(0, 0), landscape = false, otherCells = cell(7, 7))
        assertEquals(cell(0, 0) to cell(1, 1), places(id))
    }

    @Test
    fun aFolderHasThePlacesOfItsFirstAppAndGivesThemToItsLast() {
        val target = insert(cell(1, 1), landscape = cell(4, 0))
        val other = insert(cell(2, 2), landscape = cell(6, 0))
        val folder = dao.makeFolder(target, "Folder")!!
        dao.putInFolder(other, folder.id!!, place = 1)
        assertEquals(ITEM_TYPE_FOLDER, dao.getItem(folder.id!!)!!.type)
        assertEquals(cell(1, 1) to cell(4, 0), places(folder.id!!))

        // out of the folder it is placed in this orientation only, and the other app is alone in it
        dao.moveItem(target, cell(3, 3), landscape = true, otherCells = null)
        dao.tidyFolder(folder.id!!)
        assertEquals(null to cell(3, 3), places(target))
        assertEquals(cell(1, 1) to cell(4, 0), places(other))
        assertNull(dao.getItem(other)!!.parentId)
        assertNull(dao.getItem(folder.id!!))
    }
}

package dk.rpix.launcher.helpers

import dk.rpix.launcher.models.HomeScreenGridItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeLayoutTest {
    private fun cell(left: Int, top: Int, page: Int = 0, docked: Boolean = false) =
        PageCells(page, left, top, left, top, docked)

    private fun item(id: Long, cells: PageCells, type: Int = ITEM_TYPE_ICON) = HomeScreenGridItem().apply {
        this.id = id
        this.type = type
        placeIn(landscape = false, cells)
    }

    // 8 columns and 4 rows above the dock
    private fun landscape(vararg items: HomeScreenGridItem) =
        HomeLayout.arrange(items.toList(), landscape = true, columns = 8, rows = 5)

    @Test
    fun `an icon never placed in landscape is shown where it is in portrait`() {
        val shown = landscape(item(1, cell(2, 3)), item(2, cell(1, 5, docked = true)))
        assertEquals(cell(2, 3), shown[1])
        assertEquals(cell(1, 5, docked = true), shown[2])
    }

    @Test
    fun `each orientation keeps its own place`() {
        val icon = item(1, cell(2, 3)).apply { placeIn(landscape = true, cell(7, 4, docked = true)) }
        assertEquals(cell(7, 4, docked = true), landscape(icon)[1])
        assertEquals(cell(2, 3), HomeLayout.arrange(listOf(icon), landscape = false, columns = 4, rows = 6)[1])
    }

    @Test
    fun `an icon added in landscape starts portrait from there, inside the grid`() {
        val icon = item(1, cell(7, 1)).apply { placeOnlyIn(landscape = true) }
        assertNull(icon.ownCells(landscape = false))
        assertEquals(cell(3, 1), HomeLayout.arrange(listOf(icon), landscape = false, columns = 4, rows = 6)[1])
    }

    @Test
    fun `an icon outside the grid goes to the nearest free cell, not to one another icon keeps`() {
        // 1 does not fit, and 2, later in the list, is where it would go
        val shown = landscape(item(1, cell(2, 5)), item(2, cell(2, 3)))
        assertEquals(cell(2, 3), shown[2])
        assertEquals(cell(2, 2), shown[1])
    }

    @Test
    fun `an icon gives way to what was placed in landscape`() {
        val placed = item(2, cell(0, 0)).apply { placeIn(landscape = true, cell(3, 1)) }
        val widget = item(3, PageCells(0, 0, 0, 1, 1), ITEM_TYPE_WIDGET).apply {
            placeIn(landscape = true, PageCells(0, 0, 0, 1, 1))
        }
        val shown = landscape(item(1, cell(3, 1)), placed, widget, item(4, cell(0, 1)))
        assertEquals(cell(3, 1), shown[2])
        assertEquals(PageCells(0, 0, 0, 1, 1), shown[3])
        assertEquals("no two items overlap", 4, shown.size)
        assertEquals(false, shown.values.any { a -> shown.values.any { b -> a !== b && a.overlaps(b) } })
    }

    @Test
    fun `an icon under a widget placed in the same orientation moves beside it`() {
        val widget = item(1, PageCells(0, 0, 0, 2, 1), ITEM_TYPE_WIDGET)
        val shown = HomeLayout.arrange(
            listOf(item(2, cell(2, 0)), widget, item(3, cell(3, 0))), landscape = false, columns = 6, rows = 6
        )
        assertEquals(PageCells(0, 0, 0, 2, 1), shown[1])
        assertEquals(cell(3, 0), shown[3])
        assertEquals("the nearest free cell, in reading order", cell(4, 0), shown[2])
    }

    @Test
    fun `without room on its page an icon goes to the next one`() {
        val full = (0 until 32).map { item(it + 10L, cell(it % 8, it / 8)) }
        val shown = landscape(*full.toTypedArray(), item(1, cell(0, 7)))
        assertEquals(cell(0, 3, page = 1), shown[1])
    }

    @Test
    fun `a docked icon outside the dock moves in it, or above it when it is full`() {
        fun portrait(vararg items: HomeScreenGridItem) =
            HomeLayout.arrange(items.toList(), landscape = false, columns = 2, rows = 5)

        val outside = item(1, cell(7, 4, docked = true))
        assertEquals(cell(1, 4, docked = true), portrait(outside)[1])

        val dock = arrayOf(item(2, cell(0, 4, docked = true)), item(3, cell(1, 4, docked = true)))
        assertEquals(cell(1, 3), portrait(outside, *dock)[1])
    }

    @Test
    fun `docked icons are in no page's way, and items in folders are not placed`() {
        val inFolder = item(3, cell(0, 0)).apply { parentId = 2 }
        val shown = landscape(item(1, cell(0, 3)), item(2, cell(0, 3, docked = true), ITEM_TYPE_FOLDER), inFolder)
        assertEquals(cell(0, 3), shown[1])
        assertEquals(setOf(1L, 2L), shown.keys)
    }

    @Test
    fun `storing where an icon is shown moves nothing else`() {
        val items = listOf(item(1, cell(1, 6)), item(2, cell(1, 3)), item(3, cell(1, 7)), item(4, cell(0, 9)))
        val before = landscape(*items.toTypedArray())
        items.forEach { icon ->
            icon.placeIn(landscape = true, before.getValue(icon.id!!))
            assertEquals(before, landscape(*items.toTypedArray()))
        }
    }
}

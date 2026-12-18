package dk.rpix.launcher.helpers

import dk.rpix.launcher.models.HomeScreenGridItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetPlacementTest {
    private fun cells(left: Int, top: Int, right: Int, bottom: Int, page: Int = 0) =
        PageCells(page, left, top, right, bottom)

    @Test
    fun `a widget larger than the grid is made smaller and moved inside`() {
        // 4 x 5 in portrait, shown in a landscape grid of 8 columns and 3 rows above the dock
        assertEquals(cells(2, 0, 5, 2), WidgetPlacement.fit(cells(2, 1, 5, 5), columns = 8, rows = 3))
    }

    @Test
    fun `a widget past the right edge moves left and keeps its size`() {
        assertEquals(cells(2, 1, 5, 2), WidgetPlacement.fit(cells(4, 1, 7, 2), columns = 6, rows = 5))
    }

    @Test
    fun `a widget that fits stays where it is`() {
        val placed = WidgetPlacement.place(
            widgets = listOf(WidgetToPlace(1, own = cells(0, 0, 2, 1), source = cells(3, 3, 5, 4))),
            taken = emptyList(),
            columns = 6,
            rows = 5,
        )
        assertEquals(cells(0, 0, 2, 1), placed[1])
    }

    @Test
    fun `a widget never placed in this orientation starts from the other one`() {
        val placed = WidgetPlacement.place(
            widgets = listOf(WidgetToPlace(1, own = null, source = cells(3, 3, 5, 4))),
            taken = emptyList(),
            columns = 6,
            rows = 5,
        )
        assertEquals(cells(3, 3, 5, 4), placed[1])
    }

    @Test
    fun `a moved widget goes to the nearest free place`() {
        val placed = WidgetPlacement.place(
            widgets = listOf(WidgetToPlace(1, own = null, source = cells(0, 0, 1, 1))),
            taken = listOf(cells(0, 0, 0, 0)),
            columns = 4,
            rows = 4,
        )
        assertEquals(cells(1, 0, 2, 1), placed[1])
    }

    @Test
    fun `widgets placed here keep their cells, the moved ones go around them`() {
        val placed = WidgetPlacement.place(
            widgets = listOf(
                WidgetToPlace(1, own = null, source = cells(0, 0, 1, 1)),
                WidgetToPlace(2, own = cells(0, 0, 1, 1), source = cells(0, 0, 1, 1)),
            ),
            taken = emptyList(),
            columns = 4,
            rows = 2,
        )
        assertEquals(cells(0, 0, 1, 1), placed[2])
        assertEquals(cells(2, 0, 3, 1), placed[1])
    }

    @Test
    fun `a widget overlaps when nothing is free`() {
        val placed = WidgetPlacement.place(
            widgets = listOf(WidgetToPlace(1, own = null, source = cells(0, 0, 1, 1))),
            taken = listOf(cells(0, 0, 0, 0), cells(3, 1, 3, 1)),
            columns = 4,
            rows = 2,
        )
        assertEquals(cells(1, 0, 2, 1), placed[1])

        val full = WidgetPlacement.place(
            widgets = listOf(WidgetToPlace(1, own = null, source = cells(0, 0, 1, 1))),
            taken = listOf(cells(0, 0, 0, 0), cells(2, 1, 2, 1)),
            columns = 3,
            rows = 2,
        )
        assertEquals(cells(0, 0, 1, 1), full[1])
    }

    @Test
    fun `items on another page are not in the way`() {
        val placed = WidgetPlacement.place(
            widgets = listOf(WidgetToPlace(1, own = null, source = cells(0, 0, 1, 1, page = 1))),
            taken = listOf(cells(0, 0, 3, 3, page = 0)),
            columns = 4,
            rows = 4,
        )
        assertEquals(cells(0, 0, 1, 1, page = 1), placed[1])
    }

    @Test
    fun `an item knows its own cells and where to start from in each orientation`() {
        val widget = HomeScreenGridItem().apply {
            left = 1; top = 1; right = 3; bottom = 2; page = 0
        }
        assertEquals(cells(1, 1, 3, 2), widget.ownCells(landscape = false))
        assertNull(widget.ownCells(landscape = true))
        assertEquals(cells(1, 1, 3, 2), widget.sourceCells(landscape = true))

        widget.placeIn(landscape = true, cells(4, 0, 7, 1, page = 1))
        assertEquals(cells(4, 0, 7, 1, page = 1), widget.ownCells(landscape = true))
        assertEquals(cells(1, 1, 3, 2), widget.ownCells(landscape = false))
    }

    @Test
    fun `a widget added in landscape starts portrait from its landscape cells`() {
        val widget = HomeScreenGridItem().apply {
            left = 5; top = 0; right = 7; bottom = 1; page = 0
            placedIn = 0
            placeIn(landscape = true, portraitCells())
        }
        assertNull(widget.ownCells(landscape = false))
        assertEquals(cells(5, 0, 7, 1), widget.sourceCells(landscape = false))
        assertFalse(widget.sourceCells(landscape = false).fits(columns = 6, rows = 5))
    }
}

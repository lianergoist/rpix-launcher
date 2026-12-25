package dk.rpix.launcher.helpers

import dk.rpix.launcher.models.HomeScreenGridItem
import kotlin.math.abs

/**
 * An icon to place: [own] are the cells it was given in this orientation, null if it was never
 * placed in it; [source] are the cells to start from then, those of the other orientation.
 */
data class IconToPlace(val id: Long, val own: PageCells?, val source: PageCells)

/**
 * Where everything on the home screen is shown in one orientation. Apps, shortcuts and folders
 * have a place of their own in portrait and in landscape, as widgets do (see [WidgetPlacement]):
 *
 * - an icon placed in this orientation keeps its cell as long as that fits the grid and no widget
 *   was placed on it;
 * - an icon never placed here is shown in the cell it has in the other orientation;
 * - where that cell is taken or outside the grid, it goes to the nearest free one: in the dock for
 *   a docked icon, else on its page, else on the first page after it with room.
 *
 * The items inside a folder are the same in both orientations and are not placed here.
 */
object HomeLayout {
    /**
     * The cells of every item outside folders, by item ID, in a grid of [columns] and [rows], the
     * last of which is the dock. Widgets removed from the orientation are left out.
     */
    fun arrange(items: List<HomeScreenGridItem>, landscape: Boolean, columns: Int, rows: Int): Map<Long, PageCells> {
        val rowsAboveDock = (rows - 1).coerceAtLeast(1)
        val (allWidgets, icons) = items.filter { it.id != null && it.parentId == null }
            .partition { it.type == ITEM_TYPE_WIDGET }
        val widgets = allWidgets.filter { it.removedFrom and orientationBit(landscape) == 0 }
            .map { WidgetToPlace(it.id!!, it.ownCells(landscape), it.sourceCells(landscape)) }

        val placedIcons = placeIcons(
            icons = icons.map { IconToPlace(it.id!!, it.ownCells(landscape), it.sourceCells(landscape)) },
            taken = widgets.mapNotNull { it.own }.filter { it.fits(columns, rowsAboveDock) },
            columns = columns,
            rows = rowsAboveDock
        )
        return placedIcons + WidgetPlacement.place(widgets, placedIcons.values.toList(), columns, rowsAboveDock)
    }

    /** The cell of every icon in a grid of [columns] and [rows] (those above the dock), by item ID. */
    fun placeIcons(icons: List<IconToPlace>, taken: List<PageCells>, columns: Int, rows: Int): Map<Long, PageCells> {
        val placed = LinkedHashMap<Long, PageCells>()
        val occupied = taken.toMutableList()
        fun put(icon: IconToPlace, cells: PageCells) {
            placed[icon.id] = cells
            occupied += cells
        }

        // a widget may lie on an icon's cell from when icons had one place for both orientations
        val (keeping, others) = icons.partition { icon ->
            icon.own != null && icon.own.fits(columns, rows) && taken.none { it.overlaps(icon.own) }
        }
        keeping.forEach { put(it, it.own!!) }

        // first those that can stay where they are, so that no displaced icon takes their cell
        val displaced = others.filter { icon ->
            val start = icon.own ?: icon.source
            val stays = start.fits(columns, rows) && occupied.none { it.overlaps(start) }
            if (stays) put(icon, start)
            !stays
        }
        displaced.forEach { put(it, nearestFreeCell(it.own ?: it.source, columns, rows, occupied)) }
        return placed
    }

    private fun nearestFreeCell(start: PageCells, columns: Int, rows: Int, taken: List<PageCells>): PageCells {
        fun isFree(cells: PageCells) = taken.none { it.overlaps(cells) }

        if (start.docked) {
            (0 until columns).sortedBy { abs(it - start.left) }
                .map { start.movedTo(it, start.top) }
                .firstOrNull(::isFree)
                ?.let { return it }
        }

        // a full dock: just above it, on the first page
        val wanted = if (start.docked) {
            PageCells(page = 0, left = start.left, top = rows - 1, right = start.right, bottom = rows - 1)
        } else {
            start
        }
        val from = WidgetPlacement.fit(wanted, columns, rows)
        val nearest = (0 until rows).flatMap { row -> (0 until columns).map { from.movedTo(it, row) } }
            .sortedBy { abs(it.left - from.left) + abs(it.top - from.top) }
        // a page after the last one is empty, so this ends
        return generateSequence(from.page) { it + 1 }
            .firstNotNullOf { page -> nearest.map { it.copy(page = page) }.firstOrNull(::isFree) }
    }
}

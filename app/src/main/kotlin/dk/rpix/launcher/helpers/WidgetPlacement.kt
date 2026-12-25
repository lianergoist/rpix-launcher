package dk.rpix.launcher.helpers

import dk.rpix.launcher.models.HomeScreenGridItem
import kotlin.math.abs

/** The bit of portrait in [dk.rpix.launcher.models.HomeScreenGridItem.placedIn] and `removedFrom`. */
const val ORIENTATION_PORTRAIT = 1

/** The bit of landscape in [dk.rpix.launcher.models.HomeScreenGridItem.placedIn] and `removedFrom`. */
const val ORIENTATION_LANDSCAPE = 2

/** Both orientations. */
const val ORIENTATION_BOTH = ORIENTATION_PORTRAIT or ORIENTATION_LANDSCAPE

fun orientationBit(landscape: Boolean) = if (landscape) ORIENTATION_LANDSCAPE else ORIENTATION_PORTRAIT

/**
 * The cells from column [left] to [right] and from row [top] to [bottom] on [page]. In the dock,
 * when [docked], only the columns count: it is one row, the same on every page.
 */
data class PageCells(
    val page: Int,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val docked: Boolean = false,
) {
    val width: Int get() = right - left + 1
    val height: Int get() = bottom - top + 1

    fun overlaps(other: PageCells): Boolean {
        val sameRows = docked || (page == other.page && top <= other.bottom && other.top <= bottom)
        return docked == other.docked && sameRows && left <= other.right && other.left <= right
    }

    /** Whether the cells lie in a grid of [columns] and [rows], the rows above the dock. */
    fun fits(columns: Int, rows: Int) = left >= 0 && right < columns && (docked || (top >= 0 && bottom < rows))

    fun movedTo(left: Int, top: Int) = copy(left = left, top = top, right = left + width - 1, bottom = top + height - 1)
}

/**
 * A widget to place: [own] are the cells it was given in this orientation, null if it was never
 * placed in it; [source] are the cells to start from then, those of the other orientation.
 */
data class WidgetToPlace(val id: Long, val own: PageCells?, val source: PageCells)

/**
 * Where the widgets are shown in one orientation. A widget has cells of its own in portrait and
 * in landscape, and it is always shown, so that it never seems to vanish when the screen turns
 * or the grid gets smaller:
 *
 * - a widget placed in this orientation keeps its cells as long as they fit the grid;
 * - a widget never placed here, or one that no longer fits, starts from the cells it has, made
 *   smaller and moved inside the grid where needed, and goes to the nearest free place of that
 *   size on its page. Where nothing is free it overlaps what is there.
 *
 * The cells found for the second kind are only shown; they are stored once the user moves or
 * resizes the widget in this orientation.
 */
object WidgetPlacement {
    /** Makes [cells] at most as large as a grid of [columns] and [rows], and moves them inside it. */
    fun fit(cells: PageCells, columns: Int, rows: Int): PageCells {
        val width = cells.width.coerceIn(1, columns)
        val height = cells.height.coerceIn(1, rows)
        val left = cells.left.coerceIn(0, columns - width)
        val top = cells.top.coerceIn(0, rows - height)
        return PageCells(cells.page, left, top, left + width - 1, top + height - 1)
    }

    /** The free place of the size of [cells], on their page, nearest to them; [cells] when none is free. */
    fun nearestFree(cells: PageCells, columns: Int, rows: Int, taken: List<PageCells>): PageCells {
        if (taken.none { it.overlaps(cells) }) {
            return cells
        }

        return (0..rows - cells.height)
            .flatMap { top -> (0..columns - cells.width).map { left -> cells.movedTo(left, top) } }
            .filter { place -> taken.none { it.overlaps(place) } }
            .minByOrNull { abs(it.left - cells.left) + abs(it.top - cells.top) }
            ?: cells
    }

    /**
     * The cells of every widget in a grid of [columns] and [rows] (the rows above the dock), by
     * widget ID; [taken] are the cells of the other items, which keep theirs.
     */
    fun place(
        widgets: List<WidgetToPlace>,
        taken: List<PageCells>,
        columns: Int,
        rows: Int,
    ): Map<Long, PageCells> {
        val placed = LinkedHashMap<Long, PageCells>()
        val occupied = taken.toMutableList()
        val (keeping, moving) = widgets.partition { it.own?.fits(columns, rows) == true }
        keeping.forEach { widget ->
            placed[widget.id] = widget.own!!
            occupied += widget.own
        }

        moving.forEach { widget ->
            val start = fit(widget.own ?: widget.source, columns, rows)
            val cells = nearestFree(start, columns, rows, occupied)
            placed[widget.id] = cells
            occupied += cells
        }
        return placed
    }
}

fun HomeScreenGridItem.portraitCells() = PageCells(page, left, top, right, bottom, docked)

fun HomeScreenGridItem.landscapeCells() =
    PageCells(landscapePage, landscapeLeft, landscapeTop, landscapeRight, landscapeBottom, landscapeDocked)

/** The cells the user gave this item in the orientation, or null if it was never placed in it. */
fun HomeScreenGridItem.ownCells(landscape: Boolean): PageCells? = when {
    placedIn and orientationBit(landscape) == 0 -> null
    landscape -> landscapeCells()
    else -> portraitCells()
}

/** The cells to place this item from where it has none of its own: those of the other orientation. */
fun HomeScreenGridItem.sourceCells(landscape: Boolean): PageCells =
    if (!landscape && placedIn and ORIENTATION_LANDSCAPE != 0) landscapeCells() else portraitCells()

/** Gives this item [cells] in the orientation, as if the user had placed it there. */
fun HomeScreenGridItem.placeIn(landscape: Boolean, cells: PageCells) {
    if (landscape) {
        landscapeLeft = cells.left
        landscapeTop = cells.top
        landscapeRight = cells.right
        landscapeBottom = cells.bottom
        landscapePage = cells.page
        landscapeDocked = cells.docked
    } else {
        left = cells.left
        top = cells.top
        right = cells.right
        bottom = cells.bottom
        page = cells.page
        docked = cells.docked
    }
    placedIn = placedIn or orientationBit(landscape)
}

/** For a new item: the cells it has now were given to it in this orientation only; the other one starts from them. */
fun HomeScreenGridItem.placeOnlyIn(landscape: Boolean) {
    val cells = portraitCells()
    placedIn = 0
    placeIn(landscape, cells)
}

/** Moves this item out of [folder] to the places the folder has, in both orientations. */
fun HomeScreenGridItem.takePlaceOf(folder: HomeScreenGridItem) {
    parentId = null
    placeIn(landscape = false, folder.portraitCells())
    placeIn(landscape = true, folder.landscapeCells())
    placedIn = folder.placedIn
}

package dk.rpix.launcher.views

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.util.LruCache
import android.util.Size
import android.util.SizeF
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.RelativeLayout
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.toRect
import androidx.core.graphics.withScale
import androidx.core.graphics.withTranslation
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat.Type
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.customview.widget.ExploreByTouchHelper
import com.google.android.material.math.MathUtils
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.getContrastColor
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.performHapticFeedback
import org.fossify.commons.helpers.FontHelper
import org.fossify.commons.helpers.isSPlus
import dk.rpix.launcher.R
import dk.rpix.launcher.activities.MainActivity
import dk.rpix.launcher.databinding.HomeScreenGridBinding
import dk.rpix.launcher.extensions.config
import dk.rpix.launcher.extensions.homeGrid
import dk.rpix.launcher.extensions.isLandscape
import dk.rpix.launcher.extensions.getDrawableForPackageName
import dk.rpix.launcher.extensions.getHomeIconDrawable
import dk.rpix.launcher.helpers.HomeSnapshot
import dk.rpix.launcher.helpers.homeRepository
import dk.rpix.launcher.helpers.ITEM_TYPE_FOLDER
import dk.rpix.launcher.helpers.CellRect
import dk.rpix.launcher.helpers.Drop
import dk.rpix.launcher.helpers.DropPlan
import dk.rpix.launcher.helpers.DropPlanner
import dk.rpix.launcher.helpers.FolderChild
import dk.rpix.launcher.helpers.FolderRules
import dk.rpix.launcher.helpers.FolderTidy
import dk.rpix.launcher.helpers.Footprint
import dk.rpix.launcher.helpers.GridLayout
import dk.rpix.launcher.helpers.ITEM_TYPE_ICON
import dk.rpix.launcher.helpers.ITEM_TYPE_SHORTCUT
import dk.rpix.launcher.helpers.ORIENTATION_BOTH
import dk.rpix.launcher.helpers.HomeLayout
import dk.rpix.launcher.helpers.PageCells
import dk.rpix.launcher.helpers.placeOnlyIn
import dk.rpix.launcher.helpers.orientationBit
import dk.rpix.launcher.helpers.ITEM_TYPE_WIDGET
import dk.rpix.launcher.helpers.WidgetProviders
import dk.rpix.launcher.models.HomeScreenGridItem
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign

class HomeScreenGrid(context: Context, attrs: AttributeSet, defStyle: Int) :
    RelativeLayout(context, attrs, defStyle) {
    constructor(context: Context, attrs: AttributeSet) : this(context, attrs, 0)

    private lateinit var binding: HomeScreenGridBinding
    private var columnCount = context.homeGrid.columns
    private var rowCount = context.homeGrid.rows
    private var pageIndicatorsYPos = 0
    private val cells = mutableMapOf<Point, Rect>()
    private var dockCellY = 0
    var cellWidth = 0
    var cellHeight = 0

    private var baseIconMargin =
        GridLayout.baseIconMargin(context.resources.getDimension(R.dimen.icon_side_margin), columnCount)

    // derived from baseIconMargin in fillCellSizes(), grows when the icon size is capped
    private var iconMargin = baseIconMargin
    private val maxIconSize = context.resources.getDimensionPixelSize(R.dimen.max_home_icon_size)
    private var labelSideMargin =
        context.resources.getDimension(org.fossify.commons.R.dimen.small_margin).toInt()
    private var roundedCornerRadius =
        context.resources.getDimension(org.fossify.commons.R.dimen.activity_margin)
    private var folderPadding =
        context.resources.getDimension(org.fossify.commons.R.dimen.medium_margin)
    private var pageIndicatorRadius =
        context.resources.getDimension(R.dimen.page_indicator_dot_radius)
    private var pageIndicatorMargin = context.resources.getDimension(R.dimen.page_indicator_margin)
    private var textPaint: TextPaint
    private var contrastTextPaint: TextPaint
    private var folderTitleTextPaint: TextPaint
    private var dragShadowCirclePaint: Paint
    private var emptyPageIndicatorPaint: Paint
    private var currentPageIndicatorPaint: Paint
    private var folderBackgroundPaint: Paint
    private var folderIconBackgroundPaint: Paint

    // Built once and reused while nothing they depend on changes, instead of on every frame
    private val folderPreviewCache = HashMap<Long, Pair<String, Drawable?>>()
    private val labelLayoutCache = LruCache<String, StaticLayout>(LABEL_LAYOUT_CACHE_SIZE)
    private val drag = DragController(object : DragController.Host {
        override fun isInsideOpenFolder(x: Int, y: Int) =
            if (folders.isOpen) folders.drawingRect().contains(x.toFloat(), y.toFloat()) else null

        override fun closeFolder() = folders.close()

        override fun folderUnder(x: Int, y: Int, item: HomeScreenGridItem): HomeScreenGridItem? {
            if (!item.isSingleCellType() || item.type == ITEM_TYPE_FOLDER) {
                return null
            }
            val cell = cellUnderDrag() ?: return null
            return gridItems.firstOrNull {
                it.type == ITEM_TYPE_FOLDER && it.id != item.id
                    && it.left == cell.x && it.top == cell.y
                    // the dragged item's page is where the drag started (always 0 from the
                    // app drawer), so compare with the page that is shown; the dock is on every page
                    && (it.docked || pager.isItemOnCurrentPage(it))
            }
        }

        override fun openFolderFor(folder: HomeScreenGridItem, item: HomeScreenGridItem) {
            val alreadyInside = item.parentId == folder.id
            if (FolderRules.canTake(folderChildren(folder.id!!).size, alreadyInside)) {
                folders.open(folder)
            } else {
                performHapticFeedback()
            }
        }

        override fun movedTo(x: Int, y: Int) = pager.handleItemMovement(x, y)

        // a snapshot that came during the drag is shown once the drop is done
        override fun dragEnded() {
            post { showWaitingItems() }
        }
    })
    private val draggedItem get() = drag.item
    private var resizedWidget: HomeScreenGridItem? = null

    private val snapshotLoader = Executors.newSingleThreadExecutor { Thread(it, "home-snapshot-loader") }
    private var stopObservingHome: (() -> Unit)? = null
    private var waitingItems: List<HomeScreenGridItem>? = null
    // the items of the last snapshot as stored, before they were placed for the orientation
    private var loadedItems: List<HomeScreenGridItem>? = null
    private var iconSize = 0

    private val pager = AnimatedGridPager(
        getMaxPage = ::getMaxPage,
        redrawGrid = ::redrawGrid,
        getWidth = { width },
        getHandler = { handler },
        getNextPageBound = { right - sideMargins.right - cellWidth / 2 },
        getPrevPageBound = { left + sideMargins.left + cellWidth / 2 },
        pageChangeStarted = {
            widgets.allViews.forEach { it.resetTouches() }
            closeFolder()
            accessibilityHelper.invalidateRoot()
        }
    )

    private val folders = FolderController(object : FolderController.Host {
        override fun folderItem(id: Long) = gridItems.firstOrNull { it.id == id && it.type == ITEM_TYPE_FOLDER }

        override fun childrenOf(folderId: Long) = folderChildren(folderId)

        override fun cellCenter(folder: HomeScreenGridItem): PointF? {
            val cell = cells[folder.getTopLeft(rowCount)] ?: return null
            return PointF((sideMargins.left + cell.centerX()).toFloat(), (sideMargins.top + cell.centerY()).toFloat())
        }

        override fun bounds() = RectF(
            (left + sideMargins.left).toFloat(),
            (top + sideMargins.top).toFloat(),
            (right - sideMargins.right).toFloat(),
            (bottom - sideMargins.bottom).toFloat()
        )

        override fun metrics() = FolderController.Metrics(
            cellWidth = cellWidth,
            cellHeight = cellHeight,
            padding = folderPadding,
            titleHeight = folderTitleTextPaint.textSize,
            labelHeight = if (context.config.showHomeAppLabels) textPaint.textSize + 2 * labelSideMargin else 0f,
        )

        override fun redraw() = redrawGrid()

        override fun post(action: () -> Unit) {
            this@HomeScreenGrid.post(action)
        }

        override fun openFolderChanged() = accessibilityHelper.invalidateRoot()
    })

    // apply fake margins at the home screen. Real ones would cause the icons be cut at dragging at screen sides
    var sideMargins = Rect()

    private var gridItems = ArrayList<HomeScreenGridItem>()
    private var gridCenters = ArrayList<Point>()

    private val widgets = WidgetController(
        context = context,
        container = this,
        placeView = { view, item -> updateWidgetPositionAndSize(view, item) },
        isPlaceable = { !it.outOfBounds() },
        rebind = { item -> post { bindWidget(item) } },
        onLongPress = { item, x, y ->
            val activity = context as? MainActivity
            if (activity?.isAllAppsFragmentExpanded() == false) {
                activity.showHomeIconMenu(x, y, currentCopyOf(item), false)
                performHapticFeedback()
            }
        },
        onIgnoredTouch = { hideResizeLines() },
    )
    val appWidgetHost: MyAppWidgetHost
        get() = widgets.host
    private val appWidgetManager: AppWidgetManager
        get() = widgets.manager

    private val accessibilityHelper = HomeScreenGridTouchHelper(this)
    var itemClickListener: ((HomeScreenGridItem) -> Unit)? = null
    var itemLongClickListener: ((HomeScreenGridItem) -> Unit)? = null


    init {
        ViewCompat.setAccessibilityDelegate(this, accessibilityHelper)

        val customTypeface = FontHelper.getTypeface(context)
        textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = context.resources.getDimension(org.fossify.commons.R.dimen.smaller_text_size)
            setShadowLayer(2f, 0f, 0f, Color.BLACK)
            typeface = customTypeface
        }

        contrastTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = context.getProperTextColor()
            textSize = context.resources.getDimension(org.fossify.commons.R.dimen.smaller_text_size)
            setShadowLayer(2f, 0f, 0f, context.getProperTextColor().getContrastColor())
            typeface = customTypeface
        }

        folderTitleTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = context.getProperTextColor()
            textSize = context.resources.getDimension(org.fossify.commons.R.dimen.medium_text_size)
            typeface = customTypeface
        }

        dragShadowCirclePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = context.resources.getColor(org.fossify.commons.R.color.hint_white)
            strokeWidth = context.resources.getDimension(org.fossify.commons.R.dimen.small_margin)
            style = Paint.Style.STROKE
        }

        emptyPageIndicatorPaint = Paint(dragShadowCirclePaint).apply {
            strokeWidth = context.resources.getDimension(R.dimen.page_indicator_stroke_width)
        }
        currentPageIndicatorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = context.resources.getColor(android.R.color.white)
            style = Paint.Style.FILL
        }

        folderBackgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = context.getProperBackgroundColor()
            style = Paint.Style.FILL
        }

        folderIconBackgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = context.getProperBackgroundColor().adjustAlpha(0.9f)
            style = Paint.Style.FILL
        }

        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val bars = insets.getInsets(Type.systemBars() or Type.displayCutout())
            val gestures = insets.getInsets(Type.systemGestures())
            val navIgnoring = insets.getInsetsIgnoringVisibility(Type.navigationBars())

            val sideMargin = context.resources
                .getDimension(org.fossify.commons.R.dimen.normal_margin).toInt()

            val newLeft   = sideMargin + bars.left
            val newRight  = sideMargin + bars.right
            val newTop    = bars.top
            val newBottom = max(bars.bottom, max(gestures.bottom, navIgnoring.bottom))
            val marginsChanged = sideMargins.left != newLeft
                    || sideMargins.top != newTop
                    || sideMargins.right != newRight
                    || sideMargins.bottom != newBottom
            if (marginsChanged) {
                sideMargins.set(newLeft, newTop, newRight, newBottom)
                relayoutGrid()
            }

            insets
        }
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean {
        if (accessibilityHelper.dispatchHoverEvent(event)) return true
        return super.dispatchHoverEvent(event)
    }

    override fun onFinishInflate() {
        super.onFinishInflate()
        binding = HomeScreenGridBinding.bind(this)
    }

    // The grid draws copies of the snapshots HomeRepository publishes, never the snapshot's own
    // items. A new snapshot waits while an item is dragged or a widget resized, because those
    // gestures work on the current copies, and while more writes are queued, because a newer
    // snapshot is then on its way.

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        stopObservingHome = context.homeRepository.observe(::onHomeSnapshot)
    }

    override fun onDetachedFromWindow() {
        stopObservingHome?.invoke()
        stopObservingHome = null
        super.onDetachedFromWindow()
    }

    /** Loads the stored items again, e.g. after the icons of an app changed. */
    fun fetchGridItems() {
        context.homeRepository.reload()
    }

    private fun onHomeSnapshot(snapshot: HomeSnapshot) {
        // the icons are loaded off the UI thread
        snapshotLoader.execute {
            val providers = WidgetProviders.all(context)
            // a pinned shortcut whose icon was lost cannot be shown or launched again
            val brokenShortcuts = snapshot.items
                .filter { it.type == ITEM_TYPE_SHORTCUT && it.icon == null }
                .mapNotNull { it.id }
            brokenShortcuts.forEach { id -> context.homeRepository.write { deleteById(id) } }

            val items = snapshot.items
                .filter { it.id !in brokenShortcuts }
                .map { stored ->
                    stored.copy().apply {
                        if (type == ITEM_TYPE_ICON) {
                            drawable = context.getHomeIconDrawable(packageName, activityName, userSerial)
                        } else if (type == ITEM_TYPE_SHORTCUT) {
                            drawable = icon?.toDrawable(context.resources)
                        }
                        providerInfo = if (type == ITEM_TYPE_WIDGET) WidgetProviders.find(context, providers, this) else null
                    }
                }

            post {
                loadedItems = items
                waitingItems = forThisOrientation(items)
                showWaitingItems()
            }
        }
    }

    /**
     * The items as this orientation shows them: every item outside folders gets its cells for this
     * orientation and the grid shown now, see [HomeLayout], and a widget removed from it is left out.
     */
    private fun forThisOrientation(items: List<HomeScreenGridItem>): List<HomeScreenGridItem> {
        val shown = HomeLayout.arrange(items, context.isLandscape, columnCount, rowCount)
        return items.mapNotNull { item ->
            val cells = shown[item.id]
            when {
                item.parentId != null -> item
                cells == null -> null
                else -> item.copy(
                    left = cells.left,
                    top = cells.top,
                    right = cells.right,
                    bottom = cells.bottom,
                    page = cells.page,
                    docked = cells.docked,
                )
            }
        }
    }

    /** Where the stored items are shown in the orientation that is not shown now, by item ID. */
    private fun cellsInOtherOrientation(): Map<Long, PageCells> {
        val other = !context.isLandscape
        val grid = context.config.homeGrid(other)
        return HomeLayout.arrange(loadedItems.orEmpty(), other, grid.columns, grid.rows)
    }

    /** Places the loaded items again, after the orientation or the grid changed. */
    private fun showForThisOrientation() {
        val items = loadedItems ?: return
        waitingItems = forThisOrientation(items)
        showWaitingItems()
    }

    // a page may still hold items in the other orientation; goneId was just removed from both
    private fun isPageUsedInOtherOrientation(page: Int, goneId: Long?) =
        cellsInOtherOrientation().any { (id, cells) -> id != goneId && !cells.docked && cells.page == page }

    /** Stores where the app, shortcut or folder [item] is now as its place in the orientation shown. */
    private fun storeIconPosition(item: HomeScreenGridItem) {
        context.homeRepository.moveItem(item, context.isLandscape, otherCells = cellsInOtherOrientation()[item.id])
    }

    /** Stores the cells the widget [item] has now as its own in the orientation shown. */
    private fun storeWidgetPosition(item: HomeScreenGridItem) {
        context.homeRepository.updateWidgetPosition(item, landscape = context.isLandscape)
    }

    /**
     * The grid's own copy of [item] in the list shown now. The activity and the widget views may
     * hold a copy from an earlier snapshot; a gesture must change the one the grid draws.
     */
    private fun currentCopyOf(item: HomeScreenGridItem): HomeScreenGridItem {
        val id = item.id ?: return item
        return gridItems.firstOrNull { it.id == id } ?: item
    }

    private fun showWaitingItems() {
        val items = waitingItems ?: return
        if (draggedItem != null || resizedWidget != null || context.homeRepository.isBusy) {
            return
        }

        waitingItems = null
        gridItems = ArrayList(items)
        // a folder's icon is built from its apps, so only once they are all in the list
        gridItems.filter { it.type == ITEM_TYPE_FOLDER }.forEach { folder ->
            folder.drawable = folderPreview(folder)
        }
        folders.itemsChanged()
        syncWidgets()
        accessibilityHelper.invalidateRoot()
        redrawGrid()
    }

    /** Makes the widget views match the items shown now, once the cells are known. */
    private fun syncWidgets() {
        if (cells.isEmpty()) {
            if (width == 0 || height == 0) {
                // relayoutGrid() syncs once the size is known
                return
            }
            fillCellSizes()
        }
        widgets.sync(gridItems)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (oldw != 0 && oldh != 0 && (w != oldw || h != oldh)) {
            // e.g. on rotation, Android 16 ignores the portrait lock on large screens
            relayoutGrid()
        }
    }

    // Recalculate the cells for the current size and move the existing widget views,
    // instead of creating them again, which would stack duplicates on top of each other
    private fun relayoutGrid() {
        cells.clear()
        gridCenters.clear()
        hideResizeLines()
        closeFolder()
        post {
            if (width == 0 || height == 0) {
                return@post
            }

            fillCellSizes()
            showForThisOrientation()
            widgets.sync(gridItems)
            widgets.allViews.forEach { it.requestLayout() }
            redrawGrid()
        }
    }

    fun resizeGrid(newRowCount: Int, newColumnCount: Int) {
        if (columnCount != newColumnCount || rowCount != newRowCount) {
            rowCount = newRowCount
            columnCount = newColumnCount
            cells.clear()
            gridCenters.clear()
            baseIconMargin =
                GridLayout.baseIconMargin(context.resources.getDimension(R.dimen.icon_side_margin), columnCount)
            // the views are made again for the new cells; the widget IDs stay
            widgets.clear()
            showForThisOrientation()
            syncWidgets()
            redrawGrid()
        }
    }

    fun updateColors() {
        folderTitleTextPaint.color = context.getProperTextColor()
        contrastTextPaint.color = context.getProperTextColor()
        contrastTextPaint.setShadowLayer(
            2f, 0f, 0f, context.getProperTextColor().getContrastColor()
        )
        folderBackgroundPaint.color = context.getProperBackgroundColor()
    }

    // The functions that change gridItems run on the UI thread; the database work goes to the
    // queue of HomeRepository, in the same order

    fun removeAppIcon(item: HomeScreenGridItem) {
        removeItemFromHomeScreen(item)

        gridItems.removeIf { it.id == item.id }
        folders.itemsChanged()
        if (pager.isOutsideOfPageRange()) {
            post {
                prevPage()
            }
        }
        redrawGrid()
    }

    fun removeWidget(item: HomeScreenGridItem) {
        removeItemFromHomeScreen(currentCopyOf(item))
        gridItems.removeIf { it.id == item.id }
    }

    /**
     * Removes [item] from the orientation shown. A widget stays in the other orientation until it
     * is removed there too, unless [everywhere] is true.
     */
    private fun removeItemFromHomeScreen(item: HomeScreenGridItem, everywhere: Boolean = false) {
        val id = item.id
        val parentId = item.parentId
        // the page of an item in a folder is that of its folder
        val page = (gridItems.firstOrNull { parentId != null && it.id == parentId } ?: item).page
        val shown = orientationBit(context.isLandscape)
        val keptInOtherOrientation = item.type == ITEM_TYPE_WIDGET && !everywhere &&
            (item.removedFrom or shown) != ORIENTATION_BOTH
        if (id != null && keptInOtherOrientation) {
            context.homeRepository.write { removeFromOrientation(id, shown) }
        } else if (id != null) {
            context.homeRepository.write { deleteById(id) }
            if (parentId != null) {
                gridItems.removeIf { it.id == id }
                tidyFolder(parentId)
            }
        }

        if (item.type == ITEM_TYPE_WIDGET) {
            // a widget deleted everywhere stays marked as being bound: a snapshot from before the
            // deletion must not bind it again
            if (!everywhere) {
                widgets.rebindEnded(item)
            }
            if (keptInOtherOrientation) {
                widgets.removeView(item.widgetId)
            } else {
                widgets.release(item.widgetId)
            }
        }

        if (
            page != 0 && gridItems
                .none { it.page == page && it.id != id && it.parentId == null }
        ) {
            deletePage(page, goneId = id.takeIf { !keptInOtherOrientation })
        }
    }

    fun itemDraggingStarted(item: HomeScreenGridItem) {
        val draggedGridItem = currentCopyOf(item)
        drag.start(draggedGridItem)

        if (draggedGridItem.type == ITEM_TYPE_WIDGET) {
            closeFolder()
        }

        if (draggedItem!!.drawable == null) {
            if (draggedItem?.type == ITEM_TYPE_FOLDER) {
                draggedItem!!.drawable = folderPreview(draggedGridItem)
            } else {
                draggedItem!!.drawable = if (draggedGridItem.type == ITEM_TYPE_ICON) {
                    context.getHomeIconDrawable(
                        draggedGridItem.packageName, draggedGridItem.activityName, draggedGridItem.userSerial
                    )
                } else {
                    context.getDrawableForPackageName(draggedGridItem.packageName)
                }
            }
        }

        redrawGrid()
    }

    fun draggedItemMoved(x: Int, y: Int) {
        val dragged = draggedItem ?: return

        // a widget is drawn as a picture while it is dragged, its view is hidden meanwhile
        if (!drag.hasMoved && dragged.type == ITEM_TYPE_WIDGET) {
            widgets.viewFor(dragged.widgetId)?.apply {
                buildDrawingCache()
                dragged.drawable = Bitmap.createBitmap(drawingCache).toDrawable(context.resources)
                beGone()
            }
        }

        drag.moveTo(x, y)
        redrawGrid()
    }

    /** The grid cell closest to the finger, or null before the dragged item has moved. */
    private fun cellUnderDrag(): Point? {
        if (drag.x == -1 || drag.y == -1 || gridCenters.isEmpty()) {
            return null
        }
        val center = gridCenters.minBy {
            abs(it.x - drag.x + sideMargins.left) + abs(it.y - drag.y + sideMargins.top)
        }
        return getClosestGridCells(center)
    }

    /** What takes room on the shown page and in the dock, for planning a drop. */
    private fun shownFootprints() = gridItems.filterVisibleOnCurrentPageOnly().map { it.footprint() }

    private fun HomeScreenGridItem.footprint() = Footprint(
        id = id,
        cells = CellRect(left, getDockAdjustedTop(rowCount), right, getDockAdjustedBottom(rowCount)),
        kind = when (type) {
            ITEM_TYPE_WIDGET -> Footprint.Kind.WIDGET
            ITEM_TYPE_FOLDER -> Footprint.Kind.FOLDER
            else -> Footprint.Kind.ICON
        },
        docked = docked,
        outOfBounds = outOfBounds(),
        page = page,
    )

    /** Removes the widgets that no longer fit the grid and are in the way of a drop. */
    private fun removeStaleWidgets(plan: DropPlan) {
        plan.staleWidgetIds.forEach { id ->
            gridItems.firstOrNull { it.id == id }?.let { removeWidget(it) }
        }
    }

    /** The cells a dragged widget would take with its center at [cell]. */
    private fun draggedWidgetCells(cell: Point, widget: HomeScreenGridItem) = DropPlanner.widgetCells(
        column = cell.x,
        row = cell.y,
        width = widget.getWidthInCells(),
        height = widget.getHeightInCells(),
        columnCount = columnCount,
        rowCount = rowCount
    )

    // figure out at which cell was the item dropped, if it is empty
    fun itemDraggingStopped() {
        widgets.allViews.forEach {
            it.hasLongPressed = false
        }

        if (draggedItem == null) {
            return
        }

        pager.itemMovementStopped()
        when (draggedItem!!.type) {
            ITEM_TYPE_FOLDER -> moveItem()
            ITEM_TYPE_ICON, ITEM_TYPE_SHORTCUT -> addAppIconOrShortcut()
            ITEM_TYPE_WIDGET -> addWidget()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun widgetLongPressed(pressedItem: HomeScreenGridItem) {
        // the resize changes the copy the grid and WidgetController.layout() use
        val item = currentCopyOf(pressedItem)
        resizedWidget = item
        redrawGrid()

        val widgetView = widgets.viewFor(resizedWidget!!.widgetId)
        binding.resizeFrame.beGone()
        if (widgetView != null) {
            val viewX = widgetView.x.toInt()
            val viewY = widgetView.y.toInt()
            val frameRect = Rect(viewX, viewY, viewX + widgetView.width, viewY + widgetView.height)
            val otherGridItems = gridItems.filterVisibleOnCurrentPageOnly()
                .filter { !it.outOfBounds() }
                .filter { it.widgetId != item.widgetId }
                .toMutableList() as ArrayList<HomeScreenGridItem>
            binding.resizeFrame.updateFrameCoords(
                coords = frameRect,
                cellWidth = cellWidth,
                cellHeight = cellHeight,
                sideMargins = sideMargins,
                gridItem = item,
                allGridItems = otherGridItems
            )
            binding.resizeFrame.beVisible()
            binding.resizeFrame.z = 1f     // make sure the frame isnt behind the widget itself
            binding.resizeFrame.onClickListener = {
                hideResizeLines()
            }

            binding.resizeFrame.onResizeListener = { cellsRect ->
                item.left = cellsRect.left
                item.top = cellsRect.top
                item.right = cellsRect.right
                item.bottom = if (cellsRect.bottom > rowCount - 2) {
                    rowCount - 2
                } else {
                    cellsRect.bottom
                }
                updateWidgetPositionAndSize(widgetView, item)

                val widgetTargetCells = ArrayList<Pair<Int, Int>>()
                for (xCell in item.left..item.right) {
                    for (yCell in item.top..item.bottom) {
                        widgetTargetCells.add(Pair(xCell, yCell))
                    }
                }

                gridItems.filterVisibleOnCurrentPageOnly().filter { it.id != item.id }
                    .forEach { gridItem ->
                        for (xCell in gridItem.left..gridItem.right) {
                            for (
                            yCell in gridItem.getDockAdjustedTop(rowCount)
                                .rangeTo(gridItem.getDockAdjustedBottom(rowCount))
                            ) {
                                val cell = Pair(xCell, yCell)
                                val isAnyCellOccupied = widgetTargetCells.contains(cell)
                                if (isAnyCellOccupied) {
                                    if (
                                        gridItem.type == ITEM_TYPE_WIDGET && gridItem.outOfBounds()
                                    ) {
                                        removeWidget(gridItem)
                                    }
                                }
                            }
                        }
                    }

                storeWidgetPosition(item)
            }

            widgetView.ignoreTouches = true
            widgetView.setOnTouchListener { v, event ->
                binding.resizeFrame.onTouchEvent(event)
                return@setOnTouchListener true
            }
        }
    }

    fun hideResizeLines() {
        if (resizedWidget == null) {
            return
        }

        binding.resizeFrame.beGone()
        widgets.viewFor(resizedWidget!!.widgetId)?.apply {
            ignoreTouches = false
            setOnTouchListener(null)
        }
        resizedWidget = null
        showWaitingItems()
    }

    private fun moveItem() {
        val draggedHomeGridItem = gridItems.firstOrNull { it.id == draggedItem?.id }
        val cell = cellUnderDrag()
        val plan = if (cell == null) {
            DropPlan(Drop.Blocked)
        } else {
            DropPlanner.forFolder(cell.x, cell.y, rowCount - 1, shownFootprints(), draggedItem?.id)
        }
        removeStaleWidgets(plan)

        val drop = plan.drop
        if (drop is Drop.Cell) {
            draggedHomeGridItem?.apply {
                val oldPage = page
                left = drop.column
                top = drop.row
                right = drop.column
                bottom = drop.row
                page = pager.getCurrentPage()
                docked = drop.row == rowCount - 1

                storeIconPosition(this)

                if (page != oldPage && oldPage != 0) {
                    if (gridItems.none { it.page == oldPage && it.parentId == null }) {
                        deletePage(oldPage)
                    }
                }
            }
        }

        drag.finish()
        redrawGrid()
    }

    private fun addAppIconOrShortcut() {
        val draggedHomeGridItem = gridItems.firstOrNull { it.id == draggedItem?.id }
        val openFolder = folders.openFolder
        if (openFolder != null && folders.itemsRect().contains(drag.x.toFloat(), drag.y.toFloat())) {
            // into the open folder, at the place closest to the finger
            addAppIconOrShortcut(draggedHomeGridItem, 0, 0, openFolder.id, folders.placeAt(drag.x, drag.y))
            return
        }

        val cell = cellUnderDrag()
        val plan = if (cell == null) {
            DropPlan(Drop.Blocked)
        } else {
            DropPlanner.forIcon(cell.x, cell.y, shownFootprints(), draggedItem?.id)
        }
        removeStaleWidgets(plan)

        when (val drop = plan.drop) {
            is Drop.Cell -> addAppIconOrShortcut(draggedHomeGridItem, drop.column, drop.row)
            is Drop.Onto -> if (drop.targetIsFolder) {
                // onto a closed folder: at its end
                addAppIconOrShortcut(draggedHomeGridItem, drop.column, drop.row, drop.targetId)
            } else {
                makeFolder(drop, draggedHomeGridItem)
            }

            else -> {
                performHapticFeedback()
                drag.finish()
                redrawGrid()
            }
        }
    }

    /** Puts the dragged app and the app it was dropped onto into a new folder. */
    private fun makeFolder(drop: Drop.Onto, draggedHomeGridItem: HomeScreenGridItem?) {
        val target = gridItems.firstOrNull { it.id == drop.targetId } ?: return drag.finish()
        val targetId = target.id!!
        val title = resources.getString(org.fossify.commons.R.string.folder)
        context.homeRepository.call({ makeFolder(targetId, title) }) { stored ->
            val newId = stored?.id
            if (stored == null || newId == null) {
                drag.finish()
                return@call
            }

            // shown where the target is shown in this orientation
            gridItems.add(
                stored.copy(
                    left = target.left,
                    top = target.top,
                    right = target.right,
                    bottom = target.bottom,
                    page = target.page,
                    docked = target.docked,
                )
            )
            target.apply {
                parentId = newId
                left = 0
                right = 0
                docked = false
            }
            addAppIconOrShortcut(draggedHomeGridItem, drop.column, drop.row, newId)
        }
    }

    /**
     * Puts the dragged app or shortcut at [column], [row] on the shown page, or, with
     * [newParentId], into that folder at [place], or at its end when [place] is null.
     */
    private fun addAppIconOrShortcut(
        draggedHomeGridItem: HomeScreenGridItem?,
        column: Int,
        row: Int,
        newParentId: Long? = null,
        place: Int? = null,
    ) {
        if (newParentId != null) {
            val alreadyInside = draggedHomeGridItem != null && draggedHomeGridItem.parentId == newParentId
            if (!FolderRules.canTake(folderChildren(newParentId).size, alreadyInside)) {
                performHapticFeedback()
                drag.finish()
                redrawGrid()
                return
            }
        }

        // we are moving an existing home screen item from one place to another
        if (draggedHomeGridItem != null) {
            draggedHomeGridItem.apply {
                val itemId = id!!
                val oldParentId = parentId
                // the page of an item in a folder is that of its folder
                val oldPage = (gridItems.firstOrNull { oldParentId != null && it.id == oldParentId } ?: this).page
                val order = newParentId?.let { folderOrderWith(it, itemId, place) }
                left = column
                top = row
                right = column
                bottom = row
                page = pager.getCurrentPage()
                docked = newParentId == null && row == rowCount - 1
                parentId = newParentId

                if (newParentId != null) {
                    context.homeRepository.write { putInFolder(itemId, newParentId, place = column) }
                } else {
                    storeIconPosition(this)
                }
                if (newParentId != null && order != null) {
                    applyFolderOrder(newParentId, order)
                }
                if (oldParentId != null && oldParentId != newParentId) {
                    tidyFolder(oldParentId)
                }

                if (page != oldPage && oldPage != 0) {
                    if (gridItems.none { it.page == oldPage && it.parentId == null }) {
                        deletePage(oldPage, goneId = itemId.takeIf { newParentId != null })
                    }
                }
            }
        } else if (draggedItem != null) {
            // we are dragging a new item at the home screen from the All Apps fragment
            val newHomeScreenGridItem = HomeScreenGridItem(
                id = null,
                left = column,
                top = row,
                right = column,
                bottom = row,
                page = pager.getCurrentPage(),
                packageName = draggedItem!!.packageName,
                activityName = draggedItem!!.activityName,
                title = draggedItem!!.title,
                type = draggedItem!!.type,
                className = "",
                widgetId = -1,
                shortcutId = "",
                icon = draggedItem!!.icon,
                docked = newParentId == null && row == rowCount - 1,
                parentId = newParentId,
                drawable = draggedItem!!.drawable,
                providerInfo = draggedItem!!.providerInfo,
                activityInfo = draggedItem!!.activityInfo,
                userSerial = draggedItem!!.userSerial
            )
            if (newParentId == null) {
                newHomeScreenGridItem.placeOnlyIn(context.isLandscape)
            }

            fun putInFolderOrder(newItem: HomeScreenGridItem) {
                val newId = newItem.id ?: return
                if (newParentId != null) {
                    applyFolderOrder(newParentId, folderOrderWith(newParentId, newId, place))
                }
            }

            if (newHomeScreenGridItem.type == ITEM_TYPE_ICON) {
                storeAndShowGridItem(newHomeScreenGridItem, ::putInFolderOrder)
            } else if (newHomeScreenGridItem.type == ITEM_TYPE_SHORTCUT) {
                (context as? MainActivity)?.handleShorcutCreation(newHomeScreenGridItem.activityInfo!!) { shortcutId, label, icon ->
                    newHomeScreenGridItem.shortcutId = shortcutId
                    newHomeScreenGridItem.title = label
                    newHomeScreenGridItem.icon = icon.toBitmap()
                    newHomeScreenGridItem.drawable = icon
                    storeAndShowGridItem(newHomeScreenGridItem, ::putInFolderOrder)
                }
            }
        }

        drag.finish()
        redrawGrid()
    }

    /** The items of [folderId] in their order once [itemId] is put at [place], or at the end. */
    private fun folderOrderWith(folderId: Long, itemId: Long, place: Int?) =
        FolderRules.reorder(folderChildren(folderId).mapNotNull { it.id }, itemId, place)

    /** Gives the items of [folderId] the places of [order], here and in the database. */
    private fun applyFolderOrder(folderId: Long, order: List<Long>) {
        order.forEachIndexed { place, id ->
            gridItems.firstOrNull { it.id == id }?.apply {
                left = place
                right = place
            }
        }
        context.homeRepository.write { setFolderOrder(folderId, order) }
    }

    /**
     * After an item left [folderId]: an empty folder goes, the last item takes the place of its
     * folder, and otherwise the gap is closed. The same rule runs in the database, see
     * HomeScreenGridItemsDao.tidyFolder.
     */
    private fun tidyFolder(folderId: Long) {
        val folder = gridItems.firstOrNull { it.id == folderId && it.type == ITEM_TYPE_FOLDER } ?: return
        val children = folderChildren(folderId)
        when (val tidy = FolderRules.tidy(children.mapNotNull { child -> child.id?.let { FolderChild(it, child.left) } })) {
            FolderTidy.Remove -> gridItems.remove(folder)
            is FolderTidy.Dissolve -> {
                children.firstOrNull { it.id == tidy.childId }?.apply {
                    left = folder.left
                    top = folder.top
                    right = folder.right
                    bottom = folder.bottom
                    page = folder.page
                    docked = folder.docked
                    parentId = null
                }
                gridItems.remove(folder)
            }

            is FolderTidy.Renumber -> tidy.places.forEach { (id, place) ->
                gridItems.firstOrNull { it.id == id }?.apply {
                    left = place
                    right = place
                }
            }
        }
        context.homeRepository.write { tidyFolder(folderId) }
        folders.itemsChanged()
    }

    /** The items in the folder [folderId] as shown now, in their order. */
    private fun folderChildren(folderId: Long) =
        gridItems.filter { it.parentId == folderId && it.isSingleCellType() }.sortedBy { it.left }

    /** Stores a new item and shows it once it has an ID; [onStored] then runs on the UI thread. Can be called from any thread. */
    fun storeAndShowGridItem(item: HomeScreenGridItem, onStored: (HomeScreenGridItem) -> Unit = {}) {
        context.homeRepository.insert(item) { storedItem ->
            gridItems.add(storedItem)
            onStored(storedItem)
            redrawGrid()
        }
    }

    private fun addWidget() {
        val dragged = draggedItem ?: return
        val cell = cellUnderDrag()
        val plan = if (cell == null) {
            DropPlan(Drop.Blocked)
        } else {
            DropPlanner.forWidget(draggedWidgetCells(cell, dragged), shownFootprints(), dragged.id)
        }
        removeStaleWidgets(plan)
        val drop = plan.drop
        if (drop is Drop.Area) {
            val widgetRect = drop.cells
            val widgetItem = dragged.copy()
            val oldPage = widgetItem.page
            widgetItem.apply {
                left = widgetRect.left
                top = widgetRect.top
                right = widgetRect.right
                bottom = widgetRect.bottom
                page = pager.getCurrentPage()
            }

            // store the new widget at creating it, else just move the existing one
            if (widgetItem.id == null) {
                // placed in this orientation; the other one starts from the same cells
                widgetItem.placeOnlyIn(context.isLandscape)
                context.homeRepository.insert(widgetItem) { bindWidget(it) }
            } else {
                storeWidgetPosition(widgetItem)
                val widgetView = widgets.viewFor(widgetItem.widgetId)
                if (widgetView != null && !widgetItem.outOfBounds()) {
                    post {
                        val widgetPos = calculateWidgetPos(widgetItem.getTopLeft(rowCount))
                        widgetView.x = widgetPos.x.toFloat()
                        widgetView.y = widgetPos.y.toFloat()
                        widgetView.beVisible()
                    }
                }

                gridItems.firstOrNull { it.id == widgetItem.id }?.apply {
                    left = widgetItem.left
                    right = widgetItem.right
                    top = widgetItem.top
                    bottom = widgetItem.bottom
                    page = pager.getCurrentPage()
                }

                if (widgetItem.page != oldPage && oldPage != 0) {
                    if (gridItems.none { it.page == oldPage && it.parentId == null }) {
                        deletePage(oldPage)
                    }
                }
            }
        } else {
            performHapticFeedback()
            widgets.viewFor(dragged.widgetId)?.apply {
                post {
                    beVisible()
                }
            }
        }

        drag.finish()
        redrawGrid()
    }

    // the widget whose bind dialog or configure screen is open; one at a time, as the activity
    // keeps one callback for each, and the others wait in bindQueue
    private var bindingItemId: Long? = null
    private val bindQueue = ArrayDeque<HomeScreenGridItem>()

    private fun bindWidget(item: HomeScreenGridItem) {
        if (item.outOfBounds()) {
            return
        }

        val itemId = item.id!!
        // until it is placed or removed, a snapshot must not start a second binding
        widgets.rebindStarted(item)
        if (bindingItemId != null) {
            if (bindingItemId != itemId && bindQueue.none { it.id == itemId }) {
                bindQueue.addLast(item)
            }
            return
        }

        val activity = context as MainActivity
        val appWidgetProviderInfo = widgets.providerOf(item)
        if (appWidgetProviderInfo == null) {
            widgets.rebindEnded(item)
            bindNextWidget()
            return
        }

        bindingItemId = itemId
        // an unbound ID of this item alone is given back, else every new binding leaks one
        val oldWidgetId = item.widgetId
        if (oldWidgetId != -1 && loadedItems.orEmpty().none { it.id != itemId && it.widgetId == oldWidgetId }) {
            appWidgetHost.deleteAppWidgetId(oldWidgetId)
        }
        val widgetId = appWidgetHost.allocateAppWidgetId()
        item.widgetId = widgetId
        context.homeRepository.write { updateWidgetId(widgetId, itemId) }

        activity.handleWidgetBinding(
            appWidgetManager = appWidgetManager,
            appWidgetId = widgetId,
            appWidgetInfo = appWidgetProviderInfo
        ) { canBind ->
            if (canBind && appWidgetProviderInfo.configure != null) {
                activity.handleWidgetConfigureScreen(
                    appWidgetHost = appWidgetHost,
                    appWidgetId = widgetId
                ) { success -> bindingEnded(item, appWidgetProviderInfo, placed = success) }
            } else {
                bindingEnded(item, appWidgetProviderInfo, placed = canBind)
            }
        }
    }

    private fun bindingEnded(item: HomeScreenGridItem, provider: AppWidgetProviderInfo, placed: Boolean) {
        if (placed) {
            placeAppWidget(provider, item)
        } else {
            // a widget that cannot be bound is shown in no orientation: it goes, with its ID
            removeItemFromHomeScreen(item, everywhere = true)
        }

        if (pager.isOutsideOfPageRange()) {
            prevPage(redraw = true)
        }
        bindingItemId = null
        bindNextWidget()
    }

    private fun bindNextWidget() {
        bindQueue.removeFirstOrNull()?.let { bindWidget(it) }
    }

    private fun placeAppWidget(
        appWidgetProviderInfo: AppWidgetProviderInfo,
        item: HomeScreenGridItem,
    ) {
        widgets.place(item, appWidgetProviderInfo)

        // remove the drawable so that it gets refreshed on long press
        item.drawable = null
        // Delete existing widget if it has already been loaded to the list
        gridItems.removeIf { it.id == item.id }
        gridItems.add(item)
        (context as MainActivity).clearWidgetsSearch()
    }

    private fun updateWidgetPositionAndSize(
        widgetView: AppWidgetHostView,
        item: HomeScreenGridItem,
    ): Size {
        val currentViewPosition = pager.getCurrentViewPositionInFullPageSpace() * width.toFloat()
        val widgetPos = calculateWidgetPos(item.getTopLeft(rowCount))
        widgetView.x = widgetPos.x + width * item.page - currentViewPosition
        widgetView.y = widgetPos.y.toFloat()
        val widgetWidth = item.getWidthInCells() * cellWidth
        val widgetHeight = item.getHeightInCells() * cellHeight

        val density = context.resources.displayMetrics.density
        val widgetDpWidth = (widgetWidth / density).toInt()
        val widgetDpHeight = (widgetHeight / density).toInt()

        if (isSPlus()) {
            val sizes = listOf(SizeF(widgetDpWidth.toFloat(), widgetDpHeight.toFloat()))
            widgetView.updateAppWidgetSize(Bundle(), sizes)
        } else {
            widgetView.updateAppWidgetSize(
                Bundle(),
                widgetDpWidth,
                widgetDpHeight,
                widgetDpWidth,
                widgetDpHeight
            )
        }

        widgetView.layoutParams?.width = widgetWidth
        widgetView.layoutParams?.height = widgetHeight
        return Size(widgetWidth, widgetHeight)
    }

    // A widget fills its cells, so it starts at the corner of its top left cell: the cell's Rect
    // is narrowed to a square for icons, and that inset pushed wide widgets past the right edge
    private fun calculateWidgetPos(topLeft: Point): Point {
        return Point(
            topLeft.x * cellWidth + sideMargins.left,
            topLeft.y * cellHeight + sideMargins.top
        )
    }

    // convert stuff like 102x192 to grid cells like 0x1
    private fun getClosestGridCells(center: Point): Point? {
        return cells.entries.firstOrNull { (_, cell) -> center.x == cell.centerX() && center.y == cell.centerY() }?.key
    }

    private fun redrawGrid() {
        post {
            setWillNotDraw(false)
            invalidate()
            binding.drawingArea.invalidate()
        }
    }

    private fun getFakeWidth() = width - sideMargins.left - sideMargins.right

    private fun getFakeHeight() = height - sideMargins.top - sideMargins.bottom

    fun drawInto(canvas: Canvas) {
        if (cells.isEmpty()) {
            fillCellSizes()
        }

        val currentXFactor = pager.getXFactorForCurrentPage()
        val lastXFactor = pager.getXFactorForLastPage()

        fun handleMainGridItemDrawing(item: HomeScreenGridItem, xFactor: Float) {
            val offsetX = sideMargins.left + (this@HomeScreenGrid.width * xFactor).toInt()
            val offsetY = sideMargins.top
            cells[item.getTopLeft(rowCount)]!!.withOffset(offsetX, offsetY) {
                canvas.drawItemInCell(item, this)
            }
        }

        gridItems
            .filter {
                it.isSingleCellType() && pager.isItemOnCurrentPage(it)
                        && !it.docked && it.parentId == null
            }
            .forEach { item ->
                if (item.outOfBounds()) {
                    return@forEach
                }

                handleMainGridItemDrawing(item, currentXFactor)
            }

        gridItems
            .filter { it.isSingleCellType() && it.docked && it.parentId == null }
            .forEach { item ->
                if (item.outOfBounds()) {
                    return@forEach
                }

                handleMainGridItemDrawing(item, 0f)
            }

        if (pager.isAnimatingPageChange()) {
            gridItems
                .filter {
                    it.isSingleCellType() && pager.isItemOnLastPage(it)
                            && !it.docked && it.parentId == null
                }
                .forEach { item ->
                    if (item.outOfBounds()) {
                        return@forEach
                    }

                    handleMainGridItemDrawing(item, lastXFactor)
                }
        }

        if (pager.isSwiped()) {
            gridItems
                .filter {
                    it.isSingleCellType()
                            && pager.isItemInSwipeRange(it)
                            && !it.docked
                            && it.parentId == null
                }.forEach { item ->
                    if (item.outOfBounds()) {
                        return@forEach
                    }

                    handleMainGridItemDrawing(item, lastXFactor)
                }
        }

        // the views follow the pages while they are swiped; WidgetController creates and removes them
        widgets.layout()

        // Only draw page indicators when there is a need for it
        if (pager.shouldDisplayPageChangeIndicator()) {
            val pageCount = pager.getPageCount()
            val pageIndicatorsRequiredWidth =
                pageCount * pageIndicatorRadius * 2 + pageCount * (pageIndicatorMargin - 1)
            val usableWidth = getFakeWidth()
            val pageIndicatorsStart =
                (usableWidth - pageIndicatorsRequiredWidth) / 2 + sideMargins.left
            var currentPageIndicatorLeft = pageIndicatorsStart
            val pageIndicatorY = pageIndicatorsYPos.toFloat() + sideMargins.top + baseIconMargin
            val pageIndicatorStep = pageIndicatorRadius * 2 + pageIndicatorMargin
            emptyPageIndicatorPaint.alpha = pager.getPageChangeIndicatorsAlpha()
            // Draw empty page indicators
            for (page in 0 until pageCount) {
                canvas.drawCircle(
                    currentPageIndicatorLeft + pageIndicatorRadius,
                    pageIndicatorY,
                    pageIndicatorRadius,
                    emptyPageIndicatorPaint
                )
                currentPageIndicatorLeft += pageIndicatorStep
            }

            // Draw current page indicator on exact position
            val currentIndicatorPosition =
                pageIndicatorsStart + pager.getCurrentViewPositionInFullPageSpace() * pageIndicatorStep
            currentPageIndicatorPaint.alpha = pager.getPageChangeIndicatorsAlpha()
            canvas.drawCircle(
                currentIndicatorPosition + pageIndicatorRadius,
                pageIndicatorY,
                pageIndicatorRadius,
                currentPageIndicatorPaint
            )
        }

        val folder = folders.openFolder
        val folderItems = folders.children()
        if (folder != null && folderItems.isNotEmpty()) {
            val folderRect = folders.drawingRect()

            val currentViewPosition =
                pager.getCurrentViewPositionInFullPageSpace() * width.toFloat()
            val rectOffset = width * folder.page - currentViewPosition
            folderRect.offset(rectOffset, 0f)

            canvas.withScale(
                x = folders.scale,
                y = folders.scale,
                pivotX = folderRect.centerX(),
                pivotY = folderRect.centerY()
            ) {
                canvas.drawRoundRect(
                    folderRect,
                    roundedCornerRadius / folders.scale,
                    roundedCornerRadius / folders.scale,
                    folderBackgroundPaint
                )
                val textX = folderRect.left + folderPadding
                val textY = folderRect.top + folderPadding
                val staticLayout = getLabelLayout(
                    text = folder.title,
                    paint = folderTitleTextPaint,
                    width = (folderRect.width() - 2 * folderPadding * folders.scale).toInt(),
                    maxLines = 1
                )

                withTranslation(textX, textY) {
                    staticLayout.draw(canvas)
                }

                folderItems.forEach { item ->
                    folders.itemRect(item)?.let { canvas.drawItemInCell(item, it) }
                }
            }
        }

        if (drag.hasMoved) {
            if (draggedItem!!.isSingleCellType()) {
                if (folder != null && folders.itemsRect().contains(drag.x.toFloat(), drag.y.toFloat())) {
                    val center = folders.slotCenter(folders.placeAt(drag.x, drag.y))
                    val cellSize = min(cellWidth, cellHeight)

                    val shadowX = center.x - cellSize / 2 + iconMargin + iconSize / 2f
                    val shadowY = center.y - cellSize / 2 + iconMargin + iconSize / 2f

                    canvas.drawCircle(
                        shadowX,
                        shadowY,
                        iconSize / 2f,
                        dragShadowCirclePaint
                    )
                } else {
                    // draw a circle under the current cell
                    val gridCells = cellUnderDrag()
                    if (gridCells != null) {
                        cells[gridCells]?.let { cell ->
                            val shadowX = cell.left + iconMargin + iconSize / 2f + sideMargins.left
                            val shadowY = if (gridCells.y == rowCount - 1) {
                                cellHeight - iconMargin - iconSize / 2f
                            } else {
                                iconMargin + iconSize / 2f
                            } + sideMargins.top + cell.top

                            canvas.drawCircle(
                                shadowX, shadowY, iconSize / 2f, dragShadowCirclePaint
                            )
                        }
                    }
                }

                // show the app icon itself at dragging, move it above the finger a bit to make it visible
                val drawableX = (drag.x - iconSize / 1.5f).toInt()
                val drawableY = (drag.y - iconSize / 1.2f).toInt()
                val newDrawable = if (draggedItem?.type == ITEM_TYPE_FOLDER) {
                    folderPreview(draggedItem!!)
                } else {
                    draggedItem!!.drawable?.constantState?.newDrawable()?.mutate()
                }
                newDrawable?.setBounds(
                    drawableX,
                    drawableY,
                    drawableX + iconSize,
                    drawableY + iconSize
                )
                newDrawable?.draw(canvas)
            } else if (draggedItem!!.type == ITEM_TYPE_WIDGET) {
                run {
                    val gridCells = cellUnderDrag()
                    if (gridCells != null) {
                        val widgetRect = draggedWidgetCells(gridCells, draggedItem!!)
                        val widgetPos = calculateWidgetPos(Point(widgetRect.left, widgetRect.top))
                        val leftSide = widgetPos.x.toFloat()
                        val topSide = widgetPos.y.toFloat()
                        val rightSide = leftSide + draggedItem!!.getWidthInCells() * cellWidth
                        val bottomSide = topSide + draggedItem!!.getHeightInCells() * cellHeight
                        canvas.drawRoundRect(
                            leftSide,
                            topSide,
                            rightSide,
                            bottomSide,
                            roundedCornerRadius,
                            roundedCornerRadius,
                            dragShadowCirclePaint
                        )
                    }

                    // show the widget preview itself at dragging
                    draggedItem!!.drawable?.also { drawable ->
                        val aspectRatio = drawable.minimumHeight / drawable.minimumWidth.toFloat()
                        val drawableX =
                            (drag.x - drawable.minimumWidth / 2f).toInt()
                        val drawableY =
                            (drag.y - drawable.minimumHeight / 3f).toInt()
                        val drawableWidth =
                            draggedItem!!.getWidthInCells() * cellWidth - baseIconMargin * (draggedItem!!.getWidthInCells() - 1)
                        drawable.setBounds(
                            drawableX,
                            drawableY,
                            drawableX + drawableWidth,
                            (drawableY + drawableWidth * aspectRatio).toInt()
                        )
                        drawable.draw(canvas)
                    }
                }
            }
        }
    }

    /**
     * In landscape the icons keep the size they have in portrait, with more room around them, so
     * that they take no more of the shorter height; they are smaller only where that does not
     * fit. The portrait grid area is taken as this one turned, which is close enough.
     */
    private fun portraitIconSize(): Int {
        if (!context.isLandscape) {
            return maxIconSize
        }

        val portrait = context.config.homeGrid(landscape = false)
        val iconSideMargin = context.resources.getDimension(R.dimen.icon_side_margin)
        return GridLayout.calculate(
            width = getFakeHeight(),
            height = getFakeWidth(),
            columnCount = portrait.columns,
            rowCount = portrait.rows,
            baseIconMargin = GridLayout.baseIconMargin(iconSideMargin, portrait.columns),
            maxIconSize = maxIconSize,
        ).iconSize
    }

    private fun fillCellSizes() {
        val layout = GridLayout.calculate(
            width = getFakeWidth(),
            height = getFakeHeight(),
            columnCount = columnCount,
            rowCount = rowCount,
            baseIconMargin = baseIconMargin,
            maxIconSize = min(maxIconSize, portraitIconSize())
        )
        cellWidth = layout.cellWidth
        cellHeight = layout.cellHeight
        iconSize = layout.iconSize
        iconMargin = layout.iconMargin
        pageIndicatorsYPos = layout.pageIndicatorsYPos
        dockCellY = layout.dockCellY
        layout.cells.forEach { (position, cell) ->
            cells[Point(position.first, position.second)] =
                Rect(cell.left, cell.top, cell.right, cell.bottom)
            gridCenters.add(Point(cell.centerX, cell.centerY))
        }
    }

    fun fragmentExpanded() {
        widgets.allViews.forEach {
            it.ignoreTouches = true
        }
        closeFolder(true)
    }

    fun fragmentCollapsed() {
        widgets.allViews.forEach {
            it.ignoreTouches = false
        }
    }

    // get the clickable area around the icon, it includes text too
    fun getClickableRect(item: HomeScreenGridItem): Rect {
        if (cells.isEmpty()) {
            fillCellSizes()
        }

        val itemRect = if (folders.isOpen(item.parentId)) folders.itemRect(item) else null
        val clickableLeft: Int
        val clickableTop: Int
        if (itemRect != null) {
            clickableLeft = itemRect.left
            clickableTop = itemRect.top - iconMargin
        } else {
            val cell = cells[item.getTopLeft(rowCount)] ?: return Rect(0, 0, 0, 0)
            clickableLeft = cell.left + sideMargins.left
            clickableTop = if (item.docked) {
                dockCellY + cellHeight - iconSize - iconMargin
            } else {
                cell.top - iconMargin
            } + sideMargins.top
        }
        val additionalHeight = if (!item.docked && context.config.showHomeAppLabels) {
            // multiply line count by line height to get label height
            // we multiply all line heights by 2 so all widgets get the same clickable area and 2 is the max line count
            (2 * (textPaint.fontMetrics.bottom - textPaint.fontMetrics.top)).toInt()
        } else 0
        return Rect(
            clickableLeft,
            clickableTop,
            clickableLeft + iconSize + 2 * iconMargin,
            clickableTop + iconSize + 2 * iconMargin + additionalHeight
        )
    }

    fun isClickingGridItem(x: Int, y: Int): HomeScreenGridItem? {
        if (pager.isAnimatingPageChange() || pager.isSwiped()) {
            return null
        }

        if (folders.isOpen) {
            folders.children().forEach { gridItem ->
                val rect = getClickableRect(gridItem)
                if (x >= rect.left && x <= rect.right && y >= rect.top && y <= rect.bottom) {
                    return gridItem
                }
            }
        }

        // if a folder is open, we only want to allow clicks on items in the folder
        if (folders.isOpen) {
            return null
        }

        for (gridItem in gridItems.filterVisibleOnCurrentPageOnly()) {
            if (gridItem.outOfBounds()) {
                continue
            }

            if (gridItem.isSingleCellType()) {
                val rect = getClickableRect(gridItem)
                if (x >= rect.left && x <= rect.right && y >= rect.top && y <= rect.bottom) {
                    return gridItem
                }
            } else if (gridItem.type == ITEM_TYPE_WIDGET) {
                val widgetPos = calculateWidgetPos(gridItem.getTopLeft(rowCount))
                val left = widgetPos.x.toFloat()
                val top = widgetPos.y.toFloat()
                val right = left + gridItem.getWidthInCells() * cellWidth
                val bottom = top + gridItem.getHeightInCells() * cellHeight

                if (x >= left && x <= right && y >= top && y <= bottom) {
                    return gridItem
                }
            }
        }

        return null
    }

    fun intoViewSpaceCoords(screenSpaceX: Float, screenSpaceY: Float): Pair<Float, Float> {
        val viewLocation = IntArray(2)
        getLocationOnScreen(viewLocation)
        val x = screenSpaceX - viewLocation[0]
        val y = screenSpaceY - viewLocation[1]
        return Pair(x, y)
    }

    private fun HomeScreenGridItem.outOfBounds(): Boolean {
        return (left >= columnCount
                || right >= columnCount
                || (!docked && (top >= rowCount - 1 || bottom >= rowCount - 1))
                || (type == ITEM_TYPE_WIDGET && (bottom - top > rowCount - 1 || right - left > columnCount - 1))
                )
    }

    private inner class HomeScreenGridTouchHelper(host: View) : ExploreByTouchHelper(host) {
        override fun getVirtualViewAt(x: Float, y: Float): Int {
            val item = isClickingGridItem(x.toInt(), y.toInt())

            return if (item != null) {
                item.id?.toInt() ?: INVALID_ID
            } else {
                INVALID_ID
            }
        }

        override fun getVisibleVirtualViews(virtualViewIds: MutableList<Int>?) {
            val sorted =
                gridItems
                    .filter {
                        it.visibleOnCurrentPage()
                                || (
                                folders.isOpen(it.parentId)
                                )
                    }
                    .sortedBy {
                        (if (it.parentId == null) {
                            it.getDockAdjustedTop(rowCount)
                        } else {
                            1
                        }) * 100 + it.left
                    }
            sorted.forEachIndexed { index, homeScreenGridItem ->
                virtualViewIds?.add(index, homeScreenGridItem.id?.toInt() ?: index)
            }
        }

        override fun onPopulateNodeForVirtualView(
            virtualViewId: Int,
            node: AccessibilityNodeInfoCompat,
        ) {
            val viewLocation = IntArray(2)
            getLocationOnScreen(viewLocation)

            // home screen
            if (virtualViewId == -1) {
                node.text = context.getString(R.string.app_name)
                val viewBounds = Rect(left, top, right, bottom)
                val onScreenBounds = Rect(viewBounds)
                onScreenBounds.offset(viewLocation[0], viewLocation[1])
                node.setBoundsInScreen(onScreenBounds)
                node.setBoundsInParent(viewBounds)

                node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK)
                node.addAction(AccessibilityNodeInfoCompat.ACTION_LONG_CLICK)
                node.setParent(this@HomeScreenGrid)
            }

            val item = gridItems.firstOrNull { it.id?.toInt() == virtualViewId }
                ?: throw IllegalArgumentException("Unknown id")

            node.text = if (item.type == ITEM_TYPE_WIDGET) {
                item.providerInfo?.loadLabel(context.packageManager) ?: item.title
            } else {
                item.title
            }

            val viewBounds = if (folders.isOpen(item.id)) {
                folders.drawingRect().toRect()
            } else if (item.type == ITEM_TYPE_WIDGET) {
                val widgetPos = calculateWidgetPos(item.getTopLeft(rowCount))
                val left = widgetPos.x
                val top = widgetPos.y
                val right = left + item.getWidthInCells() * cellWidth
                val bottom = top + item.getHeightInCells() * cellHeight

                Rect(left, top, right, bottom)
            } else {
                getClickableRect(item)
            }
            val onScreenBounds = Rect(viewBounds)
            onScreenBounds.offset(viewLocation[0], viewLocation[1])
            node.setBoundsInScreen(onScreenBounds)
            node.setBoundsInParent(viewBounds)

            node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK)
            node.addAction(AccessibilityNodeInfoCompat.ACTION_LONG_CLICK)
            node.setParent(this@HomeScreenGrid)
        }

        override fun onPerformActionForVirtualView(
            virtualViewId: Int,
            action: Int,
            arguments: Bundle?,
        ): Boolean {
            val item = gridItems.firstOrNull { it.id?.toInt() == virtualViewId }
                ?: throw IllegalArgumentException("Unknown id")
            when (action) {
                AccessibilityNodeInfoCompat.ACTION_CLICK -> itemClickListener?.apply {
                    if (folders.isOpen(item.id)) {
                        closeFolder(true)
                    } else {
                        invoke(item)
                    }
                    return true
                }

                AccessibilityNodeInfoCompat.ACTION_LONG_CLICK -> itemLongClickListener?.apply {
                    invoke(item)
                    return true
                }
            }

            return false
        }
    }

    private fun deletePage(page: Int, goneId: Long? = null) {
        if (isPageUsedInOtherOrientation(page, goneId)) {
            return
        }

        gridItems.filter { it.page > page }.forEach {
            it.page -= 1
        }
        context.homeRepository.write { shiftPage(page, -1) }

        if (pager.isOutsideOfPageRange()) {
            post {
                prevPage()
            }
        }
    }

    private fun getMaxPage() =
        gridItems.filter { !it.docked && !it.outOfBounds() }.maxOfOrNull { it.page } ?: 0

    fun nextPage(redraw: Boolean = false): Boolean {
        return pager.nextPage(redraw)
    }

    fun prevPage(redraw: Boolean = false): Boolean {
        return pager.prevPage(redraw)
    }

    fun skipToPage(targetPage: Int): Boolean {
        return pager.skipToPage(targetPage)
    }

    fun getCurrentIconSize(): Int = iconSize


    fun setSwipeMovement(diffX: Float) {
        if (draggedItem == null) {
            pager.setSwipeMovement(diffX)
        }
    }

    fun finalizeSwipe() {
        pager.finalizeSwipe()
    }

    fun openFolder(folder: HomeScreenGridItem) = folders.open(folder)

    fun isFolderOpen() = folders.isOpen

    fun closeFolder(redraw: Boolean = false) = folders.close(redraw)

    override fun onInterceptTouchEvent(ev: MotionEvent?): Boolean {
        return if (folders.isOpen) {
            true
        } else {
            super.onInterceptTouchEvent(ev)
        }
    }

    private fun Canvas.drawItemInCell(item: HomeScreenGridItem, cell: Rect) {
        if (item.id != draggedItem?.id) {
            val drawableX = cell.left + iconMargin

            // each item has its own drawable, so it can be drawn directly without a copy per frame
            val drawable = if (item.type == ITEM_TYPE_FOLDER) {
                folderPreview(item)
            } else {
                item.drawable
            }

            if (item.docked) {
                val drawableY = dockCellY + cellHeight - iconMargin - iconSize + sideMargins.top

                drawable?.setBounds(
                    drawableX,
                    drawableY,
                    drawableX + iconSize,
                    drawableY + iconSize
                )
            } else {
                val drawableY = cell.top + iconMargin
                drawable?.setBounds(
                    drawableX,
                    drawableY,
                    drawableX + iconSize,
                    drawableY + iconSize
                )

                if (item.id != draggedItem?.id && item.title.isNotEmpty() && context.config.showHomeAppLabels) {
                    // the label may use the whole column, but is centred under the icon: a cell
                    // that is wider than tall, e.g. in landscape, is narrowed to a square
                    val textX = cell.centerX() - cellWidth / 2f + labelSideMargin
                    val textY = cell.top.toFloat() + iconSize + iconMargin + labelSideMargin
                    val textPaintToUse = if (item.parentId == null) {
                        textPaint
                    } else {
                        contrastTextPaint
                    }
                    val staticLayout = getLabelLayout(
                        text = item.title,
                        paint = textPaintToUse,
                        width = cellWidth - 2 * labelSideMargin,
                        maxLines = 2
                    )

                    withTranslation(textX, textY) {
                        staticLayout.draw(this)
                    }
                }
            }

            drawable?.draw(this)
        }
    }

    /**
     * A layout for a label, reused while its text, width and font stay the same. The color is not
     * part of the key: a layout draws with the current state of its paint.
     */
    private fun getLabelLayout(text: String, paint: TextPaint, width: Int, maxLines: Int): StaticLayout {
        val key = "${System.identityHashCode(paint)}|${paint.textSize}|" +
                "${System.identityHashCode(paint.typeface)}|$width|$maxLines|$text"
        labelLayoutCache.get(key)?.let { return it }

        val layout = StaticLayout.Builder
            .obtain(text, 0, text.length, paint, max(width, 0))
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .build()
        labelLayoutCache.put(key, layout)
        return layout
    }

    private fun Rect.withOffset(offsetX: Int, offsetY: Int, block: Rect.() -> Unit) {
        offset(offsetX, offsetY)
        try {
            block()
        } finally {
            offset(-offsetX, -offsetY)
        }
    }

    private fun ArrayList<HomeScreenGridItem>.filterVisibleOnCurrentPageOnly() =
        filter { it.visibleOnCurrentPage() }

    private fun HomeScreenGridItem.visibleOnCurrentPage() =
        (pager.isItemOnCurrentPage(this) || docked) && parentId == null

    private fun HomeScreenGridItem.isSingleCellType() =
        (type == ITEM_TYPE_ICON || type == ITEM_TYPE_SHORTCUT || type == ITEM_TYPE_FOLDER)

    /** The folder's icon, built again only when its apps, their icons or the icon size change. */
    private fun folderPreview(folder: HomeScreenGridItem): Drawable? {
        val id = folder.id ?: return null
        val children = folderChildren(id)
        val key = children.joinToString(
            separator = ",",
            prefix = "$iconSize|${folderIconBackgroundPaint.color}|"
        ) { "${it.id}:${System.identityHashCode(it.drawable)}" }

        folderPreviewCache[id]?.let { (cachedKey, preview) ->
            if (cachedKey == key) return preview
        }

        val preview = drawFolderPreview(children)
        folderPreviewCache[id] = key to preview
        return preview
    }

    /** A folder's icon: a circle with small copies of the icons of [children], in their order. */
    private fun drawFolderPreview(children: List<HomeScreenGridItem>): Drawable? {
        if (iconSize == 0 || children.isEmpty()) {
            return null
        }

        val count = children.size
        val bitmap = createBitmap(iconSize, iconSize)
        val canvas = Canvas(bitmap)
        val circlePath = Path().apply {
            addCircle(
                (iconSize / 2).toFloat(),
                (iconSize / 2).toFloat(),
                (iconSize / 2).toFloat(),
                Path.Direction.CCW
            )
        }
        canvas.clipPath(circlePath)
        canvas.drawPaint(folderIconBackgroundPaint)
        val folderColumnCount = FolderRules.columns(count)
        val folderRowCount = FolderRules.rows(count)
        val scaledCellSize = (iconSize.toFloat() / folderColumnCount)
        val scaledGap = scaledCellSize / 4f
        val scaledIconSize =
            (iconSize - (folderColumnCount + 1) * scaledGap) / folderColumnCount
        val extraYMargin =
            if (folderRowCount < folderColumnCount) (scaledIconSize + scaledGap) / 2 else 0f
        children.forEachIndexed { place, child ->
            val (column, row) = FolderRules.cellOf(place, count)
            val drawableX = (scaledGap + column * scaledIconSize + column * scaledGap).toInt()
            val drawableY =
                (extraYMargin + scaledGap + row * scaledIconSize + row * scaledGap).toInt()
            val newDrawable = child.drawable?.constantState?.newDrawable()?.mutate()
            newDrawable?.setBounds(
                drawableX,
                drawableY,
                drawableX + scaledIconSize.toInt(),
                drawableY + scaledIconSize.toInt()
            )
            newDrawable?.draw(canvas)
        }
        return bitmap.toDrawable(resources)
    }

    companion object {

        // enough for every label on a few pages, the dock and an open folder
        private const val LABEL_LAYOUT_CACHE_SIZE = 200
    }
}

/**
 * Helper class responsible for managing current page and providing utilities for animating page changes,
 * as well as partial dragigng between pages
 */
private class AnimatedGridPager(
    private val getMaxPage: () -> Int,
    private val redrawGrid: () -> Unit,
    private val getWidth: () -> Int,
    private val getHandler: () -> Handler,
    private val getNextPageBound: () -> Int,
    private val getPrevPageBound: () -> Int,
    private val pageChangeStarted: () -> Unit,
) {

    companion object {
        private const val PAGE_CHANGE_HOLD_THRESHOLD = 500L
        private const val PAGE_INDICATORS_FADE_DELAY = PAGE_CHANGE_HOLD_THRESHOLD + 300L

        private enum class PageChangeArea {
            LEFT,
            MIDDLE,
            RIGHT
        }
    }

    private var lastPage = 0
    private var currentPage = 0
    private var pageChangeLastArea = PageChangeArea.MIDDLE
    private var pageChangeLastAreaEntryTime = 0L
    private var pageChangeAnimLeftPercentage = 0f
    private var pageChangeEnabled = true
    private var pageChangeIndicatorsAlpha = 0f
    private var pageChangeSwipedPercentage = 0f

    fun getCurrentPage() = currentPage

    fun isItemOnCurrentPage(item: HomeScreenGridItem) = item.page == currentPage

    fun isItemOnLastPage(item: HomeScreenGridItem) = item.page == lastPage

    fun getPageCount() = max(getMaxPage(), currentPage) + 1


    fun isOutsideOfPageRange() = currentPage > getMaxPage()

    fun isItemInSwipeRange(item: HomeScreenGridItem) =
        ((pageChangeSwipedPercentage > 0f && item.page == currentPage - 1) || (pageChangeSwipedPercentage < 0f && item.page == currentPage + 1))

    fun isSwiped() = abs(pageChangeSwipedPercentage) > 0f

    fun isAnimatingPageChange() = pageChangeAnimLeftPercentage != 0f

    fun shouldDisplayPageChangeIndicator() =
        isSwiped() || isAnimatingPageChange() || pageChangeIndicatorsAlpha != 0f

    fun getPageChangeIndicatorsAlpha() = if (pageChangeIndicatorsAlpha != 0f) {
        (pageChangeIndicatorsAlpha * 255.0f).toInt()
    } else {
        255
    }

    fun getXFactorForCurrentPage(): Float {
        return if (abs(pageChangeSwipedPercentage) > 0f) {
            pageChangeSwipedPercentage
        } else {
            if (currentPage > lastPage) {
                pageChangeAnimLeftPercentage
            } else {
                -pageChangeAnimLeftPercentage
            }
        }
    }

    fun getXFactorForLastPage(): Float {
        return if (abs(pageChangeSwipedPercentage) > 0f) {
            (1 - abs(pageChangeSwipedPercentage)) * -sign(pageChangeSwipedPercentage)
        } else {
            if (currentPage > lastPage) {
                pageChangeAnimLeftPercentage - 1
            } else {
                1 - pageChangeAnimLeftPercentage
            }
        }
    }

    fun getCurrentViewPositionInFullPageSpace(): Float {
        val rangeStart = lastPage.toFloat()
        val rangeEndPage = if (abs(pageChangeSwipedPercentage) > 0f) {
            if (pageChangeSwipedPercentage > 0f) {
                currentPage - 1
            } else {
                currentPage + 1
            }
        } else {
            currentPage
        }
        val rangeEnd = rangeEndPage.toFloat()
        val lerpAmount = if (pageChangeAnimLeftPercentage != 0f) {
            1 - pageChangeAnimLeftPercentage
        } else {
            abs(pageChangeSwipedPercentage)
        }
        return MathUtils.lerp(rangeStart, rangeEnd, lerpAmount)
    }

    fun setSwipeMovement(diffX: Float) {
        if (!pageChangeEnabled) {
            return
        }

        if (currentPage < getMaxPage() && diffX > 0f || currentPage > 0 && diffX < 0f) {
            pageChangeSwipedPercentage = (-diffX / getWidth().toFloat()).coerceIn(-1f, 1f)
            pageChangeStarted()
            redrawGrid()
        }
    }

    fun finalizeSwipe() {
        if (abs(pageChangeSwipedPercentage) == 0f) {
            return
        }

        if (abs(pageChangeSwipedPercentage) > 0.5f) {
            lastPage = currentPage
            currentPage = if (pageChangeSwipedPercentage > 0f) {
                currentPage - 1
            } else {
                currentPage + 1
            }
            handlePageChange(true)
        } else {
            lastPage = if (pageChangeSwipedPercentage > 0f) {
                currentPage - 1
            } else {
                currentPage + 1
            }
            pageChangeSwipedPercentage =
                sign(pageChangeSwipedPercentage) * (1 - abs(pageChangeSwipedPercentage))
            handlePageChange(true)
        }
    }

    fun handleItemMovement(x: Int, y: Int) {
        showIndicators()
        if (x > getNextPageBound()) {
            doWithPageChangeDelay(PageChangeArea.RIGHT) {
                nextOrAdditionalPage()
            }
        } else if (x < getPrevPageBound()) {
            doWithPageChangeDelay(PageChangeArea.LEFT) {
                prevPage()
            }
        } else {
            clearPageChangeFlags()
        }
    }

    fun itemMovementStopped() {
        scheduleIndicatorsFade()
    }

    fun nextPage(redraw: Boolean = false): Boolean {
        if (currentPage < getMaxPage() && pageChangeEnabled) {
            lastPage = currentPage
            currentPage++
            handlePageChange(redraw)
            return true
        }

        return false
    }

    fun prevPage(redraw: Boolean = false): Boolean {
        if (currentPage > 0 && pageChangeEnabled) {
            lastPage = currentPage
            currentPage--
            handlePageChange(redraw)
            return true
        }

        return false
    }

    fun skipToPage(targetPage: Int): Boolean {
        if (currentPage != targetPage && targetPage < getMaxPage() + 1) {
            lastPage = currentPage
            currentPage = targetPage
            handlePageChange()
            return true
        }

        return false
    }

    private val checkAndExecuteDelayedPageChange: Runnable = Runnable {
        if (System.currentTimeMillis() - pageChangeLastAreaEntryTime > PAGE_CHANGE_HOLD_THRESHOLD) {
            when (pageChangeLastArea) {
                PageChangeArea.RIGHT -> nextOrAdditionalPage(true)
                PageChangeArea.LEFT -> prevPage(true)
                else -> clearPageChangeFlags()
            }
        }
    }

    private val startFadingIndicators: Runnable = Runnable {
        ValueAnimator.ofFloat(1f, 0f)
            .apply {
                addUpdateListener {
                    pageChangeIndicatorsAlpha = it.animatedValue as Float
                    redrawGrid()
                }
                start()
            }
    }

    private fun showIndicators() {
        pageChangeIndicatorsAlpha = 1f
        getHandler().removeCallbacks(startFadingIndicators)
    }

    private fun clearPageChangeFlags() {
        pageChangeLastArea = PageChangeArea.MIDDLE
        pageChangeLastAreaEntryTime = 0
        getHandler().removeCallbacks(checkAndExecuteDelayedPageChange)
    }

    private fun schedulePageChange() {
        pageChangeLastAreaEntryTime = System.currentTimeMillis()
        getHandler().postDelayed(checkAndExecuteDelayedPageChange, PAGE_CHANGE_HOLD_THRESHOLD)
    }

    private fun scheduleIndicatorsFade() {
        pageChangeIndicatorsAlpha = 1f
        getHandler().postDelayed(startFadingIndicators, PAGE_INDICATORS_FADE_DELAY)
    }

    private fun doWithPageChangeDelay(needed: PageChangeArea, pageChangeFunction: () -> Boolean) {
        if (pageChangeLastArea != needed) {
            pageChangeLastArea = needed
            schedulePageChange()
        } else if (System.currentTimeMillis() - pageChangeLastAreaEntryTime > PAGE_CHANGE_HOLD_THRESHOLD) {
            if (pageChangeFunction()) {
                clearPageChangeFlags()
            }
        }
    }

    private fun nextOrAdditionalPage(redraw: Boolean = false): Boolean {
        if (currentPage < getMaxPage() + 1 && pageChangeEnabled) {
            lastPage = currentPage
            currentPage++
            handlePageChange(redraw)
            return true
        }

        return false
    }

    private fun handlePageChange(redraw: Boolean = false) {
        pageChangeEnabled = false
        pageChangeIndicatorsAlpha = 0f
        pageChangeStarted()
        val startingAt = 1 - abs(pageChangeSwipedPercentage)
        pageChangeSwipedPercentage = 0f
        getHandler().removeCallbacks(startFadingIndicators)
        pageChangeStarted()
        if (redraw) {
            redrawGrid()
        }
        ValueAnimator.ofFloat(startingAt, 0f)
            .apply {
                interpolator = OvershootInterpolator(1f)
                addUpdateListener {
                    if (it.animatedValue != 0f) {
                        pageChangeAnimLeftPercentage = it.animatedValue as Float
                        redrawGrid()
                    }
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        super.onAnimationEnd(animation)
                        pageChangeAnimLeftPercentage = 0f
                        pageChangeEnabled = true
                        lastPage = currentPage
                        clearPageChangeFlags()
                        scheduleIndicatorsFade()
                        redrawGrid()
                    }
                })
                start()
            }
    }
}

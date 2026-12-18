package dk.rpix.launcher.views

import android.Manifest
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.util.Size
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dk.rpix.launcher.helpers.ITEM_TYPE_WIDGET
import dk.rpix.launcher.helpers.OWN_USER
import dk.rpix.launcher.helpers.WIDGET_HOST_ID
import dk.rpix.launcher.models.HomeScreenGridItem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What the home screen goes through: syncs that repeat, a rotation that moves the widget, a grid
 * resize that clears the views and a recreated activity with a new controller. After each there
 * must be exactly one view per widget ID, and no ID may have been released; only removing the
 * widget releases it (testing section of the plan; #320, #146, #197).
 *
 * The widget is [TestWidgetProvider] of the test APK, and nothing is written to the database.
 *
 * Binding borrows the shell's BIND_APPWIDGET permission for the call (Android 10 and later), so
 * no dialog and no lasting grant is needed. On older Android the launcher must be allowed to bind
 * widgets, or the tests are skipped.
 */
@RunWith(AndroidJUnit4::class)
class WidgetControllerTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val manager = AppWidgetManager.getInstance(context)
    private val host = MyAppWidgetHost(context, WIDGET_HOST_ID)

    private lateinit var provider: AppWidgetProviderInfo
    private val allocated = ArrayList<Int>()
    private val controllers = ArrayList<WidgetController>()

    @Before
    fun findProvider() {
        val component = ComponentName(instrumentation.context.packageName, TestWidgetProvider::class.java.name)
        provider = manager.installedProviders.firstOrNull { it.provider == component }
            ?: error("The test widget is not installed")
    }

    @After
    fun releaseWidgets() {
        // only the IDs of this test: the host is shared with the launcher's own home screen
        allocated.forEach { host.deleteAppWidgetId(it) }
        onMain { controllers.forEach { it.host.stopListening() } }
    }

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)

    private fun bind(widgetId: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return manager.bindAppWidgetIdIfAllowed(widgetId, provider.provider)
        }
        val automation = instrumentation.uiAutomation
        automation.adoptShellPermissionIdentity(Manifest.permission.BIND_APPWIDGET)
        return try {
            manager.bindAppWidgetIdIfAllowed(widgetId, provider.provider)
        } finally {
            automation.dropShellPermissionIdentity()
        }
    }

    private fun boundWidget(id: Long, left: Int = 0, top: Int = 0): HomeScreenGridItem {
        val widgetId = host.allocateAppWidgetId()
        allocated += widgetId
        assumeTrue("The launcher may not bind widgets; see the class comment", bind(widgetId))
        return HomeScreenGridItem(
            id = id, left = left, top = top, right = left + 1, bottom = top, page = 0,
            packageName = provider.provider.packageName, activityName = "", title = "",
            type = ITEM_TYPE_WIDGET, className = provider.provider.className, widgetId = widgetId,
            shortcutId = "", icon = null, docked = false, parentId = null,
            providerInfo = provider, userSerial = OWN_USER
        )
    }

    private class Screen(val container: FrameLayout, val controller: WidgetController, val placed: MutableMap<Int, Pair<Int, Int>>)

    /** A home screen: a container, and a controller whose views record the cell they were put in. */
    private fun screen(
        isPlaceable: (HomeScreenGridItem) -> Boolean = { true },
        rebind: (HomeScreenGridItem) -> Unit = { error("A bound widget must not be bound again: ${it.widgetId}") },
    ): Screen {
        lateinit var screen: Screen
        onMain {
            val container = FrameLayout(context)
            val placed = HashMap<Int, Pair<Int, Int>>()
            val controller = WidgetController(
                context = context,
                container = container,
                placeView = { view, item ->
                    placed[view.tag as Int] = item.left to item.top
                    Size(100, 100)
                },
                isPlaceable = isPlaceable,
                rebind = rebind,
                onLongPress = { _, _, _ -> },
                onIgnoredTouch = {},
            )
            controllers += controller
            screen = Screen(container, controller, placed)
        }
        return screen
    }

    private fun Screen.sync(items: List<HomeScreenGridItem>) = onMain { controller.sync(items) }

    private fun Screen.widgetIds(): List<Int> {
        val ids = ArrayList<Int>()
        onMain {
            for (i in 0 until container.childCount) {
                (container.getChildAt(i) as? MyAppWidgetHostView)?.let { ids += it.tag as Int }
            }
        }
        return ids
    }

    private fun assertOneViewEach(screen: Screen, items: List<HomeScreenGridItem>) {
        assertEquals(items.map { it.widgetId }.sorted(), screen.widgetIds().sorted())
    }

    private fun assertStillBound(items: List<HomeScreenGridItem>) = items.forEach {
        assertNotNull("Widget ${it.widgetId} was released", manager.getAppWidgetInfo(it.widgetId))
    }

    @Test
    fun repeatedSyncsKeepOneViewPerWidget() {
        val items = listOf(boundWidget(1), boundWidget(2, top = 2))
        val screen = screen()
        repeat(5) { screen.sync(items) }

        assertOneViewEach(screen, items)
        assertStillBound(items)
    }

    @Test
    fun theSameViewFollowsItsWidgetToAnotherCell() {
        val item = boundWidget(1)
        val screen = screen()
        screen.sync(listOf(item))
        val view = screen.controller.viewFor(item.widgetId)

        // after a rotation the items arrive again with other cells
        val moved = item.copy(left = 2, top = 3)
        screen.sync(listOf(moved))

        assertSame(view, screen.controller.viewFor(item.widgetId))
        assertEquals(2 to 3, screen.placed[item.widgetId])
        assertOneViewEach(screen, listOf(moved))
    }

    @Test
    fun aGridResizeShowsTheWidgetsAgainWithTheirIds() {
        val items = listOf(boundWidget(1), boundWidget(2, top = 2))
        val screen = screen()
        screen.sync(items)

        onMain { screen.controller.clear() }
        assertTrue(screen.widgetIds().isEmpty())
        screen.sync(items)

        assertOneViewEach(screen, items)
        assertStillBound(items)
    }

    @Test
    fun aRecreatedActivityGetsOneViewPerWidget() {
        val items = listOf(boundWidget(1), boundWidget(2, top = 2))
        val before = screen()
        before.sync(items)

        // a theme change or a recreation: a new grid with its own controller and the same host
        val after = screen()
        after.sync(items)
        after.sync(items)

        assertOneViewEach(after, items)
        assertStillBound(items)
    }

    @Test
    fun twoItemsWithOneIdGetOneView() {
        val item = boundWidget(1)
        val copy = item.copy(id = 2, left = 3)
        val rebound = ArrayList<Long?>()
        val screen = screen(rebind = { rebound += it.id })
        screen.sync(listOf(item, copy))

        // the ID has one view; the copy gets an ID of its own, as WidgetSync plans it
        assertEquals(listOf(item.widgetId), screen.widgetIds())
        assertEquals(listOf(copy.id), rebound)

        // and only once, while its binding runs
        screen.sync(listOf(item, copy))
        assertEquals(listOf(copy.id), rebound)
    }

    @Test
    fun aWidgetThatDoesNotFitIsHiddenButKept() {
        val item = boundWidget(1, top = 5)
        var fits = true
        val screen = screen(isPlaceable = { fits })
        screen.sync(listOf(item))

        // e.g. landscape with fewer rows
        fits = false
        screen.sync(listOf(item))
        assertTrue(screen.widgetIds().isEmpty())
        assertStillBound(listOf(item))

        fits = true
        screen.sync(listOf(item))
        assertOneViewEach(screen, listOf(item))
    }

    @Test
    fun aDeletedItemLosesItsViewAndOnlyReleaseFreesTheId() {
        val kept = boundWidget(1)
        val removed = boundWidget(2, top = 2)
        val screen = screen()
        screen.sync(listOf(kept, removed))

        screen.sync(listOf(kept))
        assertOneViewEach(screen, listOf(kept))
        assertStillBound(listOf(kept, removed))

        onMain { screen.controller.release(removed.widgetId) }
        assertNull(manager.getAppWidgetInfo(removed.widgetId))
        assertStillBound(listOf(kept))
    }
}

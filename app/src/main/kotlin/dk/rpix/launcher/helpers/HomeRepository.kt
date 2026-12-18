package dk.rpix.launcher.helpers

import android.content.Context
import android.os.Handler
import android.os.Looper
import dk.rpix.launcher.extensions.homeScreenGridItemsDB
import dk.rpix.launcher.interfaces.HomeScreenGridItemsDao
import dk.rpix.launcher.models.HomeScreenGridItem
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * The home screen as it is stored, at one moment. Nobody changes it: whoever needs to change an
 * item works on a copy and asks [HomeRepository] to store the change, which publishes a new one.
 */
class HomeSnapshot(items: List<HomeScreenGridItem>) {
    val items: List<HomeScreenGridItem> = items.toList()

    /** The items in the folder [folderId], in their order. */
    fun children(folderId: Long) = items.filter { it.parentId == folderId }.sortedBy { it.left }
}

/**
 * The one way to the home screen items in the database: every write runs on a single background
 * thread, in the order it was asked for, and once the queue is empty the stored items are read
 * back and published as a [HomeSnapshot] on the UI thread.
 *
 * Because all writes of one gesture are queued together, the snapshot after them shows the whole
 * gesture, never half of it; and because the snapshot is read from the database, the home screen
 * always shows what is stored. Before, each write started a thread of its own, so the writes of
 * one drop could reach the database in any order, and the grid's own list was changed on those
 * threads while the UI thread drew it (#487, #304).
 *
 * Step 3.1 of the plan.
 */
class HomeRepository(
    private val dao: HomeScreenGridItemsDao,
    private val worker: Executor,
    private val mainThread: Executor,
) {
    private val queued = AtomicInteger()
    private val listeners = CopyOnWriteArrayList<(HomeSnapshot) -> Unit>()

    /** The last published snapshot, or null before the first one. Read it on the UI thread. */
    var snapshot: HomeSnapshot? = null
        private set

    /** True while writes are waiting or running: a newer snapshot is then on its way. */
    val isBusy: Boolean
        get() = queued.get() > 0

    /** Runs [block] on the database thread, after everything asked for before it. */
    fun write(block: HomeScreenGridItemsDao.() -> Unit) {
        enqueue { dao.block() }
    }

    /** Like [write], then hands the result of [block] to [onResult] on the UI thread, before the snapshot that follows. */
    fun <T> call(block: HomeScreenGridItemsDao.() -> T, onResult: (T) -> Unit) {
        enqueue {
            val result = dao.block()
            mainThread.execute { onResult(result) }
        }
    }

    /** Reads the stored items again and publishes them, e.g. after the icons of an app changed. */
    fun reload() {
        enqueue {}
    }

    /**
     * Calls [listener] on the UI thread with every new snapshot, at once with the current one if
     * there is one, and loads the first. Returns the function that stops it.
     */
    fun observe(listener: (HomeSnapshot) -> Unit): () -> Unit {
        listeners += listener
        val current = snapshot
        if (current != null) {
            listener(current)
        } else {
            reload()
        }
        return { listeners -= listener }
    }

    /**
     * Stores the position of [item] as it is now. The values are read at the call, not when the
     * write runs, so a later change of the item cannot leak into this write.
     */
    fun updatePosition(
        item: HomeScreenGridItem,
        page: Int = item.page,
        docked: Boolean = item.docked,
        parentId: Long? = item.parentId,
    ) {
        val id = item.id ?: return
        val left = item.left
        val top = item.top
        val right = item.right
        val bottom = item.bottom
        write { updateItemPosition(left, top, right, bottom, page, docked, parentId, id) }
    }

    /** Stores the cells the widget [item] has now as its own in the orientation; see [WidgetPlacement]. */
    fun updateWidgetPosition(item: HomeScreenGridItem, landscape: Boolean) {
        val id = item.id ?: return
        // the cells it is shown in, those of the orientation shown now
        val cells = PageCells(item.page, item.left, item.top, item.right, item.bottom)
        write { updateWidgetCells(id, cells, landscape) }
    }

    /** Inserts [item] and gives it its new ID, then calls [onInserted] on the UI thread. */
    fun insert(item: HomeScreenGridItem, onInserted: (HomeScreenGridItem) -> Unit) {
        call({ insert(item) }) { newId ->
            item.id = newId
            onInserted(item)
        }
    }

    private fun enqueue(task: () -> Unit) {
        queued.incrementAndGet()
        worker.execute {
            try {
                task()
            } finally {
                // The last task of a burst publishes what it left in the database. The count goes
                // down first, so that isBusy is false when this snapshot arrives, unless more
                // writes were queued meanwhile; the last of those publishes again.
                if (queued.decrementAndGet() == 0) {
                    val published = HomeSnapshot(dao.getAllItems())
                    mainThread.execute {
                        snapshot = published
                        listeners.forEach { it(published) }
                    }
                }
            }
        }
    }

    companion object {
        @Volatile
        private var instance: HomeRepository? = null

        fun getInstance(context: Context): HomeRepository =
            instance ?: synchronized(this) {
                instance ?: HomeRepository(
                    dao = context.applicationContext.homeScreenGridItemsDB,
                    worker = Executors.newSingleThreadExecutor { Thread(it, "home-repository") },
                    mainThread = Handler(Looper.getMainLooper()).let { handler -> Executor { handler.post(it) } },
                ).also { instance = it }
            }
    }
}

val Context.homeRepository: HomeRepository
    get() = HomeRepository.getInstance(this)

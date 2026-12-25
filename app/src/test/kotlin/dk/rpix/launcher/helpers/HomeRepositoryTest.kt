package dk.rpix.launcher.helpers

import dk.rpix.launcher.interfaces.HomeScreenGridItemsDao
import dk.rpix.launcher.models.HomeScreenGridItem
import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.concurrent.Executor

class HomeRepositoryTest {
    /** Records each DAO call as "name(arg, arg)"; an insert returns ID 42, a query an empty list. */
    private val calls = mutableListOf<String>()
    private val dao = Proxy.newProxyInstance(
        HomeScreenGridItemsDao::class.java.classLoader,
        arrayOf(HomeScreenGridItemsDao::class.java)
    ) { _, method, args ->
        calls += "${method.name}(${args.orEmpty().joinToString { if (it is HomeScreenGridItem) "item" else "$it" }})"
        when (method.returnType) {
            java.lang.Long.TYPE -> 42L
            Integer.TYPE -> 1
            List::class.java -> emptyList<HomeScreenGridItem>()
            else -> null
        }
    } as HomeScreenGridItemsDao

    /** The database thread and the UI thread, run by hand so the test decides when. */
    private class Queue : Executor {
        val tasks = ArrayDeque<Runnable>()
        override fun execute(command: Runnable) {
            tasks.addLast(command)
        }

        fun runAll() {
            while (tasks.isNotEmpty()) tasks.removeFirst().run()
        }
    }

    private val worker = Queue()
    private val mainThread = Queue()
    private val repository = HomeRepository(dao, worker, mainThread)

    private fun item(id: Long?) = HomeScreenGridItem(
        id = id, left = 1, top = 2, right = 1, bottom = 2, page = 0, packageName = "org.example.mail",
        activityName = "", title = "Mail", type = ITEM_TYPE_ICON, className = "", widgetId = -1, shortcutId = ""
    )

    @Test
    fun writesReachTheDatabaseInTheOrderTheyWereAskedFor() {
        repository.moveItem(item(7), landscape = false, otherCells = null)
        repository.write { updateFolderPlace(3, 1) }
        repository.write { shiftPage(2, -1) }
        assertEquals(emptyList<String>(), calls)

        worker.runAll()

        assertEquals(
            listOf(
                "moveItem(7, ${PageCells(0, 1, 2, 1, 2)}, false, null)",
                "updateFolderPlace(3, 1)",
                "shiftPage(2, -1)",
                "getAllItems()",
            ),
            calls
        )
    }

    @Test
    fun aPositionIsStoredAsItWasAtTheCall() {
        val item = item(7)
        repository.moveItem(item, landscape = false, otherCells = null)
        // the UI thread goes on changing the item before the write has run
        item.left = 5
        item.page = 3
        worker.runAll()

        assertEquals("moveItem(7, ${PageCells(0, 1, 2, 1, 2)}, false, null)", calls.first())
    }

    @Test
    fun anItemWithoutAnIdIsNotUpdated() {
        repository.moveItem(item(null), landscape = false, otherCells = null)
        worker.runAll()

        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun aGestureIsPublishedOnceAfterAllItsWritesOnTheUiThread() {
        val published = mutableListOf<HomeSnapshot>()
        repository.observe { published += it }
        worker.runAll()
        mainThread.runAll()
        published.clear()
        calls.clear()

        repository.moveItem(item(7), landscape = false, otherCells = null)
        repository.write { updateFolderPlace(3, 1) }
        repository.write { deleteById(9) }
        worker.runAll()

        assertEquals("the snapshot is read once, after the last write", 1, calls.count { it == "getAllItems()" })
        assertEquals("getAllItems()", calls.last())
        assertEquals("it waits for the UI thread", 0, published.size)

        mainThread.runAll()
        assertEquals(1, published.size)
        assertEquals(published.single(), repository.snapshot)
    }

    @Test
    fun aSnapshotThatArrivesWhileMoreWritesAreQueuedSaysSo() {
        val busyAtArrival = mutableListOf<Boolean>()
        repository.observe { busyAtArrival += repository.isBusy }

        worker.runAll()
        // the first snapshot is read, then another write is queued before it reaches the UI thread
        repository.write { deleteById(7) }
        mainThread.runAll()
        worker.runAll()
        mainThread.runAll()

        assertEquals(listOf(true, false), busyAtArrival)
    }

    @Test
    fun observingGivesTheCurrentSnapshotAtOnceAndCanBeStopped() {
        var first = 0
        repository.observe { first++ }
        worker.runAll()
        mainThread.runAll()
        assertEquals("the first observer loads the first snapshot", 1, first)

        var second = 0
        val stop = repository.observe { second++ }
        assertEquals("a later observer gets the current one at once", 1, second)

        stop()
        repository.reload()
        worker.runAll()
        mainThread.runAll()
        assertEquals(2, first)
        assertEquals(1, second)
    }

    @Test
    fun anInsertGivesTheItemItsIdOnTheUiThreadBeforeTheSnapshot() {
        val events = mutableListOf<String>()
        repository.observe { events += "snapshot" }
        worker.runAll()
        mainThread.runAll()
        events.clear()

        val item = item(null)
        repository.insert(item) { events += "inserted ${it.id}" }
        worker.runAll()
        assertEquals(null, item.id)
        mainThread.runAll()

        assertEquals(42L, item.id)
        assertEquals(listOf("inserted 42", "snapshot"), events)
    }
}

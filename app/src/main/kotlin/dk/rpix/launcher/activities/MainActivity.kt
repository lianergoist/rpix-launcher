package dk.rpix.launcher.activities

import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.app.WallpaperManager.OnColorsChangedListener
import android.app.admin.DevicePolicyManager
import android.app.role.RoleManager
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT
import android.content.pm.ActivityInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.view.ContextThemeWrapper
import android.view.GestureDetector
import android.view.Gravity
import android.view.Menu
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.appcompat.widget.PopupMenu
import androidx.core.graphics.drawable.toBitmap
import androidx.core.net.toUri
import androidx.core.view.GestureDetectorCompat
import androidx.core.view.isVisible
import androidx.core.view.iterator
import androidx.lifecycle.Lifecycle
import androidx.viewbinding.ViewBinding
import org.fossify.commons.extensions.appLaunched
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.getContrastColor
import org.fossify.commons.extensions.getPopupMenuTheme
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.insetsController
import org.fossify.commons.extensions.isPackageInstalled
import org.fossify.commons.extensions.onGlobalLayout
import org.fossify.commons.extensions.performHapticFeedback
import org.fossify.commons.extensions.realScreenSize
import org.fossify.commons.extensions.showErrorToast
import org.fossify.commons.extensions.showKeyboard
import org.fossify.commons.extensions.toast
import org.fossify.commons.extensions.viewBinding
import org.fossify.commons.helpers.DARK_GREY
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.helpers.isOreoMr1Plus
import org.fossify.commons.helpers.isQPlus
import org.fossify.commons.helpers.isVanillaIceCreamPlus
import dk.rpix.launcher.BuildConfig
import dk.rpix.launcher.R
import dk.rpix.launcher.databinding.ActivityMainBinding
import dk.rpix.launcher.databinding.AllAppsFragmentBinding
import dk.rpix.launcher.databinding.WidgetsFragmentBinding
import dk.rpix.launcher.dialogs.ChangeIconDialog
import dk.rpix.launcher.dialogs.RenameItemDialog
import dk.rpix.launcher.extensions.config
import dk.rpix.launcher.extensions.homeGrid
import dk.rpix.launcher.extensions.getDrawableForPackageName
import dk.rpix.launcher.extensions.isAppAvailable
import dk.rpix.launcher.extensions.isLandscape
import dk.rpix.launcher.extensions.isAppInstalled
import dk.rpix.launcher.extensions.getLabel
import dk.rpix.launcher.extensions.handleGridItemPopupMenu
import dk.rpix.launcher.extensions.hiddenIconsDB
import dk.rpix.launcher.extensions.homeScreenGridItemsDB
import dk.rpix.launcher.extensions.isDefaultLauncher
import dk.rpix.launcher.extensions.portraitDrawerColumnWidth
import dk.rpix.launcher.extensions.launchApp
import dk.rpix.launcher.extensions.launchAppInfo
import dk.rpix.launcher.extensions.launchersDB
import dk.rpix.launcher.extensions.roleManager
import dk.rpix.launcher.extensions.supportsDarkText
import dk.rpix.launcher.extensions.uninstallApp
import dk.rpix.launcher.fragments.MyFragment
import dk.rpix.launcher.helpers.ITEM_TYPE_FOLDER
import dk.rpix.launcher.helpers.ITEM_TYPE_ICON
import dk.rpix.launcher.helpers.ITEM_TYPE_SHORTCUT
import dk.rpix.launcher.helpers.ITEM_TYPE_WIDGET
import dk.rpix.launcher.helpers.AppChangeMonitor
import dk.rpix.launcher.helpers.OWN_USER
import dk.rpix.launcher.helpers.PackageUser
import dk.rpix.launcher.helpers.Profiles
import dk.rpix.launcher.helpers.userSuffix
import dk.rpix.launcher.helpers.AppSync
import dk.rpix.launcher.helpers.IconCache
import dk.rpix.launcher.helpers.AppIconCache
import dk.rpix.launcher.helpers.IconPacks
import dk.rpix.launcher.helpers.HomeLayout
import dk.rpix.launcher.helpers.homeRepository
import dk.rpix.launcher.helpers.placeOnlyIn
import dk.rpix.launcher.helpers.REQUEST_ALLOW_BINDING_WIDGET
import dk.rpix.launcher.helpers.REQUEST_CONFIGURE_WIDGET
import dk.rpix.launcher.helpers.REQUEST_CREATE_SHORTCUT
import dk.rpix.launcher.helpers.REQUEST_SET_DEFAULT
import dk.rpix.launcher.helpers.UNINSTALL_APP_REQUEST_CODE
import dk.rpix.launcher.interfaces.FlingListener
import dk.rpix.launcher.interfaces.ItemMenuListener
import dk.rpix.launcher.helpers.CellRect
import dk.rpix.launcher.helpers.DrawerState
import dk.rpix.launcher.helpers.DropPlanner
import dk.rpix.launcher.helpers.Footprint
import dk.rpix.launcher.helpers.PageCell
import dk.rpix.launcher.models.AppLauncher
import dk.rpix.launcher.models.HiddenIcon
import dk.rpix.launcher.models.HomeScreenGridItem
import dk.rpix.launcher.models.PrivateSpace
import dk.rpix.launcher.receivers.LockDeviceAdminReceiver
import dk.rpix.launcher.views.DrawerController
import kotlin.math.abs

class MainActivity : SimpleActivity(), FlingListener, AppChangeMonitor.Listener {
    private var mTouchDownX = -1
    private var mTouchDownY = -1
    private var mScreenHeight = 0
    private lateinit var appDrawer: DrawerController
    private lateinit var widgetsDrawer: DrawerController
    private var mMoveGestureThreshold = 0
    private var mIgnoreUpEvent = false
    private var mIgnoreMoveEvents = false
    private var mIgnoreXMoveEvents = false
    private var mIgnoreYMoveEvents = false
    private var mLongPressedIcon: HomeScreenGridItem? = null
    // false for an app of the private space: it stays in the drawer, so nothing of it shows while locked
    private var mLongPressedCanDrag = true
    private var mOpenPopupMenu: PopupMenu? = null
    private var mLastTouchCoords = Pair(-1f, -1f)
    private var mActionOnCanBindWidget: ((granted: Boolean) -> Unit)? = null
    private var mActionOnWidgetConfiguredWidget: ((granted: Boolean) -> Unit)? = null

    // the widget whose bind dialog or configure screen is open
    private var mPendingWidgetId = -1
    private var mActionOnAddShortcut:
            ((shortcutId: String, label: String, icon: Drawable) -> Unit)? = null
    private var wasJustPaused: Boolean = false

    private var wallpaperColorChangeListener: OnColorsChangedListener? = null
    private var wallpaperSupportsDarkText: Boolean? = null

    private lateinit var mDetector: GestureDetectorCompat
    private val binding by viewBinding(ActivityMainBinding::inflate)

    companion object {
        private var mLastUpEvent = 0L
        private const val ANIMATION_DURATION = 150L
        private const val ORIENTATION_LOCK_CHECK_DELAY = 1000L
        private const val APP_DRAWER_CLOSE_DELAY = 300L
        private const val APP_DRAWER_STATE = "app_drawer_state"
        private const val PLACEHOLDER_SAMPLE_SIZE = 16

        // Serializes changes to the app list from the full refresh and from package events
        private val appListLock = Any()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        useDynamicTheme = false

        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        appLaunched(BuildConfig.APPLICATION_ID)
        setupEdgeToEdge(
            padTopSystem = listOf(binding.allAppsFragment.root, binding.widgetsFragment.root),
            padBottomImeAndSystem = listOf(
                binding.allAppsFragment.allAppsGrid, binding.widgetsFragment.widgetsList
            ),
            padBottomSystem = listOf(binding.homeScreenGrid.root)
        )

        mDetector = GestureDetectorCompat(this, MyGestureListener(this))

        mScreenHeight = realScreenSize.y
        mMoveGestureThreshold = resources.getDimensionPixelSize(R.dimen.move_gesture_threshold)

        arrayOf(
            binding.allAppsFragment.root as MyFragment<*>,
            binding.widgetsFragment.root as MyFragment<*>
        ).forEach { fragment ->
            fragment.setupFragment(this)
            fragment.beVisible()
        }
        appDrawer = DrawerController(binding.allAppsFragment.root, mScreenHeight)
        widgetsDrawer = DrawerController(binding.widgetsFragment.root, mScreenHeight)

        handleIntentAction(intent)

        binding.homeScreenGrid.root.itemClickListener = {
            performItemClick(it)
        }

        binding.homeScreenGrid.root.itemLongClickListener = {
            performItemLongClick(
                x = binding.homeScreenGrid.root.getClickableRect(it).left.toFloat(),
                clickedGridItem = it
            )
        }

        if (!isDefaultLauncher()) {
            requestHomeRole()
        }

        setupWallpaperColorListener()

        AppChangeMonitor.register(this)
        AppChangeMonitor.listener = this
    }

    private fun setupWallpaperColorListener() {
        if (isOreoMr1Plus()) {
            val wallpaperManager = WallpaperManager.getInstance(this)
            wallpaperColorChangeListener = OnColorsChangedListener { colors, which ->
                if (which and WallpaperManager.FLAG_SYSTEM != 0) {
                    wallpaperSupportsDarkText = colors?.supportsDarkText() ?: run {
                        refreshWallpaperSupportsDarkText()
                        wallpaperSupportsDarkText
                    }
                    if (!isAllAppsFragmentExpanded() && !isWidgetsFragmentExpanded()) {
                        runOnUiThread {
                            updateStatusBarIcons()
                        }
                    }
                }
            }
            wallpaperManager.addOnColorsChangedListener(
                wallpaperColorChangeListener!!,
                Handler(Looper.getMainLooper())
            )

            refreshWallpaperSupportsDarkText()
        }
    }

    private fun refreshWallpaperSupportsDarkText() {
        if (!isOreoMr1Plus()) return
        wallpaperSupportsDarkText = WallpaperManager.getInstance(this)
            .getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
            ?.supportsDarkText()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val wasAnyFragmentOpen = isAllAppsFragmentExpanded() || isWidgetsFragmentExpanded()
        if (wasJustPaused) {
            if (isAllAppsFragmentExpanded()) {
                hideFragment(binding.allAppsFragment)
            }
            if (isWidgetsFragmentExpanded()) {
                hideFragment(binding.widgetsFragment)
            }
        } else {
            closeAppDrawer()
            closeWidgetsFragment()
        }

        binding.allAppsFragment.searchBar.closeSearch()

        // scroll to first page when home button is pressed
        val alreadyOnHome = intent.flags and FLAG_ACTIVITY_BROUGHT_TO_FRONT == 0
        if (alreadyOnHome && !wasAnyFragmentOpen) {
            binding.homeScreenGrid.root.skipToPage(0)
        }

        handleIntentAction(intent)
    }

    override fun onStart() {
        super.onStart()
        binding.homeScreenGrid.root.appWidgetHost.startListening()
    }

    override fun onResume() {
        super.onResume()
        wasJustPaused = false
        refreshWallpaperSupportsDarkText()
        checkOrientationLock()
        Handler(Looper.getMainLooper()).postDelayed({
            if (isAllAppsFragmentExpanded() || isWidgetsFragmentExpanded()) {
                updateStatusBarIcons(getProperBackgroundColor())
            } else {
                updateStatusBarIcons()
            }
        }, ANIMATION_DURATION)

        with(binding.mainHolder) {
            onGlobalLayout {
                binding.allAppsFragment.root.setupViews()
                binding.widgetsFragment.root.setupViews()
            }
        }

        ensureBackgroundThread {
            if (IconCache.launchers.isEmpty()) {
                val hiddenIcons = hiddenIconsDB.getHiddenIcons().map {
                    it.getIconIdentifier()
                }

                IconCache.launchers = launchersDB.getAppLaunchers().filter {
                    // also drop the apps of a work profile that was removed meanwhile
                    val showIcon = !hiddenIcons.contains(it.getLauncherIdentifier())
                        && Profiles.userOf(this, it.userSerial) != null
                    if (!showIcon) {
                        try {
                            launchersDB.deleteById(it.id!!)
                        } catch (_: Exception) {
                        }
                    }
                    showIcon
                }.toMutableList() as ArrayList<AppLauncher>
            }

            binding.allAppsFragment.root.gotLaunchers(IconCache.launchers)
            // it may have been locked meanwhile, e.g. with the screen
            binding.allAppsFragment.root.gotPrivateSpace(loadPrivateSpace())

            // Installs, updates and uninstalls arrive through AppChangeMonitor; the full rebuild
            // runs only at process start or when an event was missed
            if (AppChangeMonitor.fullRefreshNeeded) {
                AppChangeMonitor.fullRefreshNeeded = false
                synchronized(appListLock) {
                    refreshLaunchers()
                }
            }
        }

        applyAllowRotation()
        binding.homeScreenGrid.root.resizeGrid(
            newRowCount = homeGrid.rows,
            newColumnCount = homeGrid.columns
        )
        binding.homeScreenGrid.root.updateColors()
        binding.allAppsFragment.root.onResume()
        applyIconPackChange()
    }

    override fun onStop() {
        super.onStop()
        try {
            binding.homeScreenGrid.root.appWidgetHost.stopListening()
        } catch (_: Exception) {
        }

        wasJustPaused = false
    }

    override fun onDestroy() {
        super.onDestroy()
        if (AppChangeMonitor.listener === this) {
            AppChangeMonitor.listener = null
        }
        if (isOreoMr1Plus() && wallpaperColorChangeListener != null) {
            WallpaperManager.getInstance(this)
                .removeOnColorsChangedListener(wallpaperColorChangeListener!!)
        }
    }

    override fun onPause() {
        super.onPause()
        wasJustPaused = true
    }

    override fun onBackPressedCompat(): Boolean {
        return if (isAllAppsFragmentExpanded()) {
            if (!binding.allAppsFragment.root.onBackPressed()) {
                hideFragment(binding.allAppsFragment)
                true
            } else {
                true
            }
        } else if (isWidgetsFragmentExpanded()) {
            if (binding.widgetsFragment.searchBar.isSearchOpen) {
                clearWidgetsSearch()
            } else {
                hideFragment(binding.widgetsFragment)
            }
            true
        } else if (binding.homeScreenGrid.resizeFrame.isVisible) {
            binding.homeScreenGrid.root.hideResizeLines()
            true
        } else if (binding.homeScreenGrid.root.isFolderOpen()) {
            binding.homeScreenGrid.root.closeFolder(redraw = true)
            true
        } else {
            // this is a home launcher app, prevent back press from doing anything
            true
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, resultData: Intent?) {
        super.onActivityResult(requestCode, resultCode, resultData)

        when (requestCode) {
            // An uninstall arrives through AppChangeMonitor.onPackageRemoved
            UNINSTALL_APP_REQUEST_CODE -> {}

            REQUEST_ALLOW_BINDING_WIDGET -> if (isForPendingWidget(resultData)) {
                val action = mActionOnCanBindWidget
                mActionOnCanBindWidget = null
                action?.invoke(resultCode == RESULT_OK)
            }

            REQUEST_CONFIGURE_WIDGET -> if (isForPendingWidget(resultData)) {
                val action = mActionOnWidgetConfiguredWidget
                mActionOnWidgetConfiguredWidget = null
                action?.invoke(resultCode == RESULT_OK)
            }

            REQUEST_CREATE_SHORTCUT -> {
                if (resultCode == RESULT_OK && resultData != null) {
                    val launcherApps =
                        applicationContext.getSystemService(LAUNCHER_APPS_SERVICE) as LauncherApps
                    if (launcherApps.hasShortcutHostPermission()) {
                        val item = launcherApps.getPinItemRequest(resultData)
                        val shortcutInfo = item?.shortcutInfo ?: return
                        if (item.accept()) {
                            val shortcutId = shortcutInfo.id
                            val label = shortcutInfo.getLabel()
                            val icon = launcherApps.getShortcutBadgedIconDrawable(
                                shortcutInfo,
                                resources.displayMetrics.densityDpi
                            )
                            mActionOnAddShortcut?.invoke(shortcutId, label, icon)
                        }
                    }
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // the activity is not recreated on rotation (configChanges), so the hidden position
        // of the fragments has to follow the new screen height
        mScreenHeight = realScreenSize.y
        appDrawer.heightChanged(mScreenHeight)
        widgetsDrawer.heightChanged(mScreenHeight)
        // each orientation has its own rows and columns
        binding.homeScreenGrid.root.resizeGrid(newRowCount = homeGrid.rows, newColumnCount = homeGrid.columns)

        binding.allAppsFragment.root.onConfigurationChanged()
        binding.widgetsFragment.root.onConfigurationChanged()
        checkOrientationLock()
    }

    // Some systems turn the home screen to landscape although it asks for portrait, so the
    // "Allow rotation" switch would do nothing there. Looked at a moment later, once a rotation
    // the system does follow has had time to happen.
    // A system update can end this, as Android 17 did on a Lenovo tablet: the home screen is then
    // a portrait column on a landscape screen. It keeps turning as before, and the switch is back.
    private fun checkOrientationLock() {
        if (config.allowRotation) {
            return
        }

        Handler(Looper.getMainLooper()).postDelayed({
            val resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            if (!resumed || config.allowRotation) {
                return@postDelayed
            }

            if (isLandscape) {
                config.orientationLockIgnored = true
            } else if (config.orientationLockIgnored && isPortraitOnLandscapeScreen()) {
                config.orientationLockIgnored = false
                config.allowRotation = true
                applyAllowRotation()
            }
        }, ORIENTATION_LOCK_CHECK_DELAY)
    }

    private fun isPortraitOnLandscapeScreen(): Boolean {
        val screen = realScreenSize
        return !isLandscape && !isInMultiWindowMode && screen.x > screen.y
    }

    // USER follows the system's auto-rotate; the manifest locks portrait until then
    private fun applyAllowRotation() {
        requestedOrientation = if (config.allowRotation) {
            ActivityInfo.SCREEN_ORIENTATION_USER
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    override fun onTouchEvent(event: MotionEvent?): Boolean {
        if (event == null) {
            return false
        }

        if (mLongPressedIcon != null && event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            mLastUpEvent = System.currentTimeMillis()
        }

        try {
            mDetector.onTouchEvent(event)
        } catch (_: Exception) {
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                mTouchDownX = event.x.toInt()
                mTouchDownY = event.y.toInt()
                appDrawer.gestureStarted()
                widgetsDrawer.gestureStarted()
                mIgnoreUpEvent = false
            }

            MotionEvent.ACTION_MOVE -> {
                // if the initial gesture was handled by some other view, fix the Down values
                val hasFingerMoved = if (mTouchDownX == -1 || mTouchDownY == -1) {
                    mTouchDownX = event.x.toInt()
                    mTouchDownY = event.y.toInt()
                    false
                } else {
                    hasFingerMoved(event)
                }

                if (mLongPressedIcon != null && mLongPressedCanDrag && (mOpenPopupMenu != null) && hasFingerMoved) {
                    mOpenPopupMenu?.dismiss()
                    mOpenPopupMenu = null
                    binding.homeScreenGrid.root.itemDraggingStarted(mLongPressedIcon!!)
                    hideFragment(binding.allAppsFragment)
                }

                if (mLongPressedIcon != null && mLongPressedCanDrag && hasFingerMoved) {
                    binding.homeScreenGrid.root.draggedItemMoved(event.x.toInt(), event.y.toInt())
                }

                if (hasFingerMoved && !mIgnoreMoveEvents) {
                    val diffY = mTouchDownY - event.y
                    val diffX = mTouchDownX - event.x

                    if (abs(diffY) > abs(diffX) && !mIgnoreYMoveEvents) {
                        mIgnoreXMoveEvents = true
                        if (isWidgetsFragmentExpanded()) {
                            widgetsDrawer.dragBy(-diffY)
                        } else if (mLongPressedIcon == null) {
                            appDrawer.dragBy(-diffY)
                        }
                    } else if (abs(diffX) > abs(diffY) && !mIgnoreXMoveEvents) {
                        mIgnoreYMoveEvents = true
                        binding.homeScreenGrid.root.setSwipeMovement(diffX)
                    }
                }

                mLastTouchCoords = Pair(event.x, event.y)
            }

            MotionEvent.ACTION_CANCEL,
            MotionEvent.ACTION_UP -> {
                mTouchDownX = -1
                mTouchDownY = -1
                mIgnoreMoveEvents = false
                mLongPressedIcon = null
                mLastTouchCoords = Pair(-1f, -1f)
                resetFragmentTouches()
                binding.homeScreenGrid.root.itemDraggingStopped()

                if (!mIgnoreUpEvent && !mIgnoreXMoveEvents) {
                    binding.homeScreenGrid.root.finalizeSwipe()
                }

                // a drawer under the finger always comes to rest, whichever way the gesture
                // ended; a fling has opened or closed it already
                settleDrawer(binding.allAppsFragment, appDrawer)
                settleDrawer(binding.widgetsFragment, widgetsDrawer)

                mIgnoreXMoveEvents = false
                mIgnoreYMoveEvents = false
            }
        }

        return true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(APP_DRAWER_STATE, isAllAppsFragmentExpanded())
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        if (savedInstanceState.getBoolean(APP_DRAWER_STATE)) {
            showFragment(binding.allAppsFragment, 0L)
        }
    }

    private fun handleIntentAction(intent: Intent) {
        if (intent.action == LauncherApps.ACTION_CONFIRM_PIN_SHORTCUT) {
            val launcherApps =
                applicationContext.getSystemService(LAUNCHER_APPS_SERVICE) as LauncherApps
            val item = launcherApps.getPinItemRequest(intent)
            val shortcutInfo = item?.shortcutInfo ?: return

            ensureBackgroundThread {
                val shortcutId = shortcutInfo.id
                val label = shortcutInfo.getLabel()
                val icon = launcherApps.getShortcutBadgedIconDrawable(
                    shortcutInfo,
                    resources.displayMetrics.densityDpi
                )
                val landscape = isLandscape
                val target = findFirstEmptyCell(landscape)
                val page = target.page
                val gridItem = HomeScreenGridItem(
                    id = null,
                    left = target.column,
                    top = target.row,
                    right = target.column,
                    bottom = target.row,
                    page = page,
                    packageName = shortcutInfo.`package`,
                    activityName = "",
                    title = label,
                    type = ITEM_TYPE_SHORTCUT,
                    className = "",
                    widgetId = -1,
                    shortcutId = shortcutId,
                    icon = icon.toBitmap(),
                    docked = false,
                    parentId = null,
                    drawable = icon,
                    // a shortcut of a work app is started in the work profile
                    userSerial = Profiles.serialOf(this, shortcutInfo.userHandle)
                ).apply { placeOnlyIn(landscape) }

                runOnUiThread {
                    binding.homeScreenGrid.root.skipToPage(page)
                }
                // delay showing the shortcut to let the user see adding it in realtime
                Thread.sleep(2000)

                try {
                    item.accept()
                    binding.homeScreenGrid.root.storeAndShowGridItem(gridItem)
                } catch (_: IllegalStateException) {
                }
            }
        }
    }

    /** Where a shortcut pinned by another app goes: the first empty cell, else a new page. */
    private fun findFirstEmptyCell(landscape: Boolean): PageCell {
        val grid = config.homeGrid(landscape)
        val shown = HomeLayout.arrange(homeScreenGridItemsDB.getAllItems(), landscape, grid.columns, grid.rows)
        val items = shown.map { (id, cells) ->
            Footprint(
                id = id,
                cells = CellRect(cells.left, cells.top, cells.right, cells.bottom),
                kind = Footprint.Kind.ICON,
                docked = cells.docked,
                page = cells.page
            )
        }
        return DropPlanner.firstEmptyCell(items, grid.columns, grid.rows)
    }

    // some devices ACTION_MOVE keeps triggering for the whole long press duration, but we are interested in real moves only, when coords change
    private fun hasFingerMoved(event: MotionEvent): Boolean {
        return mTouchDownX != -1 && mTouchDownY != -1 &&
                (abs(mTouchDownX - event.x) > mMoveGestureThreshold || abs(mTouchDownY - event.y) > mMoveGestureThreshold)
    }

    private fun refreshLaunchers() {
        val launchers = getAllAppLaunchers()
        binding.allAppsFragment.root.gotLaunchers(launchers)
        binding.widgetsFragment.root.getAppWidgets()

        applyAppSync(
            AppSync.fullRefresh(
                previous = IconCache.launchers,
                loaded = launchers,
                homePackages = homeScreenGridItemsDB.getAllItems().map { PackageUser(it.packageName, it.userSerial) },
                isInstalled = { isAppInstalled(it) }
            )
        )

        if (!config.wasHomeScreenInit) {
            ensureBackgroundThread {
                getDefaultAppPackages(launchers)
                config.wasHomeScreenInit = true
                binding.homeScreenGrid.root.fetchGridItems()
            }
        } else {
            binding.homeScreenGrid.root.fetchGridItems()
        }
    }

    override fun onPackagesChanged(apps: Set<PackageUser>) {
        ensureBackgroundThread {
            synchronized(appListLock) {
                applyAppSync(
                    AppSync.packagesChanged(
                        current = IconCache.launchers,
                        changed = apps,
                        reloaded = loadAppLaunchers(apps)
                    )
                )
                onAppListChanged()
            }
        }
    }

    override fun onPackageRemoved(app: PackageUser) {
        ensureBackgroundThread {
            synchronized(appListLock) {
                val changes = AppSync.packageRemoved(
                    current = IconCache.launchers,
                    app = app,
                    isInstalled = isAppInstalled(app)
                )
                if (changes == null) {
                    // e.g. removed for another reason than an uninstall: keep the home screen items
                    onPackagesChanged(setOf(app))
                } else {
                    applyAppSync(changes)
                    onAppListChanged()
                }
            }
        }
    }

    // a work profile came or went, or was paused or turned on: rebuild every app list
    override fun onProfilesChanged() {
        ensureBackgroundThread {
            synchronized(appListLock) {
                refreshLaunchers()
            }
        }
    }

    /** Writes a sync step of [AppSync] to the database and the cached app list. */
    private fun applyAppSync(changes: AppSync.Changes) {
        changes.removedFromDrawer.forEach { launchersDB.deleteApp(it.packageName, it.userSerial) }
        changes.homeItemsToDelete.forEach { homeRepository.write { deleteByPackageName(it.packageName, it.userSerial) } }
        IconCache.launchers = changes.launchers
    }

    private fun onAppListChanged() {
        binding.allAppsFragment.root.gotLaunchers(IconCache.launchers)
        binding.widgetsFragment.root.getAppWidgets()
        binding.homeScreenGrid.root.fetchGridItems()
        runOnUiThread { applyIconPackChange() }
    }

    /** Shows the icons again if the icon pack was changed, updated or uninstalled. */
    private fun applyIconPackChange() {
        if (!IconPacks.iconsChanged) return
        IconPacks.iconsChanged = false
        binding.allAppsFragment.root.iconsChanged()
        binding.homeScreenGrid.root.fetchGridItems()
    }

    fun isAllAppsFragmentExpanded() = appDrawer.isExpanded

    private fun isWidgetsFragmentExpanded() = widgetsDrawer.isExpanded

    private fun drawerOf(fragment: ViewBinding) =
        if (fragment is WidgetsFragmentBinding) widgetsDrawer else appDrawer

    private fun settleDrawer(fragment: ViewBinding, drawer: DrawerController) {
        when (drawer.settleTarget()) {
            DrawerState.Open -> showFragment(fragment)
            DrawerState.Closed -> hideFragment(fragment)
            else -> {}
        }
    }

    fun startHandlingTouches(touchDownY: Int) {
        mLongPressedIcon = null
        mTouchDownY = touchDownY
        appDrawer.gestureStarted()
        widgetsDrawer.gestureStarted()
        mIgnoreUpEvent = false
    }

    private fun showFragment(fragment: ViewBinding, animationDuration: Long = ANIMATION_DURATION) {
        drawerOf(fragment).open(animationDuration)

        setDrawerNavigationBarColor(resources.getColor(R.color.semitransparent_navigation))
        binding.homeScreenGrid.root.fragmentExpanded()
        binding.homeScreenGrid.root.hideResizeLines()

        @SuppressLint("AccessibilityFocus")
        fragment.root.performAccessibilityAction(
            AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS,
            null
        )

        if (
            fragment is AllAppsFragmentBinding
            && config.showSearchBar
            && config.autoShowKeyboardInAppDrawer
        ) {
            fragment.root.post {
                showKeyboard(fragment.searchBar.binding.topToolbarSearch)
            }
        }

        Handler(Looper.getMainLooper()).postDelayed({
            updateStatusBarIcons(getProperBackgroundColor())
        }, animationDuration)
    }

    private fun hideFragment(fragment: ViewBinding, animationDuration: Long = ANIMATION_DURATION) {
        val drawer = drawerOf(fragment)
        drawer.close(animationDuration)

        setDrawerNavigationBarColor(Color.TRANSPARENT)
        binding.homeScreenGrid.root.fragmentCollapsed()
        updateStatusBarIcons()
        if (fragment is WidgetsFragmentBinding) {
            clearWidgetsSearch()
        }
        Handler(Looper.getMainLooper()).postDelayed({
            // unless it was opened again meanwhile
            if (drawer.isExpanded) {
                return@postDelayed
            }
            if (fragment is AllAppsFragmentBinding) {
                fragment.allAppsGrid.scrollToPosition(0)
                fragment.root.touchDownY = -1
            } else if (fragment is WidgetsFragmentBinding) {
                fragment.widgetsList.scrollToPosition(0)
                fragment.root.touchDownY = -1
            }
        }, animationDuration)
    }

    fun homeScreenLongPressed(eventX: Float, eventY: Float) {
        if (isAllAppsFragmentExpanded() || isWidgetsFragmentExpanded()) {
            return
        }

        val (x, y) = binding.homeScreenGrid.root.intoViewSpaceCoords(eventX, eventY)
        mIgnoreMoveEvents = true
        val clickedGridItem = binding.homeScreenGrid.root.isClickingGridItem(x.toInt(), y.toInt())
        if (clickedGridItem != null) {
            performItemLongClick(x, clickedGridItem)
            return
        }

        binding.mainHolder.performHapticFeedback()
        showMainLongPressMenu(x, y)
    }

    fun homeScreenClicked(eventX: Float, eventY: Float) {
        binding.homeScreenGrid.root.hideResizeLines()
        val (x, y) = binding.homeScreenGrid.root.intoViewSpaceCoords(eventX, eventY)
        val clickedGridItem = binding.homeScreenGrid.root.isClickingGridItem(x.toInt(), y.toInt())
        if (clickedGridItem != null) {
            performItemClick(clickedGridItem)
        }
        if (clickedGridItem?.type != ITEM_TYPE_FOLDER) {
            binding.homeScreenGrid.root.closeFolder(redraw = true)
        }
    }

    fun homeScreenDoubleTapped(eventX: Float, eventY: Float) {
        val (x, y) = binding.homeScreenGrid.root.intoViewSpaceCoords(eventX, eventY)
        val clickedGridItem = binding.homeScreenGrid.root.isClickingGridItem(x.toInt(), y.toInt())
        if (clickedGridItem != null) {
            return
        }

        val devicePolicyManager =
            getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val isLockDeviceAdminActive = devicePolicyManager.isAdminActive(
            ComponentName(this, LockDeviceAdminReceiver::class.java)
        )
        if (isLockDeviceAdminActive) {
            devicePolicyManager.lockNow()
        }
    }

    fun closeAppDrawer(delayed: Boolean = false) {
        if (isAllAppsFragmentExpanded()) {
            val close = {
                appDrawer.close(duration = 0L)
                binding.allAppsFragment.allAppsGrid.scrollToPosition(0)
                binding.allAppsFragment.root.touchDownY = -1
                binding.homeScreenGrid.root.fragmentCollapsed()
                updateStatusBarIcons()
            }
            if (delayed) {
                Handler(Looper.getMainLooper()).postDelayed(close, APP_DRAWER_CLOSE_DELAY)
            } else {
                close()
            }
        }
    }

    fun closeWidgetsFragment(delayed: Boolean = false) {
        if (isWidgetsFragmentExpanded()) {
            val close = {
                widgetsDrawer.close(duration = 0L)
                binding.widgetsFragment.widgetsList.scrollToPosition(0)
                clearWidgetsSearch()
                binding.widgetsFragment.root.touchDownY = -1
                binding.homeScreenGrid.root.fragmentCollapsed()
                updateStatusBarIcons()
            }
            if (delayed) {
                Handler(Looper.getMainLooper()).postDelayed(close, APP_DRAWER_CLOSE_DELAY)
            } else {
                close()
            }
        }
    }

    fun clearWidgetsSearch() {
        binding.widgetsFragment.searchBar.closeSearch()
    }

    private fun performItemClick(clickedGridItem: HomeScreenGridItem) {
        when (clickedGridItem.type) {
            ITEM_TYPE_ICON -> {
                if (isAppAvailable(clickedGridItem.packageName, clickedGridItem.userSerial)) {
                    launchApp(clickedGridItem.packageName, clickedGridItem.activityName, clickedGridItem.userSerial)
                } else {
                    toast(R.string.app_not_available)
                }
            }
            ITEM_TYPE_FOLDER -> openFolder(clickedGridItem)
            ITEM_TYPE_SHORTCUT -> {
                val id = clickedGridItem.shortcutId
                val packageName = clickedGridItem.packageName
                val userHandle = Profiles.userOf(this, clickedGridItem.userSerial) ?: return
                val shortcutBounds = binding.homeScreenGrid.root.getClickableRect(clickedGridItem)
                val launcherApps =
                    applicationContext.getSystemService(LAUNCHER_APPS_SERVICE) as LauncherApps
                launcherApps.startShortcut(packageName, id, shortcutBounds, null, userHandle)
            }
        }
    }

    private fun openFolder(folder: HomeScreenGridItem) {
        binding.homeScreenGrid.root.openFolder(folder)
    }

    private fun performItemLongClick(x: Float, clickedGridItem: HomeScreenGridItem) {
        if (clickedGridItem.type == ITEM_TYPE_ICON || clickedGridItem.type == ITEM_TYPE_SHORTCUT || clickedGridItem.type == ITEM_TYPE_FOLDER) {
            binding.mainHolder.performHapticFeedback()
        }

        val anchorY = binding.homeScreenGrid.root.sideMargins.top +
                (clickedGridItem.top * binding.homeScreenGrid.root.cellHeight.toFloat())
        showHomeIconMenu(x, anchorY, clickedGridItem, false)
    }

    fun showHomeIconMenu(
        x: Float,
        y: Float,
        gridItem: HomeScreenGridItem,
        isOnAllAppsFragment: Boolean,
    ) {
        binding.homeScreenGrid.root.hideResizeLines()
        mLongPressedIcon = gridItem
        mLongPressedCanDrag = !(isOnAllAppsFragment && Profiles.isPrivateSpace(this, gridItem.userSerial))
        val anchorY = if (isOnAllAppsFragment || gridItem.type == ITEM_TYPE_WIDGET) {
            val iconSize = portraitDrawerColumnWidth
            y - iconSize / 2f
        } else {
            val clickableRect = binding.homeScreenGrid.root.getClickableRect(gridItem)
            clickableRect.top.toFloat() - binding.homeScreenGrid.root.getCurrentIconSize() / 2f
        }

        binding.homeScreenPopupMenuAnchor.x = x
        binding.homeScreenPopupMenuAnchor.y = anchorY

        if (mOpenPopupMenu == null) {
            mOpenPopupMenu = handleGridItemPopupMenu(
                anchorView = binding.homeScreenPopupMenuAnchor,
                gridItem = gridItem,
                isOnAllAppsFragment = isOnAllAppsFragment,
                listener = menuListener
            )
        }
    }

    fun widgetLongPressedOnList(gridItem: HomeScreenGridItem) {
        mLongPressedIcon = gridItem
        hideFragment(binding.widgetsFragment)
        binding.homeScreenGrid.root.itemDraggingStarted(mLongPressedIcon!!)
    }

    private fun showMainLongPressMenu(x: Float, y: Float) {
        binding.homeScreenGrid.root.hideResizeLines()
        binding.homeScreenPopupMenuAnchor.x = x
        binding.homeScreenPopupMenuAnchor.y =
            y - resources.getDimension(R.dimen.long_press_anchor_button_offset_y) * 2
        val contextTheme = ContextThemeWrapper(this, getPopupMenuTheme())
        PopupMenu(
            contextTheme,
            binding.homeScreenPopupMenuAnchor,
            Gravity.TOP or Gravity.END
        ).apply {
            inflate(R.menu.menu_home_screen)
            menu.findItem(R.id.set_as_default).isVisible = !isDefaultLauncher()
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    R.id.widgets -> showWidgetsFragment()
                    R.id.wallpapers -> launchWallpapersIntent()
                    R.id.launcher_settings -> launchSettings()
                    R.id.set_as_default -> launchSetAsDefaultIntent()
                }
                true
            }
            show()
        }
    }

    private fun resetFragmentTouches() {
        binding.widgetsFragment.root.apply {
            touchDownY = -1
            ignoreTouches = false
        }

        binding.allAppsFragment.root.apply {
            touchDownY = -1
            ignoreTouches = false
        }
    }

    private fun showWidgetsFragment() {
        showFragment(binding.widgetsFragment)
    }

    private fun hideIcon(item: HomeScreenGridItem) {
        ensureBackgroundThread {
            val hiddenIcon = HiddenIcon(null, item.packageName, item.activityName, item.title, null, item.userSerial)
            hiddenIconsDB.insert(hiddenIcon)
            synchronized(appListLock) {
                IconCache.launchers = IconCache.launchers.filterNot {
                    it.getLauncherIdentifier() == item.getItemIdentifier()
                }
            }

            runOnUiThread {
                binding.allAppsFragment.root.onIconHidden(item)
            }
        }
    }

    private fun renameItem(homeScreenGridItem: HomeScreenGridItem) {
        RenameItemDialog(this, homeScreenGridItem) {
            binding.homeScreenGrid.root.fetchGridItems()
        }
    }

    private fun launchWallpapersIntent() {
        try {
            Intent(Intent.ACTION_SET_WALLPAPER).apply {
                startActivity(this)
            }
        } catch (_: ActivityNotFoundException) {
            toast(org.fossify.commons.R.string.no_app_found)
        } catch (e: Exception) {
            showErrorToast(e)
        }
    }

    private fun launchSettings() {
        startActivity(
            Intent(this@MainActivity, SettingsActivity::class.java)
        )
    }

    private fun launchSetAsDefaultIntent() {
        val intents = listOf(
            Intent(Settings.ACTION_HOME_SETTINGS),
            Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
            Intent(Settings.ACTION_SETTINGS)
        )
        val intent = intents.firstOrNull { it.resolveActivity(packageManager) != null }
        if (intent != null) {
            startActivity(intent)
        }
    }

    private fun requestHomeRole() {
        if (isQPlus()) {
            startActivityForResult(
                roleManager.createRequestRoleIntent(RoleManager.ROLE_HOME),
                REQUEST_SET_DEFAULT
            )
        }
    }

    val menuListener: ItemMenuListener = object : ItemMenuListener {
        override fun onAnyClick() {
            resetFragmentTouches()
        }

        override fun hide(gridItem: HomeScreenGridItem) {
            hideIcon(gridItem)
        }

        override fun rename(gridItem: HomeScreenGridItem) {
            renameItem(gridItem)
        }

        override fun changeIcon(gridItem: HomeScreenGridItem) {
            ChangeIconDialog(this@MainActivity, gridItem) {
                AppIconCache.evict(PackageUser(gridItem.packageName, gridItem.userSerial))
                IconPacks.iconsChanged = true
                applyIconPackChange()
            }
        }

        override fun resize(gridItem: HomeScreenGridItem) {
            binding.homeScreenGrid.root.widgetLongPressed(gridItem)
        }

        override fun appInfo(gridItem: HomeScreenGridItem) {
            launchAppInfo(gridItem.packageName, gridItem.activityName, gridItem.userSerial)
        }

        override fun remove(gridItem: HomeScreenGridItem) {
            binding.homeScreenGrid.root.removeAppIcon(gridItem)
        }

        override fun uninstall(gridItem: HomeScreenGridItem) {
            uninstallApp(gridItem.packageName, gridItem.userSerial)
        }

        override fun onDismiss() {
            mOpenPopupMenu = null
            resetFragmentTouches()
        }

        override fun beforeShow(menu: Menu) {
            var visibleMenuItems = 0
            for (item in menu.iterator()) {
                if (item.isVisible) {
                    visibleMenuItems++
                }
            }
            val yOffset =
                resources.getDimension(R.dimen.long_press_anchor_button_offset_y) * (visibleMenuItems - 1)
            binding.homeScreenPopupMenuAnchor.y -= yOffset
        }
    }

    private class MyGestureListener(
        private val flingListener: FlingListener,
    ) : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapUp(event: MotionEvent): Boolean {
            (flingListener as MainActivity).homeScreenClicked(event.x, event.y)
            return super.onSingleTapUp(event)
        }

        override fun onDoubleTap(event: MotionEvent): Boolean {
            (flingListener as MainActivity).homeScreenDoubleTapped(event.x, event.y)
            return super.onDoubleTap(event)
        }

        override fun onFling(
            event1: MotionEvent?,
            event2: MotionEvent,
            velocityX: Float,
            velocityY: Float,
        ): Boolean {
            // ignore fling events just after releasing an icon from dragging
            if (System.currentTimeMillis() - mLastUpEvent < 500L) {
                return true
            }

            if (abs(velocityY) > abs(velocityX)) {
                if (velocityY > 0) {
                    flingListener.onFlingDown()
                } else {
                    flingListener.onFlingUp()
                }
            } else if (abs(velocityX) > abs(velocityY)) {
                if (velocityX > 0) {
                    flingListener.onFlingRight()
                } else {
                    flingListener.onFlingLeft()
                }
            }

            return true
        }

        override fun onLongPress(event: MotionEvent) {
            (flingListener as MainActivity).homeScreenLongPressed(event.x, event.y)
        }
    }

    override fun onFlingUp() {
        if (mIgnoreYMoveEvents) {
            return
        }

        if (!isWidgetsFragmentExpanded()) {
            mIgnoreUpEvent = true
            showFragment(binding.allAppsFragment)
        }
    }

    @SuppressLint("WrongConstant")
    override fun onFlingDown() {
        if (mIgnoreYMoveEvents) {
            return
        }

        mIgnoreUpEvent = true
        if (isAllAppsFragmentExpanded()) {
            hideFragment(binding.allAppsFragment)
        } else if (isWidgetsFragmentExpanded()) {
            hideFragment(binding.widgetsFragment)
        } else {
            try {
                Class.forName("android.app.StatusBarManager")
                    .getMethod("expandNotificationsPanel")
                    .invoke(getSystemService("statusbar"))
            } catch (_: Exception) {
            }
        }
    }

    override fun onFlingRight() {
        if (mIgnoreXMoveEvents) {
            return
        }

        mIgnoreUpEvent = true
        binding.homeScreenGrid.root.prevPage(redraw = true)
    }

    override fun onFlingLeft() {
        if (mIgnoreXMoveEvents) {
            return
        }

        mIgnoreUpEvent = true
        binding.homeScreenGrid.root.nextPage(redraw = true)
    }

    fun getAllAppLaunchers(): ArrayList<AppLauncher> = loadAppLaunchers(apps = null)

    /**
     * Loads the launcher activities of [apps], or of all apps when it is null, and stores them.
     * The apps of every profile the launcher shows are loaded, e.g. of a work profile.
     */
    private fun loadAppLaunchers(apps: Set<PackageUser>?): ArrayList<AppLauncher> {
        val hiddenIcons = hiddenIconsDB.getHiddenIcons().map {
            it.getIconIdentifier()
        }.toSet()

        val allApps = ArrayList<AppLauncher>()
        val launcherApps = getSystemService(LauncherApps::class.java)
        val ownPackage = applicationContext.packageName
        for (user in Profiles.all(this)) {
            val userSerial = Profiles.serialOf(this, user)
            val activities = try {
                if (apps == null) {
                    launcherApps.getActivityList(null, user)
                } else {
                    apps.filter { it.userSerial == userSerial }
                        .flatMap { launcherApps.getActivityList(it.packageName, user) }
                }
            } catch (_: Exception) {
                // e.g. a profile that is being removed
                emptyList()
            }

            for (info in activities) {
                val packageName = info.componentName.packageName
                if (packageName == ownPackage) {
                    continue
                }

                if ("$packageName/${info.componentName.className}${userSuffix(userSerial)}" in hiddenIcons) {
                    continue
                }

                allApps.add(appLauncherOf(info, userSerial) ?: continue)
            }
        }

        launchersDB.insertAll(allApps)
        return allApps
    }

    private fun appLauncherOf(info: LauncherActivityInfo, userSerial: Long): AppLauncher? {
        // the icon itself is loaded later by AppIconCache, at the size it is drawn; a small
        // copy is enough for the placeholder color shown until then
        val drawable = info.getIcon(0) ?: return null
        val placeholderColor = calculateAverageColor(
            drawable.toBitmap(PLACEHOLDER_SAMPLE_SIZE, PLACEHOLDER_SAMPLE_SIZE, Bitmap.Config.ARGB_8888)
        )
        return AppLauncher(
            id = null,
            title = info.label.toString(),
            packageName = info.componentName.packageName,
            activityName = info.componentName.className,
            order = 0,
            thumbnailColor = placeholderColor,
            userSerial = userSerial
        )
    }

    /**
     * The private space as the drawer shows it, read again each time: its apps are never
     * stored, and while it is locked there are none.
     */
    private fun loadPrivateSpace(): PrivateSpace? {
        val user = Profiles.privateSpace(this) ?: return null
        if (!Profiles.isAvailable(this, user)) {
            return PrivateSpace(locked = true, apps = emptyList())
        }

        val userSerial = Profiles.serialOf(this, user)
        val activities = try {
            getSystemService(LauncherApps::class.java).getActivityList(null, user)
        } catch (_: Exception) {
            emptyList()
        }
        val apps = activities
            .filter { it.componentName.packageName != applicationContext.packageName }
            .mapNotNull { appLauncherOf(it, userSerial) }
        return PrivateSpace(locked = false, apps = apps)
    }

    /** Locks the private space, or asks to unlock it; the drawer follows by [onPrivateSpaceChanged]. */
    fun setPrivateSpaceLocked(locked: Boolean) {
        val user = Profiles.privateSpace(this) ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        ensureBackgroundThread {
            try {
                Profiles.setPrivateSpaceLocked(this, user, locked)
            } catch (e: Exception) {
                showErrorToast(e)
            }
        }
    }

    fun openPrivateSpaceSettings() {
        if (!Profiles.canOpenPrivateSpaceSettings) return
        try {
            val settings = getSystemService(LauncherApps::class.java).privateSpaceSettingsIntent ?: return
            startIntentSender(settings, null, 0, 0, 0)
        } catch (e: Exception) {
            showErrorToast(e)
        }
    }

    override fun onPrivateSpaceChanged() {
        ensureBackgroundThread {
            binding.allAppsFragment.root.gotPrivateSpace(loadPrivateSpace())
        }
    }

    private fun getDefaultAppPackages(appLaunchers: ArrayList<AppLauncher>) {
        val homeScreenGridItems = ArrayList<HomeScreenGridItem>()
        try {
            val defaultDialerPackage =
                (getSystemService(TELECOM_SERVICE) as TelecomManager).defaultDialerPackage
            appLaunchers.firstOrNull { it.packageName == defaultDialerPackage && it.userSerial == OWN_USER }?.apply {
                val dialerIcon =
                    HomeScreenGridItem(
                        id = null,
                        left = 0,
                        top = config.homeRowCount - 1,
                        right = 0,
                        bottom = config.homeRowCount - 1,
                        page = 0,
                        packageName = defaultDialerPackage,
                        activityName = "",
                        title = title,
                        type = ITEM_TYPE_ICON,
                        className = "",
                        widgetId = -1,
                        shortcutId = "",
                        icon = null,
                        docked = true,
                        parentId = null
                    )
                homeScreenGridItems.add(dialerIcon)
            }
        } catch (_: Exception) {
        }

        try {
            val defaultSMSMessengerPackage = Telephony.Sms.getDefaultSmsPackage(this)
            appLaunchers.firstOrNull { it.packageName == defaultSMSMessengerPackage && it.userSerial == OWN_USER }?.apply {
                val messengerIcon =
                    HomeScreenGridItem(
                        id = null,
                        left = 1,
                        top = config.homeRowCount - 1,
                        right = 1,
                        bottom = config.homeRowCount - 1,
                        page = 0,
                        packageName = defaultSMSMessengerPackage,
                        activityName = "",
                        title = title,
                        type = ITEM_TYPE_ICON,
                        className = "",
                        widgetId = -1,
                        shortcutId = "",
                        icon = null,
                        docked = true,
                        parentId = null
                    )
                homeScreenGridItems.add(messengerIcon)
            }
        } catch (_: Exception) {
        }

        try {
            val browserIntent = Intent(Intent.ACTION_VIEW, "http://".toUri())
            val resolveInfo =
                packageManager.resolveActivity(browserIntent, PackageManager.MATCH_DEFAULT_ONLY)
            val defaultBrowserPackage = resolveInfo!!.activityInfo.packageName
            appLaunchers.firstOrNull { it.packageName == defaultBrowserPackage && it.userSerial == OWN_USER }?.apply {
                val browserIcon =
                    HomeScreenGridItem(
                        id = null,
                        left = 2,
                        top = config.homeRowCount - 1,
                        right = 2,
                        bottom = config.homeRowCount - 1,
                        page = 0,
                        packageName = defaultBrowserPackage,
                        activityName = "",
                        title = title,
                        type = ITEM_TYPE_ICON,
                        className = "",
                        widgetId = -1,
                        shortcutId = "",
                        icon = null,
                        docked = true,
                        parentId = null
                    )
                homeScreenGridItems.add(browserIcon)
            }
        } catch (_: Exception) {
        }

        try {
            val potentialStores = arrayListOf(
                "com.android.vending", "org.fdroid.fdroid", "com.aurora.store"
            )
            val storePackage = potentialStores.firstOrNull {
                isPackageInstalled(it) && appLaunchers.map { it.packageName }.contains(it)
            }
            if (storePackage != null) {
                appLaunchers.firstOrNull { it.packageName == storePackage && it.userSerial == OWN_USER }?.apply {
                    val storeIcon = HomeScreenGridItem(
                        id = null,
                        left = 3,
                        top = config.homeRowCount - 1,
                        right = 3,
                        bottom = config.homeRowCount - 1,
                        page = 0,
                        packageName = storePackage,
                        activityName = "",
                        title = title,
                        type = ITEM_TYPE_ICON,
                        className = "",
                        widgetId = -1,
                        shortcutId = "",
                        icon = null,
                        docked = true,
                        parentId = null
                    )
                    homeScreenGridItems.add(storeIcon)
                }
            }
        } catch (_: Exception) {
        }

        try {
            val cameraIntent = Intent("android.media.action.IMAGE_CAPTURE")
            val resolveInfo =
                packageManager.resolveActivity(cameraIntent, PackageManager.MATCH_DEFAULT_ONLY)
            val defaultCameraPackage = resolveInfo!!.activityInfo.packageName
            appLaunchers.firstOrNull { it.packageName == defaultCameraPackage && it.userSerial == OWN_USER }?.apply {
                val cameraIcon =
                    HomeScreenGridItem(
                        id = null,
                        left = 4,
                        top = config.homeRowCount - 1,
                        right = 4,
                        bottom = config.homeRowCount - 1,
                        page = 0,
                        packageName = defaultCameraPackage,
                        activityName = "",
                        title = title,
                        type = ITEM_TYPE_ICON,
                        className = "",
                        widgetId = -1,
                        shortcutId = "",
                        icon = null,
                        docked = true,
                        parentId = null
                    )
                homeScreenGridItems.add(cameraIcon)
            }
        } catch (_: Exception) {
        }

        homeRepository.write { insertAll(homeScreenGridItems) }
    }

    fun handleWidgetBinding(
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        appWidgetInfo: AppWidgetProviderInfo,
        callback: (canBind: Boolean) -> Unit,
    ) {
        mActionOnCanBindWidget = null
        mPendingWidgetId = appWidgetId
        // the provider's profile, e.g. a work profile
        val canCreateWidget =
            appWidgetManager.bindAppWidgetIdIfAllowed(appWidgetId, appWidgetInfo.profile, appWidgetInfo.provider, null)
        if (canCreateWidget) {
            callback(true)
        } else {
            mActionOnCanBindWidget = callback
            Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, appWidgetInfo.provider)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, appWidgetInfo.profile)
                startActivityForResult(this, REQUEST_ALLOW_BINDING_WIDGET)
            }
        }
    }

    /**
     * False for the result of a dialog that is not the one open now, e.g. one the system closed
     * after another was started. A result without a widget ID, as a cancel may be, is the open one's.
     */
    private fun isForPendingWidget(resultData: Intent?): Boolean {
        val widgetId = resultData?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1) ?: -1
        return widgetId == -1 || widgetId == mPendingWidgetId
    }

    fun handleWidgetConfigureScreen(
        appWidgetHost: AppWidgetHost,
        appWidgetId: Int,
        callback: (canBind: Boolean) -> Unit,
    ) {
        mActionOnWidgetConfiguredWidget = callback
        mPendingWidgetId = appWidgetId
        appWidgetHost.startAppWidgetConfigureActivityForResult(
            this,
            appWidgetId,
            0,
            REQUEST_CONFIGURE_WIDGET,
            null
        )
    }

    fun handleShorcutCreation(
        activityInfo: ActivityInfo,
        callback: (shortcutId: String, label: String, icon: Drawable) -> Unit,
    ) {
        mActionOnAddShortcut = callback
        val componentName = ComponentName(activityInfo.packageName, activityInfo.name)
        Intent(Intent.ACTION_CREATE_SHORTCUT).apply {
            component = componentName
            startActivityForResult(this, REQUEST_CREATE_SHORTCUT)
        }
    }

    /**
     * The tint behind the navigation bar while a drawer is open. From Android 15 on the app is
     * drawn edge to edge and the color is no longer shown, but setting it still makes the system
     * drop the light navigation bar appearance a moment later, so the buttons or gesture handle
     * turned white on the light drawer, e.g. on a tablet's taskbar.
     */
    private fun setDrawerNavigationBarColor(color: Int) {
        if (!isVanillaIceCreamPlus()) {
            window.navigationBarColor = color
        }
    }

    private fun updateStatusBarIcons(backgroundColor: Int? = null) {
        val isLightBackground = when {
            backgroundColor != null -> backgroundColor.getContrastColor() == DARK_GREY
            wallpaperSupportsDarkText != null -> wallpaperSupportsDarkText!!
            else -> {
                refreshWallpaperSupportsDarkText()
                wallpaperSupportsDarkText ?: false
            }
        }
        window.insetsController().apply {
            isAppearanceLightStatusBars = isLightBackground
            isAppearanceLightNavigationBars = isLightBackground
        }
    }

    // taken from https://gist.github.com/maxjvh/a6ab15cbba9c82a5065d
    private fun calculateAverageColor(bitmap: Bitmap): Int {
        var red = 0
        var green = 0
        var blue = 0
        val height = bitmap.height
        val width = bitmap.width
        var n = 0
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        var i = 0
        while (i < pixels.size) {
            val color = pixels[i]
            red += Color.red(color)
            green += Color.green(color)
            blue += Color.blue(color)
            n++
            i += 1
        }

        return Color.rgb(red / n, green / n, blue / n)
    }
}

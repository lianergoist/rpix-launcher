package dk.rpix.launcher.fragments

import android.annotation.SuppressLint
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.os.Process
import android.os.UserHandle
import android.util.AttributeSet
import android.view.MotionEvent
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.hideKeyboard
import org.fossify.commons.extensions.normalizeString
import org.fossify.commons.extensions.showErrorToast
import org.fossify.commons.extensions.toast
import org.fossify.commons.helpers.ensureBackgroundThread
import dk.rpix.launcher.R
import dk.rpix.launcher.activities.MainActivity
import dk.rpix.launcher.adapters.WidgetsAdapter
import dk.rpix.launcher.databinding.WidgetsFragmentBinding
import dk.rpix.launcher.extensions.clipAboveBottomBarWithButtons
import dk.rpix.launcher.extensions.config
import dk.rpix.launcher.extensions.homeGrid
import dk.rpix.launcher.extensions.getInitialCellSize
import dk.rpix.launcher.extensions.setupDrawerBackground
import dk.rpix.launcher.helpers.ITEM_TYPE_SHORTCUT
import dk.rpix.launcher.helpers.ITEM_TYPE_WIDGET
import dk.rpix.launcher.helpers.PackageUser
import dk.rpix.launcher.helpers.Profiles
import dk.rpix.launcher.helpers.WidgetProviders
import dk.rpix.launcher.interfaces.WidgetsFragmentListener
import dk.rpix.launcher.models.AppWidget
import dk.rpix.launcher.models.HomeScreenGridItem
import dk.rpix.launcher.models.WidgetsListItem
import dk.rpix.launcher.models.WidgetsListItemsHolder
import dk.rpix.launcher.models.WidgetsListSection

class WidgetsFragment(context: Context, attributeSet: AttributeSet) :
    MyFragment<WidgetsFragmentBinding>(context, attributeSet), WidgetsFragmentListener {
    private var lastTouchCoords = Pair(0f, 0f)
    var touchDownY = -1
    var ignoreTouches = false
    private var widgets = emptyList<AppWidget>()

    @SuppressLint("ClickableViewAccessibility")
    override fun setupFragment(activity: MainActivity) {
        this.activity = activity
        this.binding = WidgetsFragmentBinding.bind(this)
        getAppWidgets()

        binding.widgetsList.clipAboveBottomBarWithButtons()

        binding.widgetsList.setOnTouchListener { v, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN && binding.searchBar.hasFocus()) {
                binding.searchBar.binding.topToolbarSearch.clearFocus()
                activity?.hideKeyboard()
            }

            return@setOnTouchListener false
        }

        binding.searchBar.setupMenu()
        binding.searchBar.onSearchTextChangedListener = {
            splitWidgetsByApps()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        setupDrawerBackground()
    }

    fun onConfigurationChanged() {
        binding.widgetsList.scrollToPosition(0)
        setupViews()

        if (widgets.isNotEmpty()) {
            splitWidgetsByApps()
        } else {
            getAppWidgets()
        }
    }

    override fun onInterceptTouchEvent(event: MotionEvent?): Boolean {
        if (event == null) {
            return super.onInterceptTouchEvent(event)
        }

        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            touchDownY = event.y.toInt()
            lastTouchCoords = Pair(event.x, event.y)
            return false
        }

        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            touchDownY = -1
            return false
        }

        if (ignoreTouches) {
            // some devices ACTION_MOVE keeps triggering for the whole long press duration, but we are interested in real moves only, when coords change
            if (lastTouchCoords.first != event.x || lastTouchCoords.second != event.y) {
                touchDownY = -1
                return true
            }
        }

        lastTouchCoords = Pair(event.x, event.y)
        var shouldIntercept = false

        // pull the whole fragment down if it is scrolled way to the top and the users pulls it even further
        if (touchDownY != -1) {
            shouldIntercept =
                touchDownY - event.y.toInt() < 0 && binding.widgetsList.computeVerticalScrollOffset() == 0
            if (shouldIntercept) {
                if (binding.searchBar.hasFocus()) {
                    activity?.hideKeyboard()
                }
                activity?.startHandlingTouches(touchDownY)
                touchDownY = -1
            }
        }

        return shouldIntercept
    }

    @SuppressLint("WrongConstant")
    fun getAppWidgets() {
        ensureBackgroundThread {
            // get the casual widgets
            var appWidgets = ArrayList<AppWidget>()
            val manager = AppWidgetManager.getInstance(context)
            val packageManager = context.packageManager
            // of every profile, e.g. a work profile too
            val infoList = WidgetProviders.all(context)
            for (info in infoList) {
                val appPackageName = info.provider.packageName
                val userSerial = Profiles.serialOf(context, info.profile)
                val appMetadata = getAppMetadataFromPackage(appPackageName, info.profile) ?: continue
                val appTitle = appMetadata.appTitle
                val appIcon = appMetadata.appIcon
                val widgetTitle = info.loadLabel(packageManager)
                val widgetPreviewImage =
                    info.loadPreviewImage(context, resources.displayMetrics.densityDpi) ?: appIcon
                val cellSize = context.getInitialCellSize(info, info.minWidth, info.minHeight)
                val widthCells = cellSize.width
                val heightCells = cellSize.height
                val className = info.provider.className
                val widget =
                    AppWidget(
                        appPackageName = appPackageName,
                        appTitle = appTitle,
                        appIcon = appIcon,
                        widgetTitle = widgetTitle,
                        widgetPreviewImage = widgetPreviewImage,
                        widthCells = widthCells,
                        heightCells = heightCells,
                        isShortcut = false,
                        className = className,
                        providerInfo = info,
                        activityInfo = null,
                        userSerial = userSerial
                    )
                appWidgets.add(widget)
            }

            // show also the widgets that are technically shortcuts
            val intent = Intent(Intent.ACTION_CREATE_SHORTCUT, null)
            val list =
                packageManager.queryIntentActivities(intent, PackageManager.PERMISSION_GRANTED)
            for (info in list) {
                val componentInfo = info.activityInfo.applicationInfo
                val appTitle = componentInfo.loadLabel(packageManager).toString()
                val appPackageName = componentInfo.packageName
                val appMetadata = getAppMetadataFromPackage(appPackageName, Process.myUserHandle()) ?: continue
                val appIcon = appMetadata.appIcon
                val widgetTitle = info.loadLabel(packageManager).toString()
                val widgetPreviewImage = packageManager.getDrawable(
                    componentInfo.packageName,
                    info.iconResource,
                    componentInfo
                )
                val widget = AppWidget(
                    appPackageName = appPackageName,
                    appTitle = appTitle,
                    appIcon = appIcon,
                    widgetTitle = widgetTitle,
                    widgetPreviewImage = widgetPreviewImage,
                    widthCells = 0,
                    heightCells = 0,
                    isShortcut = true,
                    className = "",
                    providerInfo = null,
                    activityInfo = info.activityInfo
                )
                appWidgets.add(widget)
            }

            appWidgets = appWidgets.sortedWith(
                compareBy({ it.appTitle },
                    { it.appPackageName },
                    { it.userSerial },
                    { it.widgetTitle })
            ).toMutableList() as ArrayList<AppWidget>
            widgets = appWidgets
            activity?.runOnUiThread {
                splitWidgetsByApps()
            }
        }
    }

    private fun splitWidgetsByApps() {
        val searchQuery = binding.searchBar.getCurrentQuery()
        val filteredWidgets = if (searchQuery.isNotEmpty()) {
            widgets.filter { widget ->
                widget.appTitle.normalizeString().contains(searchQuery.normalizeString(), ignoreCase = true) ||
                        widget.widgetTitle.toString().normalizeString()
                            .contains(searchQuery.normalizeString(), ignoreCase = true)
            }
        } else {
            widgets
        }

        // the same app in a work profile has a section of its own
        var currentApp: PackageUser? = null
        val widgetListItems = ArrayList<WidgetsListItem>()
        var currentAppWidgets = ArrayList<AppWidget>()
        filteredWidgets.forEach { appWidget ->
            val app = PackageUser(appWidget.appPackageName, appWidget.userSerial)
            if (app != currentApp) {
                if (widgetListItems.isNotEmpty()) {
                    widgetListItems.add(WidgetsListItemsHolder(currentAppWidgets))
                    currentAppWidgets = ArrayList()
                }

                widgetListItems.add(WidgetsListSection(appWidget.appTitle, appWidget.appIcon))
            }

            currentAppWidgets.add(appWidget)
            currentApp = app
        }

        if (widgetListItems.isNotEmpty()) {
            widgetListItems.add(WidgetsListItemsHolder(currentAppWidgets))
        }

        setupAdapter(widgetListItems)
    }

    private fun setupAdapter(widgetsListItems: ArrayList<WidgetsListItem>) {
        activity?.runOnUiThread {
            val currAdapter = binding.widgetsList.adapter
            if (currAdapter == null) {
                WidgetsAdapter(activity!!, widgetsListItems, this) {
                    context.toast(R.string.touch_hold_widget)
                    ignoreTouches = false
                    touchDownY = -1
                }.apply {
                    binding.widgetsList.adapter = this
                }
            } else {
                (currAdapter as WidgetsAdapter).updateItems(widgetsListItems)
            }
        }
    }

    fun setupViews() {
        if (activity == null) {
            return
        }

        binding.widgetsFastscroller.updateColors(context.getProperPrimaryColor())
        (binding.widgetsList.adapter as? WidgetsAdapter)?.updateTextColor(context.getProperTextColor())
        setupDrawerBackground()

        binding.searchBar.requireToolbar().beGone()
        binding.searchBar.updateColors()
    }

    /** The title and icon of [packageName] in [user]; the icon has the work badge in a work profile. */
    private fun getAppMetadataFromPackage(packageName: String, user: UserHandle): WidgetsListSection? {
        try {
            val launcher = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
            val packageManager = activity!!.packageManager
            val appInfo = launcher.getApplicationInfo(packageName, 0, user)
            val appTitle = packageManager.getApplicationLabel(appInfo).toString()

            val activityList = launcher.getActivityList(packageName, user)
            var appIcon = activityList.firstOrNull()?.getBadgedIcon(0)

            if (appIcon == null) {
                appIcon = packageManager.getUserBadgedIcon(packageManager.getApplicationIcon(appInfo), user)
            }

            if (appTitle.isNotEmpty()) {
                return WidgetsListSection(appTitle, appIcon)
            }
        } catch (ignored: Exception) {
        } catch (error: Error) {
        }

        return null
    }

    override fun onWidgetLongPressed(appWidget: AppWidget) {
        val grid = context.homeGrid
        if (appWidget.heightCells > grid.rows - 1 || appWidget.widthCells > grid.columns) {
            context.showErrorToast(context.getString(R.string.widget_too_big))
            return
        }

        val type = if (appWidget.isShortcut) {
            ITEM_TYPE_SHORTCUT
        } else {
            ITEM_TYPE_WIDGET
        }

        val gridItem = HomeScreenGridItem(
            id = null,
            left = -1,
            top = -1,
            right = -1,
            bottom = -1,
            page = 0,
            packageName = appWidget.appPackageName,
            activityName = "",
            title = "",
            type = type,
            className = appWidget.className,
            widgetId = -1,
            shortcutId = "",
            icon = null,
            docked = false,
            parentId = null,
            drawable = appWidget.widgetPreviewImage,
            providerInfo = appWidget.providerInfo,
            activityInfo = appWidget.activityInfo,
            widthCells = appWidget.widthCells,
            heightCells = appWidget.heightCells,
            userSerial = appWidget.userSerial
        )

        activity?.widgetLongPressedOnList(gridItem)
        ignoreTouches = true
    }
}

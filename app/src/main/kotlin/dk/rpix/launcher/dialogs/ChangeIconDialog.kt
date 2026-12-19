package dk.rpix.launcher.dialogs

import android.app.Activity
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.util.LruCache
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.Menu
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import dk.rpix.launcher.R
import dk.rpix.launcher.databinding.DialogChangeIconBinding
import dk.rpix.launcher.extensions.config
import dk.rpix.launcher.helpers.CustomIcons
import dk.rpix.launcher.helpers.IconPackInfo
import dk.rpix.launcher.helpers.IconPacks
import dk.rpix.launcher.helpers.PackIcon
import dk.rpix.launcher.helpers.Profiles
import dk.rpix.launcher.models.HomeScreenGridItem
import org.fossify.commons.extensions.getPopupMenuTheme
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.onTextChangeListener
import org.fossify.commons.extensions.setupDialogStuff
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.views.AutoGridLayoutManager
import java.util.concurrent.Executors
import kotlin.math.min

/**
 * Lets the user pick an icon for one app from any installed icon pack, or go back to the app's
 * default icon. [onChanged] runs on the main thread after the icon was changed.
 */
class ChangeIconDialog(
    private val activity: Activity,
    private val item: HomeScreenGridItem,
    private val onChanged: () -> Unit,
) {
    private val themed = activity.dialogContext()
    private val binding = DialogChangeIconBinding.inflate(LayoutInflater.from(themed))
    private val iconSize = activity.resources.getDimensionPixelSize(R.dimen.change_icon_size)
    private val cellSize = activity.resources.getDimensionPixelSize(R.dimen.change_icon_cell_size)
    private val executor = Executors.newFixedThreadPool(2)
    private val bitmaps = LruCache<String, Bitmap>(BITMAP_CACHE_SIZE)
    private val adapter = IconAdapter()

    private var dialog: AlertDialog? = null
    private var packs: List<IconPackInfo> = emptyList()
    private var pack: IconPackInfo? = null
    private var names: List<String> = emptyList()
    private var suggestion: String? = null

    /** The activity the icon is chosen for: the item's, or the app's first one when it has none. */
    private var activityName = item.activityName
    private val current = CustomIcons.get(activity, item.packageName, item.activityName, item.userSerial)

    init {
        ensureBackgroundThread {
            val installed = IconPacks.installed(activity)
            activityName = resolveActivityName()
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (installed.isEmpty()) {
                    executor.shutdown()
                    FindIconPacksDialog(activity, noPacksInstalled = true)
                } else {
                    packs = installed
                    show()
                }
            }
        }
    }

    private fun resolveActivityName(): String {
        val user = Profiles.userOf(activity, item.userSerial) ?: return item.activityName
        val activities = try {
            activity.getSystemService(LauncherApps::class.java).getActivityList(item.packageName, user)
        } catch (_: Exception) {
            return item.activityName
        }
        val info = activities.firstOrNull { it.componentName.className == item.activityName } ?: activities.firstOrNull()
        return info?.componentName?.className ?: item.activityName
    }

    private fun show() {
        val textColor = activity.getProperTextColor()
        binding.changeIconPack.setTextColor(textColor)
        binding.changeIconEmpty.setTextColor(textColor)
        binding.changeIconPack.isVisible = packs.size > 1
        ContextCompat.getDrawable(themed, org.fossify.commons.R.drawable.ic_chevron_down_vector)?.mutate()?.let {
            it.setTint(textColor)
            binding.changeIconPack.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, it, null)
        }
        binding.changeIconPack.setOnClickListener { choosePack() }

        val screenHeight = activity.resources.displayMetrics.heightPixels
        binding.changeIconGridHolder.layoutParams.height =
            min(activity.resources.getDimensionPixelSize(R.dimen.change_icon_grid_height), screenHeight * 2 / 5)

        binding.changeIconGrid.layoutManager = AutoGridLayoutManager(activity, cellSize)
        binding.changeIconGrid.adapter = adapter
        binding.changeIconSearch.onTextChangeListener { adapter.filter(it) }

        val firstPack = packs.firstOrNull { it.packageName == current?.pack }
            ?: packs.firstOrNull { it.packageName == activity.config.iconPack }
            ?: packs.first()
        loadPack(firstPack)

        val builder = activity.dialogBuilder(themed)
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
        if (current != null) {
            builder.setNeutralButton(R.string.default_icon) { _, _ -> choose(null) }
        }
        builder.apply {
            activity.setupDialogStuff(binding.root, this, R.string.change_icon) { alertDialog ->
                dialog = alertDialog
                alertDialog.setOnDismissListener { executor.shutdownNow() }
            }
        }
    }

    private fun choosePack() {
        // a popup menu, as a dialog of Commons stays dark over the launcher
        val menuContext = ContextThemeWrapper(activity, activity.getPopupMenuTheme())
        PopupMenu(menuContext, binding.changeIconPack, Gravity.START).apply {
            packs.forEachIndexed { index, info ->
                menu.add(Menu.NONE, index, index, info.label).apply {
                    isCheckable = true
                    isChecked = info == pack
                }
            }
            menu.setGroupCheckable(Menu.NONE, true, true)
            setOnMenuItemClickListener { item ->
                packs.getOrNull(item.itemId)?.takeIf { it != pack }?.let(::loadPack)
                true
            }
            show()
        }
    }

    private fun loadPack(info: IconPackInfo) {
        pack = info
        binding.changeIconPack.text = activity.getString(R.string.icon_pack_named, info.label)
        binding.changeIconProgress.isVisible = true
        binding.changeIconEmpty.isVisible = false
        adapter.show(emptyList())
        ensureBackgroundThread {
            val allNames = IconPacks.iconNames(activity, info.packageName)
            val packSuggestion = IconPacks.packIconFor(activity, info.packageName, item.packageName, activityName)
            activity.runOnUiThread {
                if (pack != info) return@runOnUiThread
                names = allNames
                suggestion = packSuggestion?.takeIf { it in allNames }
                bitmaps.evictAll()
                binding.changeIconProgress.isVisible = false
                adapter.filter(binding.changeIconSearch.text?.toString().orEmpty())
            }
        }
    }

    private fun choose(icon: PackIcon?) {
        CustomIcons.set(activity, item.packageName, activityName, item.userSerial, icon)
        // an icon chosen before the activity was known is replaced
        if (activityName != item.activityName) {
            CustomIcons.set(activity, item.packageName, item.activityName, item.userSerial, null)
        }
        dialog?.dismiss()
        onChanged()
    }

    private inner class IconAdapter : RecyclerView.Adapter<IconAdapter.Holder>() {
        private var shown: List<String> = emptyList()

        inner class Holder(val image: ImageView) : RecyclerView.ViewHolder(FrameLayout(themed).apply {
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, cellSize)
            val outValue = android.util.TypedValue()
            themed.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outValue, true)
            setBackgroundResource(outValue.resourceId)
            addView(image, FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER))
        })

        fun show(names: List<String>) {
            shown = names
            @Suppress("NotifyDataSetChanged")
            notifyDataSetChanged()
            binding.changeIconGrid.scrollToPosition(0)
        }

        /** Shows the icons whose name holds [query], the pack's own icon for the app first. */
        fun filter(query: String) {
            val words = query.trim().lowercase().replace(' ', '_')
            val matching = names.filter { words.isEmpty() || it.lowercase().contains(words) }
            val first = suggestion?.takeIf { it in matching }
            show(listOfNotNull(first) + matching.filter { it != first })
            binding.changeIconEmpty.isVisible = shown.isEmpty() && !binding.changeIconProgress.isVisible
            binding.changeIconEmpty.setText(R.string.no_icons_found)
        }

        override fun getItemCount() = shown.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(ImageView(themed))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val name = shown[position]
            val packName = pack?.packageName ?: return
            holder.image.tag = name
            holder.image.contentDescription = name.replace('_', ' ')
            holder.itemView.setOnClickListener { choose(PackIcon(packName, name)) }

            val cached = bitmaps.get(name)
            holder.image.setImageBitmap(cached)
            if (cached != null || executor.isShutdown) return
            runCatching { executor.execute { load(holder, packName, name) } }
        }

        private fun load(holder: Holder, packName: String, name: String) {
            run {
                val bitmap = IconPacks.bitmapOf(activity, PackIcon(packName, name), iconSize) ?: return
                activity.runOnUiThread {
                    if (pack?.packageName != packName) return@runOnUiThread
                    bitmaps.put(name, bitmap)
                    if (holder.image.tag == name) holder.image.setImageBitmap(bitmap)
                }
            }
        }
    }

    companion object {
        private const val BITMAP_CACHE_SIZE = 300
    }
}

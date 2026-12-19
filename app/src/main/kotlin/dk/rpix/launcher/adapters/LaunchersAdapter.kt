package dk.rpix.launcher.adapters

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.qtalk.recyclerviewfastscroller.RecyclerViewFastScroller
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getColoredDrawableWithColor
import org.fossify.commons.extensions.getProperTextColor
import dk.rpix.launcher.R
import dk.rpix.launcher.activities.SimpleActivity
import dk.rpix.launcher.databinding.ItemLauncherLabelBinding
import dk.rpix.launcher.databinding.ItemPrivateSpaceHeaderBinding
import dk.rpix.launcher.extensions.animateScale
import dk.rpix.launcher.extensions.config
import dk.rpix.launcher.extensions.drawerIconLoadSize
import dk.rpix.launcher.extensions.isLandscape
import dk.rpix.launcher.extensions.portraitDrawerColumnWidth
import dk.rpix.launcher.helpers.AppIconCache
import dk.rpix.launcher.helpers.Profiles
import dk.rpix.launcher.interfaces.AllAppsListener
import dk.rpix.launcher.models.AppLauncher

class LaunchersAdapter(
    val activity: SimpleActivity,
    val allAppsListener: AllAppsListener,
    val itemClick: (Any) -> Unit
) : ListAdapter<DrawerEntry, RecyclerView.ViewHolder>(DrawerEntryDiffCallback()),
    RecyclerViewFastScroller.OnPopupTextUpdate {

    private var textColor = activity.getProperTextColor()
    private var iconPadding = 0
    private var columnWidth = 0
    private var keepPortraitIconSize = false
    private val iconSize = activity.drawerIconLoadSize

    init {
        setHasStableIds(true)
        calculateIconWidth()
    }

    override fun getItemId(position: Int): Long = getItem(position).stableId()

    override fun getItemViewType(position: Int) = when (getItem(position)) {
        is DrawerEntry.App -> VIEW_TYPE_APP
        is DrawerEntry.PrivateSpaceHeader -> VIEW_TYPE_PRIVATE_SPACE
    }

    fun launchFirstApp(): Boolean {
        val launcher = currentList.firstNotNullOfOrNull { (it as? DrawerEntry.App)?.launcher } ?: return false
        itemClick(launcher)
        return true
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == VIEW_TYPE_PRIVATE_SPACE) {
            PrivateSpaceViewHolder(ItemPrivateSpaceHeaderBinding.inflate(inflater, parent, false))
        } else {
            ViewHolder(ItemLauncherLabelBinding.inflate(inflater, parent, false).root)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val entry = getItem(position)) {
            is DrawerEntry.App -> (holder as ViewHolder).bindView(entry.launcher)
            is DrawerEntry.PrivateSpaceHeader -> (holder as PrivateSpaceViewHolder).bind(entry.locked)
        }
    }

    override fun submitList(list: MutableList<DrawerEntry>?) = submitList(list, null)

    @SuppressLint("NotifyDataSetChanged")
    override fun submitList(list: List<DrawerEntry>?, commitCallback: Runnable?) {
        if (calculateIconWidth()) {
            // e.g. after a rotation the shown icons are sized anew, not only the recycled ones
            notifyDataSetChanged()
        }
        super.submitList(list, commitCallback)
    }

    /** Returns whether the icon size changed. */
    private fun calculateIconWidth(): Boolean {
        val newColumnWidth = activity.portraitDrawerColumnWidth
        val newKeepPortraitIconSize = activity.isLandscape
        val changed = newColumnWidth != columnWidth || newKeepPortraitIconSize != keepPortraitIconSize
        columnWidth = newColumnWidth
        keepPortraitIconSize = newKeepPortraitIconSize
        iconPadding = (columnWidth * 0.1f).toInt()
        return changed
    }

    @SuppressLint("NotifyDataSetChanged")
    fun iconsChanged() {
        // every icon differs, and the rows are equal otherwise, so a diff would not rebind them
        notifyDataSetChanged()
    }

    @SuppressLint("NotifyDataSetChanged")
    fun updateTextColor(newTextColor: Int) {
        if (newTextColor != textColor) {
            textColor = newTextColor
            notifyDataSetChanged()
        }
    }

    /** The row that opens the private space section: tap it to lock or unlock. */
    inner class PrivateSpaceViewHolder(private val binding: ItemPrivateSpaceHeaderBinding) :
        RecyclerView.ViewHolder(binding.root) {
        fun bind(locked: Boolean) {
            binding.privateSpaceLabel.setTextColor(textColor)
            binding.privateSpaceAction.setTextColor(textColor)
            binding.privateSpaceIcon.setImageDrawable(
                activity.resources.getColoredDrawableWithColor(org.fossify.commons.R.drawable.ic_lock_vector, textColor)
            )
            binding.privateSpaceSettings.setImageDrawable(
                activity.resources.getColoredDrawableWithColor(org.fossify.commons.R.drawable.ic_settings_cog_vector, textColor)
            )
            binding.privateSpaceAction.setText(
                if (locked) R.string.private_space_unlock else R.string.private_space_lock
            )
            binding.privateSpaceSettings.beVisibleIf(!locked && Profiles.canOpenPrivateSpaceSettings)
            binding.root.setOnClickListener { allAppsListener.onPrivateSpaceLockClicked(lock = !locked) }
            binding.privateSpaceSettings.setOnClickListener { allAppsListener.onPrivateSpaceSettingsClicked() }
        }
    }

    inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        @SuppressLint("ClickableViewAccessibility")
        fun bindView(launcher: AppLauncher): View {
            val binding = ItemLauncherLabelBinding.bind(itemView)
            itemView.apply {
                binding.launcherLabel.text = launcher.title
                binding.launcherLabel.setTextColor(textColor)
                binding.launcherLabel.beVisibleIf(activity.config.showDrawerAppLabels)
                binding.launcherIcon.setPadding(iconPadding, iconPadding, iconPadding, 0)
                // in landscape the icon is as wide as in portrait and centred in the wider column,
                // while the label may still use the whole column
                binding.launcherIcon.layoutParams.width = if (keepPortraitIconSize) {
                    columnWidth - paddingStart - paddingEnd
                } else {
                    ViewGroup.LayoutParams.MATCH_PARENT
                }

                val identifier = launcher.getLauncherIdentifier()
                binding.launcherIcon.tag = identifier
                val cached = AppIconCache.getCached(
                    activity, launcher.packageName, launcher.activityName, launcher.userSerial, iconSize
                )
                if (cached != null) {
                    binding.launcherIcon.setImageBitmap(cached)
                } else {
                    binding.launcherIcon.setImageDrawable(
                        activity.resources.getColoredDrawableWithColor(
                            drawableId = R.drawable.placeholder_drawable,
                            color = launcher.thumbnailColor
                        )
                    )
                    AppIconCache.loadAsync(
                        activity, launcher.packageName, launcher.activityName, launcher.userSerial, iconSize
                    ) { bitmap ->
                        // the view may have been recycled for another app meanwhile
                        if (bitmap != null && binding.launcherIcon.tag == identifier) {
                            binding.launcherIcon.setImageBitmap(bitmap)
                        }
                    }
                }

                setOnClickListener { itemClick(launcher) }
                setOnLongClickListener {
                    val location = IntArray(2)
                    getLocationOnScreen(location)
                    allAppsListener.onAppLauncherLongPressed(
                        x = (location[0] + width / 2).toFloat(),
                        y = location[1].toFloat(),
                        appLauncher = launcher
                    )
                    true
                }

                setOnTouchListener { _, event ->
                    when (event.action) {
                        MotionEvent.ACTION_DOWN -> {
                            binding.launcherIcon.drawable.alpha = LAUNCHER_ALPHA_PRESSED
                            animateScale(
                                from = LAUNCHER_SCALE_NORMAL,
                                to = LAUNCHER_SCALE_PRESSED,
                                duration = LAUNCHER_SCALE_UP_DURATION
                            )
                        }

                        MotionEvent.ACTION_UP,
                        MotionEvent.ACTION_CANCEL -> {
                            binding.launcherIcon.drawable.alpha = LAUNCHER_ALPHA_NORMAL
                            animateScale(
                                from = LAUNCHER_SCALE_PRESSED,
                                to = LAUNCHER_SCALE_NORMAL,
                                duration = LAUNCHER_SCALE_DOWN_DURATION
                            )
                        }
                    }
                    false
                }
            }

            return itemView
        }
    }

    override fun onChange(position: Int) =
        (currentList.getOrNull(position) as? DrawerEntry.App)?.launcher?.getBubbleText() ?: ""

    companion object {
        const val VIEW_TYPE_APP = 0
        const val VIEW_TYPE_PRIVATE_SPACE = 1
        private const val LAUNCHER_SCALE_NORMAL = 1f
        private const val LAUNCHER_SCALE_PRESSED = 1.15f
        private const val LAUNCHER_SCALE_UP_DURATION = 100L
        private const val LAUNCHER_SCALE_DOWN_DURATION = 50L
        private const val LAUNCHER_ALPHA_NORMAL = 255
        private const val LAUNCHER_ALPHA_PRESSED = 220
    }
}

/** A row of the app drawer: an app, or the header of the private space section. */
sealed class DrawerEntry {
    data class App(val launcher: AppLauncher) : DrawerEntry()
    data class PrivateSpaceHeader(val locked: Boolean) : DrawerEntry()

    fun stableId(): Long = when (this) {
        is App -> launcher.getLauncherIdentifier().hashCode().toLong()
        // no app identifier hashes to a value outside the Int range
        is PrivateSpaceHeader -> Long.MAX_VALUE
    }
}

private class DrawerEntryDiffCallback : DiffUtil.ItemCallback<DrawerEntry>() {
    override fun areItemsTheSame(oldItem: DrawerEntry, newItem: DrawerEntry) =
        oldItem.stableId() == newItem.stableId()

    override fun areContentsTheSame(oldItem: DrawerEntry, newItem: DrawerEntry): Boolean = when {
        oldItem is DrawerEntry.App && newItem is DrawerEntry.App ->
            oldItem.launcher.title == newItem.launcher.title &&
                oldItem.launcher.order == newItem.launcher.order &&
                oldItem.launcher.thumbnailColor == newItem.launcher.thumbnailColor

        else -> oldItem == newItem
    }
}

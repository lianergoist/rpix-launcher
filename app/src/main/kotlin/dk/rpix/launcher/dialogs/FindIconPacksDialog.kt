package dk.rpix.launcher.dialogs

import android.app.Activity
import android.content.ActivityNotFoundException
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import dk.rpix.launcher.R
import dk.rpix.launcher.helpers.IconPackStore
import dk.rpix.launcher.helpers.IconPackStores
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.setupDialogStuff
import org.fossify.commons.extensions.toast
import org.fossify.commons.helpers.ensureBackgroundThread

/**
 * Lets the user look for icon packs in one of the app stores on the phone, or on a store's website.
 * With [noPacksInstalled] it first says that no pack is installed yet.
 */
class FindIconPacksDialog(private val activity: Activity, private val noPacksInstalled: Boolean) {
    private var dialog: AlertDialog? = null

    init {
        ensureBackgroundThread {
            val stores = IconPackStores.find(activity)
            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed) show(stores)
            }
        }
    }

    private fun show(stores: List<IconPackStore>) {
        val res = activity.resources
        val margin = res.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
        val textColor = activity.getProperTextColor()

        val holder = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, margin / 2, 0, 0)
        }

        val intro = when {
            stores.isEmpty() -> activity.getString(R.string.no_icon_pack_stores)
            noPacksInstalled -> activity.getString(R.string.no_icon_packs)
            else -> null
        }
        intro?.let {
            holder.addView(TextView(activity).apply {
                text = it
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, res.getDimension(org.fossify.commons.R.dimen.normal_text_size))
                setPadding(margin + margin / 2, 0, margin + margin / 2, margin)
            })
        }

        stores.forEach { store -> holder.addView(row(store, margin, textColor)) }

        activity.getAlertDialogBuilder()
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .apply {
                activity.setupDialogStuff(holder, this, R.string.find_icon_packs) { alertDialog ->
                    dialog = alertDialog
                }
            }
    }

    private fun row(store: IconPackStore, margin: Int, textColor: Int): View {
        val res = activity.resources
        val iconSize = res.getDimensionPixelSize(R.dimen.icon_pack_store_icon_size)

        val icon = ImageView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(iconSize, iconSize)
            if (store.icon != null) {
                setImageDrawable(store.icon)
            } else {
                setImageDrawable(ContextCompat.getDrawable(activity, org.fossify.commons.R.drawable.ic_link_vector))
                applyColorFilter(textColor)
            }
        }

        val texts = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = margin
            }
            addView(TextView(activity).apply {
                text = store.label
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, res.getDimension(org.fossify.commons.R.dimen.bigger_text_size))
            })
            val note = when (store.kind) {
                IconPackStore.Kind.SEARCH -> null
                IconPackStore.Kind.OPENS_APP -> activity.getString(R.string.icon_pack_store_opens_app)
                IconPackStore.Kind.WEBSITE -> activity.getString(R.string.icon_pack_store_website)
            }
            addView(TextView(activity).apply {
                text = note
                setTextColor(textColor)
                alpha = 0.7f
                setTextSize(TypedValue.COMPLEX_UNIT_PX, res.getDimension(org.fossify.commons.R.dimen.normal_text_size))
                isVisible = note != null
            })
        }

        return LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(margin + margin / 2, margin / 2 + margin / 4, margin + margin / 2, margin / 2 + margin / 4)
            val outValue = TypedValue()
            activity.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
            setBackgroundResource(outValue.resourceId)
            addView(icon)
            addView(texts)
            setOnClickListener { open(store) }
        }
    }

    private fun open(store: IconPackStore) {
        try {
            activity.startActivity(store.intent)
            dialog?.dismiss()
        } catch (_: ActivityNotFoundException) {
            activity.toast(org.fossify.commons.R.string.no_app_found)
        } catch (_: SecurityException) {
            activity.toast(org.fossify.commons.R.string.no_app_found)
        }
    }
}

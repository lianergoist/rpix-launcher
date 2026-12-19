package dk.rpix.launcher.dialogs

import android.app.Activity
import android.content.Context
import android.view.ContextThemeWrapper
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.getThemeId
import org.fossify.commons.extensions.isDynamicTheme

/**
 * The context to build a dialog's views and builder from. MainActivity uses the forced-dark
 * LauncherTheme so it can draw over the wallpaper; a Material dialog built from it stays dark in
 * light mode, with dark text on it. Wrapped in the day/night theme, it follows the system.
 */
fun Activity.dialogContext(): Context = if (isDynamicTheme()) ContextThemeWrapper(this, getThemeId()) else this

/** An alert dialog builder for views made from [context], as [dialogContext] gives it. */
fun Activity.dialogBuilder(context: Context): AlertDialog.Builder =
    if (isDynamicTheme()) MaterialAlertDialogBuilder(context) else getAlertDialogBuilder()

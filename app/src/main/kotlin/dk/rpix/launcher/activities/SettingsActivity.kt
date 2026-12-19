package dk.rpix.launcher.activities

import android.net.Uri
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import org.fossify.commons.dialogs.ConfirmationDialog
import dk.rpix.launcher.dialogs.FindIconPacksDialog
import dk.rpix.launcher.helpers.IconPackInfo
import dk.rpix.launcher.helpers.IconPacks
import dk.rpix.launcher.helpers.LayoutBackup
import dk.rpix.launcher.helpers.LayoutBackups
import dk.rpix.launcher.helpers.SystemTaskbar
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.extensions.toast
import org.fossify.commons.extensions.showErrorToast
import android.annotation.SuppressLint
import android.app.admin.DevicePolicyManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import org.fossify.commons.dialogs.RadioGroupDialog
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.updateTextColors
import org.fossify.commons.extensions.viewBinding
import org.fossify.commons.helpers.NavigationIcon
import org.fossify.commons.helpers.isTiramisuPlus
import org.fossify.commons.models.RadioItem
import dk.rpix.launcher.R
import dk.rpix.launcher.databinding.ActivitySettingsBinding
import dk.rpix.launcher.extensions.config
import dk.rpix.launcher.extensions.ignoresOrientationLock
import dk.rpix.launcher.helpers.MAX_COLUMN_COUNT
import dk.rpix.launcher.helpers.MAX_ROW_COUNT
import dk.rpix.launcher.helpers.MIN_COLUMN_COUNT
import dk.rpix.launcher.helpers.MIN_ROW_COUNT
import dk.rpix.launcher.receivers.LockDeviceAdminReceiver
import java.util.Locale
import kotlin.system.exitProcess

/** The value of the "Find icon packs…" entry in the icon pack list; no package has this name. */
private const val FIND_ICON_PACKS = "\u0000find"

class SettingsActivity : SimpleActivity() {

    private val binding by viewBinding(ActivitySettingsBinding::inflate)

    private val exportLayout = registerForActivityResult(
        ActivityResultContracts.CreateDocument(LayoutBackup.MIME_TYPE)
    ) { uri -> if (uri != null) exportLayoutTo(uri) }

    private val importLayout = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) importLayoutFrom(uri) }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)

        setupEdgeToEdge(padBottomSystem = listOf(binding.settingsNestedScrollview))
        setupMaterialScrollListener(binding.settingsNestedScrollview, binding.settingsAppbar)
        setupOptionsMenu()
    }

    override fun onResume() {
        super.onResume()
        setupTopAppBar(binding.settingsAppbar, NavigationIcon.Arrow)
        setupCustomizeColors()
        setupUseEnglish()
        setupDoubleTapToLock()
        setupCloseAppDrawerOnOtherAppOpen()
        setupOpenKeyboardOnAppDrawer()
        setupDrawerColumnCount()
        setupDrawerSearchBar()
        setupShowDrawerAppLabels()
        setupGridCounts()
        setupAllowRotation()
        setupTaskbar()
        setupShowHomeAppLabels()
        setupLanguage()
        setupManageHiddenIcons()
        setupIconPack()
        setupLayoutBackup()
        updateTextColors(binding.settingsHolder)

        arrayOf(
            binding.settingsColorCustomizationSectionLabel,
            binding.settingsGeneralSettingsLabel,
            binding.settingsDrawerSettingsLabel,
            binding.settingsHomeScreenLabel,
            binding.settingsBackupsLabel
        ).forEach {
            it.setTextColor(getProperPrimaryColor())
        }
    }

    private fun setupOptionsMenu() {
        binding.settingsToolbar.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                R.id.about -> launchAbout()
                else -> return@setOnMenuItemClickListener false
            }
            return@setOnMenuItemClickListener true
        }
    }

    private fun setupCustomizeColors() {
        binding.settingsColorCustomizationHolder.setOnClickListener {
            startCustomizationActivity()
        }
    }

    private fun setupUseEnglish() {
        binding.settingsUseEnglishHolder.beVisibleIf(
            beVisible = (config.wasUseEnglishToggled || Locale.getDefault().language != "en")
                    && !isTiramisuPlus()
        )

        binding.settingsUseEnglish.isChecked = config.useEnglish
        binding.settingsUseEnglishHolder.setOnClickListener {
            binding.settingsUseEnglish.toggle()
            config.useEnglish = binding.settingsUseEnglish.isChecked
            exitProcess(0)
        }
    }

    private fun setupDoubleTapToLock() {
        val devicePolicyManager = getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager
        binding.settingsDoubleTapToLock.isChecked = devicePolicyManager.isAdminActive(
            ComponentName(this, LockDeviceAdminReceiver::class.java)
        )

        binding.settingsDoubleTapToLockHolder.setOnClickListener {
            val isLockDeviceAdminActive = devicePolicyManager.isAdminActive(
                ComponentName(this, LockDeviceAdminReceiver::class.java)
            )
            if (isLockDeviceAdminActive) {
                devicePolicyManager.removeActiveAdmin(
                    ComponentName(this, LockDeviceAdminReceiver::class.java)
                )
            } else {
                val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                intent.putExtra(
                    DevicePolicyManager.EXTRA_DEVICE_ADMIN,
                    ComponentName(this, LockDeviceAdminReceiver::class.java)
                )
                intent.putExtra(
                    DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    getString(R.string.lock_device_admin_hint)
                )
                startActivity(intent)
            }
        }
    }

    private fun setupOpenKeyboardOnAppDrawer() {
        binding.settingsOpenKeyboardOnAppDrawerHolder.beVisibleIf(config.showSearchBar)
        binding.settingsOpenKeyboardOnAppDrawer.isChecked = config.autoShowKeyboardInAppDrawer
        binding.settingsOpenKeyboardOnAppDrawerHolder.setOnClickListener {
            binding.settingsOpenKeyboardOnAppDrawer.toggle()
            config.autoShowKeyboardInAppDrawer = binding.settingsOpenKeyboardOnAppDrawer.isChecked
        }
    }

    private fun setupCloseAppDrawerOnOtherAppOpen() {
        binding.settingsCloseAppDrawerOnOtherApp.isChecked = config.closeAppDrawer
        binding.settingsCloseAppDrawerOnOtherAppHolder.setOnClickListener {
            binding.settingsCloseAppDrawerOnOtherApp.toggle()
            config.closeAppDrawer = binding.settingsCloseAppDrawerOnOtherApp.isChecked
        }
    }

    private fun setupDrawerColumnCount() {
        val currentColumnCount = config.drawerColumnCount
        binding.settingsDrawerColumnCount.text = currentColumnCount.toString()
        binding.settingsDrawerColumnCountHolder.setOnClickListener {
            val items = ArrayList<RadioItem>()
            for (i in 1..MAX_COLUMN_COUNT) {
                items.add(
                    RadioItem(
                        id = i,
                        title = resources.getQuantityString(
                            org.fossify.commons.R.plurals.column_counts, i, i
                        )
                    )
                )
            }

            RadioGroupDialog(this, items, currentColumnCount) {
                val newColumnCount = it as Int
                if (currentColumnCount != newColumnCount) {
                    config.drawerColumnCount = newColumnCount
                    setupDrawerColumnCount()
                }
            }
        }
    }

    private fun setupDrawerSearchBar() {
        val showSearchBar = config.showSearchBar
        binding.settingsShowSearchBar.isChecked = showSearchBar
        binding.settingsDrawerSearchHolder.setOnClickListener {
            binding.settingsShowSearchBar.toggle()
            config.showSearchBar = binding.settingsShowSearchBar.isChecked
            binding.settingsOpenKeyboardOnAppDrawerHolder.beVisibleIf(config.showSearchBar)
        }
    }

    private fun setupShowDrawerAppLabels() {
        binding.settingsShowDrawerAppLabels.isChecked = config.showDrawerAppLabels
        binding.settingsShowDrawerAppLabelsHolder.setOnClickListener {
            binding.settingsShowDrawerAppLabels.toggle()
            config.showDrawerAppLabels = binding.settingsShowDrawerAppLabels.isChecked
        }
    }

    private fun setupHomeRowCount() {
        setupCount(
            holder = binding.settingsHomeScreenRowCountHolder,
            value = binding.settingsHomeScreenRowCount,
            range = MIN_ROW_COUNT..MAX_ROW_COUNT,
            plurals = org.fossify.commons.R.plurals.row_counts,
            get = { config.homeRowCount },
            set = {
                config.keepLandscapeGrid()
                config.homeRowCount = it
            },
        )
    }

    private fun setupHomeColumnCount() {
        setupCount(
            holder = binding.settingsHomeScreenColumnCountHolder,
            value = binding.settingsHomeScreenColumnCount,
            range = MIN_COLUMN_COUNT..MAX_COLUMN_COUNT,
            plurals = org.fossify.commons.R.plurals.column_counts,
            get = { config.homeColumnCount },
            set = {
                config.keepLandscapeGrid()
                config.homeColumnCount = it
            },
        )
    }

    private fun setupLandscapeRowCount() {
        setupCount(
            holder = binding.settingsLandscapeRowCountHolder,
            value = binding.settingsLandscapeRowCount,
            range = MIN_ROW_COUNT..MAX_ROW_COUNT,
            plurals = org.fossify.commons.R.plurals.row_counts,
            get = { config.landscapeHomeRowCount },
            set = { config.landscapeHomeRowCount = it },
        )
    }

    private fun setupLandscapeColumnCount() {
        setupCount(
            holder = binding.settingsLandscapeColumnCountHolder,
            value = binding.settingsLandscapeColumnCount,
            range = MIN_COLUMN_COUNT..MAX_COLUMN_COUNT,
            plurals = org.fossify.commons.R.plurals.column_counts,
            get = { config.landscapeHomeColumnCount },
            set = { config.landscapeHomeColumnCount = it },
        )
    }

    /** A setting that picks a count; landscape follows portrait until it is set, so all four are shown again. */
    private fun setupCount(
        holder: View,
        value: TextView,
        range: IntRange,
        plurals: Int,
        get: () -> Int,
        set: (Int) -> Unit,
    ) {
        value.text = get().toString()
        holder.setOnClickListener {
            val items = range.mapTo(ArrayList()) { RadioItem(id = it, title = resources.getQuantityString(plurals, it, it)) }
            RadioGroupDialog(this, items, get()) {
                val newCount = it as Int
                if (get() != newCount) {
                    set(newCount)
                    setupGridCounts()
                }
            }
        }
    }

    private fun setupGridCounts() {
        setupHomeRowCount()
        setupHomeColumnCount()
        setupLandscapeRowCount()
        setupLandscapeColumnCount()
    }

    private fun setupAllowRotation() {
        binding.settingsAllowRotation.isChecked = config.allowRotation
        binding.settingsAllowRotationHolder.setOnClickListener {
            binding.settingsAllowRotation.toggle()
            config.allowRotation = binding.settingsAllowRotation.isChecked
            showGridsPerOrientation()
        }
        showGridsPerOrientation()
    }

    private fun setupTaskbar() {
        val intent = SystemTaskbar.settingsIntent(this)
        binding.settingsTaskbarHolder.beVisibleIf(intent != null)
        binding.settingsTaskbarHolder.setOnClickListener {
            try {
                startActivity(intent)
            } catch (e: ActivityNotFoundException) {
                toast(org.fossify.commons.R.string.no_app_found)
            }
        }
    }

    // the landscape counts are shown where the home screen can be in landscape
    private fun showGridsPerOrientation() {
        // where the system turns the home screen anyway, the switch would do nothing
        val lockIgnored = config.orientationLockIgnored
        binding.settingsAllowRotationHolder.beVisibleIf(!lockIgnored)
        val rotates = config.allowRotation || lockIgnored || ignoresOrientationLock
        binding.settingsLandscapeRowCountHolder.beVisibleIf(rotates)
        binding.settingsLandscapeColumnCountHolder.beVisibleIf(rotates)
        val rowLabel = if (rotates) R.string.portrait_row_count else org.fossify.commons.R.string.row_count
        val columnLabel = if (rotates) R.string.portrait_column_count else org.fossify.commons.R.string.column_count
        binding.settingsHomeScreenRowCountLabel.setText(rowLabel)
        binding.settingsHomeScreenColumnCountLabel.setText(columnLabel)
    }

    private fun setupShowHomeAppLabels() {
        binding.settingsShowHomeAppLabels.isChecked = config.showHomeAppLabels
        binding.settingsShowHomeAppLabelsHolder.setOnClickListener {
            binding.settingsShowHomeAppLabels.toggle()
            config.showHomeAppLabels = binding.settingsShowHomeAppLabels.isChecked
        }
    }

    @SuppressLint("NewApi")
    private fun setupLayoutBackup() {
        binding.settingsExportLayoutHolder.setOnClickListener {
            exportLayout.launch(LayoutBackups.suggestedFileName())
        }
        binding.settingsImportLayoutHolder.setOnClickListener {
            // some file managers do not know the JSON type of a file they did not write
            importLayout.launch(arrayOf(LayoutBackup.MIME_TYPE, "application/octet-stream", "text/plain"))
        }
    }

    private fun exportLayoutTo(uri: Uri) {
        ensureBackgroundThread {
            try {
                LayoutBackups.export(this, uri)
                toast(org.fossify.commons.R.string.exporting_successful)
            } catch (e: Exception) {
                showErrorToast(e)
            }
        }
    }

    private fun importLayoutFrom(uri: Uri) {
        ensureBackgroundThread {
            val backup = try {
                LayoutBackups.read(this, uri)
            } catch (_: Exception) {
                toast(org.fossify.commons.R.string.importing_failed)
                return@ensureBackgroundThread
            }

            runOnUiThread {
                ConfirmationDialog(
                    activity = this,
                    messageId = R.string.import_layout_confirmation,
                    positive = R.string.import_layout_replace,
                    negative = org.fossify.commons.R.string.cancel
                ) {
                    ensureBackgroundThread {
                        try {
                            val skipped = LayoutBackups.restore(this, backup)
                            if (skipped == 0) {
                                toast(org.fossify.commons.R.string.importing_successful)
                            } else {
                                toast(resources.getQuantityString(R.plurals.import_layout_skipped, skipped, skipped))
                            }
                            runOnUiThread { setupGridCounts() }
                        } catch (e: Exception) {
                            showErrorToast(e)
                        }
                    }
                }
            }
        }
    }

    private fun setupLanguage() {
        binding.settingsLanguage.text = Locale.getDefault().displayLanguage
        binding.settingsLanguageHolder.beVisibleIf(isTiramisuPlus())
        binding.settingsLanguageHolder.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                launchChangeAppLanguageIntent()
            }
        }
    }

    private fun setupIconPack() {
        val current = config.iconPack
        ensureBackgroundThread {
            val packs = IconPacks.installed(this)
            val label = packs.firstOrNull { it.packageName == current }?.label ?: getString(R.string.system_icons)
            runOnUiThread {
                binding.settingsIconPack.text = label
                binding.settingsIconPackHolder.setOnClickListener { chooseIconPack(packs) }
            }
        }
    }

    private fun chooseIconPack(packs: List<IconPackInfo>) {
        if (packs.isEmpty()) {
            FindIconPacksDialog(this, noPacksInstalled = true)
            return
        }

        val choices = listOf(IconPackInfo("", getString(R.string.system_icons))) + packs
        val items = ArrayList(choices.mapIndexed { index, pack -> RadioItem(index, pack.label, pack.packageName) })
        items.add(RadioItem(choices.size, getString(R.string.find_icon_packs_item), FIND_ICON_PACKS))
        val selected = choices.indexOfFirst { it.packageName == config.iconPack }.coerceAtLeast(0)
        RadioGroupDialog(this, items, selected, R.string.icon_pack) {
            if (it == FIND_ICON_PACKS) {
                FindIconPacksDialog(this, noPacksInstalled = false)
            } else {
                IconPacks.choose(this, it as String)
                setupIconPack()
            }
        }
    }

    private fun setupManageHiddenIcons() {
        binding.settingsManageHiddenIconsHolder.setOnClickListener {
            startActivity(Intent(this, HiddenIconsActivity::class.java))
        }
    }

    private fun launchAbout() {
        startActivity(Intent(applicationContext, AboutActivity::class.java))
    }
}

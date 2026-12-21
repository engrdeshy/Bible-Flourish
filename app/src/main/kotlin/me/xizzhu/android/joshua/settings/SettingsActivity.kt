/*
 * Copyright (C) 2023 Xizhi Zhu
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package me.xizzhu.android.joshua.settings

import android.Manifest
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import me.xizzhu.android.joshua.backup.DriveSync
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.Px
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import kotlin.math.roundToInt
import me.xizzhu.android.joshua.Navigator
import me.xizzhu.android.joshua.R
import me.xizzhu.android.joshua.databinding.ActivitySettingsBinding
import me.xizzhu.android.joshua.ui.toast
import me.xizzhu.android.joshua.infra.BaseActivityV2
import me.xizzhu.android.joshua.reminders.ReadingReminderManager
import me.xizzhu.android.joshua.reminders.ReadingReminderManager.Companion.SOUL_WINNING_SLOT
import me.xizzhu.android.joshua.ui.indeterminateProgressDialog
import me.xizzhu.android.joshua.ui.listDialog
import me.xizzhu.android.joshua.ui.seekBarDialog
import me.xizzhu.android.joshua.ui.setOnCheckedChangeByUserListener
import me.xizzhu.android.joshua.ui.setOnSingleClickListener
import me.xizzhu.android.logger.Log

@AndroidEntryPoint
class SettingsActivity : BaseActivityV2<ActivitySettingsBinding, SettingsViewModel.ViewAction, SettingsViewModel.ViewState, SettingsViewModel>() {
    @javax.inject.Inject lateinit var sync: DriveSync
    private val newSync = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) syncOperation { sync.connect(uri, true) }
    }
    private val joinSync = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) syncOperation { sync.connect(uri, false) }
    }

    private fun syncOperation(operation: suspend () -> Unit) {
        lifecycleScope.launch {
            viewBinding.driveSync.isEnabled = false
            viewBinding.driveSync.setDescription("Working…")
            try {
                operation()
                toast(R.string.toast_backup_restore_succeeded)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                MaterialAlertDialogBuilder(this@SettingsActivity)
                    .setTitle("Sync could not finish")
                    .setMessage("Check the network and file permissions. Choose a Bible Flourish sync file that allows ongoing read and write access. For a regular backup, use Restore instead.")
                    .setPositiveButton("OK", null).show()
            } finally {
                viewBinding.driveSync.isEnabled = true
                viewBinding.driveSync.setDescription(sync.status)
            }
        }
    }

    private fun syncOptions() {
        val dialog = MaterialAlertDialogBuilder(this).setTitle("Google Drive auto-sync")
        if (sync.enabled) {
            dialog.setMessage(sync.status + "\n\nAndroid periodically merges changes, including deletions. Turning off sync leaves the file in Drive.")
                .setPositiveButton("Sync now") { _, _ -> syncOperation { sync.runOnce() } }
                .setNeutralButton("Turn off") { _, _ -> syncOperation { sync.disconnect() } }
        } else {
            dialog.setMessage("Create a private sync file in Google Drive on the first device. On other Android devices choose the same file with the same account. Android schedules sync about hourly when connected.\n\nThe file contains readable notes, contact details and prayer requests. Anyone with file access can read or change them. Deletions sync too. Save a separate backup before connecting.")
                .setPositiveButton("Create file") { _, _ -> newSync.launch("Bible-Flourish-sync.json") }
                .setNegativeButton("Use existing") { _, _ -> joinSync.launch(arrayOf("*/*")) }
            if (sync.recovery.exists()) dialog.setNeutralButton("Recover") { _, _ ->
                MaterialAlertDialogBuilder(this).setTitle("Recover pre-sync records?")
                    .setMessage("Merge the last local snapshot from before synchronization into your current records.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Recover") { _, _ -> syncOperation { sync.recover() } }.show()
            }
        }
        dialog.show()
    }

    private val readingReminderManager: ReadingReminderManager by lazy(LazyThreadSafetyMode.NONE) {
        ReadingReminderManager(applicationContext)
    }
    private val notificationPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            ReadingReminderManager(applicationContext, pendingReminderSlot).setEnabled(true)
        } else {
            toast(R.string.reminder_permission_denied)
        }
        updateReminderControls()
    }
    private val createFileForBackupLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) viewModel.backup(result.data?.data)
    }
    private var pendingReminderSlot = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        pendingReminderSlot = savedInstanceState?.getInt("pending_reminder_slot", 0) ?: 0
        super.onCreate(savedInstanceState)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("pending_reminder_slot", pendingReminderSlot)
        super.onSaveInstanceState(outState)
    }
    private val selectFileForRestoreLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) viewModel.restore(result.data?.data)
    }

    private var indeterminateProgressDialog: AlertDialog? = null

    override val viewModel: SettingsViewModel by viewModels()

    override val viewBinding: ActivitySettingsBinding by lazy(LazyThreadSafetyMode.NONE) { ActivitySettingsBinding.inflate(layoutInflater) }

    override fun initializeView() = with(viewBinding) {
        keepScreenOn.setOnCheckedChangeByUserListener(viewModel::saveKeepScreenOn)
        simpleReadingMode.setOnCheckedChangeByUserListener(viewModel::saveSimpleReadingModeOn)
        hideSearchButton.setOnCheckedChangeByUserListener(viewModel::saveHideSearchButton)
        consolidatedSharing.setOnCheckedChangeByUserListener(viewModel::saveConsolidateVersesForSharing)
        fontSize.setOnSingleClickListener(viewModel::selectFontSizeScale)
        nightMode.setOnSingleClickListener(viewModel::selectNightMode)
        defaultHighlightColor.setOnSingleClickListener(viewModel::selectHighlightColor)
        driveSync.setDescription(sync.status)
        driveSync.setOnSingleClickListener { syncOptions() }
        backup.setOnSingleClickListener(viewModel::backup)
        restore.setOnSingleClickListener(viewModel::restore)
        rate.setOnSingleClickListener(viewModel::openRateMe)
        website.setOnSingleClickListener(viewModel::openWebsite)
        readingReminder.setOnCheckedChangeByUserListener { enabled ->
            if (enabled) requestEnableReminder() else readingReminderManager.setEnabled(false)
            updateReminderControls()
        }
        reminderTime.setOnSingleClickListener { selectReminderTime(0) }
        morningReminder.setOnCheckedChangeByUserListener { enabled ->
            if (enabled) requestEnableReminder(1) else ReadingReminderManager(applicationContext, 1).setEnabled(false)
            updateReminderControls()
        }
        afternoonReminder.setOnCheckedChangeByUserListener { enabled ->
            if (enabled) requestEnableReminder(2) else ReadingReminderManager(applicationContext, 2).setEnabled(false)
            updateReminderControls()
        }
        morningReminderTime.setOnSingleClickListener { selectReminderTime(1) }
        afternoonReminderTime.setOnSingleClickListener { selectReminderTime(2) }
        soulWinningReminder.setOnClickListener {
            if (soulWinningReminder.isChecked) requestEnableReminder(SOUL_WINNING_SLOT)
            else ReadingReminderManager(applicationContext, SOUL_WINNING_SLOT).setEnabled(false)
            updateReminderControls()
        }
        soulWinningReminderTime.setOnSingleClickListener { selectReminderTime(SOUL_WINNING_SLOT) }
        updateReminderControls()
    }

    override fun onViewActionEmitted(viewAction: SettingsViewModel.ViewAction) = when (viewAction) {
        SettingsViewModel.ViewAction.OpenRateMe -> navigator.navigate(this, Navigator.SCREEN_RATE_ME)
        SettingsViewModel.ViewAction.OpenWebsite -> navigator.navigate(this, Navigator.SCREEN_WEBSITE)
        SettingsViewModel.ViewAction.RequestUriForBackup -> {
            try {
                createFileForBackupLauncher.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).putExtra(Intent.EXTRA_TITLE, "Bible-Flourish-backup.json").setType("application/json").addCategory(Intent.CATEGORY_OPENABLE))
            } catch (e: Exception) {
                Log.e(tag, "Failed to start activity to create file for backup", e)
                toast(R.string.toast_unknown_error)
            }
        }
        SettingsViewModel.ViewAction.RequestUriForRestore -> {
            try {
                selectFileForRestoreLauncher.launch(Intent.createChooser(
                    Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE), getString(R.string.text_restore_from)
                ))
            } catch (e: Exception) {
                Log.e(tag, "Failed to start activity to choose file for restore", e)
                toast(R.string.toast_unknown_error)
            }
        }
    }

    override fun onViewStateUpdated(viewState: SettingsViewModel.ViewState): Unit = with(viewBinding) {
        fontSize.setDescription("${viewState.fontSizeScale}x")
        setTextSize(bodyTextSizePx = viewState.bodyTextSizePx, captionTextSizePx = viewState.captionTextSizePx)

        keepScreenOn.isChecked = viewState.keepScreenOn
        simpleReadingMode.isChecked = viewState.simpleReadingModeOn
        hideSearchButton.isChecked = viewState.hideSearchButton
        consolidatedSharing.isChecked = viewState.consolidateVersesForSharing

        nightMode.setDescription(viewState.nightModeStringRes)
        defaultHighlightColor.setDescription(viewState.defaultHighlightColorStringRes)
        version.setDescription(viewState.version)

        viewState.backupState.handle(isBackup = true)
        viewState.restoreState.handle(isBackup = false)
        viewState.fontSizeScaleSelection?.handle()
        viewState.nightModeSelection?.handle()
        viewState.highlightColorSelection?.handle()
        viewState.error?.handle()
    }

    private fun setTextSize(@Px bodyTextSizePx: Int, @Px captionTextSizePx: Int) = with(viewBinding) {
        display.setTextSize(bodyTextSizePx)
        fontSize.setTextSize(bodyTextSizePx, captionTextSizePx)
        keepScreenOn.setTextSize(TypedValue.COMPLEX_UNIT_PX, bodyTextSizePx.toFloat())
        nightMode.setTextSize(bodyTextSizePx, captionTextSizePx)
        reading.setTextSize(bodyTextSizePx)
        simpleReadingMode.setTextSize(TypedValue.COMPLEX_UNIT_PX, bodyTextSizePx.toFloat())
        hideSearchButton.setTextSize(TypedValue.COMPLEX_UNIT_PX, bodyTextSizePx.toFloat())
        consolidatedSharing.setTextSize(TypedValue.COMPLEX_UNIT_PX, bodyTextSizePx.toFloat())
        defaultHighlightColor.setTextSize(bodyTextSizePx, captionTextSizePx)
        reminders.setTextSize(bodyTextSizePx)
        readingReminder.setTextSize(TypedValue.COMPLEX_UNIT_PX, bodyTextSizePx.toFloat())
        reminderTime.setTextSize(bodyTextSizePx, captionTextSizePx)
        morningReminder.setTextSize(TypedValue.COMPLEX_UNIT_PX, bodyTextSizePx.toFloat())
        afternoonReminder.setTextSize(TypedValue.COMPLEX_UNIT_PX, bodyTextSizePx.toFloat())
        morningReminderTime.setTextSize(bodyTextSizePx, captionTextSizePx)
        afternoonReminderTime.setTextSize(bodyTextSizePx, captionTextSizePx)
        soulWinningReminder.setTextSize(TypedValue.COMPLEX_UNIT_PX, bodyTextSizePx.toFloat())
        soulWinningReminderTime.setTextSize(bodyTextSizePx, captionTextSizePx)
        privacy.setTextSize(bodyTextSizePx)
        privacySummary.setTextSize(bodyTextSizePx, captionTextSizePx)
        backupRestore.setTextSize(bodyTextSizePx)
        driveSync.setTextSize(bodyTextSizePx, captionTextSizePx)
        backup.setTextSize(bodyTextSizePx, captionTextSizePx)
        restore.setTextSize(bodyTextSizePx, captionTextSizePx)
        about.setTextSize(bodyTextSizePx)
        rate.setTextSize(bodyTextSizePx, captionTextSizePx)
        website.setTextSize(bodyTextSizePx, captionTextSizePx)
        version.setTextSize(bodyTextSizePx, captionTextSizePx)
    }

    private fun requestEnableReminder(slot: Int = 0) {
        pendingReminderSlot = slot
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            ReadingReminderManager(applicationContext, slot).setEnabled(true)
        }
    }

    private fun selectReminderTime(slot: Int) {
        val manager = ReadingReminderManager(applicationContext, slot)
        TimePickerDialog(
            this,
            { _, hour, minute ->
                manager.setTime(hour, minute)
                requestEnableReminder(slot)
                updateReminderControls()
            },
            manager.hour,
            manager.minute,
            android.text.format.DateFormat.is24HourFormat(this)
        ).show()
    }

    private fun updateReminderControls() = with(viewBinding) {
        readingReminder.isChecked = readingReminderManager.isEnabled
        reminderTime.setDescription(readingReminderManager.formattedTime())
        val morning = ReadingReminderManager(applicationContext, 1)
        val afternoon = ReadingReminderManager(applicationContext, 2)
        morningReminder.isChecked = morning.isEnabled
        afternoonReminder.isChecked = afternoon.isEnabled
        morningReminderTime.setDescription(morning.formattedTime())
        afternoonReminderTime.setDescription(afternoon.formattedTime())
        val scripture = ReadingReminderManager(applicationContext, SOUL_WINNING_SLOT)
        soulWinningReminder.isChecked = scripture.isEnabled
        soulWinningReminderTime.setDescription(scripture.formattedTime())
    }

    private fun SettingsViewModel.ViewState.BackupRestoreState.handle(isBackup: Boolean) {
        when (this) {
            is SettingsViewModel.ViewState.BackupRestoreState.Idle -> {
                indeterminateProgressDialog?.dismiss()
                indeterminateProgressDialog = null
            }
            is SettingsViewModel.ViewState.BackupRestoreState.Ongoing -> {
                if (indeterminateProgressDialog == null) {
                    indeterminateProgressDialog = indeterminateProgressDialog(R.string.dialog_title_wait)
                }
            }
            is SettingsViewModel.ViewState.BackupRestoreState.Completed -> {
                indeterminateProgressDialog?.dismiss()
                indeterminateProgressDialog = null

                if (successful) {
                    toast(R.string.toast_backup_restore_succeeded)
                }
                if (isBackup) {
                    viewModel.markBackupStateAsIdle()
                } else {
                    viewModel.markRestoreStateAsIdle()
                }
            }
        }
    }

    private fun SettingsViewModel.ViewState.FontSizeScaleSelection.handle() {
        seekBarDialog(
            title = R.string.settings_title_font_size,
            initialValue = currentScale,
            minValue = minScale,
            maxValue = maxScale,
            onValueChanged = { value ->
                viewBinding.fontSize.setDescription("${value}x")
                setTextSize(
                    bodyTextSizePx = (currentBodyTextSizePx * value / currentScale).roundToInt(),
                    captionTextSizePx = (currentCaptionTextSizePx * value / currentScale).roundToInt(),
                )
            },
            onPositive = viewModel::saveFontSizeScale,
            onNegative = {
                // resets to current value
                viewBinding.fontSize.setDescription("${currentScale}x")
                setTextSize(bodyTextSizePx = currentBodyTextSizePx, captionTextSizePx = currentCaptionTextSizePx)
            },
            onDismiss = viewModel::markFontSizeSelectionAsDismissed
        )
    }

    private fun SettingsViewModel.ViewState.NightModeSelection.handle() {
        listDialog(
            title = R.string.settings_title_pick_night_mode,
            items = availableModes.map { getString(it.stringRes) }.toTypedArray(),
            selected = currentPosition,
            onSelected = { which -> viewModel.saveNightMode(availableModes[which].nightMode) },
            onDismiss = viewModel::markNightModeSelectionAsDismissed
        )
    }

    private fun SettingsViewModel.ViewState.HighlightColorSelection.handle() {
        listDialog(
            title = R.string.text_pick_highlight_color,
            items = availableColors.map { getString(it.stringRes) }.toTypedArray(),
            selected = currentPosition,
            onSelected = { which -> viewModel.saveDefaultHighlightColor(availableColors[which].color) },
            onDismiss = viewModel::markHighlightColorSelectionAsDismissed
        )
    }

    private fun SettingsViewModel.ViewState.Error.handle() = when (this) {
        SettingsViewModel.ViewState.Error.BackupError,
        SettingsViewModel.ViewState.Error.RestoreError,
        SettingsViewModel.ViewState.Error.SettingsUpdatingError -> {
            toast(R.string.toast_unknown_error)
            viewModel.markErrorAsShown(this)
        }
    }
}

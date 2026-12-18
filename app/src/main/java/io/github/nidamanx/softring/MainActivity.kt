// SPDX-License-Identifier: AGPL-3.0-or-later

package io.github.nidamanx.softring

import android.app.Activity
import android.app.NotificationManager
import android.app.StatusBarManager
import android.app.TimePickerDialog
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings as SystemSettings
import android.text.format.DateFormat
import android.view.View
import android.widget.Button
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * The main screen: on/off switch, when (hours or always), lowered volumes with a
 * preview, permission hints; the info button opens [InfoActivity].
 * Platform widgets only (no AndroidX), to keep the app dependency-free.
 */
class MainActivity : Activity() {

    private lateinit var settings: Settings
    private lateinit var volumes: VolumeController
    private lateinit var scheduler: AlarmScheduler
    private lateinit var preview: VolumePreview
    private lateinit var notificationManager: NotificationManager
    private val handler = Handler(Looper.getMainLooper())
    private var pendingPreview: Runnable? = null

    /** Do Not Disturb access when the app was left, to notice it was just granted. */
    private var dndAccessAtPause: Boolean? = null

    /** The open time picker and whether it edits the end time, kept across a rotation. */
    private var timeDialog: TimePickerDialog? = null
    private var timeDialogEditsEnd = false

    private lateinit var status: TextView
    private lateinit var skipButton: Button
    private lateinit var switchEnabled: Switch
    private lateinit var valueStart: TextView
    private lateinit var valueEnd: TextView
    private lateinit var valueRing: TextView
    private lateinit var valueNotification: TextView
    private lateinit var seekRing: SeekBar
    private lateinit var seekNotification: SeekBar
    private lateinit var hintRing: TextView
    private lateinit var hintNotification: TextView
    private lateinit var cardDnd: View
    private lateinit var cardExact: View
    private lateinit var cardHours: View
    private lateinit var noteFollowsHours: View

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        EdgeToEdge.apply(this, findViewById(R.id.root))

        settings = Settings(this)
        volumes = VolumeController(this)
        scheduler = AlarmScheduler(this)
        preview = VolumePreview(this)
        notificationManager = getSystemService(NotificationManager::class.java)

        status = findViewById(R.id.status)
        skipButton = findViewById(R.id.btn_skip)
        switchEnabled = findViewById(R.id.switch_enabled)
        valueStart = findViewById(R.id.value_start)
        valueEnd = findViewById(R.id.value_end)
        valueRing = findViewById(R.id.value_ring)
        valueNotification = findViewById(R.id.value_notification)
        seekRing = findViewById(R.id.seek_ring)
        seekNotification = findViewById(R.id.seek_notification)
        cardDnd = findViewById(R.id.card_dnd)
        cardExact = findViewById(R.id.card_exact)
        cardHours = findViewById(R.id.card_hours)
        noteFollowsHours = findViewById(R.id.note_follows_hours)
        hintRing = findViewById(R.id.hint_ring)
        hintNotification = findViewById(R.id.hint_notification)
        if (VolumeService.isNeeded) {
            findViewById<TextView>(R.id.text_exact).setText(R.string.perm_exact_text_required)
        }
        findViewById<TextView>(R.id.note_preview).setText(
            if (VolumePreview.isSupported) R.string.preview_hint else R.string.preview_unavailable,
        )

        setUpSwitch()
        setUpWhen()
        setUpTimeRows()
        setUpSeekBar(seekRing, VolumeController.RING) { settings.nightRingVolume = it }
        setUpSeekBar(seekNotification, VolumeController.NOTIFICATION) {
            settings.nightNotificationVolume = it
        }
        findViewById<View>(R.id.btn_dnd).setOnClickListener {
            startActivity(Intent(SystemSettings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }
        findViewById<View>(R.id.btn_exact).setOnClickListener { requestExactAlarms() }
        findViewById<View>(R.id.btn_dnd_dismiss).setOnClickListener {
            settings.dndCardDismissed = true
            render()
        }
        findViewById<View>(R.id.btn_add_tile).setOnClickListener { requestAddTile() }
        skipButton.setOnClickListener { toggleSkip() }
        findViewById<View>(R.id.btn_info).setOnClickListener {
            startActivity(Intent(this, InfoActivity::class.java))
        }
        // Only on the first creation: a rotation must not repeat the shortcut's action
        if (savedInstanceState == null) handleShortcut(intent)
        // A rotation recreates the screen: reopen the time picker the user was using
        savedInstanceState?.getBundle(KEY_TIME_DIALOG)?.let {
            pickTime(savedInstanceState.getBoolean(KEY_TIME_DIALOG_END), it)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        timeDialog?.takeIf { it.isShowing }?.let {
            outState.putBoolean(KEY_TIME_DIALOG_END, timeDialogEditsEnd)
            outState.putBundle(KEY_TIME_DIALOG, it.onSaveInstanceState())
        }
    }

    override fun onDestroy() {
        // Its state is already saved: closing it avoids a leaked window
        timeDialog?.dismiss()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        val lowered = settings.window.shouldBeLowered(
            ZonedDateTime.now(), settings.enabled, settings.always, settings.skippedUntil,
        )
        val dndAccess = notificationManager.isNotificationPolicyAccessGranted
        if (settings.nightActive != lowered) {
            // The state does not match the time: a daytime restore is pending (e.g. the
            // phone was on vibrate when the night ended), or Android 17 did not let a
            // change run with the app closed. Do it now.
            Engine.refresh(this, "app")
        } else {
            // Do Not Disturb access just granted: the night volume refused during a mode
            // applies now. Night started on vibrate or silent: it applies if the sound is back.
            val dndJustGranted = dndAccess && dndAccessAtPause == false
            val startedSilent = mustSaveDaytime(settings.savedRingVolume, settings.savedNotificationVolume)
            if (lowered && (dndJustGranted || startedSilent)) volumes.applyNightVolumes()
            // Permissions may have changed in the system settings, and the checks for a
            // night started on vibrate stop once it applies: reschedule (cheap, idempotent)
            scheduler.scheduleNext()
        }
        // The Quick Settings tile may have switched SoftRing on or off meanwhile
        switchEnabled.isChecked = settings.enabled
        // Cheap when nothing changed; catches a new app language, for example
        Shortcuts.update(this)
        render()
    }

    override fun onPause() {
        super.onPause()
        dndAccessAtPause = notificationManager.isNotificationPolicyAccessGranted
        pendingPreview?.let { handler.removeCallbacks(it) }
        preview.stop()
    }

    // --- Setup ---

    private fun setUpSwitch() {
        switchEnabled.isChecked = settings.enabled
        switchEnabled.setOnCheckedChangeListener { _, checked ->
            // Already in this state: the switch was only aligned in onResume
            if (checked == settings.enabled) return@setOnCheckedChangeListener
            settings.enabled = checked
            // Switching on again shows the Do Not Disturb card again, if access is still missing
            if (checked) settings.dndCardDismissed = false
            Engine.refresh(this, "app")
            render()
        }
    }

    private fun setUpWhen() {
        val group = findViewById<RadioGroup>(R.id.when_group)
        group.check(if (settings.always) R.id.when_always else R.id.when_schedule)
        group.setOnCheckedChangeListener { _, checkedId ->
            settings.always = checkedId == R.id.when_always
            Engine.refresh(this, "app")
            render()
        }
    }

    private fun setUpTimeRows() {
        findViewById<View>(R.id.row_start).setOnClickListener { pickTime(editsEnd = false) }
        findViewById<View>(R.id.row_end).setOnClickListener { pickTime(editsEnd = true) }
    }

    /** Opens the time picker for the start or end time; [state] restores it after a rotation. */
    private fun pickTime(editsEnd: Boolean, state: Bundle? = null) {
        val window = settings.window
        val initial = if (editsEnd) window.end else window.start
        timeDialogEditsEnd = editsEnd
        timeDialog = TimePickerDialog(
            this,
            { _, hour, minute ->
                val picked = LocalTime.of(hour, minute)
                val current = settings.window
                settings.window = if (editsEnd) current.copy(end = picked) else current.copy(start = picked)
                Engine.refresh(this, "app")
                render()
            },
            initial.hour,
            initial.minute,
            DateFormat.is24HourFormat(this),
        ).apply {
            state?.let { onRestoreInstanceState(it) }
            setOnDismissListener { if (timeDialog === it) timeDialog = null }
            show()
        }
    }

    private fun setUpSeekBar(seek: SeekBar, stream: Int, save: (Int) -> Unit) {
        val max = volumes.maxVolume(stream)
        seek.max = max
        seek.progress = nightSetting(stream).coerceIn(VolumeController.MIN_VOLUME, max)

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                // Here and not on stop tracking: TalkBack and keyboard change the
                // value without any touch tracking
                if (fromUser) {
                    save(progress)
                    // If the night is in progress, the new level applies immediately
                    volumes.applyNightVolumes()
                    schedulePreview(stream)
                }
                renderVolumes()
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit

            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })
    }

    /** Plays the preview once the slider has been still for a moment, not at every step. */
    private fun schedulePreview(stream: Int) {
        if (!VolumePreview.isSupported) return
        pendingPreview?.let { handler.removeCallbacks(it) }
        pendingPreview = Runnable {
            val level = nightLevel(daytimeVolume(stream), nightSetting(stream)) ?: 0
            if (preview.play(stream, level) == VolumePreview.Result.SILENT) {
                Toast.makeText(this, R.string.preview_silent, Toast.LENGTH_SHORT).show()
            }
        }.also { handler.postDelayed(it, PREVIEW_DELAY_MS) }
    }

    /** The daytime level of [stream]: saved when the night started, otherwise the current one. */
    private fun daytimeVolume(stream: Int): Int {
        val saved = if (stream == VolumeController.RING) settings.savedRingVolume else settings.savedNotificationVolume
        return if (settings.nightActive && saved > 0) saved else volumes.currentVolume(stream)
    }

    private fun nightSetting(stream: Int): Int =
        if (stream == VolumeController.RING) settings.nightRingVolume else settings.nightNotificationVolume

    /** Android 13+: the system asks the user to add the tile, no permission needed. */
    private fun requestAddTile() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(this, SoftRingTileService::class.java),
            getString(R.string.app_name),
            Icon.createWithResource(this, R.drawable.ic_tile),
            mainExecutor,
        ) { result ->
            if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
                result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED
            ) {
                settings.tileAdded = true
                render()
            }
        }
    }

    /**
     * "Skip this time": the volume goes back to the daytime one now (or stays there) until
     * the next start of the hours that are not skipped; tapping again cancels it.
     */
    private fun toggleSkip() {
        setSkip(settings.skipEndAt(ZonedDateTime.now()) == null)
        render()
    }

    private fun setSkip(skip: Boolean) {
        val now = ZonedDateTime.now()
        settings.skippedUntil = if (skip) settings.window.skipEnd(now)?.toInstant() else null
        Engine.refresh(this, "skip")
    }

    /**
     * The action of an app shortcut ([Shortcuts]). Only through the alias that is not
     * exported: another app can open this screen, but not switch SoftRing off or skip.
     * The screen then shows the new state (onResume).
     */
    private fun handleShortcut(intent: Intent?) {
        if (intent?.component?.className != Shortcuts.TARGET) return
        Shortcuts.reportUsed(this, intent.action)
        when (intent.action) {
            // A shortcut pinned to the home screen may be older than the state: never extend a skip
            Shortcuts.ACTION_SKIP -> {
                val skipping = settings.skipEndAt(ZonedDateTime.now()) != null
                if (settings.enabled && !settings.always && !skipping) setSkip(true)
            }
            Shortcuts.ACTION_CANCEL_SKIP -> setSkip(false)
            Shortcuts.ACTION_TURN_ON, Shortcuts.ACTION_TURN_OFF -> {
                val on = intent.action == Shortcuts.ACTION_TURN_ON
                if (on) settings.dndCardDismissed = false
                settings.enabled = on
                Engine.refresh(this, "shortcut")
            }
        }
    }

    private fun requestExactAlarms() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            startActivity(
                Intent(SystemSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                    .setData(Uri.parse("package:$packageName")),
            )
        }
    }

    // --- Rendering ---

    private fun render() {
        val window = settings.window
        valueStart.text = formatTime(this, window.start)
        valueEnd.text = formatTime(this, window.end)

        val always = settings.always
        val now = ZonedDateTime.now()
        val skipEnd = settings.skipEndAt(now)
        val state = when {
            !settings.enabled -> getString(R.string.status_off)
            always -> getString(R.string.status_always)
            !window.isValid -> getString(R.string.status_invalid)
            skipEnd != null -> skippedText(now, skipEnd)
            // nightActive alone stays true while a daytime restore is being retried
            settings.nightActive && window.contains(LocalTime.now()) ->
                getString(R.string.status_active, formatTime(this, window.end))
            else -> getString(R.string.status_next, formatTime(this, window.start))
        }
        status.text = if (settings.enabled && !volumes.isRingerAudible()) {
            "$state\n${getString(R.string.status_ringer_silent)}"
        } else {
            state
        }

        skipButton.visibility = visibleIf(settings.enabled && !always && window.isValid)
        skipButton.text = when {
            skipEnd != null -> getString(R.string.skip_cancel)
            window.contains(now) -> getString(R.string.skip_until, formatTime(this, window.end))
            else -> getString(R.string.skip_next)
        }

        cardDnd.visibility = visibleIf(
            settings.enabled && !settings.dndCardDismissed && !notificationManager.isNotificationPolicyAccessGranted,
        )
        findViewById<View>(R.id.btn_add_tile).visibility =
            visibleIf(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !settings.tileAdded)
        // "Always" sets no alarms at fixed times: exact timing does not matter
        cardExact.visibility = visibleIf(settings.enabled && !always && !scheduler.canScheduleExact())
        cardHours.visibility = visibleIf(!always)
        noteFollowsHours.visibility = visibleIf(!always)
        if (DebugLog.isEnabled(this)) {
            findViewById<TextView>(R.id.debug_log).apply {
                visibility = View.VISIBLE
                text = DebugLog.read(this@MainActivity)
            }
        }
        renderVolumes()
        SoftRingTileService.requestUpdate(this)
    }

    /**
     * For both sliders: the value with the daytime volume as reference ("2 / 7 · now 5"),
     * a lighter bar up to the daytime volume, and the "never raised" hint when the
     * slider is above it. No reference on vibrate or silent.
     */
    private fun renderVolumes() {
        val sliders = listOf(
            Triple(VolumeController.RING, seekRing, valueRing) to hintRing,
            Triple(VolumeController.NOTIFICATION, seekNotification, valueNotification) to hintNotification,
        )
        for ((slider, hint) in sliders) {
            val (stream, seek, label) = slider
            val daytime = if (volumes.isRingerAudible()) daytimeVolume(stream) else 0
            seek.secondaryProgress = daytime
            label.text = if (daytime > 0) {
                getString(R.string.volume_value_now, seek.progress, seek.max, daytime)
            } else {
                getString(R.string.volume_value, seek.progress, seek.max)
            }
            val capped = daytime > 0 && seek.progress > daytime
            hint.visibility = visibleIf(capped)
            if (capped) hint.text = getString(R.string.volume_capped, daytime)
        }
    }

    /** "Until 22:00 today / tomorrow / on Monday": a skip ends at most two days later. */
    private fun skippedText(now: ZonedDateTime, end: ZonedDateTime): String {
        val time = formatTime(this, end.toLocalTime())
        return when (ChronoUnit.DAYS.between(now.toLocalDate(), end.toLocalDate())) {
            0L -> getString(R.string.status_skipped_today, time)
            1L -> getString(R.string.status_skipped_tomorrow, time)
            else -> {
                val day = DateTimeFormatter.ofPattern("EEEE", resources.configuration.locales[0]).format(end)
                getString(R.string.status_skipped_day, day, time)
            }
        }
    }

    private fun visibleIf(condition: Boolean) = if (condition) View.VISIBLE else View.GONE

    private companion object {
        const val PREVIEW_DELAY_MS = 500L
        const val KEY_TIME_DIALOG = "time_dialog"
        const val KEY_TIME_DIALOG_END = "time_dialog_end"
    }
}

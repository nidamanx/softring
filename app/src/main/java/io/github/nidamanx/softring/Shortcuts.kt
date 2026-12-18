// SPDX-License-Identifier: AGPL-3.0-or-later

package io.github.nidamanx.softring

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.util.Log
import java.time.ZonedDateTime

/**
 * Shortcuts shown by a long press on the app icon: skip this time (or cancel the skip),
 * and switch SoftRing on or off. Each one opens the main screen, which does the action
 * ([MainActivity.handleShortcut]). They change with the state, so they are rebuilt at
 * every refresh, only when something changed: Android limits how often an app in the
 * background may update them.
 */
object Shortcuts {

    /** Not exported: only the system, starting a shortcut for this app, can open it. */
    const val TARGET = "io.github.nidamanx.softring.ShortcutTarget"

    const val ACTION_SKIP = "io.github.nidamanx.softring.action.SKIP"
    const val ACTION_CANCEL_SKIP = "io.github.nidamanx.softring.action.CANCEL_SKIP"
    const val ACTION_TURN_ON = "io.github.nidamanx.softring.action.TURN_ON"
    const val ACTION_TURN_OFF = "io.github.nidamanx.softring.action.TURN_OFF"

    private const val ID_SKIP = "skip"
    private const val ID_POWER = "power"

    fun update(context: Context) {
        val settings = Settings(context)
        val now = ZonedDateTime.now()
        val window = settings.window
        val kinds = shortcutKinds(
            settings.enabled, settings.always, window.isValid,
            skipping = settings.skipEndAt(now) != null, insideHours = window.contains(now),
        )
        val shortcuts = kinds.mapIndexed { rank, kind -> build(context, kind, rank, window) }
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return
        // ShortcutManager must not be called on the main thread (it may read from disk)
        Thread { publish(manager, shortcuts) }.start()
    }

    /** Tells the launcher a shortcut was used, so it can rank it (off the main thread too). */
    fun reportUsed(context: Context, action: String?) {
        val id = when (action) {
            ACTION_SKIP, ACTION_CANCEL_SKIP -> ID_SKIP
            ACTION_TURN_ON, ACTION_TURN_OFF -> ID_POWER
            else -> return
        }
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return
        Thread {
            try {
                manager.reportShortcutUsed(id)
            } catch (e: RuntimeException) {
                Log.w("SoftRing", "Shortcut use not reported: ${e.message}")
            }
        }.start()
    }

    private fun publish(manager: ShortcutManager, shortcuts: List<ShortcutInfo>) {
        try {
            if (manager.dynamicShortcuts.map { signature(it) } == shortcuts.map { signature(it) }) return
            manager.setDynamicShortcuts(shortcuts)
        } catch (e: RuntimeException) {
            // Phone not unlocked yet, or the update limit reached: the next refresh retries
            Log.w("SoftRing", "Shortcuts not updated: ${e.message}")
        }
    }

    private fun signature(info: ShortcutInfo) = "${info.id}|${info.shortLabel}|${info.longLabel}"

    private fun build(context: Context, kind: ShortcutKind, rank: Int, window: NightWindow): ShortcutInfo {
        val (action, short, long, icon) = when (kind) {
            ShortcutKind.SKIP_UNTIL -> Quad(
                ACTION_SKIP, R.string.shortcut_skip_short,
                context.getString(R.string.skip_until, formatTime(context, window.end)),
                R.drawable.ic_shortcut_skip,
            )
            ShortcutKind.SKIP_NEXT -> Quad(
                ACTION_SKIP, R.string.shortcut_skip_short,
                context.getString(R.string.skip_next), R.drawable.ic_shortcut_skip,
            )
            ShortcutKind.CANCEL_SKIP -> Quad(
                ACTION_CANCEL_SKIP, R.string.shortcut_cancel_short,
                context.getString(R.string.shortcut_cancel_long), R.drawable.ic_shortcut_undo,
            )
            ShortcutKind.TURN_ON -> Quad(
                ACTION_TURN_ON, R.string.shortcut_on_short,
                context.getString(R.string.shortcut_on_long), R.drawable.ic_shortcut_power,
            )
            ShortcutKind.TURN_OFF -> Quad(
                ACTION_TURN_OFF, R.string.shortcut_off_short,
                context.getString(R.string.shortcut_off_long), R.drawable.ic_shortcut_power,
            )
        }
        // The same id for both forms of an action, so a shortcut pinned to the home screen
        // follows the state
        val id = when (kind) {
            ShortcutKind.SKIP_UNTIL, ShortcutKind.SKIP_NEXT, ShortcutKind.CANCEL_SKIP -> ID_SKIP
            ShortcutKind.TURN_ON, ShortcutKind.TURN_OFF -> ID_POWER
        }
        val intent = Intent(action)
            .setComponent(ComponentName(context, TARGET))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        return ShortcutInfo.Builder(context, id)
            .setShortLabel(context.getString(short))
            .setLongLabel(long)
            .setIcon(Icon.createWithResource(context, icon))
            .setIntent(intent)
            .setRank(rank)
            .build()
    }

    private data class Quad(val action: String, val short: Int, val long: String, val icon: Int)
}

internal enum class ShortcutKind { SKIP_UNTIL, SKIP_NEXT, CANCEL_SKIP, TURN_ON, TURN_OFF }

/**
 * The shortcuts for a state, in menu order. Pure logic, unit tested. Skipping makes
 * sense only for valid hours ("always" has none); switching on or off is always there.
 */
internal fun shortcutKinds(
    enabled: Boolean,
    always: Boolean,
    validWindow: Boolean,
    skipping: Boolean,
    insideHours: Boolean,
): List<ShortcutKind> {
    val skip = when {
        !enabled || always || !validWindow -> null
        skipping -> ShortcutKind.CANCEL_SKIP
        insideHours -> ShortcutKind.SKIP_UNTIL
        else -> ShortcutKind.SKIP_NEXT
    }
    return listOfNotNull(skip, if (enabled) ShortcutKind.TURN_OFF else ShortcutKind.TURN_ON)
}

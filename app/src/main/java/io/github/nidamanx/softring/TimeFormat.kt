// SPDX-License-Identifier: AGPL-3.0-or-later

package io.github.nidamanx.softring

import android.content.Context
import android.text.format.DateFormat
import java.time.LocalTime
import java.util.Calendar

/** Formats a time following the user's 12/24-hour preference. */
internal fun formatTime(context: Context, time: LocalTime): String {
    // A fixed day with no clock change: on today's date a time skipped by daylight
    // saving (e.g. 02:30) would be shown an hour later
    val calendar = Calendar.getInstance().apply {
        clear()
        set(2000, Calendar.JANUARY, 1, time.hour, time.minute)
    }
    return DateFormat.getTimeFormat(context).format(calendar.time)
}

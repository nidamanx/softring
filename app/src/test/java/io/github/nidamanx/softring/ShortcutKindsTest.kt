// SPDX-License-Identifier: AGPL-3.0-or-later

package io.github.nidamanx.softring

import org.junit.Assert.assertEquals
import org.junit.Test

class ShortcutKindsTest {

    private fun kinds(
        enabled: Boolean = true,
        always: Boolean = false,
        valid: Boolean = true,
        skipping: Boolean = false,
        inside: Boolean = false,
    ) = shortcutKinds(enabled, always, valid, skipping, inside)

    @Test
    fun outsideTheHoursSkipsTheNextTime() {
        assertEquals(listOf(ShortcutKind.SKIP_NEXT, ShortcutKind.TURN_OFF), kinds())
    }

    @Test
    fun insideTheHoursSkipsUntilTheEnd() {
        assertEquals(listOf(ShortcutKind.SKIP_UNTIL, ShortcutKind.TURN_OFF), kinds(inside = true))
    }

    @Test
    fun aSkipInProgressCanBeCancelled() {
        assertEquals(listOf(ShortcutKind.CANCEL_SKIP, ShortcutKind.TURN_OFF), kinds(skipping = true, inside = true))
    }

    @Test
    fun switchedOffOnlyOffersToSwitchOn() {
        assertEquals(listOf(ShortcutKind.TURN_ON), kinds(enabled = false, skipping = true))
    }

    @Test
    fun alwaysAndInvalidHoursHaveNoSkip() {
        assertEquals(listOf(ShortcutKind.TURN_OFF), kinds(always = true))
        assertEquals(listOf(ShortcutKind.TURN_OFF), kinds(valid = false))
    }
}

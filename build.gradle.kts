// SPDX-License-Identifier: AGPL-3.0-or-later

// Versions are pinned on purpose: reproducible builds (F-Droid) require
// the exact same toolchain on every machine. Never use dynamic versions.
// Kotlin is built into AGP 9: its default Kotlin version comes with the AGP version.
plugins {
    id("com.android.application") version "9.5.3" apply false
}

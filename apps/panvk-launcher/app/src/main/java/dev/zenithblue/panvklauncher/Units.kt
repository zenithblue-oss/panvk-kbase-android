// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

/** A size: MiB below 1 GiB, else GiB. [mib]: always MiB. */
fun size(bytes: Long, mib: Boolean = false) =
    if (mib || bytes < 1L shl 30) Words(R.string.unit_mib, (bytes + (1 shl 19)) shr 20) else Words(R.string.unit_gib, bytes / (1L shl 30).toDouble())

/** [size] in MiB as a finished text. */
fun mib(bytes: Long) = size(bytes, mib = true).toString()

/** A length of time. [seconds]: exact below an hour. */
fun duration(sec: Long, seconds: Boolean = false) = when {
    sec >= 3600 -> Words(R.string.time_hours_minutes, sec / 3600, sec % 3600 / 60)
    !seconds -> if (sec < 60) Words(R.string.time_under_a_minute) else Words(R.string.time_minutes, sec / 60)
    sec < 60 -> Words(R.string.time_seconds, sec)
    else -> Words(R.string.time_minutes_seconds, sec / 60, sec % 60)
}

/*
 * SPDX-License-Identifier: Apache-2.0
 */
package co.aospa.xiaomiparts.charging

/** Runs on the same serial worker as bypass. Never change sport mode or current limits. */
internal class ChargeSpeed(
    private val read: () -> Int?,
    private val online: () -> Boolean,
    private val standardProfile: () -> Boolean,
    private val write: (Int) -> Boolean,
    private val waitForFirmware: (Long) -> Unit,
) {
    enum class Status { UNAVAILABLE, BUSY, UNPLUGGED, STANDARD, BOOST }

    private fun status(): Status = when (read()) {
        null -> Status.UNAVAILABLE
        0 -> when {
            !online() -> Status.UNPLUGGED
            !standardProfile() -> Status.BUSY
            else -> Status.STANDARD
        }
        8 -> if (standardProfile()) Status.BOOST else Status.BUSY
        else -> Status.BUSY
    }

    fun update(enable: Boolean?, bypassPending: Boolean): Status {
        if (bypassPending) return Status.BUSY
        val before = status()
        if (enable == null) return before
        val from = if (enable) Status.STANDARD else Status.BOOST
        if (before != from) return before
        // The low bit selects set/clear. Readback is a status mask, not the command.
        if (!write(if (enable) 0x9 else 0x8)) return status()
        for (delay in longArrayOf(450, 850, 850)) {
            waitForFirmware(delay)
            val now = status()
            if (now != from) return now
        }
        return status()
    }
}

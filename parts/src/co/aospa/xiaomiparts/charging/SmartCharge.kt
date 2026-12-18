/*
 * SPDX-License-Identifier: Apache-2.0
 */
package co.aospa.xiaomiparts.charging

/**
 * The battery driver uses different values for navigation commands and status.
 * Never turn an unknown mask into a command or override another charging mode.
 * All calls run on the same worker thread.
 */
internal class SmartCharge(
    private val read: () -> Int?,
    private val canEnable: () -> Boolean,
    private val write: (Int) -> Boolean,
    private val waitForFirmware: (Long) -> Unit,
    private val uptimeMs: () -> Long,
    private val scheduleRefresh: (Long) -> Unit,
) {
    enum class State { UNAVAILABLE, UNPLUGGED, OFF, ON }

    private val pollDelays = longArrayOf(450, 850, 850)

    fun state(): State = when (read()) {
        0 -> if (canEnable()) State.OFF else State.UNPLUGGED
        2 -> State.ON
        else -> State.UNAVAILABLE
    }

    fun request(
        enable: Boolean,
        setOwned: (Boolean) -> Boolean = { true },
        onEnableTimeout: () -> Unit = {},
    ): State {
        val before = state()
        if (before != (if (enable) State.OFF else State.ON)) return before
        // Record ownership only after the final mode check, just before our own write.
        if (enable && !setOwned(true)) return before
        if (!write(if (enable) 3 else 2)) {
            // A rejected enable cannot give us ownership of another client's mode.
            if (enable) setOwned(false)
            return state()
        }
        var current = before
        for (delay in pollDelays) {
            waitForFirmware(delay)
            current = state()
            if (enable && current == State.ON) {
                // Cable removal or a charge limit might have raced the request.
                return if (canEnable()) current else resumeCharging()
            }
            if (!enable && (current == State.OFF || current == State.UNPLUGGED)) return current
        }
        if (enable) onEnableTimeout()
        return current
    }

    // Keep a pending resume across a transient read failure. Never replay an enable.
    private var resumePending = true
    private var verifyUntil = 0L
    private var firstRead = true
    private var resumeCheckUsed = false

    // Only called for a request we own. One delayed check lets a late resume
    // settle before we consider sending it again. Never retry an enable.
    private fun resumeCharging(): State {
        resumePending = true
        val result = request(false)
        if (!resumeCheckUsed && (result == State.ON || result == State.UNAVAILABLE)) {
            resumeCheckUsed = true
            scheduleRefresh(pollDelays.sum())
        }
        return result
    }

    private fun watchForLateEnable(window: Long = pollDelays.sum()) {
        verifyUntil = uptimeMs() + window
        scheduleRefresh(window)
    }

    fun update(
        supported: Boolean,
        owned: Boolean,
        enable: Boolean?,
        disconnected: Boolean,
        saveOwned: (Boolean) -> Boolean,
    ): State {
        if (disconnected || enable == false) resumePending = true
        if (!supported) return State.UNAVAILABLE
        val before = state()
        if (firstRead) {
            firstRead = false
            // The process may have died immediately after the write, before any polling.
            if (owned && before != State.ON) watchForLateEnable(2 * pollDelays.sum())
        }
        // An early OFF on refresh or disconnect can predate the firmware response.
        if (owned && before != State.ON && uptimeMs() < verifyUntil) return before
        var enableTimedOut = false
        val result = when {
            // Input can disappear without a power-disconnected broadcast.
            owned && before == State.ON && (resumePending || !canEnable()) -> resumeCharging()
            enable == false && before == State.ON -> request(false)
            enable == true && before == State.OFF -> {
                resumePending = false
                resumeCheckUsed = false
                request(true, setOwned = saveOwned) { enableTimedOut = true }
            }
            else -> before
        }
        if (enableTimedOut) {
            // Enabling was reported as failed. Restore charging if it takes effect late.
            resumePending = true
            watchForLateEnable()
        } else if (result == State.OFF || result == State.UNPLUGGED) {
            verifyUntil = 0L
            if (owned || enable == true) saveOwned(false)
            resumePending = false
        }
        return result
    }
}

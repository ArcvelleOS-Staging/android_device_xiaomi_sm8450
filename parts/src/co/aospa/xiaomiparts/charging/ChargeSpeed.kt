/*
 * SPDX-License-Identifier: Apache-2.0
 */
package co.aospa.xiaomiparts.charging

/**
 * Access is serialized with SmartCharge. The Xiaomi driver accepts smart_chg commands
 * 0x8 (clear) and 0x9 (set), but reports a mask of 0 or 8. sport_mode is a boolean.
 */
internal class ChargeSpeed(
    private val smart: () -> Int?,
    private val sport: () -> Int?,
    private val online: () -> Boolean,
    private val chargerType: () -> Int?,
    private val powerMax: () -> Int?,
    private val writeSmart: (Int) -> Boolean,
    private val writeSport: (Int) -> Boolean,
    private val waitForFirmware: (Long) -> Unit,
) {
    enum class Mode { STANDARD, FAST, TURBO }
    enum class Reason { UNAVAILABLE, BUSY, UNPLUGGED, NORMAL_USB, FAST_ONLY, READY, RECOVER }

    data class Snapshot(val mode: Mode? = null, val reason: Reason = Reason.UNAVAILABLE) {
        fun allows(target: Mode): Boolean = when (reason) {
            Reason.READY -> true
            Reason.FAST_ONLY -> target != Mode.TURBO
            Reason.NORMAL_USB, Reason.UNPLUGGED, Reason.RECOVER -> target == Mode.STANDARD
            else -> false
        }
    }

    data class Input(val kind: Int?, val maxWatts: Int?, val microvolts: Int?, val microamps: Int?) {
        val watts: Double?
            get() {
                val uv = microvolts?.takeIf { it > 0 } ?: return null
                val ua = microamps?.takeIf { it > 0 } ?: return null
                return uv.toDouble() * ua / 1e12
            }
    }

    private fun state(): Snapshot {
        val mask = smart() ?: return Snapshot()
        if (mask != 0 && mask != 8) return Snapshot(reason = Reason.BUSY)
        val sportMode = sport() ?: return Snapshot()
        val mode = when {
            sportMode == 0 && mask == 0 -> Mode.STANDARD
            sportMode == 0 && mask == 8 -> Mode.FAST
            sportMode == 1 && mask == 8 -> Mode.TURBO
            sportMode == 1 && mask == 0 -> return Snapshot(reason = Reason.RECOVER)
            else -> return Snapshot(reason = Reason.BUSY)
        }
        if (!online()) return Snapshot(mode, Reason.UNPLUGGED)
        // The wired driver classifies verified PPS as TURBE below 50 W and SUPER
        // at or above it. A second 50 W test would reject every stable TURBE.
        // FLASH alone does not establish the adapter rating. Never infer capability
        // from instantaneous USB power or Android's charging current limit.
        val reason = when (chargerType()) {
            3, 4 -> Reason.READY
            2 -> if ((powerMax() ?: 0) >= 50) Reason.READY else Reason.FAST_ONLY
            1 -> Reason.FAST_ONLY
            else -> Reason.NORMAL_USB
        }
        return Snapshot(mode, reason)
    }

    private fun confirm(expected: Mode): Snapshot {
        repeat(5) {
            waitForFirmware(250L)
            val now = state()
            if (now.mode == expected || now.reason == Reason.BUSY) return now
        }
        return state()
    }

    fun update(target: Mode?, bypassPending: Boolean): Snapshot {
        if (bypassPending) return Snapshot(reason = Reason.BUSY)
        var current = state()
        if (target == null || current.mode == target || !current.allows(target)) return current

        // Drop sport before clearing the boost bit. Never overwrite an unknown mask.
        if (current.mode == Mode.TURBO || current.reason == Reason.RECOVER) {
            val next = if (current.reason == Reason.RECOVER) Mode.STANDARD else Mode.FAST
            if (!writeSport(0)) return state()
            current = confirm(next)
            if (current.mode != next || current.mode == target || !current.allows(target)) return current
        }
        if (target == Mode.STANDARD) {
            if (current.mode != Mode.FAST || !writeSmart(0x8)) return state()
            return confirm(Mode.STANDARD)
        }

        val fromStandard = current.mode == Mode.STANDARD
        if (fromStandard) {
            if (!writeSmart(0x9)) return state()
            current = confirm(Mode.FAST)
            if (current.mode != Mode.FAST) return current
        }
        if (target == Mode.FAST) return current

        // Recheck power and ownership between the two independent firmware writes.
        val ready = state()
        if (ready.mode == Mode.FAST && ready.allows(Mode.TURBO) && writeSport(1)) {
            val result = confirm(Mode.TURBO)
            if (result.mode == Mode.TURBO) return result
        }
        // Only unwind our own first step when the firmware still reports plain Fast.
        val actual = state()
        if (fromStandard && actual.mode == Mode.FAST && writeSmart(0x8)) {
            return confirm(Mode.STANDARD)
        }
        return actual
    }
}

/*
 * SPDX-License-Identifier: Apache-2.0
 */
package co.aospa.xiaomiparts.charging

import co.aospa.xiaomiparts.charging.ChargeSpeed.Mode
import co.aospa.xiaomiparts.charging.ChargeSpeed.Snapshot
import co.aospa.xiaomiparts.charging.SmartCharge.State

/** Serialized with SmartCharge. A speed preference lives only for this cable session. */
internal class BypassSession(
    private val charge: SmartCharge,
    private val speed: (Mode?) -> Snapshot,
) {
    private var paused: Mode? = null

    private fun Snapshot.boost() = mode?.takeIf { it != Mode.STANDARD && allows(it) }

    // A recognized boost is a mode we can pause. Other smart_chg masks stay unavailable.
    fun display(state: State, snapshot: Snapshot): State =
        if (state == State.UNAVAILABLE && snapshot.boost() != null) State.OFF else state

    fun update(
        supported: Boolean,
        owned: Boolean,
        enable: Boolean?,
        disconnected: Boolean,
        sameCable: () -> Boolean,
        saveOwned: (Boolean) -> Boolean,
    ): State {
        if (disconnected || !supported || !sameCable()) paused = null
        if (enable == true && supported && !owned && !disconnected && sameCable()) {
            val previous = speed(null).boost()
            if (previous != null) {
                // Clear sport first, then boost. Wait for both firmware readbacks.
                if (speed(Mode.STANDARD).mode != Mode.STANDARD) return charge.state()
                paused = previous
            }
        }
        val request = if (enable == true && (disconnected || !sameCable())) null else enable
        val result = charge.update(supported, owned, request, disconnected, saveOwned)
        if (result == State.ON && sameCable()) return result

        val previous = paused
        paused = null
        if (previous != null && owned && enable == false && !disconnected &&
            result == State.OFF && sameCable()) {
            val current = speed(null)
            // Never replay a boost after unplug, restart, a changed profile or loss of capability.
            if (current.mode == Mode.STANDARD && current.allows(previous) && sameCable()) {
                speed(previous)
            }
        }
        return result
    }
}

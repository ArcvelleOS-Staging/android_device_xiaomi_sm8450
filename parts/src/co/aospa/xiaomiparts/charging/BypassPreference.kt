/*
 * SPDX-License-Identifier: Apache-2.0
 */
package co.aospa.xiaomiparts.charging

import android.content.Context
import android.util.AttributeSet
import androidx.preference.SwitchPreferenceCompat
import co.aospa.xiaomiparts.R
import co.aospa.xiaomiparts.charging.SmartCharge.State

class BypassPreference(context: Context, attrs: AttributeSet) : SwitchPreferenceCompat(context, attrs) {
    private val listener: (State) -> Unit = { state ->
        isVisible = state != State.UNAVAILABLE
        isEnabled = state == State.ON || state == State.OFF
        isChecked = state == State.ON
        setSummary(if (state == State.UNPLUGGED) R.string.bypass_connect else R.string.bypass_summary)
    }

    init {
        isVisible = false
        setOnPreferenceChangeListener { _, enabled ->
            BypassCharging.setEnabled(enabled as Boolean)
            false // Only change the switch after the firmware confirms it.
        }
    }

    override fun onAttached() {
        super.onAttached()
        BypassCharging.observe(listener)
    }

    override fun onDetached() {
        BypassCharging.stopObserving(listener)
        super.onDetached()
    }
}

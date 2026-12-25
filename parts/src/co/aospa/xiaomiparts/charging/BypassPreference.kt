/*
 * SPDX-License-Identifier: Apache-2.0
 */
package co.aospa.xiaomiparts.charging

import android.content.Context
import android.util.AttributeSet
import co.aospa.xiaomiparts.R
import co.aospa.xiaomiparts.charging.SmartCharge.State
import com.android.settingslib.widget.MainSwitchPreference

class BypassPreference(context: Context, attrs: AttributeSet) : MainSwitchPreference(context, attrs) {
    private val listener: (State) -> Unit = { state ->
        isVisible = BypassCharging.availableOnDevice
        isEnabled = !BypassCharging.changingSpeed && (state == State.ON || state == State.OFF)
        isChecked = state == State.ON
        setSummary(when (state) {
            State.UNPLUGGED -> R.string.bypass_connect
            State.UNAVAILABLE -> when (BypassCharging.speed.mode) {
                ChargeSpeed.Mode.FAST, ChargeSpeed.Mode.TURBO -> R.string.bypass_use_standard
                else -> R.string.bypass_unavailable
            }
            State.ON -> R.string.bypass_active
            State.OFF -> R.string.bypass_summary
        })
    }

    init {
        isVisible = BypassCharging.availableOnDevice
        isEnabled = false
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

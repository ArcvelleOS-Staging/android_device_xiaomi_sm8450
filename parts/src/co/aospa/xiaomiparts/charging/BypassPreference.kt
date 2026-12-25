/*
 * SPDX-License-Identifier: Apache-2.0
 */
package co.aospa.xiaomiparts.charging

import android.content.Context
import android.util.AttributeSet
import androidx.preference.Preference
import co.aospa.xiaomiparts.R
import co.aospa.xiaomiparts.charging.SmartCharge.State
import com.android.settingslib.widget.MainSwitchPreference

class BypassPreference(context: Context, attrs: AttributeSet) : MainSwitchPreference(context, attrs) {
    private val listener: (State) -> Unit = { state ->
        isVisible = BypassCharging.availableOnDevice
        isEnabled = !BypassCharging.changingMode && (state == State.ON || state == State.OFF)
        isChecked = state == State.ON
        preferenceManager?.findPreference<Preference>("bypass_intro")?.apply {
            setTitle(when {
                BypassCharging.changingMode -> R.string.charging_switching
                state == State.ON -> R.string.bypass_running
                state == State.UNPLUGGED -> R.string.bypass_connect
                state == State.UNAVAILABLE -> R.string.bypass_unavailable
                else -> R.string.bypass_intro_title
            })
            setSummary(if (state == State.ON) R.string.bypass_active else R.string.bypass_intro)
        }
        setSummary(if (BypassCharging.changingMode) R.string.charging_switching else when (state) {
            State.UNPLUGGED -> R.string.bypass_connect
            State.UNAVAILABLE -> R.string.bypass_unavailable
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

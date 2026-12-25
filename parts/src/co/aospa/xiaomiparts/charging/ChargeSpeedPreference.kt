/*
 * SPDX-License-Identifier: Apache-2.0
 */
package co.aospa.xiaomiparts.charging

import android.content.Context
import android.util.AttributeSet
import androidx.preference.SwitchPreferenceCompat
import co.aospa.xiaomiparts.R
import co.aospa.xiaomiparts.charging.ChargeSpeed.Status

class ChargeSpeedPreference(context: Context, attrs: AttributeSet) : SwitchPreferenceCompat(context, attrs) {
    private val listener: (SmartCharge.State) -> Unit = {
        val status = BypassCharging.speed
        isEnabled = status == Status.STANDARD || status == Status.BOOST
        isChecked = status == Status.BOOST
        setSummary(when (status) {
            Status.STANDARD -> R.string.charge_speed_hint
            Status.BOOST -> R.string.charge_speed_active
            Status.UNPLUGGED -> R.string.bypass_connect
            Status.UNAVAILABLE -> R.string.bypass_unavailable
            Status.BUSY -> R.string.charge_speed_locked
        })
    }

    init {
        isEnabled = false
        isVisible = BypassCharging.availableOnDevice
        setOnPreferenceChangeListener { _, enabled ->
            BypassCharging.setBoost(enabled as Boolean)
            false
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

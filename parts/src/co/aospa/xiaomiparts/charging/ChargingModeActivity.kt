/*
 * SPDX-License-Identifier: Apache-2.0
 */
package co.aospa.xiaomiparts.charging

import android.os.Bundle
import androidx.preference.Preference
import co.aospa.xiaomiparts.R
import co.aospa.xiaomiparts.charging.ChargeSpeed.Mode
import co.aospa.xiaomiparts.charging.ChargeSpeed.Reason
import com.android.settingslib.collapsingtoolbar.CollapsingToolbarBaseActivity
import com.android.settingslib.widget.ExpressiveDesignEnabledProvider
import com.android.settingslib.widget.SelectorWithWidgetPreference
import com.android.settingslib.widget.SettingsBasePreferenceFragment

class ChargingModeActivity : CollapsingToolbarBaseActivity(), ExpressiveDesignEnabledProvider {
    override fun isExpressiveDesignEnabled() = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!BypassCharging.availableOnDevice) {
            finish()
            return
        }
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(com.android.settingslib.collapsingtoolbar.R.id.content_frame, ChargingModeFragment())
                .commit()
        }
    }
}

class ChargingModeFragment : SettingsBasePreferenceFragment() {
    private lateinit var status: Preference
    private lateinit var choices: Map<Mode, SelectorWithWidgetPreference>
    private val listener: (SmartCharge.State) -> Unit = {
        val speed = BypassCharging.speed
        status.setSummary(when (speed.reason) {
            Reason.UNAVAILABLE -> R.string.charging_unavailable
            Reason.BUSY -> R.string.charging_busy
            Reason.UNPLUGGED -> R.string.charging_unplugged
            Reason.NORMAL_USB -> R.string.charging_normal_usb
            Reason.FAST_ONLY -> R.string.charging_fast_only
            Reason.READY -> R.string.charging_ready
            Reason.RECOVER -> R.string.charging_recover
        })
        for ((mode, row) in choices) {
            row.isChecked = speed.mode == mode
            row.isEnabled = !BypassCharging.changingSpeed && speed.allows(mode)
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResource(R.xml.charging_mode)
        status = requireNotNull(findPreference<Preference>("charger_status"))
        choices = Mode.values().associateWith { mode ->
            requireNotNull(findPreference<SelectorWithWidgetPreference>(mode.name)).apply {
                setOnClickListener {
                    if (!isChecked) BypassCharging.setSpeed(mode)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        BypassCharging.observe(listener)
    }

    override fun onPause() {
        BypassCharging.stopObserving(listener)
        super.onPause()
    }
}

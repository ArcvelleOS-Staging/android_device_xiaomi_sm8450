/*
 * SPDX-License-Identifier: Apache-2.0
 */
package co.aospa.xiaomiparts.charging

import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
    private lateinit var input: Preference
    private val main = Handler(Looper.getMainLooper())
    private var generation = 0
    private val poll = Runnable { sample(generation) }
    private lateinit var choices: Map<Mode, SelectorWithWidgetPreference>
    private val listener: (SmartCharge.State) -> Unit = { updateChoices() }

    private fun updateChoices() {
        val speed = BypassCharging.speed
        val selected = speed.mode?.let { choices[it]?.title }
        status.title = when {
            BypassCharging.changingMode -> getString(R.string.charging_switching)
            selected == null -> getString(R.string.charging_status)
            else -> getString(R.string.charging_selected, selected)
        }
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
            row.isEnabled = !BypassCharging.changingMode && speed.allows(mode)
        }
    }

    private fun sample(token: Int) {
        BypassCharging.sampleInput { reading ->
            if (token != generation) return@sampleInput
            updateChoices()
            input.isVisible = reading != null
            if (reading != null) {
                val kind = when (reading.kind) {
                    0 -> R.string.wired_normal
                    1 -> R.string.wired_fast
                    2 -> R.string.wired_flash
                    3 -> R.string.wired_turbo
                    4 -> R.string.wired_super
                    else -> R.string.wired_unknown
                }
                val capability = reading.maxWatts?.takeIf { it > 0 }?.let {
                    getString(R.string.wired_capability, it)
                } ?: getString(R.string.wired_no_capability)
                val power = reading.watts?.let {
                    getString(R.string.wired_power, it)
                } ?: getString(R.string.wired_no_power)
                input.summary = getString(R.string.wired_reading, getString(kind), capability, power)
            }
            main.postDelayed(poll, 5000L)
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResource(R.xml.charging_mode)
        status = requireNotNull(findPreference<Preference>("charger_status"))
        input = requireNotNull(findPreference<Preference>("wired_input"))
        input.isVisible = false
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
        sample(++generation)
    }

    override fun onPause() {
        generation++
        main.removeCallbacks(poll)
        BypassCharging.stopObserving(listener)
        super.onPause()
    }
}

/*
 * SPDX-License-Identifier: Apache-2.0
 */
package co.aospa.xiaomiparts.charging

import android.os.Bundle
import co.aospa.xiaomiparts.R
import com.android.settingslib.collapsingtoolbar.CollapsingToolbarBaseActivity
import com.android.settingslib.widget.ExpressiveDesignEnabledProvider
import com.android.settingslib.widget.SettingsBasePreferenceFragment

class BypassChargingActivity : CollapsingToolbarBaseActivity(), ExpressiveDesignEnabledProvider {
    override fun isExpressiveDesignEnabled() = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!BypassCharging.availableOnDevice) {
            finish()
            return
        }
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(com.android.settingslib.collapsingtoolbar.R.id.content_frame, BypassChargingFragment())
                .commit()
        }
    }
}

class BypassChargingFragment : SettingsBasePreferenceFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResource(R.xml.bypass_charging)
    }
}

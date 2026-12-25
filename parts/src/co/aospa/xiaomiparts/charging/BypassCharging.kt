/*
 * SPDX-License-Identifier: Apache-2.0
 */
package co.aospa.xiaomiparts.charging

import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.UserHandle
import android.system.ErrnoException
import android.system.OsConstants
import android.util.Log
import android.widget.Toast
import co.aospa.xiaomiparts.R
import co.aospa.xiaomiparts.charging.SmartCharge.State
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

class XiaomiParts : Application() {
    override fun onCreate() {
        super.onCreate()
        if (BypassCharging.availableOnDevice) {
            BypassCharging.start(this)
        }
    }
}

/** Private endpoint for clients sharing the system UID. */
class BypassReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "org.yasvara.pentas.action.BYPASS_CHARGING") return
        if (intent.hasExtra("enabled")) {
            BypassCharging.setEnabled(intent.getBooleanExtra("enabled", false))
        } else {
            BypassCharging.refresh()
        }
    }
}

internal object BypassCharging {
    private const val TAG = "BypassCharging"
    private const val STATUS = "org.yasvara.pentas.action.BYPASS_STATUS"
    private val node = File("/sys/class/qcom-battery/smart_chg")
    val availableOnDevice = UserHandle.myUserId() == UserHandle.USER_SYSTEM &&
        (Build.DEVICE == "marble" || Build.DEVICE == "marblein")
    private val sport = File("/sys/class/qcom-battery/sport_mode")
    private val usb = File("/sys/class/power_supply/usb/online")
    private val suspended = File("/sys/class/qcom-battery/input_suspend")
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val listeners = mutableSetOf<(State) -> Unit>()
    private lateinit var app: Context
    private var current = State.UNAVAILABLE
    var speed = ChargeSpeed.Status.UNAVAILABLE
        private set

    private fun online() = readInt(usb) == 1 && readInt(suspended) == 0

    private val speedControl = ChargeSpeed(
        read = { readInt(node) },
        online = ::online,
        standardProfile = { readInt(sport) == 0 },
        write = { command ->
            try {
                node.writeText(command.toString())
                true
            } catch (e: IOException) {
                Log.w(TAG, "Could not confirm charge speed request", e)
                false
            }
        },
        waitForFirmware = SystemClock::sleep,
    )

    private val charge = SmartCharge(
        read = { readInt(node) },
        canEnable = ::online,
        write = { command ->
            // The tile and game overlay can be used without visiting Settings.
            if (command == 3) main.post {
                Toast.makeText(app, R.string.bypass_caution, Toast.LENGTH_LONG).show()
            }
            try {
                node.writeText(command.toString())
                true
            } catch (e: IOException) {
                // The driver can time out after sending the command. Verify by reading back.
                Log.w(TAG, "Charging request was not acknowledged", e)
                (e.cause as? ErrnoException)?.errno == OsConstants.ETIMEDOUT
            }
        },
        waitForFirmware = SystemClock::sleep,
        uptimeMs = SystemClock::uptimeMillis,
        scheduleRefresh = { delay -> main.postDelayed({ refresh() }, delay) },
    )

    private fun readInt(file: File): Int? = try {
        file.readText().trim().toIntOrNull()
    } catch (e: IOException) {
        Log.w(TAG, "Cannot read ${file.name}", e)
        null
    }

    fun start(context: Context) {
        app = context
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_POWER_DISCONNECTED -> refresh(release = true)
                    Intent.ACTION_POWER_CONNECTED, Intent.ACTION_LOCKED_BOOT_COMPLETED -> refresh()
                }
            }
        }, IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_LOCKED_BOOT_COMPLETED)
        }, Context.RECEIVER_NOT_EXPORTED)
        refresh()
        // A boot-time probe may precede init fixing ownership on the class attribute.
        main.postDelayed({ refresh() }, 5000L)
    }

    fun observe(listener: (State) -> Unit) {
        listeners.add(listener)
        listener(current)
        refresh()
    }

    fun stopObserving(listener: (State) -> Unit) {
        listeners.remove(listener)
    }

    fun refresh(release: Boolean = false) = update(null, release)

    fun setEnabled(enable: Boolean) = update(enable, false)

    fun setBoost(enabled: Boolean) = update(null, false, enabled)

    private fun update(enable: Boolean?, release: Boolean, boost: Boolean? = null) {
        if (!::app.isInitialized) return
        worker.execute {
            val readable = node.canRead()
            val writable = node.canWrite()
            val supported = readable && writable
            if (!supported) Log.w(TAG, "smart_chg readable=$readable writable=$writable")
            val mode = if (supported) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
            for (type in listOf(BypassTile::class.java, BypassReceiver::class.java)) {
                val component = ComponentName(app, type)
                if (app.packageManager.getComponentEnabledSetting(component) != mode) {
                    app.packageManager.setComponentEnabledSetting(component, mode, PackageManager.DONT_KILL_APP)
                }
            }
            val prefs = app.getSharedPreferences("bypass", Context.MODE_PRIVATE)
            val result = charge.update(supported, prefs.getBoolean("owned", false), enable, release) {
                // Remember only that we need to resume on disconnect or process restart.
                prefs.edit().putBoolean("owned", it).commit()
            }
            val pending = prefs.getBoolean("owned", false)
            val status = if (supported) speedControl.update(boost, pending)
                else ChargeSpeed.Status.UNAVAILABLE
            val finalState = if (boost != null && supported) charge.state() else result
            if (supported && finalState == State.UNAVAILABLE) {
                Log.i(TAG, "Bypass unavailable, charge mode=$status")
            }
            main.post {
                speed = status
                current = finalState
                if (boost != null && status != (if (boost) ChargeSpeed.Status.BOOST
                        else ChargeSpeed.Status.STANDARD)) {
                    Toast.makeText(app, R.string.charge_speed_failed, Toast.LENGTH_SHORT).show()
                }
                listeners.toList().forEach { it(finalState) }
                app.sendBroadcastAsUser(Intent(STATUS).setPackage("org.yasvara.pentas").apply {
                    addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY)
                    if (finalState != State.UNAVAILABLE) putExtra("enabled", finalState == State.ON)
                }, UserHandle.SYSTEM)
                if (enable != null && (result == State.UNAVAILABLE || (result == State.ON) != enable)) {
                    val msg = if (result == State.UNPLUGGED) R.string.bypass_connect else R.string.bypass_failed
                    Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

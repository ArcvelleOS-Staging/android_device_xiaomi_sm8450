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
    private val chargerType = File("/sys/class/qcom-battery/quick_charge_type")
    private val powerMax = File("/sys/class/qcom-battery/power_max")
    private val usb = File("/sys/class/power_supply/usb/online")
    private val usbVoltage = File("/sys/class/power_supply/usb/voltage_now")
    private val usbCurrent = File("/sys/class/power_supply/usb/current_now")
    private val suspended = File("/sys/class/qcom-battery/input_suspend")
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val listeners = mutableSetOf<(State) -> Unit>()
    private lateinit var app: Context
    private var current = State.UNAVAILABLE
    var speed = ChargeSpeed.Snapshot()
        private set
    var changingMode = false
        private set

    private fun online() = readInt(usb) == 1 && readInt(suspended) == 0

    private fun writeMode(file: File, value: Int): Boolean = try {
        file.writeText(value.toString())
        true
    } catch (e: IOException) {
        Log.w(TAG, "Cannot confirm " + file.name, e)
        false
    }

    private val speedControl = ChargeSpeed(
        smart = { readInt(node) },
        sport = { readInt(sport) },
        online = ::online,
        chargerType = { readInt(chargerType) },
        powerMax = { readInt(powerMax) },
        writeSmart = { writeMode(node, it) },
        writeSport = { writeMode(sport, it) },
        waitForFirmware = SystemClock::sleep,
    )

    private val charge = SmartCharge(
        read = { readInt(node) },
        canEnable = { online() && readInt(sport) == 0 },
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

    @Volatile private var cableGeneration = 0L
    private val session = BypassSession(charge) { target ->
        readSpeed(target, true, app.getSharedPreferences("bypass", Context.MODE_PRIVATE)
            .getBoolean("owned", false))
    }

    private fun readInt(file: File): Int? = try {
        file.readText().trim().toIntOrNull()
    } catch (e: IOException) {
        Log.w(TAG, "Cannot read ${file.name}", e)
        null
    }

    fun start(context: Context) {
        app = context
        for (type in listOf(BypassChargingActivity::class.java, ChargingModeActivity::class.java)) {
            val screen = ComponentName(app, type)
            if (app.packageManager.getComponentEnabledSetting(screen) !=
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                app.packageManager.setComponentEnabledSetting(screen,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            }
        }
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_POWER_DISCONNECTED -> refresh(release = true)
                    Intent.ACTION_LOCKED_BOOT_COMPLETED -> refresh()
                    Intent.ACTION_POWER_CONNECTED -> {
                        refresh()
                        // Recheck after the adapter and phone have negotiated the supply.
                        main.postDelayed({ refresh() }, 2500L)
                        main.postDelayed({ refresh() }, 8000L)
                    }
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

    fun setEnabled(enable: Boolean) {
        if (!::app.isInitialized || changingMode) return
        changingMode = true
        listeners.toList().forEach { it(current) }
        update(enable, false)
    }

    private fun readSpeed(target: ChargeSpeed.Mode?, supported: Boolean, owned: Boolean) =
        if (supported && sport.canRead() && sport.canWrite()) {
            speedControl.update(target, owned)
        } else ChargeSpeed.Snapshot()

    // UI-only poll. Do not run bypass recovery, rebroadcast status or issue writes.
    fun sampleInput(callback: (ChargeSpeed.Input?) -> Unit) {
        worker.execute {
            val owned = app.getSharedPreferences("bypass", Context.MODE_PRIVATE).getBoolean("owned", false)
            val snapshot = readSpeed(null, node.canRead() && node.canWrite(), owned)
            val input = if (readInt(usb) == 1) {
                ChargeSpeed.Input(
                    readInt(chargerType), readInt(powerMax),
                    usbVoltage.takeIf { it.canRead() }?.let(::readInt),
                    usbCurrent.takeIf { it.canRead() }?.let(::readInt),
                )
            } else null
            main.post {
                if (!changingMode) speed = snapshot
                callback(input)
            }
        }
    }

    fun setSpeed(target: ChargeSpeed.Mode) {
        if (!::app.isInitialized || changingMode || !speed.allows(target)) return
        changingMode = true
        listeners.toList().forEach { it(current) }
        update(null, false, target)
    }

    private fun update(enable: Boolean?, release: Boolean, target: ChargeSpeed.Mode? = null) {
        if (!::app.isInitialized) return
        if (release) cableGeneration++
        val generation = cableGeneration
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
            val result = session.update(
                supported, prefs.getBoolean("owned", false), enable, release,
                sameCable = { generation == cableGeneration },
            ) {
                // Remember only that we need to resume on disconnect or process restart.
                prefs.edit().putBoolean("owned", it).commit()
            }
            val snapshot = readSpeed(target, supported, prefs.getBoolean("owned", false))
            val finalState = session.display(if (supported) charge.state() else result, snapshot)
            main.post {
                if (enable != null || target != null) changingMode = false
                if (target != null) {
                    if (snapshot.mode != target) {
                        Toast.makeText(app, R.string.charging_failed, Toast.LENGTH_SHORT).show()
                    }
                    main.postDelayed({ refresh() }, 2500L)
                }
                speed = snapshot
                current = finalState
                listeners.toList().forEach { it(finalState) }
                app.sendBroadcastAsUser(Intent(STATUS).setPackage("org.yasvara.pentas").apply {
                    addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY)
                    if (finalState != State.UNAVAILABLE) putExtra("enabled", finalState == State.ON)
                }, UserHandle.SYSTEM)
                if (enable != null && (finalState == State.UNAVAILABLE || (finalState == State.ON) != enable)) {
                    val msg = if (finalState == State.UNPLUGGED) R.string.bypass_connect else R.string.bypass_failed
                    Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

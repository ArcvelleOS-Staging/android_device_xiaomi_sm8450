/*
 * Copyright (C) 2023 Paranoid Android
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package co.aospa.keyhandler

import android.content.Context
import android.hardware.fingerprint.FingerprintManager
import android.view.KeyEvent
import android.util.Log

import com.android.internal.os.DeviceKeyHandler

class KeyHandler(
    private val context: Context
) : DeviceKeyHandler {

    private val fpDoubleTapHandler by lazy {
        if (context.getSystemService(FingerprintManager::class.java)?.isPowerbuttonFps == true)
            FpDoubleTapHandler(context) else null
    }

    override fun handleKeyEvent(event: KeyEvent): KeyEvent? {
        return when {
            isFpDoubleTap(event) -> {
                fpDoubleTapHandler?.handleEvent(event)
                dlog("handled fp double tap event: $event")
                null
            }
            else -> event
        }
    }

    private fun isFpDoubleTap(event: KeyEvent) =
        FP_DOUBLE_TAP_SCANCODES[event.device?.name] == event.scanCode

    companion object {
        private const val TAG = "XiaomiKeyHandler"
        private val FP_DOUBLE_TAP_SCANCODES = mapOf(
            "uinput-fpc" to 106,
            "uinput-goodix" to 306,
        )

        fun dlog(msg: String) {
            if (Log.isLoggable(TAG, Log.DEBUG)) {
                Log.d(TAG, msg)
            }
        }
    }

}

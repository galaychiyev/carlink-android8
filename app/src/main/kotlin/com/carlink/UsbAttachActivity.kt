package com.carlink

import android.app.Activity
import android.os.Bundle
import com.carlink.logging.logInfo

/**
 * Receives USB_DEVICE_ATTACHED for the adapter instead of [MainActivity].
 *
 * The adapter re-enumerates on USB several times while CarPlay starts. When MainActivity held
 * the intent filter, Android brought it to the front on every attach — covering the head
 * unit's reverse-camera view. This invisible activity forwards the event to a running
 * MainActivity without moving it, and only starts the app when it is not running at all — after
 * the reverse camera is closed, if it is open at that moment (see [AutoStart]).
 */
class UsbAttachActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val main = MainActivity.current?.get()
        if (main != null && !main.isFinishing && !main.isDestroyed) {
            logInfo("[USB] Adapter attached — notifying running app (stays in background)", tag = "MAIN")
            main.onUsbAttached()
        } else {
            AutoStart.openApp(this, "Adapter attached")
        }
        finish()
        overridePendingTransition(0, 0)
    }
}

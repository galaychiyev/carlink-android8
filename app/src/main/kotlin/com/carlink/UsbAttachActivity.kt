package com.carlink

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.carlink.logging.logInfo

/**
 * Receives USB_DEVICE_ATTACHED for the adapter instead of [MainActivity].
 *
 * The adapter re-enumerates on USB several times while CarPlay starts. When MainActivity held
 * the intent filter, Android brought it to the front on every attach — covering the head
 * unit's reverse-camera view. This invisible activity forwards the event to a running
 * MainActivity without moving it, and only starts the app when it is not running at all.
 */
class UsbAttachActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val main = MainActivity.current?.get()
        if (main != null && !main.isFinishing && !main.isDestroyed) {
            logInfo("[USB] Adapter attached — notifying running app (stays in background)", tag = "MAIN")
            main.onUsbAttached()
        } else {
            logInfo("[USB] Adapter attached — app not running, starting it", tag = "MAIN")
            startActivity(
                Intent(this, MainActivity::class.java).apply {
                    action = Intent.ACTION_MAIN
                    addCategory(Intent.CATEGORY_LAUNCHER)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
            )
        }
        finish()
        overridePendingTransition(0, 0)
    }
}

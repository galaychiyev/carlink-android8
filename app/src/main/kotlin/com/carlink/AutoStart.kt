package com.carlink

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.carlink.logging.logInfo
import com.carlink.logging.logWarn
import com.carlink.platform.CameraInUse

/**
 * Opening the app by itself: when the head unit boots and when the adapter appears on USB. One
 * user setting (App Control) covers both, so "off" (the default) really means the app never opens on its own.
 */
object AutoStart {
    private const val PREFS = "carlink_autostart"
    private const val KEY_ENABLED = "enabled"

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(
        context: Context,
        enabled: Boolean,
    ) {
        logInfo("[AUTOSTART] Set to $enabled", tag = "MAIN")
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    /** Open the app unless it is switched off or already running; waits for the reverse camera. */
    fun openApp(
        context: Context,
        reason: String,
    ) {
        val app = context.applicationContext
        if (!isEnabled(app)) {
            logInfo("[AUTOSTART] $reason: switched off, not opening the app", tag = "MAIN")
            return
        }
        logInfo("[AUTOSTART] $reason: opening the app", tag = "MAIN")
        CameraInUse.runWhenFree(app) {
            // Boot and USB can both get here, and the user may have opened the app meanwhile.
            if (isRunning()) return@runWhenFree
            try {
                app.startActivity(
                    Intent(app, MainActivity::class.java).apply {
                        action = Intent.ACTION_MAIN
                        addCategory(Intent.CATEGORY_LAUNCHER)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    },
                )
            } catch (@Suppress("TooGenericExceptionCaught") e: RuntimeException) {
                logWarn("[AUTOSTART] Could not open the app: ${e.message}", tag = "MAIN")
            }
        }
    }

    private fun isRunning(): Boolean = MainActivity.current?.get()?.let { !it.isFinishing && !it.isDestroyed } ?: false

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** Head unit finished booting. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == QUICK_BOOT) {
            AutoStart.openApp(context, "Head unit started")
        }
    }

    private companion object {
        /** Sent instead of BOOT_COMPLETED by some vendor "fast boot" firmwares. */
        const val QUICK_BOOT = "android.intent.action.QUICKBOOT_POWERON"
    }
}

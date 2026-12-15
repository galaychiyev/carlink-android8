package com.carlink.usb

import android.os.SystemClock
import com.carlink.logging.logWarn

/**
 * Recognises an adapter that keeps dropping off USB (weak cable, port or power).
 *
 * A normal start re-enumerates a few times; a faulty connection was measured at 8-12 drops a
 * minute. [LIMIT] drops within [WINDOW_MS] raise the warning, and it stays until the adapter has
 * been quiet for [WINDOW_MS].
 */
class UsbDropDetector {
    private val drops = ArrayDeque<Long>()
    private var unstable = false

    /** @return true when this drop has just turned the connection unstable. */
    @Synchronized
    fun onDrop(now: Long): Boolean {
        val before = isUnstable(now)
        drops.addLast(now)
        if (drops.size >= LIMIT) unstable = true
        return unstable && !before
    }

    @Synchronized
    fun isUnstable(now: Long): Boolean {
        while (drops.isNotEmpty() && now - drops.first() > WINDOW_MS) drops.removeFirst()
        if (drops.isEmpty()) unstable = false
        return unstable
    }

    companion object {
        const val WINDOW_MS = 60_000L
        const val LIMIT = 6
    }
}

/** Process-wide [UsbDropDetector] fed by the detach broadcast and read by the dashboard. */
object UsbStability {
    private val detector = UsbDropDetector()

    val isUnstable: Boolean
        get() = detector.isUnstable(SystemClock.elapsedRealtime())

    fun onAdapterDetached() {
        if (detector.onDrop(SystemClock.elapsedRealtime())) {
            logWarn("[USB] Adapter keeps disconnecting: check the cable, USB port or power", tag = "USB")
        }
    }
}

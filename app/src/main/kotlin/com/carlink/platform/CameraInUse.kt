package com.carlink.platform

import android.content.Context
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.carlink.logging.logInfo
import com.carlink.logging.logWarn

/**
 * Knows whether any app on the head unit (in practice: the reverse camera) has a camera open, so
 * Carlink does not start on top of it. Uses the system's camera availability callback, which
 * needs no permission. Head units that show the camera outside Android's camera service are not
 * visible here; then nothing changes compared to not having this check.
 *
 * Main thread only.
 */
object CameraInUse {
    private const val TAG = "CAMERA"

    /** The system reports the current state right after registration; allow it this long. */
    private const val INITIAL_STATE_MS = 400L

    /** The camera must stay closed this long, so a quick close/open does not count as "done". */
    private const val SETTLE_MS = 1_000L
    private const val POLL_MS = 250L

    /** A camera that never closes (e.g. a dashcam app) must not block the app forever. */
    private const val MAX_WAIT_MS = 120_000L

    private val handler = Handler(Looper.getMainLooper())
    private val openCameras = mutableSetOf<String>()
    private var registered = false
    private var waiting = false

    /** Start watching (once per process). Every open/close is logged for diagnosis. */
    fun watch(context: Context) {
        if (registered) return
        registered = true
        try {
            val manager = context.applicationContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
            manager.registerAvailabilityCallback(
                object : CameraManager.AvailabilityCallback() {
                    override fun onCameraUnavailable(cameraId: String) {
                        if (openCameras.add(cameraId)) logInfo("[CAMERA] Camera $cameraId opened by an app", tag = TAG)
                    }

                    override fun onCameraAvailable(cameraId: String) {
                        if (openCameras.remove(cameraId)) logInfo("[CAMERA] Camera $cameraId closed", tag = TAG)
                    }
                },
                handler,
            )
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            // Vendor camera services can be broken or missing; the app must start regardless.
            logWarn("[CAMERA] Cannot watch cameras: ${e.message}", tag = TAG)
        }
    }

    /**
     * Run [action] once no camera is open (right away in the usual case). Calls made while one is
     * already waiting are dropped: the adapter can attach several times in that period.
     */
    fun runWhenFree(
        context: Context,
        action: () -> Unit,
    ) {
        // Android 10+ refuses to start an activity later from the background, so don't wait there.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            action()
            return
        }
        if (waiting) return
        waiting = true
        watch(context)
        val startedAt = SystemClock.elapsedRealtime()
        handler.postDelayed({ poll(startedAt, freeSince = null, sawOpen = false, action) }, INITIAL_STATE_MS)
    }

    private fun poll(
        startedAt: Long,
        freeSince: Long?,
        sawOpen: Boolean,
        action: () -> Unit,
    ) {
        val now = SystemClock.elapsedRealtime()
        val open = openCameras.isNotEmpty()
        if (open && !sawOpen) logInfo("[CAMERA] Camera is in use, holding back the app start", tag = TAG)
        val free = if (open) null else freeSince ?: now
        val settled = free != null && (!sawOpen || now - free >= SETTLE_MS)
        val timedOut = now - startedAt >= MAX_WAIT_MS
        if (settled || timedOut) {
            if (timedOut && !settled) logWarn("[CAMERA] Camera still in use, starting anyway", tag = TAG)
            waiting = false
            action()
        } else {
            handler.postDelayed({ poll(startedAt, free, sawOpen || open, action) }, POLL_MS)
        }
    }
}

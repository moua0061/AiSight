package com.CEN4090c.aisight

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Plays one-, two-, and three-pulse vibrations on the Android phone.
 * Decision-making is in [HapticAlertPolicy] so it can be unit-tested on the JVM.
 * Experimental object distances are not verified obstacle warnings.
 */
class DetectionHaptics(context: Context) {
    private val policy = HapticAlertPolicy()

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        (context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)
    }

    @Synchronized
    fun onTrackedObjects(
        objects: List<TrackedObject>,
        frameTimeMs: Long = SystemClock.elapsedRealtime(),
    ) {
        val available = vibrator?.hasVibrator() == true
        val tier = policy.evaluate(
            tracks = objects.map { HapticSample(it.id, it.distanceMeters) },
            frameTimeMs = frameTimeMs,
            vibratorAvailable = available,
        ) ?: return

        // A hardware check is performed before the policy consumes an alert.
        vibrator?.vibrate(VibrationEffect.createWaveform(tier.waveform, -1))
    }

    @Synchronized
    fun reset() = policy.reset()
}

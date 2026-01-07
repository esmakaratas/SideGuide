package com.example.depthcameraapp.accessibility

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.example.depthcameraapp.ml.DetectionResult

/**
 * Titreşim tabanlı geri bildirim sistemi
 * Farklı tehlike seviyelerine göre farklı titreşim desenleri kullanır
 */
class HapticFeedback(context: Context) {

    private val vibrator: Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val vibratorManager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
        vibratorManager.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    }

    // Ayarlar
    var isEnabled = true
    private var lastVibrationTime = 0L
    private var minVibrationInterval = 500L // 500ms

    // Titreşim desenleri
    companion object {
        // Tehlike: Hızlı ve güçlü
        private val DANGER_PATTERN = longArrayOf(0, 100, 50, 100, 50, 200)
        private val DANGER_AMPLITUDES = intArrayOf(0, 255, 0, 255, 0, 255)

        // Uyarı: Orta seviye
        private val WARNING_PATTERN = longArrayOf(0, 150, 100, 150)
        private val WARNING_AMPLITUDES = intArrayOf(0, 180, 0, 180)

        // Bilgi: Hafif
        private val INFO_PATTERN = longArrayOf(0, 100)
        private val INFO_AMPLITUDES = intArrayOf(0, 100)

        // Başarılı: Kısa onay
        private val SUCCESS_PATTERN = longArrayOf(0, 50, 50, 50)
        private val SUCCESS_AMPLITUDES = intArrayOf(0, 150, 0, 100)

        // Sürekli tehlike: Tekrarlayan
        private val CONTINUOUS_DANGER_PATTERN = longArrayOf(0, 100, 100, 100, 100, 100)
        private val CONTINUOUS_DANGER_AMPLITUDES = intArrayOf(0, 255, 0, 200, 0, 255)
    }

    /**
     * Tespit edilen nesneye göre titreşim ver
     */
    fun vibrateForDetection(detection: DetectionResult) {
        if (!isEnabled || !canVibrate()) return

        when (detection.dangerLevel) {
            2 -> vibrateDanger()
            1 -> vibrateWarning()
            0 -> vibrateInfo()
        }
    }

    /**
     * Tehlike titreşimi
     */
    fun vibrateDanger() {
        if (!isEnabled || !canVibrate()) return
        vibrate(DANGER_PATTERN, DANGER_AMPLITUDES)
    }

    /**
     * Uyarı titreşimi
     */
    fun vibrateWarning() {
        if (!isEnabled || !canVibrate()) return
        vibrate(WARNING_PATTERN, WARNING_AMPLITUDES)
    }

    /**
     * Bilgi titreşimi
     */
    fun vibrateInfo() {
        if (!isEnabled || !canVibrate()) return
        vibrate(INFO_PATTERN, INFO_AMPLITUDES)
    }

    /**
     * Başarılı işlem titreşimi
     */
    fun vibrateSuccess() {
        if (!isEnabled || !canVibrate()) return
        vibrate(SUCCESS_PATTERN, SUCCESS_AMPLITUDES)
    }

    /**
     * Sürekli tehlike titreşimi (çok yakın nesne)
     */
    fun vibrateContinuousDanger() {
        if (!isEnabled || !canVibrate()) return
        vibrate(CONTINUOUS_DANGER_PATTERN, CONTINUOUS_DANGER_AMPLITUDES)
    }

    /**
     * Mesafeye göre titreşim şiddeti ayarla
     * Yakın = Güçlü, Uzak = Hafif
     */
    fun vibrateByDistance(distanceMeters: Float) {
        if (!isEnabled || !canVibrate()) return

        val intensity = when {
            distanceMeters < 1.0f -> 255
            distanceMeters < 2.0f -> 200
            distanceMeters < 3.0f -> 150
            distanceMeters < 4.0f -> 100
            else -> 50
        }

        val duration = when {
            distanceMeters < 1.0f -> 200L
            distanceMeters < 2.0f -> 150L
            distanceMeters < 3.0f -> 100L
            else -> 50L
        }

        vibrateSingle(duration, intensity)
    }

    /**
     * Yön belirten titreşim deseni
     * Sol = 1 titreşim, Orta = 2 titreşim, Sağ = 3 titreşim
     */
    fun vibrateDirection(position: DetectionResult.Position) {
        if (!isEnabled || !canVibrate()) return

        val pattern = when (position) {
            DetectionResult.Position.LEFT -> longArrayOf(0, 200)
            DetectionResult.Position.CENTER -> longArrayOf(0, 100, 100, 100)
            DetectionResult.Position.RIGHT -> longArrayOf(0, 80, 80, 80, 80, 80)
        }

        vibrate(pattern, null)
    }

    private fun canVibrate(): Boolean {
        val currentTime = System.currentTimeMillis()
        if (currentTime - lastVibrationTime < minVibrationInterval) {
            return false
        }
        lastVibrationTime = currentTime
        return vibrator.hasVibrator()
    }

    private fun vibrate(pattern: LongArray, amplitudes: IntArray?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (amplitudes != null && vibrator.hasAmplitudeControl()) {
                val effect = VibrationEffect.createWaveform(pattern, amplitudes, -1)
                vibrator.vibrate(effect)
            } else {
                val effect = VibrationEffect.createWaveform(pattern, -1)
                vibrator.vibrate(effect)
            }
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(pattern, -1)
        }
    }

    private fun vibrateSingle(duration: Long, amplitude: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val effect = if (vibrator.hasAmplitudeControl()) {
                VibrationEffect.createOneShot(duration, amplitude)
            } else {
                VibrationEffect.createOneShot(duration, VibrationEffect.DEFAULT_AMPLITUDE)
            }
            vibrator.vibrate(effect)
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(duration)
        }
    }

    /**
     * Titreşimi durdur
     */
    fun cancel() {
        vibrator.cancel()
    }
}


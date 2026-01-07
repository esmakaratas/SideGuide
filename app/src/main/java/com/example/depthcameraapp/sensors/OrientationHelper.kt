package com.example.depthcameraapp.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.Log
import kotlin.math.abs

/**
 * Telefon yön sensörü yardımcısı
 * 
 * Gyroscope ve accelerometer verilerini kullanarak telefonun yönünü takip eder.
 * Bu sayede kullanıcı telefonu hareket ettirdiğinde nesne yönleri sabit kalır.
 * 
 * Örnek: Kullanıcı telefonu sola çevirirse, "solda" olan nesne "önde" olarak güncellenir.
 */
class OrientationHelper(context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    
    // Sensörler
    private val accelerometer: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val magnetometer: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
    private val gyroscope: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    // Sensör verileri
    private var gravity = FloatArray(3)
    private var geomagnetic = FloatArray(3)
    private var gyroData = FloatArray(3)

    // Hesaplanan değerler
    private var currentAzimuth = 0f      // Yaw (sağa-sola dönüş)
    private var currentPitch = 0f        // Pitch (yukarı-aşağı)
    private var currentRoll = 0f         // Roll (sağa-sola yatma)

    // Referans yön (uygulama başladığında)
    private var referenceAzimuth = 0f
    private var isReferenceSet = false

    // Filtreleme
    private val alpha = 0.15f  // Low-pass filter katsayısı
    
    // Callback
    var onOrientationChanged: ((azimuth: Float, pitch: Float, roll: Float) -> Unit)? = null

    // Ayarlar
    var isEnabled = true
    var useStabilization = true
    
    // Yön değişim eşiği (derece)
    private val directionChangeThreshold = 15f

    /**
     * Sensör dinlemeyi başlat
     */
    fun start() {
        accelerometer?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
        magnetometer?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
        gyroscope?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
        Log.d(TAG, "Orientation sensors started")
    }

    /**
     * Sensör dinlemeyi durdur
     */
    fun stop() {
        sensorManager.unregisterListener(this)
        Log.d(TAG, "Orientation sensors stopped")
    }

    /**
     * Referans yönü sıfırla (şu anki yönü referans al)
     */
    fun resetReference() {
        referenceAzimuth = currentAzimuth
        isReferenceSet = true
        Log.d(TAG, "Reference azimuth set to: $referenceAzimuth")
    }

    /**
     * Referans yöne göre göreceli azimuth değerini döndür
     */
    fun getRelativeAzimuth(): Float {
        if (!isReferenceSet) {
            resetReference()
        }
        var relative = currentAzimuth - referenceAzimuth
        
        // -180 ile 180 arasında normalize et
        while (relative > 180) relative -= 360
        while (relative < -180) relative += 360
        
        return relative
    }

    /**
     * Nesnenin ekran koordinatını (0-1 arası) stabilize edilmiş yöne dönüştür
     * 
     * @param normalizedX Nesnenin ekrandaki X pozisyonu (0=sol, 1=sağ)
     * @return Stabilize edilmiş pozisyon
     */
    fun getStabilizedPosition(normalizedX: Float): Float {
        if (!useStabilization || !isEnabled) {
            return normalizedX
        }

        // Telefon ne kadar döndü?
        val rotation = getRelativeAzimuth()
        
        // Dönüşü normalize et (-1 ile 1 arası, ±90 derece için)
        val rotationFactor = (rotation / 90f).coerceIn(-1f, 1f)
        
        // Pozisyonu düzelt
        val stabilized = normalizedX - rotationFactor * 0.3f
        
        return stabilized.coerceIn(0f, 1f)
    }

    /**
     * Nesnenin yönünü belirle (stabilize edilmiş)
     * 
     * @param normalizedX Nesnenin ekrandaki X pozisyonu (0=sol, 1=sağ)
     * @return Direction enum
     */
    fun getStabilizedDirection(normalizedX: Float): Direction {
        val stabilizedX = if (useStabilization) {
            getStabilizedPosition(normalizedX)
        } else {
            normalizedX
        }

        return when {
            stabilizedX < 0.35f -> Direction.LEFT
            stabilizedX > 0.65f -> Direction.RIGHT
            else -> Direction.CENTER
        }
    }

    /**
     * Telefonun dikey tutulup tutulmadığını kontrol et
     */
    fun isPhoneUpright(): Boolean {
        // Pitch açısı -30 ile 30 derece arasındaysa telefon dikeydir
        return abs(currentPitch) < 30
    }

    /**
     * Telefonun yatay tutulup tutulmadığını kontrol et
     */
    fun isPhoneHorizontal(): Boolean {
        // Pitch açısı ±60 derece civarındaysa telefon yataydır
        return abs(currentPitch) > 60
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!isEnabled) return

        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                // Low-pass filter
                gravity[0] = alpha * event.values[0] + (1 - alpha) * gravity[0]
                gravity[1] = alpha * event.values[1] + (1 - alpha) * gravity[1]
                gravity[2] = alpha * event.values[2] + (1 - alpha) * gravity[2]
            }
            Sensor.TYPE_MAGNETIC_FIELD -> {
                geomagnetic[0] = alpha * event.values[0] + (1 - alpha) * geomagnetic[0]
                geomagnetic[1] = alpha * event.values[1] + (1 - alpha) * geomagnetic[1]
                geomagnetic[2] = alpha * event.values[2] + (1 - alpha) * geomagnetic[2]
            }
            Sensor.TYPE_GYROSCOPE -> {
                gyroData = event.values.clone()
            }
        }

        // Yönelimi hesapla
        calculateOrientation()
    }

    private fun calculateOrientation() {
        val rotationMatrix = FloatArray(9)
        val inclinationMatrix = FloatArray(9)

        val success = SensorManager.getRotationMatrix(
            rotationMatrix, inclinationMatrix, gravity, geomagnetic
        )

        if (success) {
            val orientation = FloatArray(3)
            SensorManager.getOrientation(rotationMatrix, orientation)

            // Radyan -> Derece dönüşümü
            currentAzimuth = Math.toDegrees(orientation[0].toDouble()).toFloat()  // Yaw
            currentPitch = Math.toDegrees(orientation[1].toDouble()).toFloat()    // Pitch
            currentRoll = Math.toDegrees(orientation[2].toDouble()).toFloat()     // Roll

            // Callback
            onOrientationChanged?.invoke(currentAzimuth, currentPitch, currentRoll)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // Gerekirse sensör hassasiyeti değişikliklerini işle
    }

    /**
     * Mevcut azimuth değerini döndür (0-360 derece)
     */
    fun getCurrentAzimuth(): Float = currentAzimuth

    /**
     * Mevcut pitch değerini döndür (-90 ile 90 derece)
     */
    fun getCurrentPitch(): Float = currentPitch

    /**
     * Mevcut roll değerini döndür (-180 ile 180 derece)
     */
    fun getCurrentRoll(): Float = currentRoll

    /**
     * Yön enum'ı
     */
    enum class Direction {
        LEFT, CENTER, RIGHT
    }

    companion object {
        private const val TAG = "OrientationHelper"
    }
}


package com.example.depthcameraapp.accessibility

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.SoundPool
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.depthcameraapp.ml.DetectionResult
import com.example.depthcameraapp.ml.ObjectClasses
import com.example.depthcameraapp.ml.getMostDangerous
import com.example.depthcameraapp.ml.sortByDanger
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

/**
 * 3 Boyutlu Sesli Uyarı Sistemi
 * 
 * İki katmanlı ses çıktısı üretir:
 * 1. Yönlü Ses (Stereo Bip) - Engelin yönünü (sağ/sol) stereo pan ile belirtir
 * 2. Sesli Asistan (TTS) - Nesne ismini Türkçe olarak seslendirir
 * 
 * Yakınlık arttıkça ses şiddeti (volume) artırılır.
 */
class SpatialAudioFeedback(private val context: Context) {

    // Text-to-Speech
    private var tts: TextToSpeech? = null
    private var isTtsReady = false

    // SoundPool for short beeps
    private var soundPool: SoundPool? = null
    private var beepSoundId: Int = 0
    private var warningSoundId: Int = 0
    private var dangerSoundId: Int = 0
    private var isSoundPoolReady = false

    // AudioTrack for generated tones with stereo panning
    private var audioTrack: AudioTrack? = null
    private val sampleRate = 44100

    // Ayarlar
    var isEnabled = true
    var isStereoBeepEnabled = true
    var isTtsEnabled = true
    
    // Cooldown süreleri (spam önleme)
    private var lastBeepTime = 0L
    private var lastTtsTime = 0L
    private var lastAnnouncedObject: Int = -1
    
    var beepCooldownMs = 300L       // Bip arası minimum süre
    var ttsCooldownMs = 2000L       // TTS arası minimum süre
    var sameTtsCooldownMs = 4000L   // Aynı nesne için TTS arası

    // Ses seviyeleri
    private val maxVolume = 1.0f
    private val minVolume = 0.3f

    init {
        initializeTts()
        initializeSoundPool()
    }

    private fun initializeTts() {
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val result = tts?.setLanguage(Locale("tr", "TR"))
                if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.setLanguage(Locale.US)
                    Log.w(TAG, "Turkish TTS not available, using English")
                }
                tts?.setSpeechRate(1.3f)  // Biraz hızlı konuşma
                tts?.setPitch(1.0f)
                isTtsReady = true
                Log.d(TAG, "TTS initialized")
            }
        }
    }

    private fun initializeSoundPool() {
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        soundPool = SoundPool.Builder()
            .setMaxStreams(4)
            .setAudioAttributes(audioAttributes)
            .build().apply {
                setOnLoadCompleteListener { _, _, status ->
                    if (status == 0) {
                        isSoundPoolReady = true
                        Log.d(TAG, "SoundPool ready")
                    }
                }
            }

        // Sesler raw klasöründen yüklenecek (şimdilik tone generator kullanacağız)
        // beepSoundId = soundPool?.load(context, R.raw.beep, 1) ?: 0
    }

    /**
     * Ana işlem fonksiyonu - Tespit sonuçlarını işler ve sesli uyarı verir
     */
    fun processDetections(detections: List<DetectionResult>) {
        if (!isEnabled || detections.isEmpty()) return

        val currentTime = System.currentTimeMillis()
        
        // En tehlikeli nesneyi bul
        val sortedDetections = detections.sortByDanger()
        val mostDangerous = sortedDetections.firstOrNull() ?: return

        // Tehlike seviyesine göre işlem yap
        when (mostDangerous.dangerLevel) {
            2 -> handleDangerousObject(mostDangerous, currentTime)
            1 -> handleWarningObject(mostDangerous, currentTime)
            0 -> handleNormalObject(mostDangerous, currentTime)
        }
    }

    /**
     * TEHLİKELİ nesne (< 1.5m) - Acil uyarı
     */
    private fun handleDangerousObject(detection: DetectionResult, currentTime: Long) {
        // Stereo bip - hızlı ve yüksek
        if (currentTime - lastBeepTime >= beepCooldownMs / 2) {
            playDirectionalBeep(detection.position, detection.depth ?: 1f, isUrgent = true)
            lastBeepTime = currentTime
        }

        // Acil TTS uyarısı
        if (currentTime - lastTtsTime >= ttsCooldownMs / 2) {
            val message = buildDangerMessage(detection)
            speakUrgent(message)
            lastTtsTime = currentTime
            lastAnnouncedObject = detection.classId
        }
    }

    /**
     * UYARI nesnesi (1.5m - 3m) - Dikkat çekme
     */
    private fun handleWarningObject(detection: DetectionResult, currentTime: Long) {
        // Stereo bip
        if (currentTime - lastBeepTime >= beepCooldownMs) {
            playDirectionalBeep(detection.position, detection.depth ?: 2f, isUrgent = false)
            lastBeepTime = currentTime
        }

        // TTS (aynı nesne için cooldown uygula)
        val cooldown = if (detection.classId == lastAnnouncedObject) sameTtsCooldownMs else ttsCooldownMs
        if (currentTime - lastTtsTime >= cooldown) {
            val message = buildWarningMessage(detection)
            speak(message)
            lastTtsTime = currentTime
            lastAnnouncedObject = detection.classId
        }
    }

    /**
     * NORMAL nesne (> 3m) - Bilgilendirme
     */
    private fun handleNormalObject(detection: DetectionResult, currentTime: Long) {
        // Sadece yüksek öncelikli nesneler için bilgilendirme
        if (ObjectClasses.getPriority(detection.classId) < 5) return

        // Hafif bip (sadece merkezdeyse)
        if (detection.position == DetectionResult.Position.CENTER) {
            if (currentTime - lastBeepTime >= beepCooldownMs * 2) {
                playDirectionalBeep(detection.position, detection.depth ?: 4f, isUrgent = false)
                lastBeepTime = currentTime
            }
        }
    }

    /**
     * Yönlü stereo bip sesi çal
     * 
     * @param position Nesnenin konumu (LEFT, CENTER, RIGHT)
     * @param distance Mesafe (metre)
     * @param isUrgent Acil uyarı mı?
     */
    fun playDirectionalBeep(
        position: DetectionResult.Position,
        distance: Float,
        isUrgent: Boolean = false
    ) {
        if (!isEnabled || !isStereoBeepEnabled) return

        // Pan değeri: -1 (sol) ile +1 (sağ) arası
        val pan = when (position) {
            DetectionResult.Position.LEFT -> -0.8f
            DetectionResult.Position.CENTER -> 0f
            DetectionResult.Position.RIGHT -> 0.8f
        }

        // Mesafeye göre ses seviyesi (yakın = yüksek)
        val volume = calculateVolumeFromDistance(distance)

        // Frekans: Tehlike durumuna göre
        val frequency = if (isUrgent) 880.0 else 660.0  // A5 veya E5

        // Süre: Acil durumlarda daha uzun
        val durationMs = if (isUrgent) 150 else 100

        // Stereo ton oluştur ve çal
        playStereoPanTone(frequency, durationMs, volume, pan)
    }

    /**
     * Mesafeye göre ses seviyesi hesapla
     * Yakın = Yüksek ses, Uzak = Düşük ses
     */
    private fun calculateVolumeFromDistance(distance: Float): Float {
        // 0.5m = max volume, 5m = min volume
        val normalized = ((distance - 0.5f) / 4.5f).coerceIn(0f, 1f)
        return maxVolume - (normalized * (maxVolume - minVolume))
    }

    /**
     * Stereo pan ile ton oluştur ve çal
     */
    private fun playStereoPanTone(
        frequency: Double,
        durationMs: Int,
        volume: Float,
        pan: Float  // -1.0 (sol) ile +1.0 (sağ)
    ) {
        Thread {
            try {
                val numSamples = (sampleRate * durationMs / 1000.0).toInt()
                val buffer = ShortArray(numSamples * 2)  // Stereo = 2 kanal

                // Sol ve sağ kanal ses seviyeleri (pan)
                val leftVolume = if (pan < 0) volume else volume * (1 - pan)
                val rightVolume = if (pan > 0) volume else volume * (1 + pan)

                // Sinüs dalgası oluştur
                for (i in 0 until numSamples) {
                    val sample = sin(2 * PI * frequency * i / sampleRate)
                    
                    // Fade in/out (click önleme)
                    val envelope = when {
                        i < numSamples * 0.1 -> i / (numSamples * 0.1f)
                        i > numSamples * 0.9 -> (numSamples - i) / (numSamples * 0.1f)
                        else -> 1.0f
                    }

                    val leftSample = (sample * leftVolume * envelope * Short.MAX_VALUE).toInt().toShort()
                    val rightSample = (sample * rightVolume * envelope * Short.MAX_VALUE).toInt().toShort()

                    buffer[i * 2] = leftSample      // Sol kanal
                    buffer[i * 2 + 1] = rightSample // Sağ kanal
                }

                // AudioTrack oluştur ve çal
                val minBufferSize = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT
                )

                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build()
                    )
                    .setBufferSizeInBytes(maxOf(buffer.size * 2, minBufferSize))
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()

                track.write(buffer, 0, buffer.size)
                track.play()

                // Çalma bitene kadar bekle
                Thread.sleep(durationMs.toLong() + 50)
                
                track.stop()
                track.release()

            } catch (e: Exception) {
                Log.e(TAG, "Error playing stereo tone", e)
            }
        }.start()
    }

    /**
     * Tehlike mesajı oluştur
     */
    private fun buildDangerMessage(detection: DetectionResult): String {
        val objectName = detection.classNameTurkish
        val direction = when (detection.position) {
            DetectionResult.Position.LEFT -> "solda"
            DetectionResult.Position.CENTER -> "önünüzde"
            DetectionResult.Position.RIGHT -> "sağda"
        }
        val distance = detection.depth?.let { "%.1f metre".format(it) } ?: "çok yakın"
        
        return "Dikkat! $objectName $direction, $distance"
    }

    /**
     * Uyarı mesajı oluştur
     */
    private fun buildWarningMessage(detection: DetectionResult): String {
        val objectName = detection.classNameTurkish
        val direction = when (detection.position) {
            DetectionResult.Position.LEFT -> "solda"
            DetectionResult.Position.CENTER -> "önde"
            DetectionResult.Position.RIGHT -> "sağda"
        }
        val distance = detection.depth?.let { ", %.1f metre".format(it) } ?: ""
        
        return "$objectName $direction$distance"
    }

    /**
     * Normal TTS konuşma
     */
    fun speak(text: String) {
        if (!isEnabled || !isTtsEnabled || !isTtsReady) return
        tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "speech_${System.currentTimeMillis()}")
    }

    /**
     * Acil TTS konuşma (kuyruğu temizler)
     */
    fun speakUrgent(text: String) {
        if (!isEnabled || !isTtsEnabled || !isTtsReady) return
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "urgent_${System.currentTimeMillis()}")
    }

    /**
     * Yol açık bildirimi
     */
    fun announcePathClear() {
        if (!isEnabled || !isTtsReady) return
        speak("Yol açık")
    }

    /**
     * Sadece bip sesi çal (hızlı uyarı için)
     */
    fun playQuickBeep(position: DetectionResult.Position) {
        playDirectionalBeep(position, 2f, isUrgent = false)
    }

    /**
     * Durdur
     */
    fun stop() {
        tts?.stop()
        audioTrack?.stop()
    }

    /**
     * Kaynakları serbest bırak
     */
    fun release() {
        stop()
        tts?.shutdown()
        tts = null
        soundPool?.release()
        soundPool = null
        audioTrack?.release()
        audioTrack = null
    }

    companion object {
        private const val TAG = "SpatialAudioFeedback"
    }
}


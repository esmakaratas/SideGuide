package com.example.depthcameraapp.accessibility

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.depthcameraapp.ml.DetectionResult
import com.example.depthcameraapp.ml.ObjectClasses
import com.example.depthcameraapp.ml.getMostDangerous
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Görme engelli kullanıcılar için sesli geri bildirim sistemi
 * TTS (Text-to-Speech) ve ses efektleri kullanır
 */
class AudioFeedback(private val context: Context) {

    private var textToSpeech: TextToSpeech? = null
    private var soundPool: SoundPool? = null
    private var isInitialized = false
    private var isTtsReady = false

    // Ses efektleri ID'leri
    private var warningSound: Int = 0
    private var dangerSound: Int = 0
    private var clearSound: Int = 0

    // Konuşma kuyruğu
    private val speechQueue = ConcurrentLinkedQueue<String>()
    private var isSpeaking = false

    // Son uyarı zamanları (spam önleme)
    private var lastWarningTime = 0L
    private var lastDangerTime = 0L
    private var lastObjectAnnounceTime = mutableMapOf<Int, Long>()

    // Ayarlar
    var isEnabled = true
    var minWarningInterval = 2000L // 2 saniye
    var minDangerInterval = 1000L  // 1 saniye
    var minObjectAnnounceInterval = 3000L // 3 saniye
    var speechRate = 1.2f // Konuşma hızı

    init {
        initializeTts()
        initializeSoundPool()
    }

    private fun initializeTts() {
        textToSpeech = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val result = textToSpeech?.setLanguage(Locale("tr", "TR"))
                if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    // Türkçe yoksa İngilizce kullan
                    textToSpeech?.setLanguage(Locale.US)
                    Log.w(TAG, "Turkish TTS not available, using English")
                }
                textToSpeech?.setSpeechRate(speechRate)
                textToSpeech?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        isSpeaking = true
                    }

                    override fun onDone(utteranceId: String?) {
                        isSpeaking = false
                        processNextSpeech()
                    }

                    @Deprecated("Deprecated in API")
                    override fun onError(utteranceId: String?) {
                        isSpeaking = false
                        processNextSpeech()
                    }
                })
                isTtsReady = true
                isInitialized = true
                Log.d(TAG, "TTS initialized successfully")
            } else {
                Log.e(TAG, "TTS initialization failed")
            }
        }
    }

    private fun initializeSoundPool() {
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        soundPool = SoundPool.Builder()
            .setMaxStreams(3)
            .setAudioAttributes(audioAttributes)
            .build()

        // Not: Gerçek uygulamada bu sesler raw klasöründen yüklenir
        // Şimdilik sistem sesleri kullanılabilir veya sonra eklenebilir
    }

    /**
     * Tespit sonuçlarına göre sesli uyarı verir
     */
    fun processDetections(detections: List<DetectionResult>) {
        if (!isEnabled || !isInitialized) return

        val currentTime = System.currentTimeMillis()

        // En tehlikeli nesneyi bul
        val mostDangerous = detections.getMostDangerous()

        mostDangerous?.let { detection ->
            when (detection.dangerLevel) {
                2 -> handleDangerousObject(detection, currentTime)
                1 -> handleWarningObject(detection, currentTime)
            }
        }

        // Yeni tespit edilen nesneleri duyur
        announceNewObjects(detections, currentTime)
    }

    private fun handleDangerousObject(detection: DetectionResult, currentTime: Long) {
        if (currentTime - lastDangerTime < minDangerInterval) return

        val message = buildDangerMessage(detection)
        speakUrgent(message)
        playDangerSound()
        lastDangerTime = currentTime
    }

    private fun handleWarningObject(detection: DetectionResult, currentTime: Long) {
        if (currentTime - lastWarningTime < minWarningInterval) return

        val message = buildWarningMessage(detection)
        speak(message)
        playWarningSound()
        lastWarningTime = currentTime
    }

    private fun announceNewObjects(detections: List<DetectionResult>, currentTime: Long) {
        // Önceliğe göre sırala ve ilk 3 nesneyi duyur
        val sortedDetections = detections
            .filter { it.dangerLevel == 0 } // Zaten uyarı verilmemiş olanlar
            .sortedByDescending { ObjectClasses.getPriority(it.classId) }
            .take(3)

        for (detection in sortedDetections) {
            val lastAnnounce = lastObjectAnnounceTime[detection.classId] ?: 0L
            if (currentTime - lastAnnounce >= minObjectAnnounceInterval) {
                val message = buildObjectMessage(detection)
                speak(message)
                lastObjectAnnounceTime[detection.classId] = currentTime
                break // Bir seferde sadece bir nesne duyur
            }
        }
    }

    private fun buildDangerMessage(detection: DetectionResult): String {
        val objectName = detection.classNameTurkish
        val distance = detection.depth?.let { "%.1f metre".format(it) } ?: "çok yakın"
        val position = when (detection.position) {
            DetectionResult.Position.LEFT -> "solda"
            DetectionResult.Position.RIGHT -> "sağda"
            DetectionResult.Position.CENTER -> "önünüzde"
        }
        return "Dikkat! $objectName $position, $distance"
    }

    private fun buildWarningMessage(detection: DetectionResult): String {
        val objectName = detection.classNameTurkish
        val distance = detection.depth?.let { "%.1f metre".format(it) } ?: ""
        return "$objectName yaklaşıyor $distance"
    }

    private fun buildObjectMessage(detection: DetectionResult): String {
        val objectName = detection.classNameTurkish
        val position = when (detection.position) {
            DetectionResult.Position.LEFT -> "solda"
            DetectionResult.Position.RIGHT -> "sağda"
            DetectionResult.Position.CENTER -> "önde"
        }
        val distance = detection.depth?.let { ", %.1f metre".format(it) } ?: ""
        return "$objectName $position$distance"
    }

    /**
     * Normal öncelikli konuşma
     */
    fun speak(text: String) {
        if (!isEnabled || !isTtsReady) return
        speechQueue.offer(text)
        if (!isSpeaking) {
            processNextSpeech()
        }
    }

    /**
     * Acil konuşma - kuyruğun önüne geçer
     */
    fun speakUrgent(text: String) {
        if (!isEnabled || !isTtsReady) return
        
        // Mevcut konuşmayı durdur
        textToSpeech?.stop()
        isSpeaking = false
        
        // Direkt konuş
        textToSpeech?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "urgent_${System.currentTimeMillis()}")
        isSpeaking = true
    }

    private fun processNextSpeech() {
        if (speechQueue.isEmpty()) return
        
        val text = speechQueue.poll() ?: return
        textToSpeech?.speak(text, TextToSpeech.QUEUE_ADD, null, "speech_${System.currentTimeMillis()}")
    }

    /**
     * Uyarı sesi çal
     */
    fun playWarningSound() {
        // SoundPool ile uyarı sesi
        // soundPool?.play(warningSound, 0.7f, 0.7f, 1, 0, 1f)
    }

    /**
     * Tehlike sesi çal
     */
    fun playDangerSound() {
        // SoundPool ile tehlike sesi
        // soundPool?.play(dangerSound, 1f, 1f, 2, 0, 1f)
    }

    /**
     * Yol açık sesi çal
     */
    fun playPathClearSound() {
        // soundPool?.play(clearSound, 0.5f, 0.5f, 1, 0, 1f)
        speak("Yol açık")
    }

    /**
     * Konuşmayı durdur
     */
    fun stop() {
        textToSpeech?.stop()
        speechQueue.clear()
        isSpeaking = false
    }

    /**
     * Kaynakları serbest bırak
     */
    fun release() {
        stop()
        textToSpeech?.shutdown()
        textToSpeech = null
        soundPool?.release()
        soundPool = null
        isInitialized = false
        isTtsReady = false
    }

    companion object {
        private const val TAG = "AudioFeedback"
    }
}


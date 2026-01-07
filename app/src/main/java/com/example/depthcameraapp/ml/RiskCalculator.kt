package com.example.depthcameraapp.ml

import android.graphics.RectF

/**
 * Risk Skoru Hesaplayıcı
 * 
 * Her engel için risk skoru hesaplar:
 * Risk = w1 × (1/mesafe) + w2 × (yükseklik) + w3 × (güven değeri)
 * 
 * En yüksek riskli nesne öncelikli olarak sesli uyarıya gönderilir.
 */
object RiskCalculator {

    // Ağırlık katsayıları
    private const val W1_DISTANCE = 0.5f    // Mesafe ağırlığı
    private const val W2_HEIGHT = 0.3f      // Görsel yükseklik ağırlığı
    private const val W3_CONFIDENCE = 0.2f  // Güven değeri ağırlığı

    // Sınıf bazlı tehlike çarpanları
    private val CLASS_DANGER_MULTIPLIERS = mapOf(
        0 to 1.2f,   // barricade - Yüksek tehlike
        1 to 1.0f,   // bicycle
        2 to 1.3f,   // bollard - Yüksek (görmesi zor)
        3 to 1.1f,   // bus
        4 to 1.2f,   // car - Yüksek
        5 to 0.8f,   // chair - Düşük
        6 to 1.2f,   // motorcycle
        7 to 0.9f,   // movable_signage
        8 to 0.7f,   // parking_meter - Düşük
        9 to 1.5f,   // person - En yüksek (hareket eder)
        10 to 1.1f,  // pole
        11 to 0.6f,  // traffic_light - Düşük (genelde yukarıda)
        12 to 0.7f,  // traffic_sign - Düşük
        13 to 1.0f   // tree_trunk
    )

    // Yön bazlı tehlike çarpanları
    private val DIRECTION_MULTIPLIERS = mapOf(
        DetectionResult.Position.CENTER to 1.5f,  // Önde = daha tehlikeli
        DetectionResult.Position.LEFT to 1.0f,
        DetectionResult.Position.RIGHT to 1.0f
    )

    /**
     * Tek bir tespit için risk skoru hesapla
     * 
     * @param detection Tespit sonucu
     * @return Risk skoru (0-1+ arası, yüksek = daha tehlikeli)
     */
    fun calculateRisk(detection: DetectionResult): Float {
        // 1. Mesafe faktörü (yakın = yüksek risk)
        val distanceFactor = detection.depth?.let { distance ->
            when {
                distance < 0.5f -> 2.0f      // Çok yakın
                distance < 1.5f -> 1.5f      // Tehlikeli
                distance < 3.0f -> 1.0f      // Dikkat
                distance < 5.0f -> 0.5f      // Normal
                else -> 0.2f                  // Uzak
            }
        } ?: calculateDistanceFromBbox(detection.boundingBox)

        // 2. Görsel yükseklik faktörü (büyük bbox = yakın)
        val heightFactor = detection.boundingBox.height().coerceIn(0f, 1f)

        // 3. Güven değeri faktörü
        val confidenceFactor = detection.confidence

        // Temel risk skoru
        var riskScore = W1_DISTANCE * distanceFactor +
                       W2_HEIGHT * heightFactor +
                       W3_CONFIDENCE * confidenceFactor

        // 4. Sınıf bazlı çarpan
        val classMultiplier = CLASS_DANGER_MULTIPLIERS[detection.classId] ?: 1.0f
        riskScore *= classMultiplier

        // 5. Yön bazlı çarpan
        val directionMultiplier = DIRECTION_MULTIPLIERS[detection.position] ?: 1.0f
        riskScore *= directionMultiplier

        return riskScore
    }

    /**
     * Bounding box'tan mesafe tahmini (derinlik sensörü yoksa)
     * Büyük bbox = yakın nesne varsayımı
     */
    private fun calculateDistanceFromBbox(bbox: RectF): Float {
        val height = bbox.height()
        return when {
            height > 0.7f -> 1.5f   // Çok büyük = yakın
            height > 0.5f -> 1.2f
            height > 0.3f -> 0.8f
            height > 0.15f -> 0.5f
            else -> 0.3f            // Küçük = uzak
        }
    }

    /**
     * Tespit listesini risk skoruna göre sırala
     */
    fun sortByRisk(detections: List<DetectionResult>): List<Pair<DetectionResult, Float>> {
        return detections.map { detection ->
            detection to calculateRisk(detection)
        }.sortedByDescending { it.second }
    }

    /**
     * En riskli tespiti döndür
     */
    fun getMostRisky(detections: List<DetectionResult>): Pair<DetectionResult, Float>? {
        if (detections.isEmpty()) return null
        return sortByRisk(detections).firstOrNull()
    }

    /**
     * Risk seviyesini kategorize et
     */
    fun getRiskLevel(riskScore: Float): RiskLevel {
        return when {
            riskScore >= 1.5f -> RiskLevel.CRITICAL
            riskScore >= 1.0f -> RiskLevel.HIGH
            riskScore >= 0.6f -> RiskLevel.MEDIUM
            riskScore >= 0.3f -> RiskLevel.LOW
            else -> RiskLevel.MINIMAL
        }
    }

    /**
     * Risk seviyesi enum
     */
    enum class RiskLevel {
        CRITICAL,   // Acil tehlike - hemen uyar
        HIGH,       // Yüksek risk - sesli uyarı
        MEDIUM,     // Orta risk - bip sesi
        LOW,        // Düşük risk - bilgilendirme
        MINIMAL     // Minimum risk - sessiz
    }

    /**
     * Risk seviyesine göre uyarı mesajı oluştur
     */
    fun buildRiskMessage(detection: DetectionResult, riskScore: Float): String {
        val level = getRiskLevel(riskScore)
        val objectName = detection.classNameTurkish
        val direction = when (detection.position) {
            DetectionResult.Position.LEFT -> "solda"
            DetectionResult.Position.CENTER -> "önünüzde"
            DetectionResult.Position.RIGHT -> "sağda"
        }
        val distance = detection.depth?.let { "%.1f metre".format(it) } ?: ""

        return when (level) {
            RiskLevel.CRITICAL -> "Tehlike! $objectName $direction $distance"
            RiskLevel.HIGH -> "Dikkat! $objectName $direction $distance"
            RiskLevel.MEDIUM -> "$objectName $direction $distance"
            RiskLevel.LOW -> "$objectName $direction"
            RiskLevel.MINIMAL -> objectName
        }
    }
}


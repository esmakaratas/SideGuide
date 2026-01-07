package com.example.depthcameraapp.ml

import android.graphics.RectF

/**
 * YOLO model tarafından tespit edilen bir nesneyi temsil eder.
 *
 * @param classId Sınıf ID'si (0-13 arası)
 * @param className Sınıf adı (örn: "car", "person")
 * @param confidence Güven skoru (0.0 - 1.0)
 * @param boundingBox Nesnenin ekrandaki konumu (normalized 0-1)
 * @param depth Nesnenin merkez noktasındaki derinlik (metre, null olabilir)
 */
data class DetectionResult(
    val classId: Int,
    val className: String,
    val confidence: Float,
    val boundingBox: RectF,
    val depth: Float? = null
) {
    /**
     * Türkçe sınıf adını döndürür
     */
    val classNameTurkish: String
        get() = CLASS_NAMES_TURKISH.getOrElse(classId) { className }

    /**
     * Nesnenin tehlike seviyesini hesaplar (derinliğe göre)
     * 0 = güvenli, 1 = dikkat, 2 = tehlike
     */
    val dangerLevel: Int
        get() = when {
            depth == null -> 0
            depth < DANGER_THRESHOLD_METERS -> 2
            depth < WARNING_THRESHOLD_METERS -> 1
            else -> 0
        }

    /**
     * Bounding box'ın merkez X koordinatı (normalized)
     */
    val centerX: Float
        get() = boundingBox.centerX()

    /**
     * Bounding box'ın merkez Y koordinatı (normalized)
     */
    val centerY: Float
        get() = boundingBox.centerY()

    /**
     * Nesnenin ekrandaki konumu (sol, orta, sağ)
     */
    val position: Position
        get() = when {
            centerX < 0.33f -> Position.LEFT
            centerX > 0.66f -> Position.RIGHT
            else -> Position.CENTER
        }

    enum class Position {
        LEFT, CENTER, RIGHT
    }

    companion object {
        // Tehlike eşik değerleri (metre)
        const val DANGER_THRESHOLD_METERS = 1.5f
        const val WARNING_THRESHOLD_METERS = 3.0f

        // Sınıf isimleri (İngilizce)
        val CLASS_NAMES = listOf(
            "barricade", "bicycle", "bollard", "bus", "car",
            "chair", "motorcycle", "movable_signage", "parking_meter",
            "person", "pole", "traffic_light", "traffic_sign", "tree_trunk"
        )

        // Sınıf isimleri (Türkçe)
        val CLASS_NAMES_TURKISH = listOf(
            "Barikat", "Bisiklet", "Duba", "Otobüs", "Araba",
            "Sandalye", "Motosiklet", "Tabela", "Park sayacı",
            "Kişi", "Direk", "Trafik ışığı", "Trafik işareti", "Ağaç"
        )

        // Tehlikeli sınıflar (öncelikli uyarı verilecek)
        val PRIORITY_CLASSES = setOf(0, 2, 4, 6, 9, 10, 13) // barricade, bollard, car, motorcycle, person, pole, tree_trunk
    }
}

/**
 * Birden fazla tespit sonucunu yönetmek için extension fonksiyonları
 */
fun List<DetectionResult>.sortByDanger(): List<DetectionResult> {
    return this.sortedWith(
        compareByDescending<DetectionResult> { it.dangerLevel }
            .thenBy { it.depth ?: Float.MAX_VALUE }
    )
}

fun List<DetectionResult>.filterByConfidence(minConfidence: Float = 0.5f): List<DetectionResult> {
    return this.filter { it.confidence >= minConfidence }
}

fun List<DetectionResult>.getClosestObject(): DetectionResult? {
    return this.filter { it.depth != null }.minByOrNull { it.depth!! }
}

fun List<DetectionResult>.getMostDangerous(): DetectionResult? {
    return this.maxByOrNull { it.dangerLevel * 10 - (it.depth ?: 100f) }
}


package com.example.depthcameraapp.ml

import android.graphics.Color

/**
 * Nesne sınıfları için renk ve öncelik bilgilerini içerir
 */
object ObjectClasses {

    /**
     * Her sınıf için bounding box rengi
     */
    val CLASS_COLORS = mapOf(
        0 to Color.parseColor("#FF6B6B"),   // barricade - Kırmızı
        1 to Color.parseColor("#4ECDC4"),   // bicycle - Turkuaz
        2 to Color.parseColor("#FFE66D"),   // bollard - Sarı
        3 to Color.parseColor("#95E1D3"),   // bus - Açık yeşil
        4 to Color.parseColor("#F38181"),   // car - Mercan
        5 to Color.parseColor("#AA96DA"),   // chair - Mor
        6 to Color.parseColor("#FF9F43"),   // motorcycle - Turuncu
        7 to Color.parseColor("#A8E6CF"),   // movable_signage - Mint
        8 to Color.parseColor("#DDA0DD"),   // parking_meter - Eflatun
        9 to Color.parseColor("#74B9FF"),   // person - Mavi
        10 to Color.parseColor("#FDCB6E"),  // pole - Altın
        11 to Color.parseColor("#E17055"),  // traffic_light - Kiremit
        12 to Color.parseColor("#00B894"),  // traffic_sign - Zümrüt
        13 to Color.parseColor("#6C5CE7")   // tree_trunk - Lacivert
    )

    /**
     * Tehlike seviyesine göre renk döndürür
     */
    fun getColorByDangerLevel(dangerLevel: Int): Int {
        return when (dangerLevel) {
            2 -> Color.parseColor("#FF0000")    // Tehlike - Kırmızı
            1 -> Color.parseColor("#FFA500")    // Dikkat - Turuncu
            else -> Color.parseColor("#00FF00") // Güvenli - Yeşil
        }
    }

    /**
     * Sınıf ID'sine göre renk döndürür
     */
    fun getColorForClass(classId: Int): Int {
        return CLASS_COLORS[classId] ?: Color.WHITE
    }

    /**
     * Sınıf öncelik seviyesi (sesli uyarı sırası için)
     * Yüksek değer = daha öncelikli
     */
    val CLASS_PRIORITY = mapOf(
        9 to 10,   // person - En yüksek öncelik
        4 to 9,    // car
        6 to 9,    // motorcycle
        3 to 8,    // bus
        1 to 7,    // bicycle
        0 to 6,    // barricade
        2 to 6,    // bollard
        10 to 5,   // pole
        13 to 5,   // tree_trunk
        11 to 4,   // traffic_light
        12 to 4,   // traffic_sign
        7 to 3,    // movable_signage
        5 to 2,    // chair
        8 to 2     // parking_meter
    )

    /**
     * Sınıf için öncelik değeri döndürür
     */
    fun getPriority(classId: Int): Int {
        return CLASS_PRIORITY[classId] ?: 0
    }
}


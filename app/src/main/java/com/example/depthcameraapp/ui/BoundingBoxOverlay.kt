package com.example.depthcameraapp.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.example.depthcameraapp.ml.DetectionResult
import com.example.depthcameraapp.ml.ObjectClasses

/**
 * Tespit edilen nesnelerin bounding box'larını çizen özel View
 */
class BoundingBoxOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var detections: List<DetectionResult> = emptyList()
    private var showLabels: Boolean = true
    private var showDepth: Boolean = true
    private var useClassColors: Boolean = true

    // Bounding box çizimi için paint
    private val boxPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
        isAntiAlias = true
    }

    // Dolgu için paint (yarı saydam)
    private val fillPaint = Paint().apply {
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    // Label arka planı için paint
    private val labelBackgroundPaint = Paint().apply {
        style = Paint.Style.FILL
        color = Color.argb(200, 0, 0, 0)
        isAntiAlias = true
    }

    // Label text için paint
    private val labelPaint = Paint().apply {
        color = Color.WHITE
        textSize = 36f
        isAntiAlias = true
        isFakeBoldText = true
    }

    // Mesafe text için paint
    private val depthPaint = Paint().apply {
        color = Color.YELLOW
        textSize = 32f
        isAntiAlias = true
        isFakeBoldText = true
    }

    // Tehlike göstergesi için paint
    private val dangerPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        isAntiAlias = true
    }

    /**
     * Tespit sonuçlarını günceller ve view'ı yeniden çizer
     */
    fun updateDetections(newDetections: List<DetectionResult>) {
        detections = newDetections
        invalidate()
    }

    /**
     * Tüm tespitleri temizler
     */
    fun clearDetections() {
        detections = emptyList()
        invalidate()
    }

    /**
     * Label gösterimini açar/kapar
     */
    fun setShowLabels(show: Boolean) {
        showLabels = show
        invalidate()
    }

    /**
     * Derinlik gösterimini açar/kapar
     */
    fun setShowDepth(show: Boolean) {
        showDepth = show
        invalidate()
    }

    /**
     * Sınıf renklerini kullanmayı açar/kapar
     */
    fun setUseClassColors(use: Boolean) {
        useClassColors = use
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        if (detections.isEmpty()) return

        val viewWidth = width.toFloat()
        val viewHeight = height.toFloat()

        for (detection in detections) {
            drawDetection(canvas, detection, viewWidth, viewHeight)
        }
    }

    private fun drawDetection(
        canvas: Canvas,
        detection: DetectionResult,
        viewWidth: Float,
        viewHeight: Float
    ) {
        // Normalized koordinatları piksel koordinatlarına dönüştür
        val rect = RectF(
            detection.boundingBox.left * viewWidth,
            detection.boundingBox.top * viewHeight,
            detection.boundingBox.right * viewWidth,
            detection.boundingBox.bottom * viewHeight
        )

        // Renk seç
        val color = if (useClassColors) {
            ObjectClasses.getColorForClass(detection.classId)
        } else {
            ObjectClasses.getColorByDangerLevel(detection.dangerLevel)
        }

        // Bounding box çiz
        boxPaint.color = color
        canvas.drawRect(rect, boxPaint)

        // Yarı saydam dolgu (tehlike seviyesine göre)
        if (detection.dangerLevel > 0) {
            val alpha = if (detection.dangerLevel == 2) 60 else 30
            fillPaint.color = Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
            canvas.drawRect(rect, fillPaint)
        }

        // Köşe işaretleri çiz (daha modern görünüm)
        drawCornerMarkers(canvas, rect, color)

        // Label çiz
        if (showLabels) {
            drawLabel(canvas, detection, rect)
        }

        // Tehlike göstergesi
        if (detection.dangerLevel == 2) {
            drawDangerIndicator(canvas, rect)
        }
    }

    private fun drawCornerMarkers(canvas: Canvas, rect: RectF, color: Int) {
        val cornerLength = 30f
        val cornerPaint = Paint().apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = 8f
            isAntiAlias = true
        }

        // Sol üst köşe
        canvas.drawLine(rect.left, rect.top, rect.left + cornerLength, rect.top, cornerPaint)
        canvas.drawLine(rect.left, rect.top, rect.left, rect.top + cornerLength, cornerPaint)

        // Sağ üst köşe
        canvas.drawLine(rect.right, rect.top, rect.right - cornerLength, rect.top, cornerPaint)
        canvas.drawLine(rect.right, rect.top, rect.right, rect.top + cornerLength, cornerPaint)

        // Sol alt köşe
        canvas.drawLine(rect.left, rect.bottom, rect.left + cornerLength, rect.bottom, cornerPaint)
        canvas.drawLine(rect.left, rect.bottom, rect.left, rect.bottom - cornerLength, cornerPaint)

        // Sağ alt köşe
        canvas.drawLine(rect.right, rect.bottom, rect.right - cornerLength, rect.bottom, cornerPaint)
        canvas.drawLine(rect.right, rect.bottom, rect.right, rect.bottom - cornerLength, cornerPaint)
    }

    private fun drawLabel(canvas: Canvas, detection: DetectionResult, rect: RectF) {
        // Label metni oluştur
        val labelText = buildString {
            append(detection.classNameTurkish)
            append(" ")
            append("%.0f%%".format(detection.confidence * 100))
        }

        // Derinlik metni
        val depthText = if (showDepth && detection.depth != null) {
            "%.1fm".format(detection.depth)
        } else null

        // Label boyutlarını hesapla
        val labelWidth = labelPaint.measureText(labelText)
        val labelHeight = labelPaint.textSize
        val padding = 8f

        // Label arka planı
        val labelRect = RectF(
            rect.left,
            rect.top - labelHeight - padding * 2,
            rect.left + labelWidth + padding * 2,
            rect.top
        )

        // Ekran dışına taşmayı önle
        if (labelRect.top < 0) {
            labelRect.offset(0f, rect.bottom - rect.top + labelHeight + padding * 2)
        }

        canvas.drawRoundRect(labelRect, 8f, 8f, labelBackgroundPaint)
        canvas.drawText(
            labelText,
            labelRect.left + padding,
            labelRect.bottom - padding,
            labelPaint
        )

        // Derinlik etiketi
        if (depthText != null) {
            val depthWidth = depthPaint.measureText(depthText)
            val depthRect = RectF(
                rect.right - depthWidth - padding * 2,
                rect.top - labelHeight - padding * 2,
                rect.right,
                rect.top
            )

            if (depthRect.top < 0) {
                depthRect.offset(0f, rect.bottom - rect.top + labelHeight + padding * 2)
            }

            // Derinlik arka plan rengi (tehlike seviyesine göre)
            val bgColor = when (detection.dangerLevel) {
                2 -> Color.argb(200, 200, 0, 0)
                1 -> Color.argb(200, 200, 100, 0)
                else -> Color.argb(200, 0, 100, 0)
            }
            labelBackgroundPaint.color = bgColor
            canvas.drawRoundRect(depthRect, 8f, 8f, labelBackgroundPaint)
            labelBackgroundPaint.color = Color.argb(200, 0, 0, 0) // Reset

            canvas.drawText(
                depthText,
                depthRect.left + padding,
                depthRect.bottom - padding,
                depthPaint
            )
        }
    }

    private fun drawDangerIndicator(canvas: Canvas, rect: RectF) {
        // Tehlike durumunda yanıp sönen efekt
        val time = System.currentTimeMillis()
        val alpha = ((kotlin.math.sin(time / 100.0) + 1) / 2 * 200 + 55).toInt()

        dangerPaint.color = Color.argb(alpha, 255, 0, 0)
        dangerPaint.strokeWidth = 8f

        val expandedRect = RectF(
            rect.left - 4,
            rect.top - 4,
            rect.right + 4,
            rect.bottom + 4
        )
        canvas.drawRect(expandedRect, dangerPaint)

        // Animasyon için view'ı yeniden çiz
        postInvalidateDelayed(50)
    }
}


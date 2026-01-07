package com.example.depthcameraapp.ml

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.util.Log
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * YOLOv8 TFLite Model Detector
 * 
 * Eğitilmiş YOLO modelini kullanarak görüntüdeki nesneleri tespit eder.
 */
class YoloDetector(private val context: Context) {

    private var interpreter: Interpreter? = null
    
    // Model parametreleri
    private val modelFileName = "best_float16.tflite"
    private val inputSize = 640
    private val numClasses = 14
    private val confidenceThreshold = 0.15f  // Çok düşük threshold - debug için
    private val iouThreshold = 0.45f

    // Sınıf isimleri
    private val classNames = listOf(
        "barricade", "bicycle", "bollard", "bus", "car", "chair",
        "motorcycle", "movable_signage", "parking_meter", "person",
        "pole", "traffic_light", "traffic_sign", "tree_trunk"
    )

    // Input/Output buffers
    private var inputBuffer: ByteBuffer? = null
    private var outputBuffer: Array<Array<FloatArray>>? = null

    // Durum
    var isInitialized = false
        private set

    /**
     * Modeli yükle ve hazırla
     */
    fun initialize(): Boolean {
        return try {
            val model = loadModelFile()
            
            val options = Interpreter.Options().apply {
                setNumThreads(4)
                Log.d(TAG, "Using CPU with 4 threads")
            }
            
            interpreter = Interpreter(model, options)
            
            // Input tensor bilgisi
            val inputTensor = interpreter?.getInputTensor(0)
            val inputShape = inputTensor?.shape()
            Log.d(TAG, "Input shape: ${inputShape?.contentToString()}")
            Log.d(TAG, "Input type: ${inputTensor?.dataType()}")
            
            // Buffer'ları hazırla - NHWC format [1, 640, 640, 3]
            inputBuffer = ByteBuffer.allocateDirect(1 * inputSize * inputSize * 3 * 4)
            inputBuffer?.order(ByteOrder.nativeOrder())
            
            // Output tensor bilgisi
            val outputTensor = interpreter?.getOutputTensor(0)
            val outputShape = outputTensor?.shape()
            Log.d(TAG, "Output shape: ${outputShape?.contentToString()}")
            Log.d(TAG, "Output type: ${outputTensor?.dataType()}")
            
            isInitialized = true
            Log.d(TAG, "YOLO detector initialized successfully")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize YOLO detector", e)
            isInitialized = false
            false
        }
    }

    /**
     * Model dosyasını yükle
     */
    private fun loadModelFile(): MappedByteBuffer {
        val fileDescriptor = context.assets.openFd(modelFileName)
        val inputStream = FileInputStream(fileDescriptor.fileDescriptor)
        val fileChannel = inputStream.channel
        val startOffset = fileDescriptor.startOffset
        val declaredLength = fileDescriptor.declaredLength
        return fileChannel.map(FileChannel.MapMode.READ_ONLY, startOffset, declaredLength)
    }

    /**
     * Görüntüde nesne tespiti yap
     * 
     * @param bitmap Tespit yapılacak görüntü
     * @return Tespit edilen nesneler listesi
     */
    fun detect(bitmap: Bitmap): List<DetectionResult> {
        if (!isInitialized || interpreter == null) {
            Log.w(TAG, "Detector not initialized")
            return emptyList()
        }

        val startTime = System.currentTimeMillis()

        try {
            // Input buffer'ı doldur
            convertBitmapToByteBuffer(bitmap)
            Log.d(TAG, "Input prepared for ${bitmap.width}x${bitmap.height} image")
            
            // Gerçek output shape'i al
            val outputTensor = interpreter?.getOutputTensor(0)
            val outputShape = outputTensor?.shape() ?: intArrayOf(1, 18, 8400)
            Log.d(TAG, "Actual output shape: ${outputShape.contentToString()}")
            
            // Output boyutları
            val dim1 = outputShape[1]  // 18 veya 8400
            val dim2 = outputShape[2]  // 8400 veya 18
            
            // Array olarak output buffer hazırla (TFLite için daha güvenilir)
            val outputArray = Array(1) { Array(dim1) { FloatArray(dim2) } }
            
            // Inference çalıştır
            interpreter?.run(inputBuffer, outputArray)
            
            // Output formatını belirle ve işle
            val output: Array<FloatArray>
            val numDetections: Int
            
            if (dim1 < dim2) {
                // Format: [1, 18, 8400] - features first
                numDetections = dim2
                output = outputArray[0]
                Log.d(TAG, "Format: [1, $dim1 features, $dim2 detections]")
            } else {
                // Format: [1, 8400, 18] - transpose needed
                numDetections = dim1
                output = Array(dim2) { f -> FloatArray(dim1) { d -> outputArray[0][d][f] } }
                Log.d(TAG, "Format: [1, $dim1 detections, $dim2 features] - transposed")
            }
            
            // En yüksek skorları logla
            var maxConf = 0f
            var maxIdx = 0
            var maxClassIdx = 0
            for (i in 0 until minOf(numDetections, 8400)) {
                for (c in 0 until minOf(numClasses, output.size - 4)) {
                    val score = output[4 + c][i]
                    if (score > maxConf) {
                        maxConf = score
                        maxIdx = i
                        maxClassIdx = c
                    }
                }
            }
            
            Log.d(TAG, "========== YOLO RESULTS ==========")
            Log.d(TAG, "Max confidence: $maxConf (class: ${if (maxClassIdx < classNames.size) classNames[maxClassIdx] else maxClassIdx})")
            Log.d(TAG, "At index: $maxIdx")
            if (maxConf > 0.01f) {
                Log.d(TAG, "Best bbox: x=${output[0][maxIdx]}, y=${output[1][maxIdx]}, w=${output[2][maxIdx]}, h=${output[3][maxIdx]}")
            }
            
            // İlk 5 detection'ın raw değerlerini göster
            Log.d(TAG, "First 5 raw detections:")
            for (i in 0 until minOf(5, numDetections)) {
                val scores = (0 until minOf(4, numClasses)).map { c -> output[4 + c][i] }
                Log.d(TAG, "  [$i] x=${output[0][i]} y=${output[1][i]} w=${output[2][i]} h=${output[3][i]} scores=$scores")
            }
            Log.d(TAG, "==================================")
            
            // Tespitleri işle
            val detections = processYoloOutput(output, minOf(numDetections, 8400))
            
            // NMS uygula
            val nmsResults = nonMaxSuppression(detections)

            val inferenceTime = System.currentTimeMillis() - startTime
            Log.d(TAG, "Detection completed in ${inferenceTime}ms, found ${nmsResults.size} objects")

            return nmsResults
            
        } catch (e: Exception) {
            Log.e(TAG, "Detection failed", e)
            return emptyList()
        }
    }
    
    /**
     * YOLO output işle [18, 8400] format
     * 0-3: x, y, w, h (ZATEN NORMALIZED 0-1 arası!)
     * 4-17: 14 sınıf skorları
     */
    private fun processYoloOutput(output: Array<FloatArray>, numDetections: Int): List<DetectionResult> {
        val detections = mutableListOf<DetectionResult>()
        var foundCount = 0
        
        for (i in 0 until numDetections) {
            // Koordinatlar (ZATEN normalized 0-1 arası!)
            val xCenter = output[0][i]
            val yCenter = output[1][i]
            val width = output[2][i]
            val height = output[3][i]
            
            // Geçersiz bbox kontrolü
            if (width <= 0 || height <= 0) continue
            
            // En yüksek skorlu sınıfı bul
            var maxScore = 0f
            var maxClassId = 0
            for (c in 0 until numClasses) {
                val score = output[4 + c][i]
                if (score > maxScore) {
                    maxScore = score
                    maxClassId = c
                }
            }
            
            if (maxScore < confidenceThreshold) continue
            
            foundCount++
            
            // Bounding box (koordinatlar zaten 0-1 arası, bölme YOK!)
            val left = (xCenter - width / 2).coerceIn(0f, 1f)
            val top = (yCenter - height / 2).coerceIn(0f, 1f)
            val right = (xCenter + width / 2).coerceIn(0f, 1f)
            val bottom = (yCenter + height / 2).coerceIn(0f, 1f)
            
            val boundingBox = RectF(left, top, right, bottom)
            
            Log.d(TAG, "✓ Detection: ${classNames[maxClassId]} conf=${String.format("%.2f", maxScore)} bbox=[${String.format("%.2f", left)},${String.format("%.2f", top)},${String.format("%.2f", right)},${String.format("%.2f", bottom)}]")
            
            detections.add(
                DetectionResult(
                    classId = maxClassId,
                    className = classNames[maxClassId],
                    confidence = maxScore,
                    boundingBox = boundingBox,
                    depth = null
                )
            )
        }
        
        Log.d(TAG, "Found $foundCount valid detections above threshold $confidenceThreshold")
        return detections
    }

    /**
     * Bitmap'i ByteBuffer'a dönüştür (YOLO formatı: RGB normalized 0-1)
     */
    private fun convertBitmapToByteBuffer(bitmap: Bitmap) {
        inputBuffer?.rewind()
        
        val resizedBitmap = if (bitmap.width != inputSize || bitmap.height != inputSize) {
            Bitmap.createScaledBitmap(bitmap, inputSize, inputSize, true)
        } else {
            bitmap
        }
        
        Log.d(TAG, "Resized bitmap: ${resizedBitmap.width}x${resizedBitmap.height}, config=${resizedBitmap.config}")
        
        val pixels = IntArray(inputSize * inputSize)
        resizedBitmap.getPixels(pixels, 0, inputSize, 0, 0, inputSize, inputSize)
        
        // Debug: İlk ve orta pikselleri kontrol et
        val firstPixel = pixels[0]
        val midPixel = pixels[inputSize * inputSize / 2]
        Log.d(TAG, "Sample pixels - first: ${Integer.toHexString(firstPixel)}, mid: ${Integer.toHexString(midPixel)}")
        
        var minR = 1f
        var maxR = 0f
        var sumR = 0f
        
        // YOLO expects RGB format with values 0-1
        for ((idx, pixel) in pixels.withIndex()) {
            val r = ((pixel shr 16) and 0xFF) / 255.0f
            val g = ((pixel shr 8) and 0xFF) / 255.0f
            val b = (pixel and 0xFF) / 255.0f
            
            if (r < minR) minR = r
            if (r > maxR) maxR = r
            sumR += r
            
            inputBuffer?.putFloat(r)
            inputBuffer?.putFloat(g)
            inputBuffer?.putFloat(b)
        }
        
        Log.d(TAG, "Input RGB stats: minR=$minR, maxR=$maxR, avgR=${sumR / pixels.size}")
        
        if (resizedBitmap != bitmap) {
            resizedBitmap.recycle()
        }
    }


    /**
     * Non-Maximum Suppression (NMS)
     * Örtüşen kutuları filtrele
     */
    private fun nonMaxSuppression(detections: List<DetectionResult>): List<DetectionResult> {
        if (detections.isEmpty()) return emptyList()

        // Confidence'a göre sırala
        val sorted = detections.sortedByDescending { it.confidence }.toMutableList()
        val selected = mutableListOf<DetectionResult>()

        while (sorted.isNotEmpty()) {
            val best = sorted.removeAt(0)
            selected.add(best)

            sorted.removeAll { detection ->
                // Aynı sınıf ve yüksek IoU ise kaldır
                detection.classId == best.classId &&
                calculateIoU(best.boundingBox, detection.boundingBox) > iouThreshold
            }
        }

        return selected
    }

    /**
     * Intersection over Union (IoU) hesapla
     */
    private fun calculateIoU(box1: RectF, box2: RectF): Float {
        val intersectionLeft = maxOf(box1.left, box2.left)
        val intersectionTop = maxOf(box1.top, box2.top)
        val intersectionRight = minOf(box1.right, box2.right)
        val intersectionBottom = minOf(box1.bottom, box2.bottom)

        val intersectionArea = maxOf(0f, intersectionRight - intersectionLeft) *
                              maxOf(0f, intersectionBottom - intersectionTop)

        val box1Area = box1.width() * box1.height()
        val box2Area = box2.width() * box2.height()
        val unionArea = box1Area + box2Area - intersectionArea

        return if (unionArea > 0) intersectionArea / unionArea else 0f
    }

    /**
     * Kaynakları serbest bırak
     */
    fun close() {
        interpreter?.close()
        interpreter = null
        inputBuffer = null
        isInitialized = false
        Log.d(TAG, "YOLO detector closed")
    }

    /**
     * Assets'teki bir test görüntüsüyle tespit yap (debug için)
     */
    fun testDetectionFromAssets(context: Context, assetFileName: String): List<DetectionResult> {
        return try {
            val inputStream = context.assets.open(assetFileName)
            val bitmap = android.graphics.BitmapFactory.decodeStream(inputStream)
            inputStream.close()
            
            if (bitmap != null) {
                Log.d(TAG, "Testing with asset image: ${bitmap.width}x${bitmap.height}")
                val results = detect(bitmap)
                bitmap.recycle()
                results
            } else {
                Log.e(TAG, "Failed to load test image from assets")
                emptyList()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Test detection failed", e)
            emptyList()
        }
    }
    
    /**
     * Basit bir test - input/output çalışıyor mu?
     */
    fun runSelfTest(): Boolean {
        if (!isInitialized) return false
        
        try {
            // Basit bir test bitmap oluştur
            val testBitmap = Bitmap.createBitmap(inputSize, inputSize, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(testBitmap)
            canvas.drawColor(android.graphics.Color.GRAY)
            
            // Ortaya kırmızı bir dikdörtgen çiz
            val paint = android.graphics.Paint()
            paint.color = android.graphics.Color.RED
            canvas.drawRect(200f, 200f, 400f, 400f, paint)
            
            Log.d(TAG, "Running self-test...")
            val results = detect(testBitmap)
            testBitmap.recycle()
            
            Log.d(TAG, "Self-test completed. Found ${results.size} detections")
            return true
        } catch (e: Exception) {
            Log.e(TAG, "Self-test failed", e)
            return false
        }
    }

    companion object {
        private const val TAG = "YoloDetector"
    }
}


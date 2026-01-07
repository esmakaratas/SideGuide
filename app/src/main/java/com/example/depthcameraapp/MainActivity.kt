package com.example.depthcameraapp

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.RectF
import android.media.Image
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.example.depthcameraapp.accessibility.AudioFeedback
import com.example.depthcameraapp.accessibility.HapticFeedback
import com.example.depthcameraapp.accessibility.SpatialAudioFeedback
import com.example.depthcameraapp.databinding.ActivityMainBinding
import com.example.depthcameraapp.ml.DetectionResult
import com.example.depthcameraapp.ml.RiskCalculator
import com.example.depthcameraapp.ml.YoloDetector
import com.example.depthcameraapp.ml.filterByConfidence
import com.example.depthcameraapp.ml.sortByDanger
import com.example.depthcameraapp.sensors.OrientationHelper
import kotlinx.coroutines.*
import com.example.depthcameraapp.rendering.BackgroundRenderer
import com.example.depthcameraapp.rendering.DisplayRotationHelper
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Frame
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.NotYetAvailableException
import com.google.ar.core.exceptions.UnavailableArcoreNotInstalledException
import com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException
import com.google.ar.core.exceptions.UnavailableSdkTooOldException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

class MainActivity : AppCompatActivity(), GLSurfaceView.Renderer {

    private lateinit var binding: ActivityMainBinding
    private lateinit var surfaceView: GLSurfaceView
    private val displayRotationHelper by lazy { DisplayRotationHelper(this) }
    private val backgroundRenderer = BackgroundRenderer()

    private var arSession: Session? = null
    private var depthSupported: Boolean = false

    private var frameCounter = 0
    private var depthBitmap: Bitmap? = null
    private var depthPixels: IntArray? = null

    private val tapPositionPx = AtomicReference<Pair<Float, Float>?>(null)

    // Yeni sistemler
    private lateinit var audioFeedback: AudioFeedback
    private lateinit var hapticFeedback: HapticFeedback
    private lateinit var spatialAudioFeedback: SpatialAudioFeedback
    private lateinit var orientationHelper: OrientationHelper
    private lateinit var yoloDetector: YoloDetector
    
    // Coroutine scope
    private val detectionScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private var isDetectionRunning = false

    // Ayarlar
    private var isAudioEnabled = true
    private var isHapticEnabled = true
    private var isDepthOverlayEnabled = true

    // Tespit sonuçları (YOLO entegrasyonu için hazır)
    private var currentDetections: List<DetectionResult> = emptyList()

    // Derinlik buffer'ı (YOLO entegrasyonu için)
    private var lastDepthImage: Image? = null
    private var depthWidth = 0
    private var depthHeight = 0
    private var depthBuffer: ByteBuffer? = null
    private var depthRowStride = 0
    private var depthPixelStride = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Feedback sistemlerini başlat
        audioFeedback = AudioFeedback(this)
        hapticFeedback = HapticFeedback(this)
        spatialAudioFeedback = SpatialAudioFeedback(this)
        orientationHelper = OrientationHelper(this)
        
        // YOLO Detector'ı başlat
        yoloDetector = YoloDetector(this)
        initializeYoloDetector()

        surfaceView = binding.surfaceView
        setupSurfaceView()
        setupUI()

        binding.statusText.text = getString(R.string.hello_message)
        binding.depthText.text = getString(R.string.depth_placeholder)
        binding.tapDepthText.text = getString(R.string.tap_depth_placeholder)

        binding.previewContainer.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN) {
                tapPositionPx.set(event.x to event.y)
                binding.tapDepthText.visibility = View.VISIBLE
                hapticFeedback.vibrateInfo()
                true
            } else {
                false
            }
        }

        if (hasCameraPermission()) {
            setupArCoreSession()
        } else {
            requestCameraPermission()
        }
    }

    private fun setupUI() {
        // Ses toggle butonu
        binding.audioToggleButton.setOnClickListener {
            isAudioEnabled = !isAudioEnabled
            audioFeedback.isEnabled = isAudioEnabled
            updateToggleButtonState(binding.audioToggleButton, isAudioEnabled)
            
            val message = if (isAudioEnabled) {
                getString(R.string.settings_audio_enabled)
            } else {
                getString(R.string.settings_audio_disabled)
            }
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            
            if (isAudioEnabled) {
                audioFeedback.speak("Sesli uyarılar açıldı")
            }
        }

        // Titreşim toggle butonu
        binding.hapticToggleButton.setOnClickListener {
            isHapticEnabled = !isHapticEnabled
            hapticFeedback.isEnabled = isHapticEnabled
            updateToggleButtonState(binding.hapticToggleButton, isHapticEnabled)
            
            val message = if (isHapticEnabled) {
                getString(R.string.settings_haptic_enabled)
            } else {
                getString(R.string.settings_haptic_disabled)
            }
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            
            if (isHapticEnabled) {
                hapticFeedback.vibrateSuccess()
            }
        }

        // Derinlik overlay toggle butonu
        binding.depthOverlayToggleButton.setOnClickListener {
            isDepthOverlayEnabled = !isDepthOverlayEnabled
            updateToggleButtonState(binding.depthOverlayToggleButton, isDepthOverlayEnabled)
            
            if (!isDepthOverlayEnabled) {
                binding.depthOverlay.visibility = View.GONE
            }
        }

        // Başlangıç durumları
        updateToggleButtonState(binding.audioToggleButton, isAudioEnabled)
        updateToggleButtonState(binding.hapticToggleButton, isHapticEnabled)
        updateToggleButtonState(binding.depthOverlayToggleButton, isDepthOverlayEnabled)
    }

    private fun updateToggleButtonState(button: View, isEnabled: Boolean) {
        button.isSelected = isEnabled
        button.alpha = if (isEnabled) 1.0f else 0.5f
    }

    private fun setupSurfaceView() {
        surfaceView.preserveEGLContextOnPause = true
        surfaceView.setEGLContextClientVersion(2)
        surfaceView.setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        surfaceView.setRenderer(this)
        surfaceView.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
    }

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestCameraPermission() {
        ActivityCompat.requestPermissions(
            this,
            arrayOf(Manifest.permission.CAMERA),
            CAMERA_PERMISSION_REQUEST
        )
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == CAMERA_PERMISSION_REQUEST) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                setupArCoreSession()
            } else {
                Toast.makeText(this, R.string.camera_permission_denied, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun setupArCoreSession() {
        if (!isArCoreSupported()) {
            binding.statusText.text = getString(R.string.arcore_not_supported)
            return
        }

        if (arSession == null) {
            try {
                arSession = Session(this)
            } catch (e: UnavailableArcoreNotInstalledException) {
                Log.e(TAG, "ARCore not installed", e)
                binding.statusText.text = getString(R.string.arcore_not_installed)
                return
            } catch (e: UnavailableDeviceNotCompatibleException) {
                Log.e(TAG, "Device not compatible", e)
                binding.statusText.text = getString(R.string.arcore_not_supported)
                return
            } catch (e: UnavailableSdkTooOldException) {
                Log.e(TAG, "ARCore SDK too old", e)
                binding.statusText.text = getString(R.string.arcore_update_required)
                return
            } catch (e: Exception) {
                Log.e(TAG, "Failed to create AR session", e)
                binding.statusText.text = getString(R.string.arcore_initialization_failed)
                return
            }
        }

        val session = arSession ?: return
        val config = session.config.apply {
            depthMode = if (session.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) {
                Config.DepthMode.AUTOMATIC
            } else {
                Config.DepthMode.DISABLED
            }
            focusMode = Config.FocusMode.AUTO
        }
        session.configure(config)

        depthSupported = config.depthMode == Config.DepthMode.AUTOMATIC
        updateUiForDepthSupport(config.depthMode)
    }

    private fun isArCoreSupported(): Boolean =
        when (val availability = ArCoreApk.getInstance().checkAvailability(this)) {
            ArCoreApk.Availability.SUPPORTED_INSTALLED,
            ArCoreApk.Availability.SUPPORTED_APK_TOO_OLD,
            ArCoreApk.Availability.SUPPORTED_NOT_INSTALLED -> true
            ArCoreApk.Availability.UNKNOWN_CHECKING -> {
                binding.statusText.postDelayed({
                    if (hasCameraPermission()) {
                        setupArCoreSession()
                    }
                }, 300)
                false
            }
            else -> false
        }

    private fun updateUiForDepthSupport(depthMode: Config.DepthMode) {
        val message = when (depthMode) {
            Config.DepthMode.AUTOMATIC -> getString(R.string.depth_supported)
            else -> getString(R.string.depth_not_supported)
        }
        binding.statusText.text = message
        val depthViewsVisible = depthMode == Config.DepthMode.AUTOMATIC
        binding.depthText.visibility = if (depthViewsVisible) View.VISIBLE else View.GONE
        binding.depthOverlay.visibility = if (depthViewsVisible && isDepthOverlayEnabled) View.VISIBLE else View.GONE
        binding.tapDepthText.visibility = View.GONE
        
        // Sesli bildirim
        if (depthViewsVisible) {
            audioFeedback.speak("Derinlik sensörü aktif. Uygulama hazır.")
        }
        
        if (!depthViewsVisible) {
            binding.depthText.text = getString(R.string.depth_not_supported)
            binding.depthOverlay.setImageBitmap(null)
            binding.tapDepthText.text = getString(R.string.tap_depth_placeholder)
        }
    }

    override fun onResume() {
        super.onResume()

        if (!hasCameraPermission()) {
            requestCameraPermission()
            return
        }

        setupArCoreSession()

        surfaceView.onResume()
        displayRotationHelper.onResume()
        orientationHelper.start()

        try {
            arSession?.resume()
        } catch (e: CameraNotAvailableException) {
            Log.e(TAG, "Camera not available", e)
            arSession = null
        } catch (e: Exception) {
            Log.e(TAG, "Failed to resume AR session", e)
        }
    }

    override fun onPause() {
        super.onPause()
        displayRotationHelper.onPause()
        orientationHelper.stop()
        surfaceView.onPause()
        arSession?.pause()
        audioFeedback.stop()
        spatialAudioFeedback.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        detectionScope.cancel()
        surfaceView.queueEvent {
            backgroundRenderer.dispose()
        }
        arSession?.close()
        arSession = null
        audioFeedback.release()
        spatialAudioFeedback.release()
        yoloDetector.close()
    }
    
    // YOLO Detector -------------------------------------------------------------------
    
    private fun initializeYoloDetector() {
        detectionScope.launch {
            val success = yoloDetector.initialize()
            
            if (success) {
                // Self-test çalıştır
                yoloDetector.runSelfTest()
                
                // Test görüntüsü varsa assets'ten test et
                try {
                    val testResults = yoloDetector.testDetectionFromAssets(this@MainActivity, "test.jpg")
                    Log.d(TAG, "Asset test results: ${testResults.size} detections")
                    testResults.forEach { 
                        Log.d(TAG, "  - ${it.className}: ${(it.confidence * 100).toInt()}%") 
                    }
                } catch (e: Exception) {
                    Log.d(TAG, "No test.jpg in assets (this is OK)")
                }
            }
            
            withContext(Dispatchers.Main) {
                if (success) {
                    Log.d(TAG, "YOLO detector initialized")
                    binding.statusText.post {
                        Toast.makeText(this@MainActivity, "Nesne tespiti hazır", Toast.LENGTH_SHORT).show()
                    }
                    audioFeedback.speak("Nesne tespiti aktif")
                } else {
                    Log.e(TAG, "YOLO detector initialization failed")
                    Toast.makeText(this@MainActivity, "Model yüklenemedi", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    
    private fun runDetectionOnFrame(frame: Frame) {
        if (!yoloDetector.isInitialized || isDetectionRunning) return
        
        // Her 10 frame'de bir tespit yap (performans için)
        if (frameCounter % 10 != 0) return
        
        isDetectionRunning = true
        
        detectionScope.launch {
            try {
                // Frame'den kamera görüntüsünü al
                val image = frame.acquireCameraImage()
                
                if (image == null) {
                    Log.w(TAG, "acquireCameraImage returned null")
                    isDetectionRunning = false
                    return@launch
                }
                
                Log.d(TAG, "Camera image: ${image.width}x${image.height}, format=${image.format}")
                
                // YUV'dan Bitmap'e dönüştür
                val bitmap = imageToBitmap(image)
                image.close()
                
                if (bitmap != null) {
                    // Görüntüyü döndür (kamera yönüne göre)
                    val rotatedBitmap = rotateBitmap(bitmap, displayRotationHelper.displayRotation)
                    
                    Log.d(TAG, "Running YOLO on ${rotatedBitmap.width}x${rotatedBitmap.height} image (frame #$frameCounter)")
                    
                    // YOLO ile tespit yap
                    val detections = yoloDetector.detect(rotatedBitmap)
                    
                    Log.d(TAG, "YOLO result: ${detections.size} detections")
                    
                    if (detections.isNotEmpty()) {
                        // Derinlik bilgisi ekle
                        val detectionsWithDepth = detections.map { detection ->
                            val depth = getDepthForBoundingBox(detection.boundingBox)
                            Log.d(TAG, "Found: ${detection.className} (${(detection.confidence * 100).toInt()}%) depth=${depth}m")
                            detection.copy(depth = depth)
                        }
                        
                        // UI ve sesli uyarıları güncelle
                        withContext(Dispatchers.Main) {
                            updateDetections(detectionsWithDepth)
                        }
                    } else {
                        withContext(Dispatchers.Main) {
                            updateDetections(emptyList())
                        }
                    }
                    
                    if (rotatedBitmap != bitmap) rotatedBitmap.recycle()
                    bitmap.recycle()
                } else {
                    Log.w(TAG, "imageToBitmap returned null")
                }
            } catch (e: NotYetAvailableException) {
                // Normal - kamera henüz hazır değil
                Log.d(TAG, "Camera image not yet available")
            } catch (e: Exception) {
                Log.e(TAG, "Detection error: ${e.message}", e)
            } finally {
                isDetectionRunning = false
            }
        }
    }
    
    private fun rotateBitmap(bitmap: Bitmap, displayRotation: Int): Bitmap {
        val rotationDegrees = when (displayRotation) {
            android.view.Surface.ROTATION_0 -> 90
            android.view.Surface.ROTATION_90 -> 0
            android.view.Surface.ROTATION_180 -> 270
            android.view.Surface.ROTATION_270 -> 180
            else -> 0
        }
        
        if (rotationDegrees == 0) return bitmap
        
        val matrix = android.graphics.Matrix()
        matrix.postRotate(rotationDegrees.toFloat())
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }
    
    private fun imageToBitmap(image: android.media.Image): Bitmap? {
        return try {
            val width = image.width
            val height = image.height
            
            val planes = image.planes
            val yPlane = planes[0]
            val uPlane = planes[1]
            val vPlane = planes[2]
            
            val yBuffer = yPlane.buffer
            val uBuffer = uPlane.buffer
            val vBuffer = vPlane.buffer
            
            val yRowStride = yPlane.rowStride
            val uvRowStride = uPlane.rowStride
            val uvPixelStride = uPlane.pixelStride
            
            // RGB bitmap oluştur
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val pixels = IntArray(width * height)
            
            var pixelIndex = 0
            for (y in 0 until height) {
                for (x in 0 until width) {
                    // Y değeri
                    val yIndex = y * yRowStride + x
                    val yValue = (yBuffer.get(yIndex).toInt() and 0xFF)
                    
                    // UV değerleri (her 2x2 piksel için bir UV)
                    val uvX = x / 2
                    val uvY = y / 2
                    val uvIndex = uvY * uvRowStride + uvX * uvPixelStride
                    
                    val uValue = (uBuffer.get(uvIndex).toInt() and 0xFF) - 128
                    val vValue = (vBuffer.get(uvIndex).toInt() and 0xFF) - 128
                    
                    // YUV to RGB conversion (BT.601)
                    var r = (yValue + 1.402 * vValue).toInt()
                    var g = (yValue - 0.344 * uValue - 0.714 * vValue).toInt()
                    var b = (yValue + 1.772 * uValue).toInt()
                    
                    // Clamp values
                    r = r.coerceIn(0, 255)
                    g = g.coerceIn(0, 255)
                    b = b.coerceIn(0, 255)
                    
                    pixels[pixelIndex++] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            
            bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
            Log.d(TAG, "Converted YUV image: ${width}x${height}")
            bitmap
        } catch (e: Exception) {
            Log.e(TAG, "Failed to convert image to bitmap: ${e.message}", e)
            null
        }
    }

    // GLSurfaceView.Renderer callbacks -------------------------------------------------------

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        backgroundRenderer.createOnGlThread(this)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        displayRotationHelper.onSurfaceChanged(width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        val session = arSession ?: return

        displayRotationHelper.updateSessionIfNeeded(session)

        try {
            session.setCameraTextureName(backgroundRenderer.textureId)
            val frame: Frame = session.update()
            backgroundRenderer.draw(frame)
            updateTrackingMessage(frame)
            if (depthSupported) {
                updateDepthInfo(frame)
            }
            
            // YOLO ile nesne tespiti
            runDetectionOnFrame(frame)
            
            // Tespit sonuçlarını işle
            processDetections()
            
        } catch (e: CameraNotAvailableException) {
            Log.e(TAG, "Camera not available during draw", e)
        } catch (e: Throwable) {
            Log.e(TAG, "Exception on the OpenGL thread", e)
        }
    }

    private fun updateTrackingMessage(frame: Frame) {
        val camera = frame.camera
        binding.statusText.post {
            if (camera.trackingState == TrackingState.TRACKING) {
                binding.statusText.visibility = View.GONE
            } else {
                if (binding.statusText.visibility != View.VISIBLE) {
                    binding.statusText.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun updateDepthInfo(frame: Frame) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            binding.depthText.post {
                binding.depthText.text = getString(R.string.depth_unavailable)
            }
            return
        }

        try {
            frame.acquireDepthImage16Bits().use { depthImage ->
                // Derinlik bilgilerini sakla (YOLO entegrasyonu için)
                cacheDepthData(depthImage)
                
                val depthMeters = sampleAverageDepth(depthImage, SAMPLE_RADIUS_PIXELS)

                binding.depthText.post {
                    binding.depthText.text = depthMeters?.let {
                        getString(R.string.depth_value, it)
                    } ?: getString(R.string.depth_unavailable)
                    
                    // Yakın mesafe uyarısı
                    depthMeters?.let {
                        if (it < DetectionResult.DANGER_THRESHOLD_METERS) {
                            hapticFeedback.vibrateDanger()
                        } else if (it < DetectionResult.WARNING_THRESHOLD_METERS) {
                            hapticFeedback.vibrateWarning()
                        }
                    }
                }

                tapPositionPx.getAndSet(null)?.let { (x, y) ->
                    val tapDepth = sampleDepthAtScreenPosition(depthImage, frame, x, y)
                    binding.tapDepthText.post {
                        binding.tapDepthText.text = tapDepth?.let {
                            getString(R.string.tap_depth_value, it)
                        } ?: getString(R.string.tap_depth_unavailable)
                    }
                    
                    // Dokunulan noktanın mesafesini sesli söyle
                    tapDepth?.let {
                        audioFeedback.speak("%.1f metre".format(it))
                    }
                }

                if (frameCounter++ % DEPTH_VIS_INTERVAL_FRAMES == 0 && isDepthOverlayEnabled) {
                    updateDepthVisualization(depthImage)
                }
            }
        } catch (e: NotYetAvailableException) {
            // Derinlik verisi bu karede hazır değil
        } catch (e: Exception) {
            Log.w(TAG, "Unable to acquire depth image", e)
            binding.depthText.post {
                binding.depthText.text = getString(R.string.depth_unavailable)
            }
        }
    }

    /**
     * Derinlik verisini önbelleğe al (YOLO tespit sonuçları için)
     */
    private fun cacheDepthData(image: Image) {
        val plane = image.planes.firstOrNull() ?: return
        depthWidth = image.width
        depthHeight = image.height
        depthRowStride = plane.rowStride
        depthPixelStride = plane.pixelStride
        
        // Buffer'ı kopyala
        val sourceBuffer = plane.buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        if (depthBuffer == null || depthBuffer!!.capacity() < sourceBuffer.remaining()) {
            depthBuffer = ByteBuffer.allocateDirect(sourceBuffer.remaining()).order(ByteOrder.LITTLE_ENDIAN)
        }
        depthBuffer!!.clear()
        sourceBuffer.position(0)
        depthBuffer!!.put(sourceBuffer)
        depthBuffer!!.flip()
    }

    /**
     * Belirli bir bounding box için ortalama derinlik hesapla
     */
    fun getDepthForBoundingBox(boundingBox: RectF): Float? {
        val buffer = depthBuffer ?: return null
        if (depthWidth == 0 || depthHeight == 0) return null

        val left = (boundingBox.left * depthWidth).toInt().coerceIn(0, depthWidth - 1)
        val right = (boundingBox.right * depthWidth).toInt().coerceIn(0, depthWidth - 1)
        val top = (boundingBox.top * depthHeight).toInt().coerceIn(0, depthHeight - 1)
        val bottom = (boundingBox.bottom * depthHeight).toInt().coerceIn(0, depthHeight - 1)

        // Merkez bölgeden örnek al
        val centerX = (left + right) / 2
        val centerY = (top + bottom) / 2
        val sampleRadius = minOf((right - left) / 4, (bottom - top) / 4, 5)

        var sum = 0f
        var count = 0

        for (dy in -sampleRadius..sampleRadius) {
            val y = centerY + dy
            if (y !in 0 until depthHeight) continue
            for (dx in -sampleRadius..sampleRadius) {
                val x = centerX + dx
                if (x !in 0 until depthWidth) continue

                val index = y * depthRowStride + x * depthPixelStride
                if (index + 1 >= buffer.limit()) continue

                val depthMm = buffer.getShort(index).toInt() and 0xFFFF
                if (depthMm == 0) continue

                sum += depthMm / 1000f
                count++
            }
        }

        return if (count > 0) sum / count else null
    }

    /**
     * YOLO tespit sonuçlarını işle
     */
    private fun processDetections() {
        if (currentDetections.isEmpty()) {
            // Nesne yoksa overlay'ı temizle
            binding.boundingBoxOverlay.post {
                binding.boundingBoxOverlay.clearDetections()
                binding.detectionCountText.visibility = View.GONE
            }
            return
        }

        // Tehlikeye göre sırala ve filtrele
        val filteredDetections = currentDetections
            .filterByConfidence(0.4f)
            .sortByDanger()

        // UI güncelle
        binding.boundingBoxOverlay.post {
            binding.boundingBoxOverlay.updateDetections(filteredDetections)
            
            // Tespit sayısını göster
            val count = filteredDetections.size
            binding.detectionCountText.visibility = if (count > 0) View.VISIBLE else View.GONE
            binding.detectionCountText.text = getString(R.string.objects_detected, count)
        }

        // 3D Stereo sesli uyarılar (yönlü)
        if (isAudioEnabled) {
            spatialAudioFeedback.processDetections(filteredDetections)
        }
        
        // Titreşim uyarıları
        if (isHapticEnabled) {
            filteredDetections.firstOrNull()?.let { mostDangerous ->
                hapticFeedback.vibrateForDetection(mostDangerous)
            }
        }
    }

    /**
     * YOLO tespitlerini güncelle (YOLO detector tarafından çağrılacak)
     */
    fun updateDetections(detections: List<DetectionResult>) {
        currentDetections = detections
    }

    private fun updateDepthVisualization(image: Image) {
        val plane = image.planes.firstOrNull() ?: return
        val buffer = plane.buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride

        val srcWidth = image.width
        val srcHeight = image.height
        val step = DEPTH_VIS_DOWNSAMPLE_STEP
        val overlayWidth = (srcWidth / step).coerceAtLeast(1)
        val overlayHeight = (srcHeight / step).coerceAtLeast(1)

        if (depthBitmap == null || depthBitmap?.width != overlayWidth || depthBitmap?.height != overlayHeight) {
            depthBitmap = Bitmap.createBitmap(overlayWidth, overlayHeight, Bitmap.Config.ARGB_8888)
            depthPixels = IntArray(overlayWidth * overlayHeight)
        }
        val bitmap = depthBitmap ?: return
        val pixels = depthPixels ?: return

        var dstIndex = 0
        for (y in 0 until overlayHeight) {
            val srcY = y * step
            val rowBase = srcY * rowStride
            for (x in 0 until overlayWidth) {
                val srcX = x * step
                val index = rowBase + srcX * pixelStride
                val depthMm = if (index + 1 < buffer.limit()) buffer.getShort(index).toInt() and 0xFFFF else 0

                val color = if (depthMm == 0) {
                    Color.argb(60, 255, 0, 0)
                } else {
                    val depthM = depthMm / 1000f
                    // Renk gradyanı: Yakın = Kırmızı, Orta = Sarı, Uzak = Yeşil
                    val normalized = (depthM / DEPTH_VIS_MAX_METERS).coerceIn(0f, 1f)
                    
                    val red: Int
                    val green: Int
                    val blue = 0
                    
                    if (normalized < 0.5f) {
                        // Kırmızı -> Sarı
                        red = 255
                        green = (255 * normalized * 2).toInt()
                    } else {
                        // Sarı -> Yeşil
                        red = (255 * (1 - (normalized - 0.5f) * 2)).toInt()
                        green = 255
                    }
                    
                    Color.argb(100, red, green, blue)
                }
                pixels[dstIndex++] = color
            }
        }

        bitmap.setPixels(pixels, 0, overlayWidth, 0, 0, overlayWidth, overlayHeight)
        binding.depthOverlay.post {
            binding.depthOverlay.setImageBitmap(bitmap)
            if (isDepthOverlayEnabled) {
                binding.depthOverlay.visibility = View.VISIBLE
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.KITKAT)
    private fun sampleAverageDepth(image: Image, radius: Int): Float? {
        if (image.format != ImageFormat.DEPTH16) return null
        val plane = image.planes.firstOrNull() ?: return null

        val buffer = plane.buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride

        val centerX = image.width / 2
        val centerY = image.height / 2

        var sum = 0f
        var count = 0

        for (dy in -radius..radius) {
            val y = centerY + dy
            if (y !in 0 until image.height) continue
            for (dx in -radius..radius) {
                val x = centerX + dx
                if (x !in 0 until image.width) continue

                val index = y * rowStride + x * pixelStride
                if (index + 1 >= buffer.limit()) continue

                val depthMillimeters = buffer.getShort(index).toInt() and 0xFFFF
                if (depthMillimeters == 0) continue

                sum += depthMillimeters / 1000f
                count++
            }
        }

        return if (count > 0) (sum / count) else null
    }

    private fun sampleDepthAtScreenPosition(image: Image, frame: Frame, touchX: Float, touchY: Float): Float? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride

        val session = arSession ?: return null
        val displayMetrics = resources.displayMetrics
        val screenWidth = binding.previewContainer.width.takeIf { it > 0 } ?: displayMetrics.widthPixels
        val screenHeight = binding.previewContainer.height.takeIf { it > 0 } ?: displayMetrics.heightPixels

        val normalizedX = touchX / screenWidth
        val normalizedY = touchY / screenHeight

        val depthWidth = image.width
        val depthHeight = image.height

        val depthX = (normalizedX * depthWidth).toInt().coerceIn(0, depthWidth - 1)
        val depthY = (normalizedY * depthHeight).toInt().coerceIn(0, depthHeight - 1)

        val index = depthY * rowStride + depthX * pixelStride
        if (index + 1 >= buffer.limit()) return null

        val depthMillimeters = buffer.getShort(index).toInt() and 0xFFFF
        if (depthMillimeters == 0) return null

        return depthMillimeters / 1000f
    }

    companion object {
        private const val CAMERA_PERMISSION_REQUEST = 1001
        private const val TAG = "MainActivity"
        private const val SAMPLE_RADIUS_PIXELS = 12
        private const val DEPTH_VIS_INTERVAL_FRAMES = 5
        private const val DEPTH_VIS_DOWNSAMPLE_STEP = 4
        private const val DEPTH_VIS_MAX_METERS = 5f
    }
}

package com.example.depthcameraapp.rendering

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Surface
import com.google.ar.core.Session

/**
 * ARCore görüntüsünü cihazın ekran dönüşüne göre güncel tutmak için yardımcı sınıf.
 */
class DisplayRotationHelper(context: Context) : DisplayManager.DisplayListener {

    private val displayManager: DisplayManager =
        context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager

    private val display: Display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)

    private val mainHandler = Handler(Looper.getMainLooper())
    
    // Display rotation (for camera image rotation)
    val displayRotation: Int
        get() = display.rotation

    private var viewportChanged = false
    private var viewportWidth = 0
    private var viewportHeight = 0

    fun onResume() {
        displayManager.registerDisplayListener(this, mainHandler)
    }

    fun onPause() {
        displayManager.unregisterDisplayListener(this)
    }

    fun onSurfaceChanged(width: Int, height: Int) {
        viewportChanged = true
        viewportWidth = width
        viewportHeight = height
    }

    fun updateSessionIfNeeded(session: Session) {
        if (viewportChanged) {
            val displayRotation = display.rotation
            session.setDisplayGeometry(displayRotation, viewportWidth, viewportHeight)
            viewportChanged = false
        }
    }

    override fun onDisplayAdded(displayId: Int) = Unit

    override fun onDisplayRemoved(displayId: Int) = Unit

    override fun onDisplayChanged(displayId: Int) {
        viewportChanged = true
    }
}

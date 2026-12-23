package com.unrealvision.vr

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLSurfaceView

/**
 * The VR player's picture on the glasses: a GL surface above everything else of the app's
 * window, covering the whole display (both eyes).
 */
@SuppressLint("ViewConstructor")
class VrView(context: Context) : GLSurfaceView(context) {
    val renderer = VrRenderer(
        onSurface = { surface -> post { VrPlayback.onSurface(surface) } },
        onSurfaceGone = { surface -> post { VrPlayback.onSurfaceGone(surface) } },
    )

    init {
        setEGLContextClientVersion(2)
        setZOrderOnTop(true)
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    override fun onDetachedFromWindow() {
        // Let go of the video's surface while the GL thread is still there to do it.
        queueEvent { renderer.release() }
        super.onDetachedFromWindow()
    }
}

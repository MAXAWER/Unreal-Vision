package com.unrealvision.vr

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLSurfaceView
import android.view.Surface

/**
 * The VR player's picture on the glasses: a GL surface above everything else of the app's
 * window, covering the whole display (both eyes).
 */
@SuppressLint("ViewConstructor")
class VrView(context: Context) : GLSurfaceView(context) {
    private var surface: Surface? = null
    val renderer = VrRenderer { made ->
        post {
            if (!isAttachedToWindow) return@post
            surface = made
            VrPlayback.onSurface(made)
        }
    }

    init {
        setEGLContextClientVersion(2)
        setZOrderOnTop(true)
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    override fun onDetachedFromWindow() {
        // Ends the GL thread, which would not get to anything that is left for it to do.
        super.onDetachedFromWindow()
        surface?.let { VrPlayback.onSurfaceGone(it) }
        surface = null
        renderer.release()
    }
}

package com.unrealvision.vr

import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Draws a video for the VR player: onto a sphere around the viewer or a flat cinema screen in
 * front, once per eye when the glasses show two pictures side by side, seen through the head's
 * orientation.
 *
 * Runs on the GL thread; everything set from outside is read once per frame.
 */
class VrRenderer(
    private val onSurface: (Surface) -> Unit,
    private val onSurfaceGone: (Surface) -> Unit,
) : GLSurfaceView.Renderer, SurfaceTexture.OnFrameAvailableListener {

    /** The picture's layout; null draws nothing. */
    @Volatile var format: VrFormat? = null

    /** The display holds the two eyes side by side. */
    @Volatile var stereo = true

    @Volatile var videoWidth = 0
    @Volatile var videoHeight = 0

    /** The cinema screen for flat films: diagonal and distance, metres. */
    @Volatile var screenDiagonal = 2.54f
    @Volatile var screenDistance = 3f

    /** Distance between the eyes and where the glasses' optics converge, metres. */
    @Volatile var ipd = 0.063f
    @Volatile var convergence = 3f

    /** Diagonal field of view of one eye's picture, degrees. */
    @Volatile var fovDegrees = 46f

    // The head's orientation, head to world (x right, y up, z back), written from the UI thread.
    private val head = floatArrayOf(1f, 0f, 0f, 0f)

    private var program = 0
    private var texture = 0
    private var surfaceTexture: SurfaceTexture? = null
    private var surface: Surface? = null
    @Volatile private var frameAvailable = false
    private val texMatrix = FloatArray(16)

    private var width = 0
    private var height = 0
    private var mesh: VrMesh? = null
    private var meshKey = ""
    private var vertexBuffer: FloatBuffer? = null
    private var indexBuffer: ShortBuffer? = null

    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val rotation = FloatArray(16)
    private val mvp = FloatArray(16)
    private val viewRotation = FloatArray(16)
    private val pose = FloatArray(4)

    private var aPosition = 0
    private var aUv = 0
    private var uMvp = 0
    private var uTex = 0
    private var uRect = 0

    /** Sets the head's orientation as a unit quaternion. */
    fun setHead(w: Float, x: Float, y: Float, z: Float) {
        synchronized(head) {
            head[0] = w
            head[1] = x
            head[2] = y
            head[3] = z
        }
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        program = buildProgram()
        aPosition = GLES20.glGetAttribLocation(program, "aPosition")
        aUv = GLES20.glGetAttribLocation(program, "aUv")
        uMvp = GLES20.glGetUniformLocation(program, "uMvp")
        uTex = GLES20.glGetUniformLocation(program, "uTex")
        uRect = GLES20.glGetUniformLocation(program, "uRect")
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        texture = ids[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val created = SurfaceTexture(texture)
        created.setOnFrameAvailableListener(this)
        surfaceTexture = created
        val output = Surface(created)
        surface = output
        Matrix.setIdentityM(texMatrix, 0)
        meshKey = ""
        onSurface(output)
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        width = w
        height = h
    }

    override fun onFrameAvailable(texture: SurfaceTexture) {
        frameAvailable = true
    }

    override fun onDrawFrame(gl: GL10?) {
        if (frameAvailable) {
            frameAvailable = false
            try {
                surfaceTexture?.updateTexImage()
                surfaceTexture?.getTransformMatrix(texMatrix)
            } catch (t: Throwable) {
                Log.w(TAG, "updateTexImage failed", t)
            }
        }
        GLES20.glViewport(0, 0, width, height)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val current = format ?: return
        if (width <= 0 || height <= 0 || videoWidth <= 0) return
        prepareMesh(current)
        val vertices = vertexBuffer ?: return
        val indices = indexBuffer ?: return
        val count = mesh?.indices?.size ?: return

        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        GLES20.glUniformMatrix4fv(uTex, 1, false, texMatrix, 0)
        vertices.position(0)
        GLES20.glVertexAttribPointer(aPosition, 3, GLES20.GL_FLOAT, false, VrMesh.STRIDE * 4, vertices)
        GLES20.glEnableVertexAttribArray(aPosition)
        vertices.position(3)
        GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, VrMesh.STRIDE * 4, vertices)
        GLES20.glEnableVertexAttribArray(aUv)

        synchronized(head) { head.copyInto(pose) }
        headRotation(pose, rotation)

        val eyes = if (stereo) 2 else 1
        val eyeWidth = width / eyes
        // One eye's picture spans the glasses' field of view at its own aspect.
        val diagonal = sqrt(eyeWidth.toFloat() * eyeWidth + height.toFloat() * height)
        val focal = diagonal / 2f / tan(Math.toRadians(fovDegrees.toDouble() / 2.0)).toFloat()
        val tanX = eyeWidth / 2f / focal
        val tanY = height / 2f / focal
        val near = 0.05f
        for (eye in 0 until eyes) {
            GLES20.glViewport(eye * eyeWidth, 0, eyeWidth, height)
            val side = if (!stereo) 0f else if (eye == 0) -1f else 1f
            // Rendered as by two parallel cameras; the optics already converge at [convergence],
            // so each picture moves outwards by what that convergence adds.
            val shiftPixels = side * focal * (ipd / 2f) / convergence
            val shift = 2f * shiftPixels / eyeWidth
            Matrix.frustumM(projection, 0, -tanX * near * (1 + shift), tanX * near * (1 - shift), -tanY * near, tanY * near, near, 200f)
            // A sphere is far away: no parallax from the eye's offset, the video has its own.
            val offset = if (current.projection == VrProjection.FLAT) side * ipd / 2f else 0f
            Matrix.setIdentityM(view, 0)
            Matrix.translateM(view, 0, -offset, 0f, 0f)
            Matrix.multiplyMM(viewRotation, 0, view, 0, rotation, 0)
            Matrix.multiplyMM(mvp, 0, projection, 0, viewRotation, 0)
            GLES20.glUniformMatrix4fv(uMvp, 1, false, mvp, 0)
            val rect = current.eyeRect(if (stereo) eye else 0)
            GLES20.glUniform4f(uRect, rect[0], rect[1], rect[2], rect[3])
            indices.position(0)
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, count, GLES20.GL_UNSIGNED_SHORT, indices)
        }
        GLES20.glDisableVertexAttribArray(aPosition)
        GLES20.glDisableVertexAttribArray(aUv)
    }

    /** Called on the GL thread when the view goes away. */
    fun release() {
        surface?.let {
            onSurfaceGone(it)
            it.release()
        }
        surface = null
        surfaceTexture?.release()
        surfaceTexture = null
    }

    private fun prepareMesh(current: VrFormat) {
        val key = "$current|$videoWidth|$videoHeight|$screenDiagonal|$screenDistance"
        if (key == meshKey) return
        meshKey = key
        val built = when (current.projection) {
            VrProjection.SPHERE_360 -> VrMesh.sphere(SPHERE_RADIUS, 360f)
            VrProjection.SPHERE_180 -> VrMesh.sphere(SPHERE_RADIUS, 180f)
            VrProjection.FLAT -> {
                val aspect = current.eyeAspect(videoWidth, videoHeight)
                val h = screenDiagonal / sqrt(1f + aspect * aspect)
                VrMesh.screen(h * aspect, h, screenDistance)
            }
        }
        mesh = built
        vertexBuffer = ByteBuffer.allocateDirect(built.vertices.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(built.vertices)
            position(0)
        }
        indexBuffer = ByteBuffer.allocateDirect(built.indices.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer().apply {
            put(built.indices)
            position(0)
        }
    }

    private fun buildProgram(): Int {
        val vertex = compile(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fragment = compile(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        val id = GLES20.glCreateProgram()
        GLES20.glAttachShader(id, vertex)
        GLES20.glAttachShader(id, fragment)
        GLES20.glLinkProgram(id)
        val status = IntArray(1)
        GLES20.glGetProgramiv(id, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) Log.e(TAG, "link failed: ${GLES20.glGetProgramInfoLog(id)}")
        return id
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) Log.e(TAG, "shader failed: ${GLES20.glGetShaderInfoLog(shader)}")
        return shader
    }

    companion object {
        private const val TAG = "UnrealVision"
        private const val SPHERE_RADIUS = 50f

        /**
         * The view rotation (world to head) for the head-to-world quaternion `w, x, y, z` in
         * [q], as a column-major 4×4 matrix: the transpose of the quaternion's rotation.
         */
        fun headRotation(q: FloatArray, out: FloatArray) {
            val w = q[0]
            val x = q[1]
            val y = q[2]
            val z = q[3]
            // Row-major R written column by column is R transposed.
            out[0] = 1 - 2 * (y * y + z * z); out[4] = 2 * (x * y + w * z); out[8] = 2 * (x * z - w * y); out[12] = 0f
            out[1] = 2 * (x * y - w * z); out[5] = 1 - 2 * (x * x + z * z); out[9] = 2 * (y * z + w * x); out[13] = 0f
            out[2] = 2 * (x * z + w * y); out[6] = 2 * (y * z - w * x); out[10] = 1 - 2 * (x * x + y * y); out[14] = 0f
            out[3] = 0f; out[7] = 0f; out[11] = 0f; out[15] = 1f
        }

        private const val VERTEX_SHADER = """
            uniform mat4 uMvp;
            uniform mat4 uTex;
            uniform vec4 uRect;
            attribute vec3 aPosition;
            attribute vec2 aUv;
            varying vec2 vUv;
            void main() {
                vec2 uv = vec2(mix(uRect.x, uRect.z, aUv.x), mix(uRect.y, uRect.w, aUv.y));
                vUv = (uTex * vec4(uv.x, 1.0 - uv.y, 0.0, 1.0)).xy;
                gl_Position = uMvp * vec4(aPosition, 1.0);
            }
        """

        private const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES uTexture;
            varying vec2 vUv;
            void main() {
                gl_FragColor = texture2D(uTexture, vUv);
            }
        """
    }
}

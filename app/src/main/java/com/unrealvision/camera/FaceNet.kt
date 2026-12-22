package com.unrealvision.camera

import android.content.Context
import com.unrealvision.core.tracking.FacePicture
import com.unrealvision.core.tracking.FaceRegion
import com.unrealvision.core.tracking.YuvPicture
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** MediaPipe's face detector and face landmark networks, run on the CPU without MediaPipe around them. */
class FaceNet(context: Context) : AutoCloseable {
    private val options = Interpreter.Options().setNumThreads(2).setUseXNNPACK(true)
    private val detector = Interpreter(asset(context, DETECTOR), options)
    private val landmarks = Interpreter(asset(context, LANDMARKS), options)
    private val detectorInput = FacePicture.floats(FacePicture.DETECTOR_SIDE)
    private val landmarkInput = FacePicture.floats(FacePicture.LANDMARK_SIDE)
    private val boxes = output(FacePicture.ANCHORS * FacePicture.DETECTOR_VALUES)
    private val scores = output(FacePicture.ANCHORS)
    private val values = output(FacePicture.LANDMARKS * 3)
    private val presence = output(1)
    private val other = output(1)
    private val searched = FaceRegion()
    private val region = FaceRegion()
    private var following = false
    private var attempt = 0

    /** Milliseconds the last [find] took, for the log. */
    var millis = 0f
        private set

    /**
     * Finds the face in [picture]: its landmarks in pixels of the upright picture go to [points]
     * (478 pairs). A face that is followed costs one run of the landmark network; a search one of
     * the small detector.
     */
    fun find(picture: YuvPicture, points: DoubleArray): Boolean {
        val start = System.nanoTime()
        try {
            if (!following) {
                FacePicture.searchRegion(picture, attempt++, searched)
                FacePicture.cut(picture, searched, FacePicture.DETECTOR_SIDE, -1f, 1f, detectorInput)
                boxes.rewind()
                scores.rewind()
                detector.runForMultipleInputsOutputs(arrayOf<Any>(detectorInput), mapOf<Int, Any>(0 to boxes, 1 to scores))
                if (!FacePicture.detected(boxes, scores, searched, region)) return false
            }
            FacePicture.cut(picture, region, FacePicture.LANDMARK_SIDE, 0f, 1f, landmarkInput)
            values.rewind()
            presence.rewind()
            other.rewind()
            landmarks.runForMultipleInputsOutputs(
                arrayOf<Any>(landmarkInput), mapOf<Int, Any>(0 to values, 1 to presence, 2 to other),
            )
            // A logit: above zero is more likely a face than not.
            following = presence.get(0) > 0f
            if (!following) return false
            FacePicture.landmarks(values, region, points)
            return true
        } finally {
            millis = (System.nanoTime() - start) / 1e6f
        }
    }

    /** Forget the face followed; the next [find] searches. */
    fun forget() {
        following = false
    }

    override fun close() {
        detector.close()
        landmarks.close()
    }

    private fun output(size: Int): FloatBuffer = ByteBuffer.allocateDirect(size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    private fun asset(context: Context, name: String): ByteBuffer {
        val bytes = context.assets.open(name).use { it.readBytes() }
        return ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes).apply { rewind() }
    }

    private companion object {
        const val DETECTOR = "face/face_detector.tflite"
        const val LANDMARKS = "face/face_landmarks_detector.tflite"
    }
}

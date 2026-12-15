package com.vrtest.handphysics

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import kotlin.math.hypot

data class HandTrackingState(
    val isDetected: Boolean = false,
    val landmarks3D: List<FloatArray> = emptyList(), // 21 joints in view space
    val palmPosition: FloatArray = floatArrayOf(0f, 0f, -0.6f),
    val indexTipPosition: FloatArray = floatArrayOf(0f, 0f, -0.6f),
    val isGrabbing: Boolean = false,
    val isPointing: Boolean = false
)

class HandTrackerHelper(
    context: Context,
    private val onResult: (HandTrackingState) -> Unit
) {
    private var handLandmarker: HandLandmarker? = null

    init {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath("hand_landmarker.task")
            .build()

        val options = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setNumHands(1)
            .setMinHandDetectionConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setResultListener { result, _ -> parseResult(result) }
            .build()

        handLandmarker = HandLandmarker.createFromOptions(context, options)
    }

    fun processImage(imageProxy: ImageProxy) {
        val bitmap = Bitmap.createBitmap(imageProxy.width, imageProxy.height, Bitmap.Config.ARGB_8888)
        imageProxy.planes[0].buffer.rewind()
        bitmap.copyPixelsFromBuffer(imageProxy.planes[0].buffer)
        imageProxy.close()

        val mpImage = BitmapImageBuilder(bitmap).build()
        handLandmarker?.detectAsync(mpImage, SystemClock.uptimeMillis())
    }

    private fun parseResult(result: HandLandmarkerResult) {
        if (result.landmarks().isEmpty()) {
            onResult(HandTrackingState(isDetected = false))
            return
        }

        val lm = result.landmarks()[0]
        // Map normalized image coordinates [0..1] to 3D camera-relative view space
        val joints = lm.map { pt ->
            floatArrayOf(
                (pt.x() - 0.5f) * 1.4f,
                -(pt.y() - 0.5f) * 1.0f,
                -0.55f + (pt.z() * 0.8f)
            )
        }

        val wrist = lm[0]
        val indexTip = lm[8]
        val indexPip = lm[6]
        val middleTip = lm[12]
        val middlePip = lm[10]
        val ringTip = lm[16]
        val ringPip = lm[14]
        val pinkyTip = lm[20]
        val pinkyPip = lm[18]

        // Distance from wrist checks whether fingers are extended or curled
        fun isExtended(tipIdx: Int, pipIdx: Int): Boolean {
            val dTip = hypot((lm[tipIdx].x() - wrist.x()).toDouble(), (lm[tipIdx].y() - wrist.y()).toDouble())
            val dPip = hypot((lm[pipIdx].x() - wrist.x()).toDouble(), (lm[pipIdx].y() - wrist.y()).toDouble())
            return dTip > dPip * 1.15
        }

        val indexExt = isExtended(8, 6)
        val middleExt = isExtended(12, 10)
        val ringExt = isExtended(16, 14)
        val pinkyExt = isExtended(20, 18)

        val isGrabbing = !indexExt && !middleExt && !ringExt && !pinkyExt
        val isPointing = indexExt && !middleExt && !ringExt && !pinkyExt

        onResult(
            HandTrackingState(
                isDetected = true,
                landmarks3D = joints,
                palmPosition = joints[9], // Middle MCP acts as palm center
                indexTipPosition = joints[8],
                isGrabbing = isGrabbing,
                isPointing = isPointing
            )
        )
    }
}

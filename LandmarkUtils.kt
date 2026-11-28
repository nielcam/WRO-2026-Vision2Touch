package vision2touch.app.com

import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import kotlin.math.sqrt

object LandmarkUtils {

    private var previousShape: FloatArray? = null
    private var previousWrist: FloatArray? = null

    private const val ALPHA = 0.5f

    // Produces the original 63 hand-shape features.
    // Keep this unchanged for static sign training.
    fun normaliseLandmarks(
        landmarks: List<NormalizedLandmark>
    ): FloatArray {

        if (landmarks.isEmpty()) {
            return FloatArray(0)
        }

        val wrist = landmarks[0]

        val result = FloatArray(landmarks.size * 3)

        var index = 0

        for (landmark in landmarks) {
            result[index++] = landmark.x() - wrist.x()
            result[index++] = landmark.y() - wrist.y()
            result[index++] = landmark.z() - wrist.z()
        }

        if (landmarks.size > 9) {

            val dx = landmarks[9].x() - wrist.x()
            val dy = landmarks[9].y() - wrist.y()
            val dz = landmarks[9].z() - wrist.z()

            val scale = sqrt(dx * dx + dy * dy + dz * dz)

            if (scale > 0.0001f) {
                for (i in result.indices) {
                    result[i] /= scale
                }
            }
        }

        return result
    }

    // Smooth the 63 hand-shape features.
    fun smoothLandmarks(
        current: FloatArray
    ): FloatArray {

        val old = previousShape

        if (old == null || old.size != current.size) {
            previousShape = current.copyOf()
            return current.copyOf()
        }

        val smoothed = FloatArray(current.size)

        for (i in current.indices) {
            smoothed[i] =
                ALPHA * current[i] +
                        (1f - ALPHA) * old[i]
        }

        previousShape = smoothed.copyOf()

        return smoothed
    }

    // Obtain the wrist's position in camera coordinates.
    fun wristPosition(
        landmarks: List<NormalizedLandmark>
    ): FloatArray {

        if (landmarks.isEmpty()) {
            return FloatArray(0)
        }

        val wrist = landmarks[0]

        return floatArrayOf(
            wrist.x(),
            wrist.y(),
            wrist.z()
        )
    }

    // Smooth wrist coordinates separately.
    fun smoothWristPosition(
        current: FloatArray
    ): FloatArray {

        val old = previousWrist

        if (old == null || old.size != current.size) {
            previousWrist = current.copyOf()
            return current.copyOf()
        }

        val smoothed = FloatArray(current.size)

        for (i in current.indices) {
            smoothed[i] =
                ALPHA * current[i] +
                        (1f - ALPHA) * old[i]
        }

        previousWrist = smoothed.copyOf()

        return smoothed
    }

    // Combine 63 hand-shape features with 3 wrist-displacement features.
    fun createMotionFeatures(
        handShape: FloatArray,
        currentWrist: FloatArray,
        startingWrist: FloatArray
    ): FloatArray {

        if (
            handShape.size != 63 ||
            currentWrist.size != 3 ||
            startingWrist.size != 3
        ) {
            return FloatArray(0)
        }

        val result = FloatArray(66)

        for (i in handShape.indices) {
            result[i] = handShape[i]
        }

        result[63] = currentWrist[0] - startingWrist[0]
        result[64] = currentWrist[1] - startingWrist[1]
        result[65] = currentWrist[2] - startingWrist[2]

        return result
    }

    // Call when a new recording or recognition sequence starts/ends.
    fun resetSmoothing() {
        previousShape = null
        previousWrist = null
    }
}

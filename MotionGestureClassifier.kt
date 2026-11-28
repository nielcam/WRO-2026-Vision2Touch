
package vision2touch.app.com

import android.content.Context
import android.util.Log
import org.json.JSONArray
import kotlin.math.sqrt

private data class MotionExample(
    val label: String,
    val frames: List<FloatArray>
)

class MotionGestureClassifier(
    private val context: Context
) {

    companion object {
        private const val FEATURE_COUNT = 66
    }

    private val examples = mutableListOf<MotionExample>()

    // These thresholds will be calibrated using real recordings.
    private val maximumDistance = 0.35f
    private val minimumMotionEnergy = 0.001f

    init {
        loadExamples()
    }

    // =========================================
    // LOAD TRAINING EXAMPLES
    // =========================================

    private fun loadExamples() {

        try {

            // First look for newly recorded training data.
            val internalFile = context.getFileStreamPath(
                "gesture_sequences.json"
            )

            val json = if (internalFile.exists()) {
                internalFile.readText()
            } else {
                context.assets
                    .open("gesture_sequences.json")
                    .bufferedReader()
                    .use { it.readText() }
            }

            val array = JSONArray(json)

            examples.clear()

            for (i in 0 until array.length()) {

                val gesture = array.getJSONObject(i)

                val label = gesture.getString("label")
                val framesJson = gesture.getJSONArray("frames")

                val frames = mutableListOf<FloatArray>()

                for (j in 0 until framesJson.length()) {

                    val featureArray =
                        framesJson.getJSONArray(j)

                    val features =
                        FloatArray(featureArray.length())

                    for (k in features.indices) {
                        features[k] =
                            featureArray.getDouble(k).toFloat()
                    }

                    frames.add(features)
                }

                // Only accept complete 66-feature recordings.
                if (
                    frames.size >= 2 &&
                    frames.all {
                        it.size == FEATURE_COUNT
                    }
                ) {

                    examples.add(
                        MotionExample(
                            label,
                            frames
                        )
                    )
                } else {
                    Log.w(
                        "MotionClassifier",
                        "Skipping invalid example: $label"
                    )
                }
            }

            Log.d(
                "MotionClassifier",
                "Loaded ${examples.size} motion examples"
            )

            Log.d(
                "MotionClassifier",
                "Available gestures: ${getLabels()}"
            )

        } catch (e: Exception) {

            Log.e(
                "MotionClassifier",
                "Failed to load motion examples",
                e
            )
        }
    }

    // =========================================
    // GESTURE INFORMATION
    // =========================================

    fun getLabels(): List<String> {
        return examples.map {
            it.label
        }.distinct()
    }

    fun getExampleCount(label: String): Int {

        return examples.count {
            it.label.equals(label, ignoreCase = true)
        }
    }

    // =========================================
    // MOTION ENERGY
    // =========================================

    private fun calculateMotionEnergy(
        frames: List<FloatArray>
    ): Float {

        if (frames.size < 2) return 0f

        var totalMovement = 0f
        var comparisons = 0

        for (i in 1 until frames.size) {

            val previous = frames[i - 1]
            val current = frames[i]

            if (
                previous.size != FEATURE_COUNT ||
                current.size != FEATURE_COUNT
            ) {
                continue
            }

            var sum = 0f

            for (j in previous.indices) {

                val difference =
                    current[j] - previous[j]

                sum += difference * difference
            }

            totalMovement +=
                sqrt(sum / FEATURE_COUNT)

            comparisons++
        }

        return if (comparisons > 0) {
            totalMovement / comparisons
        } else {
            0f
        }
    }

    // =========================================
    // PREDICTION
    // =========================================

    fun predict(
        inputFrames: List<FloatArray>
    ): Prediction? {

        if (
            examples.isEmpty() ||
            inputFrames.size < 2
        ) {
            return null
        }

        // Validate the incoming feature format.
        if (
            inputFrames.any {
                it.size != FEATURE_COUNT
            }
        ) {
            Log.e(
                "MotionClassifier",
                "Invalid input. Expected 66 features per frame."
            )

            return null
        }

        // Reject sequences with insufficient movement.
        val motionEnergy =
            calculateMotionEnergy(inputFrames)

        if (motionEnergy < minimumMotionEnergy) {
            return null
        }

        var bestLabel: String? = null
        var bestDistance = Float.MAX_VALUE

        for (example in examples) {

            val distance = dynamicTimeWarping(
                inputFrames,
                example.frames
            )

            if (distance < bestDistance) {
                bestDistance = distance
                bestLabel = example.label
            }
        }

        if (bestLabel == null) return null

        Log.d("MotionClassifier", "Motion: energy=$motionEnergy best=$bestLabel distance=$bestDistance max=$maximumDistance")

        if (bestDistance > maximumDistance) {
            return null
        }

        val confidence =
            (1f - bestDistance / maximumDistance)
                .coerceIn(0f, 1f)

        return Prediction(
            label = bestLabel,
            confidence = confidence
        )
    }

    // =========================================
    // DYNAMIC TIME WARPING
    // =========================================

    private fun dynamicTimeWarping(
        first: List<FloatArray>,
        second: List<FloatArray>
    ): Float {

        val n = first.size
        val m = second.size

        val dp = Array(n + 1) {
            FloatArray(m + 1) {
                Float.POSITIVE_INFINITY
            }
        }

        dp[0][0] = 0f

        for (i in 1..n) {

            for (j in 1..m) {

                val cost = frameDistance(
                    first[i - 1],
                    second[j - 1]
                )

                val previous = minOf(
                    dp[i - 1][j],
                    dp[i][j - 1],
                    dp[i - 1][j - 1]
                )

                if (previous.isFinite()) {
                    dp[i][j] = cost + previous
                }
            }
        }

        // Normalise accumulated distance.
        return dp[n][m] / (n + m)
    }

    // =========================================
    // FRAME DISTANCE
    // =========================================

    private fun frameDistance(
        a: FloatArray,
        b: FloatArray
    ): Float {

        if (
            a.size != FEATURE_COUNT ||
            b.size != FEATURE_COUNT
        ) {
            return Float.MAX_VALUE
        }

        var sum = 0f

        for (i in a.indices) {

            val difference = a[i] - b[i]

            sum += difference * difference
        }

        return sqrt(sum / FEATURE_COUNT)
    }
}

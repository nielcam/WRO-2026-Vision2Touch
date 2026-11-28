package vision2touch.app.com
import android.util.Log
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.sqrt

data class Prediction(
    val label: String,
    val confidence: Float
)

class SignClassifier(
    private val context: Context
) {

    // The training data is now stored here:
    // /data/data/vision2touch.app.com/files/signs.json
    private val dataFile = File(
        context.filesDir,
        "signs.json"
    )

    private val examples =
        mutableListOf<SignExample>()

    init {
        loadExamples()
    }

    fun addExample(
        label: String,
        features: FloatArray
    ) {
        examples.add(
            SignExample(
                label,
                features
            )
        )

        saveExamples()
    }

    fun getExampleCount(
        label: String
    ): Int {

        return examples.count {
            it.label.equals(
                label,
                ignoreCase = true
            )
        }
    }

    fun getLabels(): List<String> {

        return examples
            .map { it.label }
            .distinct()
    }

    fun predict(
        features: FloatArray
    ): Prediction? {

        if (examples.isEmpty()) {
            return null
        }

        var bestExample: SignExample? = null
        var bestDistance = Float.MAX_VALUE

        for (example in examples) {

            val distance =
                euclideanDistance(
                    features,
                    example.features
                )

            if (distance < bestDistance) {
                bestDistance = distance
                bestExample = example
            }
        }

        val example = bestExample ?: return null

        val confidence =
            1f / (1f + bestDistance)

        val minimumConfidence = 0.60f

        if (confidence < minimumConfidence) {
            return null
        }

        return Prediction(
            label = example.label,
            confidence = confidence
        )
    }

    private fun euclideanDistance(
        a: FloatArray,
        b: FloatArray
    ): Float {

        if (a.size != b.size) {
            return Float.MAX_VALUE
        }

        var sum = 0f

        for (i in a.indices) {

            val difference =
                a[i] - b[i]

            sum += difference * difference
        }

        return sqrt(sum)
    }

    // ============================================================
    // SAVE TRAINING DATA TO signs.json
    // ============================================================

    private fun saveExamples() {

        try {

            val jsonArray = JSONArray()

            for (example in examples) {

                val objectJson = JSONObject()

                objectJson.put(
                    "label",
                    example.label
                )

                val featureArray = JSONArray()

                for (value in example.features) {
                    featureArray.put(value.toDouble())
                }

                objectJson.put(
                    "features",
                    featureArray
                )

                jsonArray.put(objectJson)
            }

            dataFile.writeText(
                jsonArray.toString(4)
            )

        } catch (e: Exception) {

            e.printStackTrace()
        }
    }
    private fun loadExamplesFromJson(
        jsonString: String
    ) {
        examples.clear()

        val jsonArray =
            JSONArray(jsonString)

        for (i in 0 until jsonArray.length()) {

            val objectJson =
                jsonArray.getJSONObject(i)

            val label =
                objectJson.getString("label")

            val featureArray =
                objectJson.getJSONArray("features")
            val features =
                FloatArray(featureArray.length())

            for (j in features.indices) {

                features[j] =
                    featureArray
                        .getDouble(j)
                        .toFloat()
            }

            examples.add(
                SignExample(
                    label,
                    features
                )
            )
        }
    }


    // ============================================================
    // LOAD TRAINING DATA FROM signs.json
    // ============================================================


    private fun loadExamples() {

        try {

            val jsonString = context.assets
                .open("signs.json")
                .bufferedReader()
                .use { it.readText() }

            loadExamplesFromJson(jsonString)

            Log.d(
                "SignClassifier",
                "Loaded ${examples.size} static training examples"
            )

        } catch (e: Exception) {

            Log.e(
                "SignClassifier",
                "Failed to load signs.json",
                e
            )
        }
    }


    // ============================================================
    // EXPORT A COPY OF signs.json
    // ============================================================

    fun exportExamples(): String {

        val jsonArray = JSONArray()

        for (example in examples) {

            val objectJson = JSONObject()

            objectJson.put(
                "label",
                example.label
            )

            val featureArray = JSONArray()

            for (value in example.features) {
                featureArray.put(
                    value.toDouble()
                )
            }

            objectJson.put(
                "features",
                featureArray
            )

            jsonArray.put(objectJson)
        }

        return jsonArray.toString(4)
    }

    fun exportExamplesToFile(): File {

        val file = File(
            context.filesDir,
            "signs.json"
        )

        file.writeText(
            exportExamples()
        )

        return file
    }
}

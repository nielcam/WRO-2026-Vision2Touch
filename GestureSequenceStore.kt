
package vision2touch.app.com

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class GestureSequenceStore(context: Context) {

    private val file = File(
        context.filesDir,
        "gesture_sequences.json"
    )

    fun save(
        label: String,
        frames: List<FloatArray>
    ) {
        require(label.isNotBlank())
        require(frames.isNotEmpty())
        require(frames.all { it.size == 63 })

        val root = if (file.exists()) {
            JSONArray(file.readText())
        } else {
            JSONArray()
        }

        val gesture = JSONObject()
        gesture.put("label", label)

        val frameArray = JSONArray()

        frames.forEach { frame ->
            val coordinates = JSONArray()

            frame.forEach { value ->
                coordinates.put(value.toDouble())
            }

            frameArray.put(coordinates)
        }

        gesture.put("frames", frameArray)
        root.put(gesture)

        file.writeText(root.toString(2))
    }

    fun getRecordingCount(): Int {
        if (!file.exists()) return 0
        return JSONArray(file.readText()).length()
    }

    fun exportJson(): String {
        return if (file.exists()) {
            JSONArray(file.readText()).toString(2)
        } else {
            "[]"
        }
    }
}

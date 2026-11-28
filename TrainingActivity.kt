

package vision2touch.app.com

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class TrainingActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var signLabelInput: EditText
    private lateinit var recordButton: Button
    private lateinit var motionButton: Button
    private lateinit var countText: TextView
    private lateinit var motionCountText: TextView
    private lateinit var finishButton: Button
    private lateinit var exportButton: Button

    private lateinit var classifier: SignClassifier
    private lateinit var handLandmarker: HandLandmarker

    private var cameraProvider: ProcessCameraProvider? = null
    private lateinit var cameraExecutor: ExecutorService

    private var isRecording = false
    private var samplesCollected = 0

    private var isMotionRecording = false
    private val gestureFrames = mutableListOf<FloatArray>()
    private var motionLabel = ""

    private var startingWrist: FloatArray? = null

    private val requiredFrames = 30
    private val maxLostFrames = 10
    private val frameIntervalMs = 100L

    private var consecutiveLostFrames = 0
    private var lastGestureFrameTime = 0L
    private var lastTimestamp = 0L

    private val motionDataFile: File
        get() = File(filesDir, "gesture_sequences.json")

    private val cameraPermissionRequest =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) {
                setupCamera()
            } else {
                showMessage("Camera permission is required")
            }
        }

    private val exportGestureLauncher =
        registerForActivityResult(
            ActivityResultContracts.CreateDocument("application/json")
        ) { uri ->
            if (uri != null) {
                try {
                    val json = if (motionDataFile.exists()) {
                        motionDataFile.readText()
                    } else {
                        "[]"
                    }

                    contentResolver.openOutputStream(uri)?.use {
                        it.write(json.toByteArray(Charsets.UTF_8))
                    } ?: throw Exception("Cannot open export destination")

                    showMessage("Motion data exported successfully")
                } catch (e: Exception) {
                    showMessage("Export failed: ${e.message}")
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_training)

        cameraExecutor = Executors.newSingleThreadExecutor()
        classifier = SignClassifier(this)

        previewView = findViewById(R.id.previewView)
        signLabelInput = findViewById(R.id.signLabelInput)
        recordButton = findViewById(R.id.recordButton)
        motionButton = findViewById(R.id.btnMotionRecord)
        countText = findViewById(R.id.countText)
        motionCountText = findViewById(R.id.motionCountText)
        finishButton = findViewById(R.id.finishButton)
        exportButton = findViewById(R.id.btnExportMotion)

        setupButtons()
        setupHandLandmarker()

        if (
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            setupCamera()
        } else {
            cameraPermissionRequest.launch(Manifest.permission.CAMERA)
        }
    }

    private fun setupButtons() {

        recordButton.setOnClickListener {

            if (isMotionRecording) {
                showMessage("Finish motion recording first")
                return@setOnClickListener
            }

            if (!isRecording && signLabelInput.text.isBlank()) {
                showMessage("Enter a sign name first")
                return@setOnClickListener
            }

            isRecording = !isRecording

            if (isRecording) {
                samplesCollected = 0
                countText.text = "Static samples collected: 0"
                recordButton.text = "Stop Static Recording"
            } else {
                recordButton.text = "Start Static Recording"
            }
        }

        motionButton.setOnClickListener {

            if (isRecording) {
                showMessage("Stop static recording first")
                return@setOnClickListener
            }

            if (!isMotionRecording) {

                val label = signLabelInput.text.toString().trim()

                if (label.isEmpty()) {
                    showMessage("Enter a gesture name first")
                    return@setOnClickListener
                }

                motionLabel = label
                gestureFrames.clear()
                startingWrist = null

                LandmarkUtils.resetSmoothing()

                lastGestureFrameTime = 0L
                consecutiveLostFrames = 0

                isMotionRecording = true

                motionButton.text = "Stop Motion Recording"
                motionCountText.text = "Motion frames: 0/$requiredFrames"

                showMessage("Perform the $motionLabel gesture now")

            } else {
                finishMotionRecording()
            }
        }

        exportButton.setOnClickListener {
            if (isMotionRecording) {
                showMessage("Finish recording before exporting")
            } else {
                exportGestureLauncher.launch("gesture_sequences.json")
            }
        }

        finishButton.setOnClickListener {

            isRecording = false
            recordButton.text = "Start Static Recording"

            if (isMotionRecording) {
                cancelMotionRecording()
            }

            try {
                classifier.exportExamplesToFile()
                showMessage("Training data saved")
                finish()
            } catch (e: Exception) {
                showMessage("Save failed: ${e.message}")
            }
        }
    }

    private fun finishMotionRecording() {

        if (!isMotionRecording) return

        isMotionRecording = false
        motionButton.text = "Record Motion Gesture"

        if (gestureFrames.size != requiredFrames) {
            cancelMotionRecording()
            showMessage("Recording incomplete. Try again.")
            return
        }

        saveMotionGesture()
    }

    private fun cancelMotionRecording() {

        isMotionRecording = false
        gestureFrames.clear()
        startingWrist = null

        LandmarkUtils.resetSmoothing()

        motionButton.text = "Record Motion Gesture"
        motionCountText.text = "Motion frames: 0/$requiredFrames"
    }

    private fun saveMotionGesture() {

        try {
            val jsonArray = if (motionDataFile.exists()) {
                JSONArray(motionDataFile.readText())
            } else {
                JSONArray()
            }

            val gestureObject = JSONObject()
            gestureObject.put("label", motionLabel)

            val framesArray = JSONArray()

            for (frame in gestureFrames) {
                val featureArray = JSONArray()

                for (value in frame) {
                    featureArray.put(value.toDouble())
                }

                framesArray.put(featureArray)
            }

            gestureObject.put("frames", framesArray)
            jsonArray.put(gestureObject)

            val temporaryFile = File(filesDir, "gesture_sequences.tmp")
            temporaryFile.writeText(jsonArray.toString(4))

            if (!temporaryFile.renameTo(motionDataFile)) {
                motionDataFile.writeText(jsonArray.toString(4))
                temporaryFile.delete()
            }

            showMessage("$motionLabel gesture saved successfully")

        } catch (e: Exception) {
            showMessage("Could not save gesture: ${e.message}")
        } finally {
            gestureFrames.clear()
            startingWrist = null
            LandmarkUtils.resetSmoothing()
            motionCountText.text = "Motion frames: 0/$requiredFrames"
        }
    }

    private fun setupHandLandmarker() {

        try {
            val baseOptions = BaseOptions.builder()
                .setModelAssetPath("hand_landmarker.task")
                .build()

            val options =
                HandLandmarker.HandLandmarkerOptions.builder()
                    .setBaseOptions(baseOptions)
                    .setRunningMode(RunningMode.LIVE_STREAM)
                    .setNumHands(1)
                    .setResultListener { result, _ ->
                        runOnUiThread {
                            onHandResult(result)
                        }
                    }
                    .setErrorListener { error ->
                        showMessage("Hand detection error: ${error.message}")
                    }
                    .build()

            handLandmarker =
                HandLandmarker.createFromOptions(this, options)

        } catch (e: Exception) {
            showMessage("MediaPipe initialization failed: ${e.message}")
        }
    }

    private fun onHandResult(result: HandLandmarkerResult) {

        if (isFinishing || isDestroyed) return

        if (result.landmarks().isEmpty()) {

            if (isMotionRecording) {
                consecutiveLostFrames++

                if (consecutiveLostFrames >= maxLostFrames) {
                    cancelMotionRecording()
                    showMessage("Hand not detected. Please try again.")
                }
            }

            return
        }

        consecutiveLostFrames = 0

        val handPoints = result.landmarks()[0]

        val features = LandmarkUtils.normaliseLandmarks(handPoints)

        if (features.size != 63) return

        // Static sign recording uses the original 63 features.
        if (isRecording) {
            val label = signLabelInput.text.toString().trim()

            if (label.isNotEmpty()) {
                classifier.addExample(label, features.copyOf())
                samplesCollected++
                countText.text = "Static samples collected: $samplesCollected"
            }
        }

        // Motion recording uses 66 features:
        // 63 normalised hand coordinates + 3 wrist movement coordinates.
        if (isMotionRecording) {

            val currentTime = SystemClock.elapsedRealtime()

            if (currentTime - lastGestureFrameTime >= frameIntervalMs) {

                if (gestureFrames.size < requiredFrames) {

                    val smoothedShape =
                        LandmarkUtils.smoothLandmarks(features)

                    val wrist =
                        LandmarkUtils.smoothWristPosition(
                            LandmarkUtils.wristPosition(handPoints)
                        )

                    if (startingWrist == null) {
                        startingWrist = wrist.copyOf()
                    }

                    val motionFeatures =
                        LandmarkUtils.createMotionFeatures(
                            smoothedShape,
                            wrist,
                            startingWrist!!
                        )

                    if (motionFeatures.size == 66) {
                        gestureFrames.add(motionFeatures)
                        lastGestureFrameTime = currentTime

                        motionCountText.text =
                            "Motion frames: ${gestureFrames.size}/$requiredFrames"
                    }
                }
            }

            if (gestureFrames.size >= requiredFrames) {
                finishMotionRecording()
            }
        }
    }

    private fun setupCamera() {

        val cameraProviderFuture =
            ProcessCameraProvider.getInstance(this)

        cameraProviderFuture.addListener({

            try {
                val provider = cameraProviderFuture.get()
                cameraProvider = provider

                val preview = Preview.Builder()
                    .build()
                    .also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }

                val imageAnalysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(
                        ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
                    )
                    .setOutputImageFormat(
                        ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888
                    )
                    .build()

                imageAnalysis.setAnalyzer(cameraExecutor) { imageProxy ->
                    try {
                        if (!::handLandmarker.isInitialized) {
                            return@setAnalyzer
                        }

                        val mpImage = convertToMPImage(imageProxy)

                        var timestamp = SystemClock.elapsedRealtime()

                        if (timestamp <= lastTimestamp) {
                            timestamp = lastTimestamp + 1
                        }

                        lastTimestamp = timestamp

                        handLandmarker.detectAsync(mpImage, timestamp)

                    } catch (e: Exception) {
                        e.printStackTrace()
                    } finally {
                        imageProxy.close()
                    }
                }

                provider.unbindAll()

                provider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    imageAnalysis
                )

            } catch (e: Exception) {
                showMessage("Camera setup failed: ${e.message}")
            }

        }, ContextCompat.getMainExecutor(this))
    }

    private fun convertToMPImage(imageProxy: ImageProxy): MPImage {
        val bitmap = imageProxy.toBitmap()
        return BitmapImageBuilder(bitmap).build()
    }

    private fun showMessage(message: String) {
        runOnUiThread {
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {

        isRecording = false
        isMotionRecording = false

        cameraProvider?.unbindAll()

        if (::handLandmarker.isInitialized) {
            handLandmarker.close()
        }

        if (::cameraExecutor.isInitialized) {
            cameraExecutor.shutdown()
        }

        super.onDestroy()
    }
}

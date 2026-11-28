
package vision2touch.app.com

import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import android.bluetooth.BluetoothSocket
import java.util.UUID
import java.util.concurrent.Executors
import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatImageButton
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.io.IOException
import java.util.concurrent.ExecutorService

class RecognitionActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var detectedSignText: TextView

    private lateinit var cameraExecutor: ExecutorService
    private lateinit var bluetoothExecutor: ExecutorService

    private lateinit var classifier: SignClassifier

    private val sppUUID: UUID =
        UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    private var isConnecting = false

    private var handLandmarker: HandLandmarker? = null
    // Sign already sent to the Pico.
    private var lastSentSign: String? = null

    // Track stable predictions.
    private var candidateSign: String? = null
    private var consecutiveFrames = 0

    private val requiredFrames = 8
    private val minimumConfidence = 0.40f

    private lateinit var motionClassifier: MotionGestureClassifier

    // =========================================
// MOTION RECOGNITION
// =========================================

    private val motionFrames = mutableListOf<FloatArray>()
    private var lastDisplayedMotionSign: String? = null
    private var lastDisplayedMotionTime = 0L
    private var lowConfidenceFrames = 0
    private var motionMismatchCount = 0
    private var motionLowConfidenceCount = 0
    private var emptyHandFrames = 0
    private var motionStartingWrist: FloatArray? = null
    private val motionWindowSize = 20
    private val motionSampleIntervalMs = 33L

    private var lastMotionSampleTime = 0L

    private var lastSentMotionSign: String? = null

    private var motionCandidate: String? = null
    private var consecutiveMotionMatches = 0

    private val requiredMotionMatches = 3

    private val minimumMotionConfidence = 0.40f

    private val jPath = mutableListOf<Pair<Float, Float>>()

    // HC-05 Bluetooth connection.
    @Volatile
    private var bluetoothSocket: BluetoothSocket? = null

    @Volatile
    private var bluetoothConnected = false

    // Camera permission.
    private val requestPermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { isGranted ->

            if (isGranted) {
                startCamera()
            } else {
                Log.e("CameraX", "Camera permission denied")

                detectedSignText.text =
                    "Camera permission is required"
            }
        }

    // Bluetooth permission for Android 12+.
    private val bluetoothPermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { isGranted ->

            if (isGranted) {
                connectToHC05()
            } else {
                Log.e(
                    "Bluetooth",
                    "Bluetooth connection permission denied"
                )

                if (::detectedSignText.isInitialized) {
                    detectedSignText.text =
                        "Bluetooth permission denied"
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContentView(R.layout.activity_recognition)

        // X button: return to the previous screen.
        val closeButton =
            findViewById<AppCompatImageButton>(R.id.closeButton)

        closeButton.setOnClickListener {
            Log.d("Navigation", "Returning to home screen")
            finish()
        }

        previewView = findViewById(R.id.previewView)
        detectedSignText = findViewById(R.id.detectedSignText)

        cameraExecutor = Executors.newSingleThreadExecutor()
        bluetoothExecutor = Executors.newSingleThreadExecutor()

        classifier = SignClassifier(this)

        motionClassifier = MotionGestureClassifier(this)

        Log.d(
            "MotionRecognition",
            "Available motion gestures: ${motionClassifier.getLabels()}"
        )

        setupHandLandmarker()

        // Connect to the paired HC-05.
        connectToHC05()

        // Start camera.
        if (
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            requestPermissionLauncher.launch(
                Manifest.permission.CAMERA
            )
        }
    }

    // =========================================
    // BLUETOOTH CONNECTION
    // =========================================


    private fun connectToHC05() {

        // Avoid duplicate connections.
        if (bluetoothSocket?.isConnected == true) {
            Log.d("HC-05", "Already connected")
            return
        }

        if (isConnecting) {
            Log.d("HC-05", "Connection already in progress")
            return
        }

        // Request Android 12+ Bluetooth permission.
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.BLUETOOTH_CONNECT
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            bluetoothPermissionLauncher.launch(
                Manifest.permission.BLUETOOTH_CONNECT
            )
            return
        }

        isConnecting = true

        bluetoothExecutor.execute {

            var newSocket: BluetoothSocket? = null

            try {
                val manager =
                    getSystemService(BluetoothManager::class.java)

                val adapter: BluetoothAdapter? = manager.adapter

                if (adapter == null) {
                    Log.e("Bluetooth", "Bluetooth is not supported")
                    return@execute
                }

                if (!adapter.isEnabled) {
                    Log.e("Bluetooth", "Please enable Bluetooth")
                    return@execute
                }

                // Find the already-paired HC-05.
                val device: BluetoothDevice? =
                    adapter.bondedDevices.find {
                        it.name == "HC-05"
                    }

                if (device == null) {
                    Log.e("Bluetooth", "HC-05 not found")

                    runOnUiThread {
                        detectedSignText.text =
                            "Please pair HC-05 in Bluetooth settings"
                    }

                    return@execute
                }

                Log.d("Bluetooth", "Connecting to ${device.name}")

                // First attempt: insecure RFCOMM connection.
                try {
                    newSocket =
                        device.createInsecureRfcommSocketToServiceRecord(
                            sppUUID
                        )

                    newSocket.connect()

                } catch (e: Exception) {

                    Log.w(
                        "Bluetooth",
                        "Standard connection failed. Trying fallback.",
                        e
                    )

                    try {
                        newSocket?.close()
                    } catch (_: IOException) {
                    }

                    newSocket =
                        device.javaClass.getMethod(
                            "createRfcommSocket",
                            Int::class.javaPrimitiveType
                        ).invoke(device, 1) as BluetoothSocket

                    newSocket.connect()
                }

                bluetoothSocket = newSocket
                bluetoothConnected = true

                Log.d(
                    "Bluetooth",
                    "Connected to HC-05 successfully"
                )

                runOnUiThread {
                    detectedSignText.text = "Bluetooth connected"
                }

            } catch (e: Exception) {

                bluetoothConnected = false

                try {
                    newSocket?.close()
                } catch (_: IOException) {
                }

                if (bluetoothSocket === newSocket) {
                    bluetoothSocket = null
                }

                Log.e(
                    "Bluetooth",
                    "Failed to connect to HC-05",
                    e
                )

                runOnUiThread {
                    detectedSignText.text =
                        "Bluetooth connection failed"
                }

            } finally {

                // Always reset the connection flag.
                isConnecting = false
            }
        }
    }


    // =========================================
    // MEDIAPIPE HAND LANDMARKER
    // =========================================

    private fun setupHandLandmarker() {

        val baseOptions =
            BaseOptions.builder()
                .setModelAssetPath("hand_landmarker.task")
                .build()

        val options =
            HandLandmarker.HandLandmarkerOptions
                .builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.LIVE_STREAM)
                .setNumHands(1)
                .setMinHandDetectionConfidence(0.5f)
                .setMinHandPresenceConfidence(0.5f)
                .setMinTrackingConfidence(0.5f)
                .setResultListener { result, _ ->
                    handleHandLandmarkerResult(result)
                }
                .setErrorListener { error ->
                    Log.e(
                        "MediaPipe",
                        "Hand Landmarker error",
                        error
                    )
                }
                .build()

        handLandmarker =
            HandLandmarker.createFromOptions(
                this,
                options
            )
    }

    // =========================================
    // CAMERA
    // =========================================

    private fun startCamera() {

        val cameraProviderFuture =
            ProcessCameraProvider.getInstance(this)

        cameraProviderFuture.addListener({

            val cameraProvider =
                cameraProviderFuture.get()

            val cameraSelector =
                CameraSelector.DEFAULT_BACK_CAMERA

            val preview =
                Preview.Builder()
                    .build()
                    .also {
                        it.surfaceProvider =
                            previewView.surfaceProvider
                    }

            val imageAnalysis =
                ImageAnalysis.Builder()
                    .setBackpressureStrategy(
                        ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
                    )
                    .setOutputImageFormat(
                        ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888
                    )
                    .build()

            imageAnalysis.setAnalyzer(cameraExecutor) { imageProxy ->

                try {
                    val bitmap = imageProxy.toBitmap()

                    val mpImage =
                        BitmapImageBuilder(bitmap).build()

                    val timestamp =
                        System.currentTimeMillis()

                    handLandmarker?.detectAsync(
                        mpImage,
                        timestamp
                    )

                } catch (e: Exception) {

                    Log.e(
                        "MediaPipe",
                        "Frame processing error",
                        e
                    )

                } finally {
                    imageProxy.close()
                }
            }

            try {
                cameraProvider.unbindAll()

                cameraProvider.bindToLifecycle(
                    this,
                    cameraSelector,
                    preview,
                    imageAnalysis
                )

            } catch (e: Exception) {
                Log.e(
                    "CameraX",
                    "Camera failed",
                    e
                )
            }

        }, ContextCompat.getMainExecutor(this))
    }

    // =========================================
    // SIGN RECOGNITION
    // =========================================

    private fun handleHandLandmarkerResult(
        result: HandLandmarkerResult
    ) {

        if (result.landmarks().isEmpty()) {
            LandmarkUtils.resetSmoothing()
            emptyHandFrames++

            // Only give up after ~10 empty frames (~300ms) of truly no hand
            // 1-2 dropped frames while moving should NOT wipe the J
            if (emptyHandFrames < 10) {
                return
            }

            runOnUiThread {
                detectedSignText.text = "No hand detected"
            }

            lastSentSign = null
            candidateSign = null
            consecutiveFrames = 0
            motionFrames.clear()
            lastMotionSampleTime = 0L
            lastSentMotionSign = null
            motionCandidate = null
            consecutiveMotionMatches = 0
            motionStartingWrist = null
            emptyHandFrames = 0
            return
        }
// Hand is back — reset the dropout counter
        emptyHandFrames = 0

        val hand = result.landmarks()[0]

        // Original 63 features for static recognition.
        val features =
            LandmarkUtils.normaliseLandmarks(hand)

        // Smoothed shape for dynamic recognition.
        val smoothedShape =
            LandmarkUtils.smoothLandmarks(features)
        // Smoothed wrist position.
        val wrist =
            LandmarkUtils.smoothWristPosition(
                LandmarkUtils.wristPosition(hand)
            )


        // J CHECK - runs before generic motion, so J doesn't get stuck
        //if (checkForJGesture(hand)) {
        //    sendSignToPico("J")
        //    motionFrames.clear()
        //    jPath.clear()
        //    return
        //}

        // =========================================
        // MOTION GESTURE RECOGNITION
        // =========================================

        val currentTime = System.currentTimeMillis()

        if (
            currentTime - lastMotionSampleTime >=
            motionSampleIntervalMs
        ) {

            if (motionStartingWrist == null) {
                motionStartingWrist = wrist.copyOf()
            }

            val motionFeatures =
                LandmarkUtils.createMotionFeatures(
                    smoothedShape,
                    wrist,
                    motionStartingWrist!!
                )

            if (motionFeatures.size == 66) {

                motionFrames.add(motionFeatures.copyOf())

                lastMotionSampleTime = currentTime

                if (motionFrames.size > motionWindowSize) {
                    motionFrames.removeAt(0)
                }

                if (motionFrames.size == motionWindowSize) {

                    val motionPrediction =
                        motionClassifier.predict(motionFrames)

                    if (
                        motionPrediction != null &&
                        motionPrediction.confidence >= minimumMotionConfidence
                    ) {
                        motionLowConfidenceCount = 0

                        if (motionPrediction.label == motionCandidate) {
                            consecutiveMotionMatches++
                            motionMismatchCount = 0
                        } else {
                            // Don't throw away J on 1 wobbly frame
                            motionMismatchCount++
                            if (motionMismatchCount >= 2) {
                                motionCandidate = motionPrediction.label
                                consecutiveMotionMatches = 1
                                motionMismatchCount = 0
                            }
                            // else: keep old motionCandidate, ignore this 1 bad frame
                        }

                        runOnUiThread {
                            detectedSignText.text =
                                "Motion: ${motionCandidate}\n\n" +
                                        "Confidence: " +
                                        "${(motionPrediction.confidence * 100).toInt()}%"
                        }

                        if (
                            consecutiveMotionMatches >= requiredMotionMatches &&
                            motionCandidate != lastSentMotionSign
                        ) {

                            lastSentMotionSign =
                                motionCandidate

                            Log.d(
                                "MotionRecognition",
                                "Recognised motion: ${motionCandidate}"
                            )

                            sendSignToPico(motionCandidate!!)
                        }

                    } else {
                    // Low confidence for 1 frame - don't wipe J yet
                    motionLowConfidenceCount++
                    if (motionLowConfidenceCount >= 5) {
                        // Only give up after 5 bad frames in a row (~150ms)
                        motionCandidate = null
                        consecutiveMotionMatches = 0
                        motionLowConfidenceCount = 0
                    }
                    // else: keep old motionCandidate, keep counting
                }
                }
            }
        }
        val prediction =
            classifier.predict(features)
        if (
            prediction == null ||
            prediction.confidence < minimumConfidence
        ) {
            lowConfidenceFrames++

            // Only give up after 5 bad frames in a row.
            // 1 bad frame during a J is normal - ignore it and keep showing J.
            if (lowConfidenceFrames < 12) {
                return
            }

            // We really lost the hand now
            lowConfidenceFrames = 0
            candidateSign = null
            consecutiveFrames = 0

            runOnUiThread {
                detectedSignText.text = "Recognising sign..."
            }
            return
        }

// Good frame - reset the bad-frame counter
        lowConfidenceFrames = 0


        val currentSign = prediction.label

        runOnUiThread {
            detectedSignText.text =
                "${prediction.label}\n\n" +
                        "Confidence: " +
                        "${(prediction.confidence * 100).toInt()}%"
        }

        // Require a stable prediction across frames.
        if (currentSign == candidateSign) {
            consecutiveFrames++
        } else {
            candidateSign = currentSign
            consecutiveFrames = 1
        }

        // Send each stable sign once until the hand disappears
        // or another sign becomes the current prediction.
        if (
            consecutiveFrames >= requiredFrames &&
            currentSign != lastSentSign
        ) {
            lastSentSign = currentSign

            Log.d(
                "Recognition",
                "Sending sign: $currentSign"
            )

            sendSignToPico(currentSign)
        }
    }

    // =========================================
    // SEND SIGN OVER BLUETOOTH
    // =========================================

    private fun sendSignToPico(sign: String) {

        bluetoothExecutor.execute {

            try {
                val socket = bluetoothSocket

                if (
                    socket == null ||
                    !bluetoothConnected ||
                    !socket.isConnected
                ) {
                    Log.e(
                        "Bluetooth",
                        "Not connected. Sign not sent: $sign"
                    )
                    return@execute
                }

                // Send sign followed by newline.
                val message = "$sign\n"

                socket.outputStream.write(
                    message.toByteArray(Charsets.UTF_8)
                )

                socket.outputStream.flush()

                Log.d(
                    "Bluetooth",
                    "Sent sign to Pico: $sign"
                )

            } catch (e: Exception) {

                bluetoothConnected = false

                Log.e(
                    "Bluetooth",
                    "Failed to send sign: $sign",
                    e
                )
            }
        }
    }

    // =========================================
    // CLEANUP
    // =========================================

    override fun onDestroy() {

        handLandmarker?.close()

        if (::cameraExecutor.isInitialized) {
            cameraExecutor.shutdown()
        }

        bluetoothConnected = false

        try {
            bluetoothSocket?.close()
        } catch (e: IOException) {
            Log.e(
                "Bluetooth",
                "Error closing Bluetooth socket",
                e
            )
        }

        bluetoothSocket = null

        if (::bluetoothExecutor.isInitialized) {
            bluetoothExecutor.shutdown()
        }

        super.onDestroy()
    }

    // J = pinky tip traces down then left, like drawing a J
    // J = pinky tip traces down then hooks sideways
    private fun checkForJGesture(hand: List<NormalizedLandmark>): Boolean {
        val tip = hand[20]
        val wrist = hand[0]

        val relX = tip.x() - wrist.x()
        val relY = tip.y() - wrist.y()
        jPath.add(relX to relY)

        if (jPath.size > 15) jPath.removeAt(0)
        if (jPath.size < 12) return false

        val start = jPath.first()
        val mid = jPath[jPath.size / 2]
        val end = jPath.last()

        val wentDown = mid.second > start.second + 0.04f
        // Accept hook LEFT or RIGHT - front camera is mirrored
        val hooked = kotlin.math.abs(end.first - mid.first) > 0.03f
        val totalMove = kotlin.math.abs(end.first - start.first) +
                kotlin.math.abs(end.second - start.second)

        Log.d("J_DEBUG", "down=$wentDown hooked=$hooked total=$totalMove start=$start mid=$mid end=$end")

        return wentDown && hooked
    }
}

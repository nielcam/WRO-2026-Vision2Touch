package vision2touch.app.com
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var speechResult: TextView

    // Handles the result returned by Android's speech recognition
    private val speechLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->

            if (result.resultCode == RESULT_OK) {

                val data = result.data

                val results =
                    data?.getStringArrayListExtra(
                        RecognizerIntent.EXTRA_RESULTS
                    )

                val spokenText =
                    results?.firstOrNull()

                if (!spokenText.isNullOrEmpty()) {

                    speechResult.text = spokenText

                } else {

                    Toast.makeText(
                        this,
                        "No speech detected",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContentView(R.layout.activity_main)

        // Recognition button
        val runButton =
            findViewById<Button>(R.id.btnRun)

        // Speech button
        val speechButton =
            findViewById<Button>(R.id.btnSpeech)

        // Further Training button
        val trainButton =
            findViewById<Button>(R.id.btnTrain)

        // Text where the English speech will appear
        speechResult =
            findViewById(R.id.speechResult)

        // RECOGNISE
        runButton.setOnClickListener {

            startActivity(
                Intent(
                    this,
                    RecognitionActivity::class.java
                )
            )
        }

        // SPEAK
        speechButton.setOnClickListener {

            startSpeechRecognition()
        }
        // FURTHER TRAINING
        trainButton.setOnClickListener {

            startActivity(
                Intent(
                    this,
                    TrainingActivity::class.java
                )
            )
        }
    }


    private fun startSpeechRecognition() {

        val intent =
            Intent(
                RecognizerIntent.ACTION_RECOGNIZE_SPEECH
            ).apply {

                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )

                // English (United Kingdom)
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE,
                    "en-GB"
                )

                putExtra(
                    RecognizerIntent.EXTRA_PROMPT,
                    "Speak now"
                )
            }

        try {

            speechLauncher.launch(intent)

        } catch (e: Exception) {

            Toast.makeText(
                this,
                "Speech recognition is not available on this device",
                Toast.LENGTH_LONG
            ).show()
        }
    }
}

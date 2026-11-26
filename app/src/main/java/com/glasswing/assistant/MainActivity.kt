package com.glasswing.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.util.Locale

class MainActivity : AppCompatActivity(), RecognitionListener {

    private lateinit var btnMic: Button
    private lateinit var tvStatus: TextView
    private lateinit var chatLog: LinearLayout
    private lateinit var scroll: ScrollView
    private var tts: TextToSpeech? = null
    private var recognizer: SpeechRecognizer? = null
    private lateinit var llm: LlmClient
    private var listening = false

    private val recordPermissionCode = 42

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        btnMic = findViewById(R.id.btnMic)
        tvStatus = findViewById(R.id.tvStatus)
        chatLog = findViewById(R.id.chatLog)
        scroll = findViewById(R.id.scroll)
        llm = LlmClient(this)

        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.getDefault()
                applyVoiceSettings()
            }
        }

        btnMic.setOnTouchListener { _: View, event: MotionEvent ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> startListening()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> stopListening()
            }
            true
        }

        findViewById<Button>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        setStatus(getString(R.string.status_ready))
    }

    override fun onResume() {
        super.onResume()
        applyVoiceSettings()
    }

    private fun applyVoiceSettings() {
        val prefs = getSharedPreferences("glasswing", MODE_PRIVATE)
        val pitch = prefs.getFloat("voice_pitch", 1.0f)
        val speed = prefs.getFloat("voice_speed", 1.0f)
        tts?.setPitch(pitch)
        tts?.setSpeechRate(speed)
    }

    private fun setStatus(text: String) {
        runOnUiThread { tvStatus.text = text }
    }

    private fun startListening() {
        if (listening) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.RECORD_AUDIO), recordPermissionCode
            )
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            setStatus(getString(R.string.status_no_stt))
            return
        }
        listening = true
        stopSpeaking()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(this@MainActivity)
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        recognizer?.startListening(intent)
        setStatus(getString(R.string.status_listening))
    }

    private fun stopListening() {
        listening = false
        recognizer?.stopListening()
    }

    // --- RecognitionListener ---
    override fun onResults(results: Bundle) {
        val text = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
        if (!text.isNullOrBlank()) {
            addChatBubble(text, true)
            sendToLlm(text)
        } else {
            setStatus(getString(R.string.status_ready))
        }
        recognizer?.destroy()
        recognizer = null
        listening = false
    }

    override fun onPartialResults(partialResults: Bundle) {
        val text = partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
        if (!text.isNullOrBlank()) setStatus(text)
    }

    override fun onError(error: Int) {
        listening = false
        recognizer?.destroy()
        recognizer = null
        setStatus(
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH -> getString(R.string.status_no_match)
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> getString(R.string.status_timeout)
                else -> getString(R.string.status_error, error)
            }
        )
    }

    override fun onRmsChanged(rmsdB: Float) {}
    override fun onBeginningOfSpeech() {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onEvent(eventType: Int, params: Bundle?) {}
    override fun onReadyForSpeech(params: Bundle?) {}

    private fun sendToLlm(text: String) {
        setStatus(getString(R.string.status_thinking))
        llm.chat(text, object : LlmClient.Callback {
            override fun onToken(token: String) {
                runOnUiThread { setStatus(token) }
            }

            override fun onComplete(fullReply: String) {
                addChatBubble(fullReply, false)
                setStatus(getString(R.string.status_ready))
                speak(fullReply)
            }

            override fun onError(message: String) {
                addChatBubble(message, false)
                setStatus(getString(R.string.status_error_msg, message))
            }
        })
    }

    private fun speak(text: String) {
        val prefs = getSharedPreferences("glasswing", MODE_PRIVATE)
        val useGemini = prefs.getBoolean("use_gemini_tts", true)
        val speed = prefs.getFloat("voice_speed", 1.0f)
        if (useGemini) {
            TtsClient.synthesize(this, text, speed, object : TtsClient.Callback {
                override fun onAudioReady(mp3Bytes: ByteArray, mime: String) {
                    setStatus(getString(R.string.status_speaking))
                    TtsClient.playAudio(this@MainActivity, mp3Bytes, mime) {}
                }

                override fun onFallbackToSystemTts(reason: String) {
                    runOnUiThread {
                        setStatus("online TTS fallback: $reason")
                    }
                    speakWithSystem(text)
                }
            })
        } else {
            speakWithSystem(text)
        }
    }

    private fun speakWithSystem(text: String) {
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "glasswing-reply")
    }

    private fun stopSpeaking() {
        tts?.stop()
    }

    private fun addChatBubble(text: String, isUser: Boolean) {
        runOnUiThread {
            val tv = TextView(this).apply {
                this.text = text
                textSize = 15f
                setPadding(48, 32, 48, 32)
                val bg = ContextCompat.getColor(
                    this@MainActivity,
                    if (isUser) R.color.bubble_user else R.color.bubble_assistant
                )
                setBackgroundColor(bg)
                val fg = ContextCompat.getColor(
                    this@MainActivity,
                    if (isUser) R.color.bubble_user_text else R.color.bubble_assistant_text
                )
                setTextColor(fg)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.setMargins(16, 16, 16, 16)
                lp.gravity = if (isUser) android.view.Gravity.END else android.view.Gravity.START
                layoutParams = lp
            }
            chatLog.addView(tv)
            scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
        }
    }

    override fun onDestroy() {
        recognizer?.destroy()
        tts?.shutdown()
        super.onDestroy()
    }
}

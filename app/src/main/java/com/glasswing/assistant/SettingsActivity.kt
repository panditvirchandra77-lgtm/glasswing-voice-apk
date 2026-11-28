package com.glasswing.assistant

import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        val prefs = getSharedPreferences("glasswing", MODE_PRIVATE)

        val etBaseUrl = findViewById<EditText>(R.id.etBaseUrl)
        val etToken = findViewById<EditText>(R.id.etToken)
        val etModel = findViewById<EditText>(R.id.etModel)
        val swGemini = findViewById<android.widget.Switch>(R.id.swGeminiTts)
        val sbPitch = findViewById<SeekBar>(R.id.sbPitch)
        val sbSpeed = findViewById<SeekBar>(R.id.sbSpeed)
        val tvPitch = findViewById<TextView>(R.id.tvPitchValue)
        val tvSpeed = findViewById<TextView>(R.id.tvSpeedValue)

        swGemini.isChecked = prefs.getBoolean("use_gemini_tts", true)

        etBaseUrl.setText(
            prefs.getString("base_url", LlmClient.DEFAULT_BASE_URL)
        )
        etToken.setText(prefs.getString("api_token", LlmClient.DEFAULT_API_TOKEN))
        etModel.setText(prefs.getString("model", LlmClient.MODEL))

        fun fmt(v: Float) = String.format(java.util.Locale.US, "%.2f", v)

        // Pitch: 0.5 - 2.0 (seekbar 0-100)
        val savedPitch = prefs.getFloat("voice_pitch", 1.0f)
        sbPitch.progress = ((savedPitch - 0.5f) / 1.5f * 100).toInt().coerceIn(0, 100)
        tvPitch.text = fmt(savedPitch)
        sbPitch.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                tvPitch.text = fmt(0.5f + p / 100f * 1.5f)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        // Speed: 0.5 - 2.0 (seekbar 0-100)
        val savedSpeed = prefs.getFloat("voice_speed", 1.0f)
        sbSpeed.progress = ((savedSpeed - 0.5f) / 1.5f * 100).toInt().coerceIn(0, 100)
        tvSpeed.text = fmt(savedSpeed)
        sbSpeed.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                tvSpeed.text = fmt(0.5f + p / 100f * 1.5f)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        findViewById<Button>(R.id.btnSave).setOnClickListener {
            prefs.edit()
                .putString("base_url", etBaseUrl.text.toString().trim())
                .putString("api_token", etToken.text.toString().trim())
                .putString("model", etModel.text.toString().trim().ifBlank { LlmClient.MODEL })
                .putBoolean("use_gemini_tts", swGemini.isChecked)
                .putFloat("voice_pitch", 0.5f + sbPitch.progress / 100f * 1.5f)
                .putFloat("voice_speed", 0.5f + sbSpeed.progress / 100f * 1.5f)
                .apply()
            finish()
        }
    }
}

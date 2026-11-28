package com.glasswing.assistant

import android.content.Context
import android.media.MediaPlayer
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * Free, unlimited TTS with a fallback chain (no API key, no quota):
 *   1. Microsoft Edge read-aloud (online neural voices — Swara/Madhur for Hinglish)
 *      Uses the public Edge trusted-client token; auth is a time-based
 *      Sec-MS-GEC token (SHA-256), so it never expires like an API key.
 *   2. Google Translate TTS (online, keyless REST, MP3)
 *   3. Android system TTS (offline, caller falls back)
 *
 * Edge returns MP3; play it with MediaPlayer. Google Translate TTS also MP3.
 */
object TtsClient {

    // Public Edge read-aloud trusted client token (shipped in the Edge browser; not a secret).
    private const val EDGE_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
    private const val EDGE_WSS = "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1"
    private const val EDGE_VERSION = "2-143.0.3650.75"
    private const val EDGE_ORIGIN_REAL = "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold"
    private const val WIN_EPOCH = 11644473600L

    // Voice per language: Hinglish -> Swara (hi-IN female). Override via prefs later if needed.
    const val VOICE_HINGLISH = "hi-IN-SwaraNeural"
    const val VOICE_ENGLISH = "en-IN-NeerjaNeural"

    interface Callback {
        /** MP3 bytes ready to play. */
        fun onAudioReady(mp3Bytes: ByteArray, mime: String)
        fun onFallbackToSystemTts(reason: String)
    }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    fun synthesize(context: Context, replyText: String, speedFactor: Float, cb: Callback) {
        Thread {
            var lastError = "no engine succeeded"
            // 0) Gemini TTS via our server (/tts -> Gemini 3.8 Flash TTS, voice Kore)
            try {
                val prefs = context.getSharedPreferences("glasswing", Context.MODE_PRIVATE)
                val base = (prefs.getString("base_url", "") ?: "").ifEmpty { null }
                    ?: LlmClient.DEFAULT_BASE_URL
                val voice = prefs.getString("tts_voice", "Kore") ?: "Kore"
                val wav = callGeminiServerTts(base, voice, replyText)
                if (wav != null && wav.isNotEmpty()) {
                    cb.onAudioReady(wav, "audio/wav")
                    return@Thread
                }
                lastError = "gemini: empty"
            } catch (e: Exception) {
                lastError = "gemini: ${e.message}"
            }
            // 1) Edge TTS
            try {
                val mp3 = callEdgeTts(replyText, VOICE_HINGLISH)
                if (mp3 != null && mp3.isNotEmpty()) {
                    cb.onAudioReady(mp3, "audio/mpeg")
                    return@Thread
                }
                lastError = "edge: empty ($lastError)"
            } catch (e: Exception) {
                lastError = "edge: ${e.message} ($lastError)"
            }
            // 2) Google Translate TTS (keyless REST)
            try {
                val mp3 = callGoogleTranslateTts(replyText, "hi")
                if (mp3 != null && mp3.isNotEmpty()) {
                    cb.onAudioReady(mp3, "audio/mpeg")
                    return@Thread
                }
                lastError = "gtts: empty ($lastError)"
            } catch (e: Exception) {
                lastError = "gtts: ${e.message} ($lastError)"
            }
            // 3) system TTS
            cb.onFallbackToSystemTts(lastError)
        }.start()
    }

    // ---------------- Gemini TTS via our server (/tts) ----------------

    /** POSTs {input, voice} to <base>/tts and returns WAV bytes (Gemini Kore voice). */
    private fun callGeminiServerTts(base: String, voice: String, text: String): ByteArray? {
        val url = URL(base.trimEnd('/') + "/tts")
        val payload = JSONObject()
            .put("input", text)
            .put("voice", voice)
            .toString()
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 60000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
        conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
        if (conn.responseCode != 200) throw RuntimeException("HTTP ${conn.responseCode}")
        return conn.inputStream.readBytes()
    }

    // ---------------- Microsoft Edge read-aloud ----------------

    private fun secMsGec(): String {
        var ticks = (System.currentTimeMillis() / 1000.0) + WIN_EPOCH
        ticks -= ticks % 300
        ticks *= 1e9 / 100.0
        val strToHash = String.format(java.util.Locale.US, "%.0f", ticks) + EDGE_TOKEN
        val digest = MessageDigest.getInstance("SHA-256").digest(strToHash.toByteArray(Charsets.US_ASCII))
        val hex = digest.joinToString("") { "%02X".format(it) }
        return "$hex-$hex"
    }

    private fun edgeDateHeader(): String {
        var ticks = (System.currentTimeMillis() / 1000.0 + WIN_EPOCH) * 10_000_000.0
        ticks -= ticks % 10_000_000.0
        return String.format(java.util.Locale.US, "%.0f", ticks)
    }

    private fun callEdgeTts(text: String, voice: String): ByteArray? {
        val url = URL("$EDGE_WSS?TrustedClientToken=$EDGE_TOKEN&Sec-MS-GEC=${secMsGec()}&Sec-MS-GEC-Version=$EDGE_VERSION&ConnectionId=${UUID.randomUUID().toString().replace("-", "")}")
        val req = Request.Builder()
            .url(url)
            .addHeader("Pragma", "no-cache")
            .addHeader("Cache-Control", "no-cache")
            .addHeader("Origin", EDGE_ORIGIN_REAL)
            .addHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36 Edg/143.0.0.0")
            .build()

        val audio = ByteArrayOutputStream()
        val done = java.util.concurrent.CountDownLatch(1)
        var err: String? = null

        val ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val cfg = """{"context":{"synthesis":{"audio":{"metadataoptions":{"sentenceBoundaryEnabled":"false","wordBoundaryEnabled":"false"},"outputFormat":"audio-24khz-48kbitrate-mono-mp3"}}}}"""
                webSocket.send("X-Timestamp:${edgeDateHeader()}\r\nContent-Type:application/json; charset=utf-8\r\nPath:speech.config\r\n\r\n$cfg")
                val escaped = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                val ssml = "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='en-US'>" +
                    "<voice name='$voice'><prosody rate='+0%' pitch='+0Hz'>$escaped</prosody></voice></speak>"
                webSocket.send("X-RequestId:${UUID.randomUUID().toString().replace("-", "")}\r\nContent-Type:application/ssml+xml\r\nX-Timestamp:${edgeDateHeader()}Z\r\nPath:ssml\r\n\r\n$ssml")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.contains("Path:turn.end")) {
                    webSocket.close(1000, null)
                    done.countDown()
                } else if (text.contains("Path:response") && text.contains("\"error\"")) {
                    err = text.take(200)
                    done.countDown()
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) {
                try {
                    val data = bytes.toByteArray()
                    if (data.size < 2) return
                    val headerLen = ((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)
                    val body = data.copyOfRange(2 + headerLen, data.size)
                    audio.write(body)
                } catch (_: Exception) {}
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                err = "${t.message} (http=${response?.code})"
                done.countDown()
            }
        })

        done.await(30, TimeUnit.SECONDS)
        ws.cancel()
        if (err != null && audio.size() == 0) throw RuntimeException(err)
        return audio.toByteArray()
    }

    // ---------------- Google Translate TTS (keyless REST) ----------------

    private fun callGoogleTranslateTts(text: String, lang: String): ByteArray? {
        // 200-char limit per request; split on sentence boundaries.
        val chunks = splitForTts(text, 180)
        val out = ByteArrayOutputStream()
        for (chunk in chunks) {
            val q = URLEncoder.encode(chunk, "UTF-8")
            val u = URL("https://translate.google.com/translate_tts?ie=UTF-8&q=$q&tl=$lang&client=tw-ob&ttsspeed=1")
            val conn = (u.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15000
                readTimeout = 30000
                setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                setRequestProperty("Referer", "https://translate.google.com/")
            }
            if (conn.responseCode != 200) throw RuntimeException("HTTP ${conn.responseCode}")
            out.write(conn.inputStream.readBytes())
        }
        return out.toByteArray()
    }

    private fun splitForTts(text: String, max: Int): List<String> {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        if (clean.length <= max) return listOf(clean)
        val parts = ArrayList<String>()
        val sentences = clean.split(Regex("(?<=[।.!?])\\s+"))
        val sb = StringBuilder()
        for (s in sentences) {
            if (sb.length + s.length + 1 > max && sb.isNotEmpty()) {
                parts.add(sb.toString()); sb.setLength(0)
            }
            if (s.length > max) {
                var i = 0
                while (i < s.length) {
                    val end = minOf(i + max, s.length)
                    parts.add(s.substring(i, end)); i = end
                }
            } else {
                if (sb.isNotEmpty()) sb.append(' ')
                sb.append(s)
            }
        }
        if (sb.isNotEmpty()) parts.add(sb.toString())
        return parts
    }

    // ---------------- Playback ----------------

    /** Play MP3 bytes via MediaPlayer; blocks until finished, deletes nothing. */
    fun playAudio(context: Context, mp3Bytes: ByteArray, mime: String, onDone: () -> Unit) {
        Thread {
            var mp: MediaPlayer? = null
            try {
                val f = File(context.cacheDir, "tts_${System.currentTimeMillis()}.mp3")
                f.writeBytes(mp3Bytes)
                mp = MediaPlayer().apply {
                    setDataSource(f.absolutePath)
                    setOnCompletionListener {
                        it.release(); f.delete(); onDone()
                    }
                    setOnErrorListener { player, _, _ ->
                        player.release(); f.delete(); onDone(); true
                    }
                    prepare()
                    start()
                }
            } catch (e: Exception) {
                try { mp?.release() } catch (_: Exception) {}
                onDone()
            }
        }.start()
    }
}

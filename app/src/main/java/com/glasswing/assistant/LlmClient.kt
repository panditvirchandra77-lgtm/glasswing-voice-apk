package com.glasswing.assistant

import android.content.Context
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/**
 * Minimal OpenAI-compatible streaming chat client.
 * POSTs {model, messages, stream:true} to <baseUrl>/v1/chat/completions
 * and parses SSE "data:" lines incrementally.
 */
class LlmClient(private val context: Context) {

    interface Callback {
        fun onToken(token: String)
        fun onComplete(fullReply: String)
        fun onError(message: String)
    }

    private fun prefs() = context.getSharedPreferences("glasswing", Context.MODE_PRIVATE)

    private fun baseUrl(): String =
        prefs().getString("base_url", DEFAULT_BASE_URL) ?: DEFAULT_BASE_URL

    private fun apiToken(): String =
        prefs().getString("api_token", DEFAULT_API_TOKEN) ?: DEFAULT_API_TOKEN

    private fun model(): String =
        prefs().getString("model", MODEL) ?: MODEL

    fun chat(userText: String, cb: Callback) {
        Thread {
            var conn: HttpURLConnection? = null
            try {
                val url = URL(baseUrl().trimEnd('/') + "/v1/chat/completions")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 30000
                    readTimeout = 120000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Accept", "text/event-stream")
                    val token = apiToken()
                    if (token.isNotBlank()) {
                        setRequestProperty("Authorization", "Bearer $token")
                    }
                }

                val body = JSONObject().apply {
                    put("model", model())
                    put("stream", true)
                    put(
                        "messages",
                        org.json.JSONArray().apply {
                            put(
                                JSONObject().apply {
                                    put("role", "user")
                                    put("content", userText)
                                }
                            )
                        }
                    )
                }

                conn.outputStream.use { it.write(body.toString().toByteArray()) }

                val code = conn.responseCode
                if (code != 200) {
                    val err = try {
                        BufferedReader(InputStreamReader(conn.errorStream)).readText()
                    } catch (e: Exception) {
                        "HTTP $code"
                    }
                    cb.onError("Request failed: HTTP $code ${err.take(300)}")
                    return@Thread
                }

                val reader = BufferedReader(InputStreamReader(conn.inputStream))
                val sb = StringBuilder()
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val l = line ?: continue
                    if (!l.startsWith("data:")) continue
                    val payload = l.removePrefix("data:").trim()
                    if (payload == "[DONE]") break
                    try {
                        val delta = JSONObject(payload)
                            .getJSONArray("choices")
                            .getJSONObject(0)
                            .optJSONObject("delta")
                            ?.optString("content")
                        if (!delta.isNullOrBlank()) {
                            sb.append(delta)
                            cb.onToken(delta)
                        }
                    } catch (e: Exception) {
                        // incomplete or non-standard chunk: skip
                    }
                }
                reader.close()
                val full = sb.toString()
                if (full.isBlank()) cb.onError("Empty response from server")
                else cb.onComplete(full)
            } catch (e: Exception) {
                cb.onError("Connection error: ${e.message}")
            } finally {
                conn?.disconnect()
            }
        }.start()
    }

    companion object {
        // Base URL: same as before (our OpenClaw gateway). The client appends
        // "/v1/chat/completions", so this must NOT end in /v1 (else double /v1/v1).
        const val DEFAULT_BASE_URL = "https://nebula-claw.tailed4b62.ts.net:8443"
        const val MODEL = "gemini-3-8-flash"
        // Only the key changed: coarena API key (Access: Everything, valid until Feb 13 2027).
        const val DEFAULT_API_TOKEN = "coa_f092b8f1ee1c3c8a992726c3593d6edd"
    }
}

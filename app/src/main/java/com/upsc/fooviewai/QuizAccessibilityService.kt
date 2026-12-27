package com.upsc.fooviewai

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

class QuizAccessibilityService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastScreenHash = ""

    companion object {
        var instance: QuizAccessibilityService? = null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            mainHandler.postDelayed({ scanCurrentScreen() }, 600)
        }
    }

    fun scanCurrentScreen() {
        val root = rootInActiveWindow ?: return
        val sb = StringBuilder()
        collectText(root, sb)
        val screenText = sb.toString().trim()
        if (screenText.length < 25) return

        val hash = screenText.hashCode().toString()
        if (hash == lastScreenHash) return
        lastScreenHash = hash

        val prefs = getSharedPreferences("fv_quiz_prefs", Context.MODE_PRIVATE)
        val apiKey = prefs.getString("gemini_api_key", "")?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            FloatingBubbleService.instance?.updateBadge("?")
            return
        }

        FloatingBubbleService.instance?.updateBadge("...")

        scope.launch {
            val result = askGemini(apiKey, screenText)
            if (result != null) {
                val option = result.first
                val note = result.second
                val existingNotes = prefs.getString("revision_notes", "") ?: ""
                val updatedNotes = if (note.isNotBlank()) {
                    "• [$option] $note\n$existingNotes".take(8000)
                } else {
                    existingNotes
                }
                prefs.edit().putString("revision_notes", updatedNotes).apply()
                withContext(Dispatchers.Main) {
                    FloatingBubbleService.instance?.updateBadge(option)
                }
            } else {
                withContext(Dispatchers.Main) {
                    FloatingBubbleService.instance?.updateBadge("?")
                }
            }
        }
    }

    private fun collectText(node: AccessibilityNodeInfo?, sb: StringBuilder) {
        if (node == null) return
        node.text?.let {
            val t = it.toString().trim()
            if (t.isNotEmpty()) sb.append(t).append('\n')
        }
        for (i in 0 until node.childCount) {
            collectText(node.getChild(i), sb)
        }
    }

    private fun askGemini(apiKey: String, screenText: String): Pair<String, String>? {
        return try {
            val url = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
                connectTimeout = 15000
                readTimeout = 20000
            }

            val prompt = """
                Read this MCQ screen text. Reply ONLY in this exact 2-line format:
                OPTION: <A/B/C/D/E or NONE>
                NOTE: <1-line exam revision fact>

                Screen text:
                ${screenText.take(2500)}
            """.trimIndent()

            val body = JSONObject().apply {
                put("contents", JSONArray().put(
                    JSONObject().put("parts", JSONArray().put(
                        JSONObject().put("text", prompt)
                    ))
                ))
            }

            OutputStreamWriter(conn.outputStream).use { it.write(body.toString()) }

            if (conn.responseCode !in 200..299) return null
            val responseText = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(responseText)
            val candidates = json.optJSONArray("candidates") ?: return null
            val text = candidates.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text", "")
                .orEmpty()

            val optionMatch = Regex("""OPTION:\s*([A-E]|NONE)""", RegexOption.IGNORE_CASE)
                .find(text)?.groupValues?.get(1)?.uppercase() ?: "?"
            val noteMatch = Regex("""NOTE:\s*(.+)""").find(text)?.groupValues?.get(1)?.trim().orEmpty()

            Pair(optionMatch, noteMatch)
        } catch (_: Exception) {
            null
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        instance = null
    }
}

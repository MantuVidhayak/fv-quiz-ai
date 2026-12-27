package com.upsc.fooviewai

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class QuizAccessibilityService : AccessibilityService() {

    private lateinit var windowManager: WindowManager
    private lateinit var bubbleView: TextView
    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val mainHandler = Handler(Looper.getMainLooper())

    private var lastScreenText: String = ""
    private var longPressRunnable: Runnable? = null
    private var isLongPressTriggered = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        setupFloatingBubble()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupFloatingBubble() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        bubbleView = TextView(this).apply {
            text = "AI"
            textSize = 14f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#FF6F00"))
            setPadding(36, 36, 36, 36)
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 20
            y = 300
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isClick = false

        bubbleView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isClick = true
                    isLongPressTriggered = false

                    // 3-second long press -> Open Google Search
                    longPressRunnable = Runnable {
                        isLongPressTriggered = true
                        isClick = false
                        openInGoogleSearch(lastScreenText)
                    }
                    mainHandler.postDelayed(longPressRunnable!!, 3000L)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (initialTouchX - event.rawX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (Math.abs(dx) > 15 || Math.abs(dy) > 15) {
                        isClick = false
                        longPressRunnable?.let { mainHandler.removeCallbacks(it) }
                        params.x = initialX + dx
                        params.y = initialY + dy
                        windowManager.updateViewLayout(bubbleView, params)
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    longPressRunnable?.let { mainHandler.removeCallbacks(it) }
                    if (isClick && !isLongPressTriggered) {
                        // Single tap -> Ask Gemini
                        triggerGeminiExplain()
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    longPressRunnable?.let { mainHandler.removeCallbacks(it) }
                    true
                }

                else -> false
            }
        }

        windowManager.addView(bubbleView, params)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val rootNode = rootInActiveWindow ?: return
        val collected = StringBuilder()
        extractText(rootNode, collected)
        val text = collected.toString().trim()
        if (text.length > 20) {
            lastScreenText = text
        }
    }

    private fun extractText(node: AccessibilityNodeInfo?, sb: StringBuilder) {
        if (node == null) return
        if (!node.text.isNullOrBlank()) {
            sb.append(node.text).append(" ")
        }
        for (i in 0 until node.childCount) {
            extractText(node.getChild(i), sb)
        }
    }

    private fun triggerGeminiExplain() {
        val prefs = getSharedPreferences("fv_quiz_prefs", Context.MODE_PRIVATE)
        val apiKey = prefs.getString("gemini_api_key", "")?.trim() ?: ""

        if (apiKey.isEmpty()) {
            showResultPopup("API Key missing", "Pehle app mein apni Gemini API key save karein.")
            return
        }

        val screenText = lastScreenText
        if (screenText.length < 15) {
            showResultPopup("Question nahi mila", "Screen par question clearly open karke dobara tap karein.")
            return
        }

        mainHandler.post { bubbleView.text = "..." }

        serviceScope.launch {
            val result = callGeminiApi(apiKey, screenText)
            mainHandler.post {
                bubbleView.text = "AI"
                showResultPopup("Gemini Explanation", result)
            }
        }
    }

    private fun callGeminiApi(apiKey: String, questionText: String): String {
        return try {
            // Works with both AIza... and AQ... auth keys using x-goog-api-key header
            val urlStr = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"
            val url = URL(urlStr)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("x-goog-api-key", apiKey)
                connectTimeout = 15000
                readTimeout = 20000
                doOutput = true
            }

            val prompt = """
                Neeche diye gaye MCQ question ko solve karein aur simple Hinglish mein batayein:
                1. Correct Answer (Option + Text)
                2. Short Explanation (2-3 lines mein exam-focused)
                3. 2 Important Follow-up Questions (with 1-line answers) jo exam mein aa sakte hain.

                Screen Text:
                $questionText
            """.trimIndent()

            val body = JSONObject().apply {
                put("contents", JSONArray().apply {
                    put(JSONObject().apply {
                        put("parts", JSONArray().apply {
                            put(JSONObject().put("text", prompt))
                        })
                    })
                })
            }

            OutputStreamWriter(conn.outputStream).use { it.write(body.toString()) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val responseText = BufferedReader(InputStreamReader(stream)).use { it.readText() }

            if (code !in 200..299) {
                return "API Error ($code):\n$responseText\n\nTip: Bubble ko 3 second hold karke direct Google mein search kar sakte hain."
            }

            val json = JSONObject(responseText)
            json.getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
        } catch (e: Exception) {
            "Error: ${e.message}\n\nTip: Bubble ko 3 second hold karke Google mein solve karein."
        }
    }

    private fun openInGoogleSearch(queryText: String) {
        val cleanQuery = if (queryText.length > 250) queryText.substring(0, 250) else queryText
        if (cleanQuery.isBlank()) {
            showResultPopup("Google Search", "Screen par koi question text nahi mila.")
            return
        }
        try {
            val encoded = URLEncoder.encode("$cleanQuery answer explanation", "UTF-8")
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=$encoded")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        } catch (e: Exception) {
            showResultPopup("Search Error", e.message ?: "Google search open nahi ho paya.")
        }
    }

    private fun showResultPopup(title: String, message: String) {
        mainHandler.post {
            try {
                val textView = TextView(this).apply {
                    text = message
                    textSize = 15f
                    setTextColor(Color.BLACK)
                    setPadding(40, 30, 40, 30)
                }
                val scrollView = ScrollView(this).apply {
                    addView(textView)
                }
                val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                    .setTitle(title)
                    .setView(scrollView)
                    .setPositiveButton("Close", null)
                    .setNeutralButton("Google Search") { _, _ ->
                        openInGoogleSearch(lastScreenText)
                    }
                    .create()

                dialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
                dialog.show()
            } catch (e: Exception) {
                bubbleView.text = "?"
            }
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
        if (::bubbleView.isInitialized) {
            windowManager.removeView(bubbleView)
        }
    }
}

package com.upsc.fooviewai

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("fv_quiz_prefs", MODE_PRIVATE)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 64, 48, 48)
        }

        val title = TextView(this).apply {
            text = "FV Quiz AI — Settings"
            textSize = 22f
        }

        val apiKeyInput = EditText(this).apply {
            hint = "Paste Gemini API Key here"
            setText(prefs.getString("gemini_api_key", ""))
        }

        val saveBtn = Button(this).apply {
            text = "Save API Key"
            setOnClickListener {
                prefs.edit().putString("gemini_api_key", apiKeyInput.text.toString().trim()).apply()
                Toast.makeText(this@MainActivity, "API Key Saved!", Toast.LENGTH_SHORT).show()
            }
        }

        val overlayBtn = Button(this).apply {
            text = "1. Grant Floating Overlay Permission"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    startActivity(intent)
                } else {
                    Toast.makeText(this@MainActivity, "Overlay permission already granted!", Toast.LENGTH_SHORT).show()
                }
            }
        }

        val accessBtn = Button(this).apply {
            text = "2. Enable Accessibility Service"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        val bubbleBtn = Button(this).apply {
            text = "Start Floating Bubble"
            setOnClickListener {
                if (Settings.canDrawOverlays(this@MainActivity)) {
                    startService(Intent(this@MainActivity, FloatingBubbleService::class.java))
                } else {
                    Toast.makeText(this@MainActivity, "Grant overlay permission first!", Toast.LENGTH_SHORT).show()
                }
            }
        }

        val notesView = TextView(this).apply {
            text = "Revision Notes:\n" + (prefs.getString("revision_notes", "No notes saved yet.") ?: "")
            setPadding(0, 32, 0, 0)
        }

        layout.addView(title)
        layout.addView(apiKeyInput)
        layout.addView(saveBtn)
        layout.addView(overlayBtn)
        layout.addView(accessBtn)
        layout.addView(bubbleBtn)
        layout.addView(notesView)

        val scroll = ScrollView(this)
        scroll.addView(layout)
        setContentView(scroll)
    }
}

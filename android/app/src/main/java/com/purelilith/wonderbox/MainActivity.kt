package com.purelilith.wonderbox

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    companion object {
        private const val BASE_URL = "http://192.168.138.216:8000"
    }

    private lateinit var promptInput: EditText
    private lateinit var generateButton: Button
    private lateinit var statusText: TextView
    private lateinit var progress: ProgressBar

    private val handler = Handler(Looper.getMainLooper())
    private val steps = listOf(
        "🧠 Придумываю героя...",
        "🎨 Раскрашиваю мир...",
        "👾 Расставляю врагов...",
        "✨ Почти готово..."
    )
    private var stepIndex = 0

    private val stepRunnable = object : Runnable {
        override fun run() {
            statusText.text = steps[stepIndex % steps.size]
            stepIndex++
            handler.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        promptInput = findViewById(R.id.promptInput)
        generateButton = findViewById(R.id.generateButton)
        statusText = findViewById(R.id.statusText)
        progress = findViewById(R.id.progress)

        generateButton.setOnClickListener {
            val prompt = promptInput.text.toString().trim()
            if (prompt.isNotEmpty()) generate(prompt)
        }
    }

    private fun generate(prompt: String) {
        setLoading(true)
        Thread {
            var isFallback = false
            val gameJson = try {
                requestGame(prompt)
            } catch (e: Exception) {
                Log.e("WonderBox", "Ошибка связи с сервером: ${e.message}", e)
                isFallback = true
                assets.open("stub_game.json").bufferedReader().use { it.readText() }
            }
            runOnUiThread {
                setLoading(false)
                if (isFallback) {
                    Toast.makeText(this, "Сервер недоступен, запущен шаблон", Toast.LENGTH_SHORT).show()
                }
                openGame(gameJson)
            }
        }.start()
    }

    private fun requestGame(prompt: String): String {
        val conn = URL("$BASE_URL/generate").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        conn.connectTimeout = 5000
        conn.readTimeout = 30000
        conn.doOutput = true

        val body = JSONObject().put("prompt", prompt).toString()
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

        if (conn.responseCode != 200) throw RuntimeException("HTTP ${conn.responseCode}")
        val text = conn.inputStream.bufferedReader().use { it.readText() }
        return JSONObject(text).getJSONObject("game").toString()
    }

    private fun setLoading(on: Boolean) {
        generateButton.isEnabled = !on
        progress.visibility = if (on) View.VISIBLE else View.GONE
        statusText.visibility = if (on) View.VISIBLE else View.GONE
        handler.removeCallbacks(stepRunnable)
        if (on) {
            stepIndex = 0
            handler.post(stepRunnable)
        }
    }

    private fun openGame(gameJson: String) {
        startActivity(Intent(this, GameActivity::class.java).putExtra("game_json", gameJson))
    }
}

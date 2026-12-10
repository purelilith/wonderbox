package com.purelilith.wonderbox

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject

class GameActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var panel: View
    private lateinit var editRows: View
    private lateinit var remixButton: Button

    // История версий игры: последняя в списке = та, что сейчас на экране
    private val versions = mutableListOf<String>()
    private var pageLoaded = false
    private var editable = true
    private var busy = false

    private val voiceLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val text = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
            if (!text.isNullOrBlank()) applyPhrase(text)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_game)

        versions.add(intent.getStringExtra("game_json") ?: "{}")
        editable = intent.getBooleanExtra("editable", true)

        webView = findViewById(R.id.webView)
        webView.settings.javaScriptEnabled = true
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                pageLoaded = true
                loadCurrent()
            }
        }
        webView.loadUrl("file:///android_asset/index.html")

        panel = findViewById(R.id.panel)
        editRows = findViewById(R.id.editRows)
        remixButton = findViewById(R.id.remixButton)

        findViewById<Button>(R.id.gearButton).setOnClickListener {
            panel.visibility = if (panel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        findViewById<Button>(R.id.easierButton).setOnClickListener { push(tweak(versions.last(), false)) }
        findViewById<Button>(R.id.harderButton).setOnClickListener { push(tweak(versions.last(), true)) }
        findViewById<Button>(R.id.undoButton).setOnClickListener { undo() }
        findViewById<Button>(R.id.textEditButton).setOnClickListener { askPhrase() }
        findViewById<Button>(R.id.voiceEditButton).setOnClickListener { startVoice() }
        findViewById<Button>(R.id.publishButton).setOnClickListener { publish() }
        remixButton.setOnClickListener {
            editable = true
            updatePanelMode()
            Toast.makeText(this, "Теперь можно менять игру 🔧", Toast.LENGTH_SHORT).show()
        }
        updatePanelMode()
    }

    // Чужая игра: только кнопка "По-своему". Своя: все кнопки правки.
    private fun updatePanelMode() {
        editRows.visibility = if (editable) View.VISIBLE else View.GONE
        remixButton.visibility = if (editable) View.GONE else View.VISIBLE
    }

    // Запускает (или перезапускает) игру в WebView текущей версией
    private fun loadCurrent() {
        if (!pageLoaded) return
        webView.evaluateJavascript(
            "startGame(JSON.parse(${JSONObject.quote(versions.last())}))", null
        )
    }

    private fun push(newGame: String) {
        versions.add(newGame)
        if (versions.size > 20) versions.removeAt(0)
        loadCurrent()
        panel.visibility = View.GONE
        Toast.makeText(this, "Версия ${versions.size} ✨", Toast.LENGTH_SHORT).show()
    }

    private fun undo() {
        if (versions.size > 1) {
            versions.removeAt(versions.lastIndex)
            loadCurrent()
            panel.visibility = View.GONE
            Toast.makeText(this, "Вернули прошлую версию ↩️", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Это самая первая версия", Toast.LENGTH_SHORT).show()
        }
    }

    // Кнопки "легче" и "сложнее" меняют числа в игре. Границы такие же, как у сервера.
    private fun tweak(json: String, harder: Boolean): String {
        val g = JSONObject(json)
        val enemy = g.optJSONObject("enemy") ?: JSONObject().also { g.put("enemy", it) }
        val k = if (harder) 1.25 else 0.8
        val d = if (harder) 1 else -1
        enemy.put("speed", round2((enemy.optDouble("speed", 1.0) * k).coerceIn(0.3, 3.0)))
        enemy.put("count", (enemy.optInt("count", 3) + d).coerceIn(1, 8))
        g.put("lives", (g.optInt("lives", 3) - d).coerceIn(1, 9))
        g.put("goal", (g.optInt("goal", 10) + 2 * d).coerceIn(3, 50))
        return g.toString()
    }

    private fun round2(x: Double) = Math.round(x * 100) / 100.0

    private fun askPhrase() {
        val input = EditText(this).apply {
            hint = "Например: сделай быстрее"
            setSingleLine()
        }
        AlertDialog.Builder(this)
            .setTitle("Что изменить?")
            .setView(input)
            .setPositiveButton("✨") { _, _ ->
                val t = input.text.toString().trim()
                if (t.isNotEmpty()) applyPhrase(t)
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun startVoice() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Что изменить в игре?")
        }
        try {
            voiceLauncher.launch(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "На этом телефоне нет голосового ввода", Toast.LENGTH_LONG).show()
        }
    }

    // Правка фразой ("сделай быстрее", "пусть герой будет роботом"): просим сервер
    private fun applyPhrase(phrase: String) {
        if (busy) return
        busy = true
        Toast.makeText(this, "✨ Меняю игру...", Toast.LENGTH_SHORT).show()
        Thread {
            var newGame: String? = null
            var message = ""
            try {
                val body = JSONObject().put("game", JSONObject(versions.last())).put("phrase", phrase)
                val r = Api.call(this, "POST", "/edit", body)
                if (r.ok) {
                    val j = JSONObject(r.body)
                    if (j.optBoolean("changed", true)) newGame = j.getJSONObject("game").toString()
                    if (j.optBoolean("fallback")) message = j.optString("message", "")
                } else {
                    message = r.error()
                }
            } catch (e: Exception) {
                message = "Нет связи с сервером"
            }
            runOnUiThread {
                busy = false
                if (message.isNotBlank()) Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                newGame?.let { push(it) }
            }
        }.start()
    }

    private fun publish() {
        if (busy) return
        busy = true
        Thread {
            var message = ""
            try {
                val body = JSONObject().put("game", JSONObject(versions.last()))
                val r = Api.call(this, "POST", "/games", body)
                message = if (r.ok) "🎉 Игра опубликована!" else r.error()
            } catch (e: Exception) {
                message = "Нет связи с сервером"
            }
            runOnUiThread {
                busy = false
                panel.visibility = View.GONE
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            }
        }.start()
    }
}

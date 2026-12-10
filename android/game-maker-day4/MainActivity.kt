package com.purelilith.wonderbox

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import android.util.Base64
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var promptInput: EditText
    private lateinit var generateButton: Button
    private lateinit var micButton: Button
    private lateinit var drawButton: Button
    private lateinit var feedButton: Button
    private lateinit var profileText: TextView
    private lateinit var heroRow: LinearLayout
    private lateinit var heroPreview: ImageView
    private lateinit var clearHeroButton: Button
    private lateinit var statusText: TextView
    private lateinit var progress: ProgressBar

    // Рисунок героя как текст "data:image/png;base64,...". null = герой не нарисован.
    private var heroSprite: String? = null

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

    private val drawLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            heroSprite = result.data?.getStringExtra("sprite")
            showHeroPreview()
        }
    }

    private val voiceLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val text = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
            if (!text.isNullOrBlank()) {
                promptInput.setText(text)
                generate(text)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Не вошли? Сначала экран входа по нику.
        if (Session.token(this) == null) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }

        setContentView(R.layout.activity_main)

        promptInput = findViewById(R.id.promptInput)
        generateButton = findViewById(R.id.generateButton)
        micButton = findViewById(R.id.micButton)
        drawButton = findViewById(R.id.drawButton)
        feedButton = findViewById(R.id.feedButton)
        profileText = findViewById(R.id.profileText)
        heroRow = findViewById(R.id.heroRow)
        heroPreview = findViewById(R.id.heroPreview)
        clearHeroButton = findViewById(R.id.clearHeroButton)
        statusText = findViewById(R.id.statusText)
        progress = findViewById(R.id.progress)

        profileText.text = "${Session.avatar(this)} ${Session.nickname(this)}"
        profileText.setOnLongClickListener { askLogout(); true }
        findViewById<TextView>(R.id.logo).setOnLongClickListener { Api.showServerDialog(this); true }

        generateButton.setOnClickListener {
            val prompt = promptInput.text.toString().trim()
            if (prompt.isNotEmpty() || heroSprite != null) generate(prompt)
        }
        micButton.setOnClickListener { startVoice() }
        drawButton.setOnClickListener { drawLauncher.launch(Intent(this, DrawActivity::class.java)) }
        feedButton.setOnClickListener { startActivity(Intent(this, FeedActivity::class.java)) }
        clearHeroButton.setOnClickListener {
            heroSprite = null
            showHeroPreview()
        }
    }

    private fun askLogout() {
        AlertDialog.Builder(this)
            .setTitle("Сменить ник?")
            .setMessage("В этот ник уже нельзя будет вернуться.")
            .setPositiveButton("Сменить") { _, _ ->
                Session.logout(this)
                startActivity(Intent(this, LoginActivity::class.java))
                finish()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun startVoice() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Какую игру придумать?")
        }
        try {
            voiceLauncher.launch(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "На этом телефоне нет голосового ввода", Toast.LENGTH_LONG).show()
        }
    }

    private fun showHeroPreview() {
        val sprite = heroSprite
        if (sprite == null) {
            heroRow.visibility = View.GONE
            return
        }
        val bytes = Base64.decode(sprite.substringAfter(","), Base64.DEFAULT)
        heroPreview.setImageBitmap(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        heroRow.visibility = View.VISIBLE
    }

    private fun generate(prompt: String) {
        setLoading(true)
        Thread {
            var game: String? = null
            var message: String? = null
            var relogin = false
            try {
                val body = JSONObject().put("prompt", prompt)
                heroSprite?.let { body.put("sprite", it) }
                val r = Api.call(this, "POST", "/generate", body)
                when {
                    r.ok -> {
                        val j = JSONObject(r.body)
                        game = j.getJSONObject("game").toString()
                        if (j.optBoolean("fallback")) {
                            message = j.optString("message", "")
                                .ifBlank { "Нейросеть не справилась, вот запасная игра" }
                        }
                    }
                    r.code == 401 -> relogin = true
                    else -> message = r.error()   // например, 429: подожди минутку (игру не запускаем)
                }
            } catch (e: Exception) {
                Log.e("WonderBox", "Ошибка связи с сервером: ${e.message}", e)
                game = assets.open("stub_game.json").bufferedReader().use { it.readText() }
                message = "Сервера не видно, запущена игра-заготовка"
            }
            val finalGame = game?.let { withSprite(it) }
            runOnUiThread {
                setLoading(false)
                if (relogin) {
                    Session.logout(this)
                    startActivity(Intent(this, LoginActivity::class.java))
                    finish()
                    return@runOnUiThread
                }
                if (!message.isNullOrBlank()) Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                if (finalGame != null) openGame(finalGame)
            }
        }.start()
    }

    // Кладёт рисунок в поле hero.sprite готовой игры
    private fun withSprite(gameJson: String): String {
        val sprite = heroSprite ?: return gameJson
        val game = JSONObject(gameJson)
        val hero = game.optJSONObject("hero") ?: JSONObject().also { game.put("hero", it) }
        hero.put("sprite", sprite)
        return game.toString()
    }

    private fun setLoading(on: Boolean) {
        generateButton.isEnabled = !on
        micButton.isEnabled = !on
        drawButton.isEnabled = !on
        feedButton.isEnabled = !on
        progress.visibility = if (on) View.VISIBLE else View.GONE
        statusText.visibility = if (on) View.VISIBLE else View.GONE
        handler.removeCallbacks(stepRunnable)
        if (on) {
            stepIndex = 0
            handler.post(stepRunnable)
        }
    }

    private fun openGame(gameJson: String) {
        startActivity(
            Intent(this, GameActivity::class.java)
                .putExtra("game_json", gameJson)
                .putExtra("editable", true)
        )
    }
}

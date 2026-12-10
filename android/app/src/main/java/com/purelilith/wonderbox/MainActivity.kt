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
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    companion object {
        private const val BASE_URL = "http://192.168.138.216:8000"
    }

    private lateinit var rootLayout: View
    private lateinit var profileText: TextView
    private lateinit var feedButton: Button
    private lateinit var promptInput: EditText
    private lateinit var generateButton: Button
    private lateinit var micButton: Button
    private lateinit var drawButton: Button
    private lateinit var heroRow: LinearLayout
    private lateinit var heroPreview: ImageView
    private lateinit var clearHeroButton: Button
    private lateinit var statusText: TextView
    private lateinit var progress: ProgressBar
    private lateinit var themeRow: LinearLayout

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
        setContentView(R.layout.activity_main)

        rootLayout = findViewById(R.id.mainRoot)
        profileText = findViewById(R.id.profileText)
        feedButton = findViewById(R.id.feedButton)
        promptInput = findViewById(R.id.promptInput)
        generateButton = findViewById(R.id.generateButton)
        micButton = findViewById(R.id.micButton)
        drawButton = findViewById(R.id.drawButton)
        heroRow = findViewById(R.id.heroRow)
        heroPreview = findViewById(R.id.heroPreview)
        clearHeroButton = findViewById(R.id.clearHeroButton)
        statusText = findViewById(R.id.statusText)
        progress = findViewById(R.id.progress)
        themeRow = findViewById(R.id.themeRow)

        val nick = Session.nickname(this)
        val avatar = Session.avatar(this)
        profileText.text = if (nick.isNotBlank()) "$avatar $nick" else "🎮 WonderBox"

        feedButton.setOnClickListener {
            startActivity(Intent(this, FeedActivity::class.java))
        }
        generateButton.setOnClickListener {
            val prompt = promptInput.text.toString().trim()
            if (prompt.isNotEmpty() || heroSprite != null) generate(prompt)
        }
        micButton.setOnClickListener { startVoice() }
        drawButton.setOnClickListener { drawLauncher.launch(Intent(this, DrawActivity::class.java)) }
        clearHeroButton.setOnClickListener {
            heroSprite = null
            showHeroPreview()
        }

        buildThemeSwitcher()
        applyTheme()
    }

    override fun onResume() {
        super.onResume()
        buildThemeSwitcher()
        applyTheme()
    }

    private fun buildThemeSwitcher() {
        themeRow.removeAllViews()
        val density = resources.displayMetrics.density
        val sizePx = (36 * density).toInt()
        val marginPx = (6 * density).toInt()
        val activeTheme = AppTheme.current(this)

        for (t in AccentTheme.entries) {
            val dot = View(this)
            dot.layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                setMargins(marginPx, marginPx, marginPx, marginPx)
            }
            val isSelected = t == activeTheme
            dot.background = AppTheme.circle(
                fillColor = t.accent,
                strokeColor = if (isSelected) activeTheme.textPrimary else activeTheme.border,
                strokeWidthDp = if (isSelected) 3f else 1.5f,
                density = density
            )
            dot.contentDescription = t.label
            dot.setOnClickListener {
                Session.setThemeKey(this, t.key)
                buildThemeSwitcher()
                applyTheme()
            }
            themeRow.addView(dot)
        }
    }

    private fun applyTheme() {
        val theme = AppTheme.current(this)
        val density = resources.displayMetrics.density

        rootLayout.setBackgroundColor(theme.bgScreen)
        AppTheme.styleLabel(profileText, theme)
        AppTheme.styleLabel(statusText, theme, secondary = true)
        AppTheme.styleInput(promptInput, theme, density)
        AppTheme.stylePrimaryButton(generateButton, theme, density)
        AppTheme.styleSecondaryButton(feedButton, theme, density)
        AppTheme.styleSecondaryButton(micButton, theme, density)
        AppTheme.styleSecondaryButton(drawButton, theme, density)
        AppTheme.styleSecondaryButton(clearHeroButton, theme, density)
        AppTheme.styleCard(heroRow, theme, density)
        heroPreview.background = AppTheme.shape(theme.bgInput, theme.border, 1.5f, 12f, density)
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
            var isFallback = false
            val gameJson = try {
                requestGame(prompt)
            } catch (e: Exception) {
                Log.e("WonderBox", "Ошибка связи с сервером: ${e.message}", e)
                isFallback = true
                assets.open("stub_game.json").bufferedReader().use { it.readText() }
            }
            val finalJson = withSprite(gameJson)
            runOnUiThread {
                setLoading(false)
                if (isFallback) {
                    Toast.makeText(this, "Сервер недоступен, запущен шаблон", Toast.LENGTH_SHORT).show()
                }
                openGame(finalJson)
            }
        }.start()
    }

    private fun requestGame(prompt: String): String {
        val conn = URL("$BASE_URL/generate").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        conn.connectTimeout = 5000
        conn.readTimeout = 40000
        conn.doOutput = true

        val body = JSONObject().put("prompt", prompt)
        heroSprite?.let { body.put("sprite", it) }
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

        if (conn.responseCode != 200) throw RuntimeException("HTTP ${conn.responseCode}")
        val text = conn.inputStream.bufferedReader().use { it.readText() }
        return JSONObject(text).getJSONObject("game").toString()
    }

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

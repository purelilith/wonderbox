package com.purelilith.wonderbox

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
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
    }

    private lateinit var rootLayout: View
    private lateinit var topHudBar: LinearLayout
    private lateinit var promptCapsule: LinearLayout
    private lateinit var brandTitle: TextView
    private lateinit var brandSubtitle: TextView
    private lateinit var avatarText: TextView
    private lateinit var profileText: TextView
    private lateinit var feedButton: View
    private lateinit var feedLabel: TextView
    private lateinit var promptInput: EditText
    private lateinit var generateButton: Button
    private lateinit var micButton: View
    private lateinit var drawButton: View
    private lateinit var drawDockButton: View
    private lateinit var drawLabel: TextView
    private lateinit var themeCycleButton: View
    private lateinit var themeLabel: TextView
    private lateinit var heroRow: LinearLayout
    private lateinit var heroPreview: ImageView
    private lateinit var clearHeroButton: Button
    private lateinit var statusText: TextView
    private lateinit var progress: ProgressBar
    private lateinit var themeRow: LinearLayout

    private var heroSprite: String? = null
    private var lastMessage: String? = null
    private var lastBlocked = false
    private var loadingDialog: androidx.appcompat.app.AlertDialog? = null
    private var loadingText: TextView? = null
    private var difficulty = "normal"                       // easy | normal | hard
    private val picked = mutableMapOf<String, String>()     // выбранные подсказки: тема / герой / цель

    private val handler = Handler(Looper.getMainLooper())
    private val steps = listOf(
        "🧙 Волшебник придумывает приключение...",
        "🎨 Раскрашиваю мир...",
        "👾 Выбираю, кто будет мешать...",
        "✨ Почти готово..."
    )
    private var stepIndex = 0

    private val stepRunnable = object : Runnable {
        override fun run() {
            statusText.text = steps[stepIndex % steps.size]
            loadingText?.text = steps[stepIndex % steps.size]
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
        // Регистрация по нику: без токена сначала показываем экран входа
        if (Session.token(this) == null) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_main)

        rootLayout = findViewById(R.id.mainRoot)
        topHudBar = findViewById(R.id.topHudBar)
        promptCapsule = findViewById(R.id.promptCapsule)
        brandTitle = findViewById(R.id.brandTitle)
        brandSubtitle = findViewById(R.id.brandSubtitle)
        avatarText = findViewById(R.id.avatarText)
        profileText = findViewById(R.id.profileText)
        feedButton = findViewById(R.id.feedButton)
        feedLabel = findViewById(R.id.feedLabel)
        promptInput = findViewById(R.id.promptInput)
        generateButton = findViewById(R.id.generateButton)
        micButton = findViewById(R.id.micButton)
        drawButton = findViewById(R.id.drawButton)
        drawDockButton = findViewById(R.id.drawDockButton)
        drawLabel = findViewById(R.id.drawLabel)
        themeCycleButton = findViewById(R.id.themeCycleButton)
        themeLabel = findViewById(R.id.themeLabel)
        heroRow = findViewById(R.id.heroRow)
        heroPreview = findViewById(R.id.heroPreview)
        clearHeroButton = findViewById(R.id.clearHeroButton)
        statusText = findViewById(R.id.statusText)
        progress = findViewById(R.id.progress)
        themeRow = findViewById(R.id.themeRow)

        val nick = Session.nickname(this)
        val avatar = Session.avatar(this)
        avatarText.text = avatar
        profileText.text = if (nick.isNotBlank()) nick else "KidGamer"

        findViewById<View>(R.id.logo).setOnLongClickListener {
            Api.showServerDialog(this)
            true
        }

        val openFeed = View.OnClickListener {
            startActivity(Intent(this, FeedActivity::class.java))
        }
        feedButton.setOnClickListener(openFeed)
        findViewById<View>(R.id.menuHudButton).setOnClickListener(openFeed)

        generateButton.setOnClickListener {
            val prompt = promptInput.text.toString().trim()
            if (prompt.isNotEmpty() || heroSprite != null) generate(prompt)
        }

        micButton.setOnClickListener { startVoice() }

        val openDraw = View.OnClickListener {
            drawLauncher.launch(Intent(this, DrawActivity::class.java))
        }
        drawButton.setOnClickListener(openDraw)
        drawDockButton.setOnClickListener(openDraw)

        themeCycleButton.setOnClickListener {
            val all = AccentTheme.entries
            val next = all[(all.indexOf(AppTheme.current(this)) + 1) % all.size]
            Session.setThemeKey(this, next.key)
            buildThemeSwitcher()
            applyTheme()
        }

        clearHeroButton.setOnClickListener {
            heroSprite = null
            showHeroPreview()
        }

        buildThemeSwitcher()
        applyTheme()
        buildHints()
    }

    override fun onResume() {
        super.onResume()
        if (!::profileText.isInitialized) return
        val nick = Session.nickname(this)
        avatarText.text = Session.avatar(this)
        profileText.text = if (nick.isNotBlank()) nick else "KidGamer"
        buildThemeSwitcher()
        applyTheme()
    }

    private fun buildThemeSwitcher() {
        AppTheme.buildThemeDots(themeRow, this, 44) {
            buildThemeSwitcher()
            applyTheme()
        }
    }

    private fun applyTheme() {
        val theme = AppTheme.current(this)
        val density = resources.displayMetrics.density

        rootLayout.setBackgroundColor(theme.bgScreen)
        findViewById<ImageView>(R.id.logo).setImageResource(theme.islandRes)
        avatarText.background = AppTheme.shape(theme.lightFill, theme.lightStroke, 2f, 14f, density)
        AppTheme.tintLight(rootLayout, theme, density)
        topHudBar.background = AppTheme.shape(theme.bgHud, theme.border, 1.5f, 18f, density)
        promptCapsule.background = AppTheme.shape(theme.bgBar, theme.border, 1.5f, 20f, density)

        brandTitle.setTextColor(theme.titleGold)
        brandSubtitle.setTextColor(theme.textPrimary)
        profileText.setTextColor(theme.textPrimary)
        feedLabel.setTextColor(theme.textPrimary)
        drawLabel.setTextColor(theme.textPrimary)
        themeLabel.setTextColor(theme.textPrimary)
        AppTheme.styleLabel(statusText, theme, secondary = true)

        AppTheme.styleLightInput(promptInput, density)
        AppTheme.styleCtaButton(generateButton, theme, density)
        drawButton.background = AppTheme.gradientCta(theme, density)
        drawButton.setPadding(0, 0, 0, 0)
        AppTheme.styleCard(heroRow, theme, density)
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
                    Toast.makeText(this, "Нет связи 📡 Вот игра на запас", Toast.LENGTH_SHORT).show()
                }
                lastMessage?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show(); lastMessage = null }
                if (lastBlocked) {                       // неподходящая просьба: игру не открываем
                    lastBlocked = false
                    promptInput.setText("")
                    return@runOnUiThread
                }
                clearForm()
                openGame(finalJson)
            }
        }.start()
    }

    /** Квест из 3 мини-игр от сервера (с токеном). Сбой -> исключение -> запасной шаблон. */
    private fun requestGame(prompt: String): String {
        val body = JSONObject().put("prompt", prompt).put("difficulty", difficulty)
        heroSprite?.let { body.put("sprite", it) }
        val r = Api.call(this, "POST", "/quest", body, 60000)
        if (r.code == 401) {
            Session.logout(this)
            runOnUiThread { startActivity(Intent(this, LoginActivity::class.java)); finish() }
            throw RuntimeException("auth")
        }
        if (!r.ok) throw RuntimeException(r.error())
        val j = JSONObject(r.body)
        lastMessage = j.optString("message").ifBlank { null }
        lastBlocked = j.optBoolean("blocked", false)
        return j.getJSONObject("game").toString()
    }

    private fun withSprite(gameJson: String): String {
        val sprite = heroSprite ?: return gameJson
        val root = JSONObject(gameJson)
        val targets = root.optJSONArray("levels")?.let { arr -> (0 until arr.length()).map { arr.getJSONObject(it) } } ?: listOf(root)
        for (g in targets) (g.optJSONObject("hero") ?: JSONObject().also { g.put("hero", it) }).put("sprite", sprite)
        return root.toString()
    }

    private fun setLoading(on: Boolean) {
        generateButton.isEnabled = !on
        micButton.isEnabled = !on
        drawButton.isEnabled = !on
        drawDockButton.isEnabled = !on
        handler.removeCallbacks(stepRunnable)
        if (on) {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER; setPadding(60, 60, 60, 60)
            }
            val t = TextView(this).apply { textSize = 20f; gravity = android.view.Gravity.CENTER; text = steps[0]; setPadding(0, 30, 0, 0) }
            box.addView(ProgressBar(this)); box.addView(t)
            loadingText = t
            loadingDialog = androidx.appcompat.app.AlertDialog.Builder(this).setView(box).setCancelable(false).show()
            stepIndex = 0
            handler.post(stepRunnable)
        } else {
            loadingDialog?.dismiss(); loadingDialog = null; loadingText = null
        }
    }

    /** После успешного создания поле, подсказки и рисунок очищаются: следующая идея с чистого листа. */
    private fun clearForm() {
        promptInput.setText("")
        picked.clear()
        heroSprite = null
        showHeroPreview()
        refreshHints?.invoke()
    }

    // ---------- одна ненавязчивая строка подсказок (ФТ-1, ФТ-4); писать своё можно всегда ----------
    private val hintThemes = listOf("🚀 космос", "🌊 море", "🪄 магия", "🦖 динозавры", "🍕 еда", "🏰 замок")
    private var refreshHints: (() -> Unit)? = null

    private fun buildHints() {
        val parent = promptCapsule.parent as? android.view.ViewGroup ?: return
        val row = LinearLayout(this).apply { setPadding(0, 8, 0, 8) }
        val chips = mutableListOf<TextView>()
        fun look(t: TextView, on: Boolean) {
            t.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 60f
                setColor(if (on) Color.parseColor("#FFD54F") else Color.parseColor("#26FFFFFF"))
            }
            t.setTextColor(if (on) Color.parseColor("#333333") else Color.parseColor("#E0F2EE"))
        }
        fun mk(label: String): TextView = TextView(this).apply {
            text = label; textSize = 14f; setPadding(26, 10, 26, 10)
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(5, 0, 5, 0) }
        }
        hintThemes.forEach { label ->
            val c = mk(label); chips += c; row.addView(c)
            c.setOnClickListener {
                if (picked["theme"] == label) { picked.remove("theme"); promptInput.setText("") }
                else { picked["theme"] = label; promptInput.setText(label.substringAfter(' ')) }
                refreshHints?.invoke()
            }
        }
        // сложность: одна кнопка, по нажатию 🐢 → 🙂 → 🚀
        val levels = listOf("🐢" to "easy", "🙂" to "normal", "🚀" to "hard")
        val diff = mk("").also { row.addView(it) }
        fun diffLabel() { diff.text = levels.first { it.second == difficulty }.first + " сложность"; look(diff, false) }
        diff.setOnClickListener { difficulty = levels[(levels.indexOfFirst { it.second == difficulty } + 1) % 3].second; diffLabel() }
        val surprise = mk("🎲 Удиви меня").also { row.addView(it); look(it, false) }
        surprise.setOnClickListener {
            picked["theme"] = hintThemes.random(); fillTheme(); generate(promptInput.text.toString())
        }
        refreshHints = { chips.forEach { look(it, picked["theme"] == it.text.toString()) }; diffLabel() }
        refreshHints?.invoke()
        val scroll = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) }
        parent.addView(scroll, parent.indexOfChild(promptCapsule) + 1)
        // при открытии клавиатуры прокручиваем экран, чтобы поле ввода было видно
        promptInput.setOnFocusChangeListener { _, f ->
            if (f) promptInput.postDelayed({ findViewById<android.widget.ScrollView>(R.id.mainScroll)?.smoothScrollTo(0, promptCapsule.top) }, 300)
        }
    }

    private fun fillTheme() { promptInput.setText(picked["theme"]?.substringAfter(' ') ?: "") }

    private fun openGame(gameJson: String) {
        startActivity(Intent(this, GameActivity::class.java).putExtra("game_json", gameJson))
    }
}
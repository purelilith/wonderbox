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
import org.json.JSONArray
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

    private class AuthException : RuntimeException("auth")

    private fun generate(prompt: String) {
        setLoading(true)
        Thread {
            var isFallback = false
            var authFailed = false
            val gameJson: String? = try {
                requestGame(prompt)
            } catch (e: AuthException) {
                authFailed = true
                null
            } catch (e: Exception) {
                Log.e("WonderBox", "Ошибка связи с сервером: ${e.message}", e)
                isFallback = true
                assets.open("stub_game.json").bufferedReader().use { it.readText() }
            }
            val finalJson = gameJson?.let { withSprite(it) }
            runOnUiThread {
                setLoading(false)
                if (authFailed) {                        // сервер не узнал ребёнка: на экран входа, игру не открываем
                    Api.relogin(this)
                    return@runOnUiThread
                }
                if (isFallback) {
                    Toast.makeText(this, "Нет связи 📡 Вот игра на запас", Toast.LENGTH_SHORT).show()
                }
                lastMessage?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show(); lastMessage = null }
                if (lastBlocked) {                       // неподходящая просьба: игру не открываем
                    lastBlocked = false
                    promptInput.setText("")
                    return@runOnUiThread
                }
                if (finalJson != null) {
                    clearForm()
                    openGame(finalJson)
                }
            }
        }.start()
    }

    /** Квест из 3 мини-игр от сервера (с токеном). Сбой -> исключение -> запасной шаблон. */
    private fun requestGame(prompt: String): String {
        val body = JSONObject().put("prompt", prompt).put("difficulty", difficulty)
        heroSprite?.let { body.put("sprite", it) }
        // сервер ждёт модель до 2 x 30 с, поэтому приложение ждёт дольше: 75 с
        val r = Api.call(this, "POST", "/quest", body, 75000)
        if (r.code == 401) throw AuthException()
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
        rebuildHints()
    }

    // ---------- подсказки: тема -> герой -> цель (ФТ-1, ФТ-4). Писать своё можно всегда ----------
    // Список тем лежит в backend/themes.json. Приложение берёт его с сервера (GET /themes),
    // а если сервера нет, из assets/themes.json. Новая тема = строка в файле, приложение не пересобирается.
    private var hintBox: LinearLayout? = null
    private var themesJson: JSONObject? = null

    /** Совсем запасной список, если нет ни сервера, ни файла themes.json в assets. */
    private fun builtinThemes(): JSONObject = JSONObject(
        """{"themes":[{"icon":"🚀","name":"космос","heroes":[]},{"icon":"🌊","name":"море","heroes":[]},
        {"icon":"🪄","name":"магия","heroes":[]},{"icon":"🦖","name":"динозавры","heroes":[]},
        {"icon":"🍕","name":"еда","heroes":[]},{"icon":"🏰","name":"замок","heroes":[]}],
        "goals":[{"icon":"🗺️","name":"найти потерянную карту"},{"icon":"🆘","name":"спасти друга"},
        {"icon":"🎁","name":"найти сокровище"},{"icon":"🏠","name":"вернуться домой"}]}"""
    )

    private fun loadThemes() {
        themesJson = try {
            JSONObject(assets.open("themes.json").bufferedReader().use { it.readText() })
        } catch (e: Exception) {
            builtinThemes()
        }
        Thread {
            try {
                val r = Api.call(this, "GET", "/themes", null, 8000)
                if (r.ok) {
                    val fresh = JSONObject(r.body)
                    runOnUiThread { themesJson = fresh; rebuildHints() }
                }
            } catch (e: Exception) {
                // без сети остаются подсказки из файла
            }
        }.start()
    }

    private fun chipLook(t: TextView, on: Boolean) {
        t.background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = 60f
            setColor(if (on) Color.parseColor("#FFD54F") else Color.parseColor("#26FFFFFF"))
        }
        t.setTextColor(if (on) Color.parseColor("#333333") else Color.parseColor("#E0F2EE"))
    }

    private fun chip(label: String, on: Boolean, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 14f
        setPadding(26, 10, 26, 10)
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(5, 0, 5, 0) }
        chipLook(this, on)
        setOnClickListener { onClick() }
    }

    private fun chipRow(box: LinearLayout, chips: List<TextView>) {
        val row = LinearLayout(this).apply {
            setPadding(0, 6, 0, 6)
            chips.forEach { addView(it) }
        }
        box.addView(android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        })
    }

    /** Выбранные подсказки превращаются в короткую фразу в поле ввода; её можно дописать руками. */
    private fun fillPromptFromPicks() {
        val parts = mutableListOf<String>()
        picked["theme"]?.let { parts += it }
        picked["hero"]?.let { parts += "герой — $it" }
        picked["goal"]?.let { parts += "цель — $it" }
        promptInput.setText(parts.joinToString(", "))
    }

    private fun rebuildHints() {
        val box = hintBox ?: return
        box.removeAllViews()
        val data = themesJson ?: return
        val themes = data.optJSONArray("themes") ?: JSONArray()
        val goals = data.optJSONArray("goals") ?: JSONArray()
        val pickedTheme = picked["theme"]

        // 1) тема
        chipRow(box, (0 until themes.length()).map { i ->
            val t = themes.getJSONObject(i)
            val name = t.getString("name")
            chip("${t.optString("icon")} $name", pickedTheme == name) {
                if (pickedTheme == name) picked.remove("theme") else picked["theme"] = name
                picked.remove("hero")
                fillPromptFromPicks()
                rebuildHints()
            }
        })

        // 2) герой: показывается, когда выбрана тема
        val theme = (0 until themes.length()).map { themes.getJSONObject(it) }.firstOrNull { it.getString("name") == pickedTheme }
        val heroes = theme?.optJSONArray("heroes")
        if (heroes != null && heroes.length() > 0) {
            chipRow(box, (0 until heroes.length()).map { i ->
                val h = heroes.getJSONObject(i)
                val name = h.getString("name")
                chip("${h.getString("emoji")} $name", picked["hero"] == name) {
                    if (picked["hero"] == name) picked.remove("hero") else picked["hero"] = name
                    fillPromptFromPicks()
                    rebuildHints()
                }
            })
        }

        // 3) цель
        if (goals.length() > 0) {
            chipRow(box, (0 until goals.length()).map { i ->
                val g = goals.getJSONObject(i)
                val name = g.getString("name")
                chip("${g.optString("icon")} $name", picked["goal"] == name) {
                    if (picked["goal"] == name) picked.remove("goal") else picked["goal"] = name
                    fillPromptFromPicks()
                    rebuildHints()
                }
            })
        }

        // 4) сложность (🐢 -> 🙂 -> 🚀) и «Удиви меня»
        val levels = listOf("🐢" to "easy", "🙂" to "normal", "🚀" to "hard")
        val diff = chip("${levels.first { it.second == difficulty }.first} сложность", false) {
            difficulty = levels[(levels.indexOfFirst { it.second == difficulty } + 1) % 3].second
            rebuildHints()
        }
        val surpriseChip = chip("🎲 Удиви меня", false) { surprise() }   // имя другое, чтобы не путать с функцией surprise()
        chipRow(box, listOf(diff, surpriseChip))
    }

    /** Случайные тема, герой и цель из подсказок: игра создаётся сразу. */
    private fun surprise() {
        val data = themesJson ?: return
        val themes = data.optJSONArray("themes") ?: return
        if (themes.length() == 0) return
        val t = themes.getJSONObject((0 until themes.length()).random())
        picked.clear()
        picked["theme"] = t.getString("name")
        val heroes = t.optJSONArray("heroes")
        if (heroes != null && heroes.length() > 0) {
            picked["hero"] = heroes.getJSONObject((0 until heroes.length()).random()).getString("name")
        }
        val goals = data.optJSONArray("goals")
        if (goals != null && goals.length() > 0) {
            picked["goal"] = goals.getJSONObject((0 until goals.length()).random()).getString("name")
        }
        fillPromptFromPicks()
        rebuildHints()
        generate(promptInput.text.toString())
    }

    private fun buildHints() {
        val parent = promptCapsule.parent as? android.view.ViewGroup ?: return
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        hintBox = box
        parent.addView(box, parent.indexOfChild(promptCapsule) + 1)
        // при открытии клавиатуры прокручиваем экран, чтобы поле ввода было видно
        promptInput.setOnFocusChangeListener { _, f ->
            if (f) promptInput.postDelayed({ findViewById<android.widget.ScrollView>(R.id.mainScroll)?.smoothScrollTo(0, promptCapsule.top) }, 300)
        }
        loadThemes()
        rebuildHints()
    }

    private fun openGame(gameJson: String) {
        startActivity(Intent(this, GameActivity::class.java).putExtra("game_json", gameJson))
    }
}
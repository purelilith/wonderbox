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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var rootLayout: View                   // экран целиком (цвет фона)
    private lateinit var topHudBar: LinearLayout
    private lateinit var promptCapsule: LinearLayout
    private lateinit var stepsCard: LinearLayout
    private lateinit var brandTitle: TextView
    private lateinit var brandSubtitle: TextView
    private lateinit var stepsTitle: TextView
    private lateinit var stepLabel: TextView
    private lateinit var stepBar: ProgressBar
    private lateinit var avatarText: TextView
    private lateinit var profileText: TextView
    private lateinit var promptInput: EditText
    private lateinit var generateButton: Button
    private lateinit var micButton: View
    private lateinit var drawButton: View
    private lateinit var surpriseCard: View
    private lateinit var heroRow: LinearLayout
    private lateinit var heroPreview: ImageView
    private lateinit var clearHeroButton: Button
    private lateinit var statusText: TextView
    private lateinit var progress: ProgressBar
    private lateinit var themeRow: LinearLayout
    private lateinit var logo: ImageView

    private var mascotCustom = false                        // есть ли твоя картинка img_mascot
    private var art = JSONObject()                          // рисунки ребёнка: hero, enemy, item, background
    private var lastMessage: String? = null
    private var lastBlocked = false
    private var loadingDialog: android.app.Dialog? = null
    private var loadingText: TextView? = null
    private var difficulty = "normal"                       // easy | normal | hard
    private var diffTouched = false                         // выбрал ли ребёнок сложность сам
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
            val fresh = JSONObject(result.data?.getStringExtra("art") ?: "{}")
            fresh.keys().forEach { art.put(it, fresh.getString(it)) }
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

    /** Если в res/drawable есть картинка с таким именем, показываем её, иначе остаётся смайлик. */
    private fun art(name: String, img: ImageView, fallback: View? = null): Boolean {
        val id = resources.getIdentifier(name, "drawable", packageName)
        if (id == 0) return false
        img.setImageResource(id)
        img.visibility = View.VISIBLE
        fallback?.visibility = View.GONE
        return true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Session.token(this) == null) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_main)

        rootLayout = findViewById(R.id.screenRoot)
        topHudBar = findViewById(R.id.topHudBar)
        promptCapsule = findViewById(R.id.promptCapsule)
        stepsCard = findViewById(R.id.stepsCard)
        brandTitle = findViewById(R.id.brandTitle)
        brandSubtitle = findViewById(R.id.brandSubtitle)
        stepsTitle = findViewById(R.id.stepsTitle)
        stepLabel = findViewById(R.id.stepLabel)
        stepBar = findViewById(R.id.stepBar)
        avatarText = findViewById(R.id.avatarText)
        profileText = findViewById(R.id.profileText)
        promptInput = findViewById(R.id.promptInput)
        promptInput.filters = arrayOf(android.text.InputFilter.LengthFilter(200))
        generateButton = findViewById(R.id.generateButton)
        micButton = findViewById(R.id.micButton)
        drawButton = findViewById(R.id.drawButton)
        surpriseCard = findViewById(R.id.surpriseCard)
        heroRow = findViewById(R.id.heroRow)
        heroPreview = findViewById(R.id.heroPreview)
        clearHeroButton = findViewById(R.id.clearHeroButton)
        statusText = findViewById(R.id.statusText)
        progress = findViewById(R.id.progress)
        themeRow = findViewById(R.id.themeRow)
        logo = findViewById(R.id.logo)

        val nick = Session.nickname(this)
        avatarText.text = Session.avatar(this)
        profileText.text = if (nick.isNotBlank()) nick else "KidGamer"

        // Твои картинки (необязательно): если файла нет, всё работает на смайликах
        art("bg_wallpaper", findViewById(R.id.wallpaper))
        mascotCustom = art("img_mascot", logo)
        art("img_voice", findViewById(R.id.micImg), findViewById(R.id.micIcon))
        art("img_draw", findViewById(R.id.drawImg), findViewById(R.id.drawIcon))
        art("img_surprise", findViewById(R.id.surpriseImg), findViewById(R.id.surpriseIcon))

        logo.setOnLongClickListener {
            Api.showServerDialog(this)
            true
        }

        Ui.fitSystemBars(findViewById(R.id.mainRoot))
        (findViewById<android.view.View>(R.id.hintBox) as android.view.ViewGroup).layoutTransition = android.animation.LayoutTransition()
        listOf(R.id.generateButton, R.id.surpriseCard, R.id.micButton, R.id.drawButton).forEach { Motion.press(findViewById(it)) }
        Motion.rise(this, listOf(R.id.topHudBar, R.id.promptCapsule, R.id.stepsCard, R.id.surpriseCard, R.id.generateButton).map { findViewById<android.view.View>(it) })
        Dock.attach(this, findViewById(R.id.dockHost), Dock.HOME)

        generateButton.setOnClickListener {
            val prompt = promptInput.text.toString().trim()
            if (prompt.isNotEmpty() || art.length() > 0) generate(prompt)
        }
        micButton.setOnClickListener { startVoice() }
        drawButton.setOnClickListener { drawLauncher.launch(Intent(this, DrawActivity::class.java)) }
        surpriseCard.setOnClickListener { surprise() }
        clearHeroButton.setOnClickListener {
            art = JSONObject()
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
        AppTheme.buildThemeDots(themeRow, this, 26) {
            buildThemeSwitcher()
            applyTheme()
            rebuildHints()
        }
    }

    private fun applyTheme() {
        val theme = AppTheme.current(this)
        val density = resources.displayMetrics.density

        rootLayout.setBackgroundColor(theme.bgScreen)
        AppTheme.applySystemBars(this)
        if (!mascotCustom) logo.setImageResource(theme.islandRes)
        avatarText.background = AppTheme.shape(theme.lightFill, theme.lightStroke, 2f, 14f, density)
        AppTheme.tintLight(rootLayout, theme, density)
        topHudBar.background = AppTheme.shape(theme.bgHud, theme.border, 1.5f, 22f, density)
        AppTheme.styleCard(promptCapsule, theme, density)
        AppTheme.styleCard(stepsCard, theme, density)
        AppTheme.styleCard(heroRow, theme, density)

        brandTitle.setTextColor(theme.titleGold)
        brandSubtitle.setTextColor(theme.textPrimary)
        profileText.setTextColor(theme.textPrimary)
        stepsTitle.setTextColor(theme.textPrimary)
        stepLabel.setTextColor(theme.textSecondary)
        stepBar.progressTintList = android.content.res.ColorStateList.valueOf(theme.ctaEnd)
        stepBar.progressBackgroundTintList = android.content.res.ColorStateList.valueOf(theme.border)
        AppTheme.styleLabel(statusText, theme, secondary = true)

        AppTheme.styleLightInput(promptInput, density)
        AppTheme.styleCtaButton(generateButton, theme, density)
        Dock.attach(this, findViewById(R.id.dockHost), Dock.HOME)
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
            Popup.toast(this, "На этом телефоне нет голосового ввода")
        }
    }

    private fun showHeroPreview() {
        val sprite = listOf("hero", "enemy", "item", "background").map { art.optString(it) }.firstOrNull { it.isNotEmpty() }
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
            val finalJson = gameJson?.let { withArt(it) }
            runOnUiThread {
                setLoading(false)
                if (authFailed) {
                    Api.relogin(this)
                    return@runOnUiThread
                }
                val notice = lastMessage ?: if (isFallback) "Нет связи 📡 Вот игра на запас" else null
                lastMessage = null
                if (lastBlocked || finalJson == null) notice?.let { Popup.toast(this, it) }
                if (lastBlocked) {
                    lastBlocked = false
                    promptInput.setText("")
                    return@runOnUiThread
                }
                if (finalJson != null) {
                    clearForm()
                    openGame(finalJson, notice)
                }
            }
        }.start()
    }

    private fun requestGame(prompt: String): String {
        val body = JSONObject().put("prompt", prompt).put("difficulty", difficulty)
        art.optString("hero").takeIf { it.isNotEmpty() }?.let { body.put("sprite", it) }
        val r = Api.call(this, "POST", "/quest", body, 75000)
        if (r.code == 401) throw AuthException()
        if (!r.ok) throw RuntimeException(r.error())
        val j = JSONObject(r.body)
        lastMessage = j.optString("message").ifBlank { null }
        lastBlocked = j.optBoolean("blocked", false)
        return j.getJSONObject("game").toString()
    }

    private fun withArt(gameJson: String): String {
        if (art.length() == 0) return gameJson
        return JSONObject(gameJson).put("art", art).toString()
    }

    private fun setLoading(on: Boolean) {
        generateButton.isEnabled = !on
        micButton.isEnabled = !on
        drawButton.isEnabled = !on
        surpriseCard.isEnabled = !on
        handler.removeCallbacks(stepRunnable)
        if (on) {
            val (dialog, label) = Popup.loading(this, steps[0])
            loadingDialog = dialog
            loadingText = label
            stepIndex = 0
            handler.post(stepRunnable)
        } else {
            loadingDialog?.dismiss(); loadingDialog = null; loadingText = null
        }
    }

    private fun clearForm() {
        promptInput.setText("")
        picked.clear()
        difficulty = "normal"; diffTouched = false
        art = JSONObject()
        showHeroPreview()
        rebuildHints()
    }

    // ---------- шаги: 1 тема -> 2 герой -> 3 цель -> 4 сложность. Писать своё можно всегда ----------
    private var hintBox: LinearLayout? = null
    private var themesJson: JSONObject? = null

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
        textSize = 15f
        setPadding(30, 14, 30, 14)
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

    private fun header(box: LinearLayout, text: String) {
        box.addView(TextView(this).apply {
            this.text = text
            textSize = 16f
            typeface = Fonts.semibold(context)
            setTextColor(AppTheme.current(this@MainActivity).titleGold)
            setPadding(4, 14, 0, 2)
        })
    }

    private fun fillPromptFromPicks() {
        val parts = mutableListOf<String>()
        picked["theme"]?.let { parts += it }
        picked["hero"]?.let { parts += "герой — $it" }
        picked["goal"]?.let { parts += "цель — $it" }
        promptInput.setText(parts.joinToString(", "))
    }

    /** Каждый следующий шаг появляется после выбора предыдущего. */
    private fun rebuildHints() {
        val box = hintBox ?: return
        box.removeAllViews()
        val data = themesJson ?: return
        val themes = data.optJSONArray("themes") ?: JSONArray()
        val goals = data.optJSONArray("goals") ?: JSONArray()
        val pickedTheme = picked["theme"]
        val theme = (0 until themes.length()).map { themes.getJSONObject(it) }.firstOrNull { it.getString("name") == pickedTheme }
        val heroes = theme?.optJSONArray("heroes")
        val hasHeroes = heroes != null && heroes.length() > 0

        // 1) тема
        header(box, "1️⃣ Какая тема?")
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

        // 2) герой
        if (pickedTheme != null && hasHeroes) {
            header(box, "2️⃣ Кто герой?")
            chipRow(box, (0 until heroes!!.length()).map { i ->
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
        val goalStep = pickedTheme != null && (!hasHeroes || picked["hero"] != null)
        if (goalStep && goals.length() > 0) {
            header(box, "3️⃣ Что нужно сделать?")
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

        // 4) сложность
        val diffStep = goalStep && (goals.length() == 0 || picked["goal"] != null)
        if (diffStep) {
            header(box, "4️⃣ Насколько сложно?")
            chipRow(box, listOf("easy" to "🐢 Легко", "normal" to "🙂 Средне", "hard" to "🚀 Сложно").map { (key, label) ->
                chip(label, diffTouched && difficulty == key) {
                    difficulty = key; diffTouched = true
                    rebuildHints()
                }
            })
        }

        val done = (if (pickedTheme != null) 1 else 0) +
            (if (goalStep) 1 else 0) +
            (if (picked["goal"] != null) 1 else 0) +
            (if (diffTouched) 1 else 0)
        stepBar.progress = done
        stepLabel.text = "$done из 4"
    }

    /** Случайные тема, герой и цель: игра создаётся сразу. */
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
        hintBox = findViewById(R.id.hintBox)
        promptInput.setOnFocusChangeListener { _, f ->
            if (f) promptInput.postDelayed({ findViewById<android.widget.ScrollView>(R.id.mainScroll)?.smoothScrollTo(0, 0) }, 300)
        }
        loadThemes()
        rebuildHints()
    }

    private fun openGame(gameJson: String, notice: String?) {
        startActivity(Intent(this, QuestActivity::class.java).putExtra("game_json", gameJson).putExtra("creator", true).putExtra("notice", notice))
    }
}

package com.purelilith.wonderbox

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject

class LoginActivity : AppCompatActivity() {

    private val animals = listOf("🦊", "🐼", "🐸", "🐙", "🦄", "🐯", "🐵", "🐰", "🐶", "🐱", "🦁", "🐧")
    private var chosen = animals[0]
    private val animalViews = mutableListOf<TextView>()

    private lateinit var rootLayout: View
    private lateinit var brandTitle: TextView
    private lateinit var titleText: TextView
    private lateinit var animalLabel: TextView
    private lateinit var nickInput: EditText
    private lateinit var goButton: Button
    private lateinit var errorText: TextView
    private lateinit var card: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Уже зарегистрирован - сразу в игру
        if (Session.token(this) != null) {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_login)

        rootLayout = findViewById(R.id.loginRoot)
        brandTitle = findViewById(R.id.brandTitle)
        titleText = findViewById(R.id.titleText)
        animalLabel = findViewById(R.id.animalLabel)
        nickInput = findViewById(R.id.nickInput)
        goButton = findViewById(R.id.goButton)
        errorText = findViewById(R.id.errorText)

        card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val p = (16 * resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
        }
        val root = rootLayout as LinearLayout
        val first = root.indexOfChild(findViewById(R.id.titleText))
        (first until root.childCount).map { root.getChildAt(it) }.forEach { root.removeView(it); card.addView(it) }
        root.addView(card, LinearLayout.LayoutParams(-1, -2))

        findViewById<View>(R.id.brandTitle).setOnLongClickListener {
            Api.showServerDialog(this)
            true
        }

        buildAnimals(findViewById(R.id.animalRow))
        goButton.setOnClickListener { register() }
        applyTheme()
    }

    private fun buildAnimals(row: LinearLayout) {
        val density = resources.displayMetrics.density
        val pad = (10 * density).toInt()
        val margin = (4 * density).toInt()
        for (animal in animals) {
            val v = TextView(this)
            v.text = animal
            v.textSize = 34f
            v.gravity = Gravity.CENTER
            v.setPadding(pad, pad, pad, pad)
            v.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(margin, 0, margin, 0) }
            v.setOnClickListener {
                chosen = animal
                highlight()
            }
            animalViews.add(v)
            row.addView(v)
        }
        highlight()
    }

    private fun highlight() {
        val theme = AppTheme.current(this)
        val density = resources.displayMetrics.density
        for ((i, v) in animalViews.withIndex()) {
            val selected = animals[i] == chosen
            v.background = if (selected) {
                AppTheme.shape(Color.parseColor("#F3E5AB"), theme.ctaEnd, 2.5f, 16f, density)
            } else {
                AppTheme.shape(theme.bgBar, theme.border, 1.5f, 16f, density)
            }
        }
    }

    private fun applyTheme() {
        val theme = AppTheme.current(this)
        val density = resources.displayMetrics.density
        AppTheme.applyWallpaper(this)
        AppTheme.styleCard(card, theme, density)
        findViewById<ImageView>(R.id.logo).setImageResource(theme.islandRes)
        AppTheme.buildThemeDots(findViewById(R.id.themeRow), this, 44) { applyTheme() }
        brandTitle.setTextColor(theme.titleGold)
        AppTheme.styleLabel(titleText, theme)
        AppTheme.styleLabel(animalLabel, theme, secondary = true)
        AppTheme.styleLightInput(nickInput, density)
        AppTheme.styleCtaButton(goButton, theme, density)
        errorText.setTextColor(Color.parseColor("#FF8080"))
        highlight()
    }

    private fun showError(text: String) {
        errorText.setTextColor(Color.parseColor("#FF8080"))
        errorText.text = text
    }

    private fun enterApp(token: String, nick: String) {
        Session.save(this, token, nick, chosen)
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    private fun register() {
        val nick = nickInput.text.toString().trim()
        if (nick.length < 3) {
            showError("Напиши ник: минимум 3 буквы")
            return
        }
        goButton.isEnabled = false
        errorText.setTextColor(AppTheme.current(this).textSecondary)
        errorText.text = "⏳"
        Thread {
            val result = try {
                Api.call(
                    this, "POST", "/register",
                    JSONObject().put("nickname", nick).put("avatar", chosen), 10000
                )
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                goButton.isEnabled = true
                when {
                    // Сервер недоступен: пускаем в приложение, ник сохранится на телефоне
                    result == null -> showError("Нет связи с сервером 📡 Попроси взрослого проверить Wi-Fi")
                    !result.ok -> showError(result.error())
                    else -> {
                        val j = JSONObject(result.body)
                        enterApp(j.getString("token"), j.getString("nickname"))
                    }
                }
            }
        }.start()
    }
}
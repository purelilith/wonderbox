package com.purelilith.wonderbox

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject

class LoginActivity : AppCompatActivity() {

    private val animals = listOf("🦊", "🐼", "🐸", "🐙", "🦄", "🐯", "🐵", "🐰", "🐶", "🐱", "🦁", "🐧")
    private var chosen = animals[0]
    private val animalViews = mutableListOf<TextView>()

    private lateinit var rootLayout: View
    private lateinit var titleText: TextView
    private lateinit var animalLabel: TextView
    private lateinit var nickInput: EditText
    private lateinit var goButton: Button
    private lateinit var errorText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)

        rootLayout = findViewById(R.id.loginRoot)
        titleText = findViewById(R.id.titleText)
        animalLabel = findViewById(R.id.animalLabel)
        nickInput = findViewById(R.id.nickInput)
        goButton = findViewById(R.id.goButton)
        errorText = findViewById(R.id.errorText)

        findViewById<TextView>(R.id.logo).setOnLongClickListener {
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
        for (animal in animals) {
            val v = TextView(this)
            v.text = animal
            v.textSize = 36f
            v.gravity = Gravity.CENTER
            v.setPadding(pad, pad, pad, pad)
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
                AppTheme.shape(theme.bgButtonSecondary, theme.accent, 2f, 14f, density)
            } else {
                null
            }
        }
    }

    private fun applyTheme() {
        val theme = AppTheme.current(this)
        val density = resources.displayMetrics.density
        rootLayout.setBackgroundColor(theme.bgScreen)
        AppTheme.styleLabel(titleText, theme)
        AppTheme.styleLabel(animalLabel, theme, secondary = true)
        AppTheme.styleInput(nickInput, theme, density)
        AppTheme.stylePrimaryButton(goButton, theme, density)
        errorText.setTextColor(Color.parseColor("#FF7A7A"))
        highlight()
    }

    private fun register() {
        val nick = nickInput.text.toString().trim()
        if (nick.length < 3) {
            errorText.text = "Ник: от 3 до 16 букв или цифр"
            return
        }
        goButton.isEnabled = false
        errorText.text = ""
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
                    result == null ->
                        errorText.text = "Нет связи с сервером. Нажми и держи 🎮, чтобы указать адрес"
                    !result.ok -> errorText.text = result.error()
                    else -> {
                        val j = JSONObject(result.body)
                        Session.save(this, j.getString("token"), j.getString("nickname"), j.getString("avatar"))
                        startActivity(Intent(this, MainActivity::class.java))
                        finish()
                    }
                }
            }
        }.start()
    }
}

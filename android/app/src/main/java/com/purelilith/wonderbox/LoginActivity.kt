package com.purelilith.wonderbox

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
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

    private lateinit var nickInput: EditText
    private lateinit var goButton: Button
    private lateinit var errorText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)

        nickInput = findViewById(R.id.nickInput)
        goButton = findViewById(R.id.goButton)
        errorText = findViewById(R.id.errorText)

        // Нажать и держать 🎮: указать адрес сервера (на демо Wi-Fi может поменяться)
        findViewById<TextView>(R.id.logo).setOnLongClickListener {
            Api.showServerDialog(this)
            true
        }

        buildAnimals(findViewById(R.id.animalRow))
        goButton.setOnClickListener { register() }
    }

    private fun buildAnimals(row: LinearLayout) {
        val pad = (10 * resources.displayMetrics.density).toInt()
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

    // Выбранный зверь подсвечивается белым квадратом
    private fun highlight() {
        for ((i, v) in animalViews.withIndex()) {
            v.setBackgroundColor(if (animals[i] == chosen) Color.WHITE else Color.TRANSPARENT)
        }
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

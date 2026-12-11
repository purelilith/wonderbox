package com.purelilith.wonderbox

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject

/**
 * Квест = цепочка мини-игр. Прошёл уровень -> сюжетная вставка -> следующий.
 * Панель ⚙️: легче/сложнее, отмена, правка текстом и голосом (текущего уровня), публикация, ремикс чужого квеста.
 * Одиночная игра (старый формат) читается как квест из одного уровня.
 */
class GameActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var panel: View
    private lateinit var editRows: View
    private lateinit var remixButton: Button

    private var quest = JSONObject()
    private var idx = 0
    private val history = ArrayDeque<String>()   // снимки квеста для «назад»
    private var editable = true
    private var busy = false
    private var introShown = false   // onPageFinished иногда срабатывает дважды: заставку показываем один раз

    private val levels: JSONArray get() = quest.getJSONArray("levels")
    private fun level(): JSONObject = levels.getJSONObject(idx)
    /** Текст из JSON без «null»: пустое и отсутствующее поле дают "". */
    private fun str(o: JSONObject, k: String): String = if (o.isNull(k)) "" else o.optString(k, "").takeIf { it != "null" } ?: ""

    private val voiceLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
                ?.takeIf { it.isNotBlank() }?.let { edit(it) }
        }
    }

    /** Движок зовёт это, когда партия кончилась: won = true, если уровень пройден. */
    inner class Bridge {
        @JavascriptInterface
        fun onEnd(won: Boolean) = runOnUiThread { if (won) levelWon() }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_game)

        quest = normalize(JSONObject(intent.getStringExtra("game_json") ?: "{}"))
        editable = intent.getBooleanExtra("editable", true)

        webView = findViewById(R.id.webView)
        panel = findViewById(R.id.panel)
        editRows = findViewById(R.id.editRows)
        remixButton = findViewById(R.id.remixButton)

        webView.settings.javaScriptEnabled = true
        webView.addJavascriptInterface(Bridge(), "Android")
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                if (!introShown) { introShown = true; showIntro() }
            }
        }
        webView.loadUrl("file:///android_asset/index.html")

        findViewById<View>(R.id.gearButton).setOnClickListener {
            panel.visibility = if (panel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        applyMode()

        findViewById<View>(R.id.easierButton).setOnClickListener { tweak(false) }
        findViewById<View>(R.id.harderButton).setOnClickListener { tweak(true) }
        findViewById<View>(R.id.undoButton).setOnClickListener {
            if (history.isEmpty()) toast("Нечего отменять 🙂") else {
                quest = JSONObject(history.removeLast()); idx = idx.coerceAtMost(levels.length() - 1); play()
            }
        }
        findViewById<View>(R.id.textEditButton).setOnClickListener {
            val input = EditText(this).apply { hint = "Например: другой враг"; setSingleLine() }
            AlertDialog.Builder(this).setTitle("💬 Что поменять в этом уровне?").setView(input)
                .setPositiveButton("OK") { _, _ -> input.text.toString().trim().takeIf { it.isNotEmpty() }?.let { edit(it) } }
                .setNegativeButton("Отмена", null).show()
        }
        findViewById<View>(R.id.voiceEditButton).setOnClickListener {
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Что поменять в игре?")
            }
            try { voiceLauncher.launch(i) } catch (e: Exception) { toast("Голос не поддерживается на этом телефоне") }
        }
        findViewById<View>(R.id.publishButton).setOnClickListener { publish() }
        remixButton.setOnClickListener { editable = true; applyMode(); toast("Теперь можно менять 🔀") }
    }

    /** Любой формат -> {"title","intro","levels":[...]}. Битые данные не роняют экран. */
    private fun normalize(j: JSONObject): JSONObject {
        if (j.optJSONArray("levels")?.length() ?: 0 > 0) return j
        return JSONObject().put("title", j.optString("title", "Игра")).put("intro", "")
            .put("levels", JSONArray().put(j))
    }

    private fun applyMode() {
        editRows.visibility = if (editable) View.VISIBLE else View.GONE
        remixButton.visibility = if (editable) View.GONE else View.VISIBLE
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun play() {
        webView.evaluateJavascript("startGame(JSON.parse(${JSONObject.quote(level().toString())}))", null)
    }

    /** Заставка перед уровнем: ребёнок читает сюжет и нажимает «Поехали». */
    private fun story(title: String, text: String, button: String = "Поехали! 🚀", then: () -> Unit) {
        if (text.isBlank()) { then(); return }
        AlertDialog.Builder(this).setTitle(title).setMessage(text).setCancelable(false)
            .setPositiveButton(button) { _, _ -> then() }.show()
    }

    private fun showIntro() {
        val n = levels.length()
        val head = str(quest, "title").ifBlank { "Квест" }
        val text = listOf(str(quest, "intro"), str(level(), "story")).filter { it.isNotBlank() }.joinToString("\n\n")
        // игра стартует только после того, как ребёнок прочитал сюжет и нажал «Поехали»
        story(if (n > 1) "🗺 $head" else head, text) { play() }
    }

    private fun levelWon() {
        if (idx < levels.length() - 1) {
            idx++
            val n = levels.length()
            story("🎉 Уровень пройден! Дальше ${idx + 1}/$n", str(level(), "story").ifBlank { "Что же будет дальше?" }) { play() }
        } else {
            AlertDialog.Builder(this).setTitle("🏆 Квест пройден!")
                .setMessage("Ты молодец! Можно сыграть ещё раз или опубликовать свой квест.")
                .setPositiveButton("Сначала 🔁") { _, _ -> idx = 0; play() }
                .setNegativeButton("Закрыть", null).show()
        }
    }

    /** 🐢 / 🚀: меняет числа текущего уровня сразу, без сервера и нейросети (быстро и без лимитов). */
    private fun tweak(harder: Boolean) {
        val snapshot = quest.toString()
        val l = level()
        val enemy = l.optJSONObject("enemy") ?: JSONObject().also { l.put("enemy", it) }
        val d = if (harder) 1 else -1
        val k = if (harder) 1.25 else 0.8
        enemy.put("speed", Math.round((enemy.optDouble("speed", 1.0) * k).coerceIn(0.3, 3.0) * 100) / 100.0)
        enemy.put("count", (enemy.optInt("count", 3) + d).coerceIn(1, 8))
        l.put("lives", (l.optInt("lives", 3) - d).coerceIn(1, 9))
        l.put("goal", (l.optInt("goal", 10) + 2 * d).coerceIn(3, 50))
        if (quest.toString() == snapshot) {                 // уже упёрлись в границы
            toast(if (harder) "Сложнее уже некуда 😅" else "Легче уже некуда 🙂")
            return
        }
        history.addLast(snapshot)
        panel.visibility = View.GONE
        toast(if (harder) "Стало сложнее 🚀" else "Стало легче 🐢")
        play()
    }

    /** Правка текущего уровня через сервер (/edit). Ошибки и сбои сети не роняют приложение. */
    private fun edit(phrase: String) {
        if (busy) return
        busy = true
        toast("🔧 Меняю...")
        val snapshot = quest.toString()
        Thread {
            var newLevel: JSONObject? = null
            var msg: String? = null
            var changed = true
            try {
                val r = Api.call(this, "POST", "/edit", JSONObject().put("game", level()).put("phrase", phrase), 40000)
                if (r.ok) {
                    val j = JSONObject(r.body)
                    newLevel = j.getJSONObject("game")
                    changed = j.optBoolean("changed", true)
                    msg = j.optString("message").ifBlank { null }
                } else msg = r.error()
            } catch (e: Exception) {
                msg = "Нет связи с сервером 📡"
            }
            runOnUiThread {
                busy = false
                if (newLevel != null && changed) {
                    history.addLast(snapshot)
                    val fresh = newLevel!!
                    val oldHero = level().optJSONObject("hero")?.optString("emoji")
                    levels.put(idx, fresh)
                    val newHero = fresh.optJSONObject("hero")?.optString("emoji")
                    if (newHero != null && newHero != oldHero) {   // герой один на весь квест
                        for (i in 0 until levels.length()) {
                            if (i != idx) levels.getJSONObject(i).optJSONObject("hero")?.put("emoji", newHero)
                        }
                    }
                    play()
                    panel.visibility = View.GONE
                }
                toast(msg ?: "Готово! ✨")
            }
        }.start()
    }

    private fun publish() {
        if (busy) return
        busy = true
        Thread {
            val msg = try {
                val r = Api.call(this, "POST", "/games", JSONObject().put("quest", quest), 20000)
                if (r.ok) "Опубликовано в ленте! 🎉" else r.error()
            } catch (e: Exception) {
                "Нет связи с сервером 📡"
            }
            runOnUiThread { busy = false; toast(msg) }
        }.start()
    }
}
package com.purelilith.wonderbox

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.speech.RecognizerIntent
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject

/** Студия: выбрать свой квест, править название/описание/сюжет руками или голосом, сохранить. Вся вёрстка в коде. */
class StudioActivity : AppCompatActivity() {

    private val t by lazy { AppTheme.current(this) }
    private val d by lazy { resources.displayMetrics.density }

    private lateinit var chips: LinearLayout
    private lateinit var editor: LinearLayout
    private lateinit var fields: LinearLayout
    private lateinit var cmd: EditText
    private lateinit var status: TextView
    private lateinit var speedLabel: TextView

    private var gameId = -1
    private var quest = JSONObject()
    private val history = ArrayDeque<String>()
    private var busy = false

    private val voice = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
                ?.takeIf { it.isNotBlank() }?.let { cmd.setText(it); apply(it) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        setContentView(root)
        AppTheme.applyWallpaper(this)
        Ui.fitSystemBars(root)

        val scroll = ScrollView(this).apply { isFillViewport = true }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(p(16), p(12), p(16), p(12)) }
        scroll.addView(col)

        col.addView(label("✏️ Студия", 24f, true, t.titleGold))
        col.addView(label("Выбери свой квест и поменяй его словами или голосом", 13f, false, t.textSecondary))

        chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, p(10), 0, p(10)) }
        col.addView(HorizontalScrollView(this).apply { addView(chips); isHorizontalScrollBarEnabled = false })

        status = label("", 14f, false, t.textSecondary).apply { gravity = Gravity.CENTER; setPadding(0, p(20), 0, p(20)) }
        col.addView(status)

        editor = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        col.addView(editor)
        editor.setPadding(p(14), p(14), p(14), p(14))
        editor.background = AppTheme.shape(t.bgBar, t.border, 1.5f, 18f, d)

        // --- командная строка: текст + 🎤 + ✨ ---
        editor.addView(label("🎙 Что поменять?", 15f, true, t.textPrimary))
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        cmd = input("Например: сделай сюжет про космос", false)
        bar.addView(cmd, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(btn("🎤", tile = R.drawable.bg_tile_blue) {
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Что поменять в квесте?")
            }
            try { voice.launch(i) } catch (e: Exception) { toast("Голос не поддерживается на этом телефоне") }
        }, LinearLayout.LayoutParams(p(52), p(48)).apply { leftMargin = p(6) })
        bar.addView(btn("✨", tile = R.drawable.bg_tile_orange) { cmd.text.toString().trim().takeIf { it.isNotEmpty() }?.let { apply(it) } },
            LinearLayout.LayoutParams(p(52), p(48)).apply { leftMargin = p(6) })
        editor.addView(bar)

        val quick = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, p(8), 0, p(4)) }
        quick.addView(chip("🎲 Название и описание") { apply("Придумай новое весёлое название и короткое описание для ленты") })
        quick.addView(chip("📖 Новый сюжет") { apply("Придумай новый интересный сюжет для всех уровней, вступления и финала") })
        quick.addView(chip("🦸 Другие герои") { apply("Поменяй героя, врага и предмет на других, подходящих к сюжету") })
        editor.addView(HorizontalScrollView(this).apply { addView(quick); isHorizontalScrollBarEnabled = false })

        // --- сложность: скорость врагов во всех уровнях ---
        editor.addView(label("⚡ Сложность (скорость)", 15f, true, t.textPrimary).apply { setPadding(0, p(12), 0, p(4)) })
        val sp = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        sp.addView(btn("🐢 Медленнее") { changeSpeed(0.8) }, LinearLayout.LayoutParams(0, p(48), 1f))
        speedLabel = label("", 15f, true, t.titleGold).apply { gravity = Gravity.CENTER }
        sp.addView(speedLabel, LinearLayout.LayoutParams(p(80), -2))
        sp.addView(btn("🚀 Быстрее") { changeSpeed(1.25) }, LinearLayout.LayoutParams(0, p(48), 1f))
        editor.addView(sp)

        fields = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        editor.addView(fields)

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, p(14), 0, 0) }
        actions.addView(btn("↩️ Отмена") { undo() }, LinearLayout.LayoutParams(0, p(52), 1f).apply { rightMargin = p(6) })
        actions.addView(btn("💾 Сохранить", cta = true) { save() }, LinearLayout.LayoutParams(0, p(52), 1.4f))
        editor.addView(actions)

        val dock = FrameLayout(this)
        root.addView(dock, LinearLayout.LayoutParams(-1, -2))
        Dock.attach(this, dock, Dock.STUDIO)
    }

    override fun onResume() { super.onResume(); loadMine() }

    // ---------- сервер ----------
    private fun loadMine() {
        Thread {
            try {
                val r = Api.call(this, "GET", "/games?scope=mine&limit=50", null, 15000)
                if (r.code == 401) { runOnUiThread { Api.relogin(this) }; return@Thread }
                if (!r.ok) return@Thread
                val arr = JSONObject(r.body).getJSONArray("games")
                runOnUiThread {
                    chips.removeAllViews()
                    status.text = if (arr.length() == 0) "Здесь появятся твои квесты.\nСоздай и опубликуй первый в Мастерской ✨" else if (gameId < 0) "Выбери квест 👆" else ""
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        chips.addView(chip("${o.optString("hero", "🙂")} ${o.getString("title")}") { open(o.getInt("id")) })
                    }
                }
            } catch (e: Exception) { runOnUiThread { status.text = "Нет связи с сервером 📡" } }
        }.start()
    }

    private fun open(id: Int) {
        status.text = "Загружаю..."
        Thread {
            try {
                val r = Api.call(this, "GET", "/games/$id", null, 15000)
                if (!r.ok) { runOnUiThread { status.text = r.error() }; return@Thread }
                val q = JSONObject(r.body).getJSONObject("game")
                runOnUiThread { gameId = id; quest = q; history.clear(); status.text = ""; editor.visibility = View.VISIBLE; fill() }
            } catch (e: Exception) { runOnUiThread { status.text = "Нет связи с сервером 📡" } }
        }.start()
    }

    /** Правка словами/голосом: сначала забираем ручные правки из полей, потом просим нейросеть. */
    private fun apply(phrase: String) {
        if (busy || gameId < 0) return
        readFields()
        busy = true; toast("🔧 Придумываю...")
        val snapshot = quest.toString()
        Thread {
            var fresh: JSONObject? = null; var msg: String? = null
            try {
                val r = Api.call(this, "POST", "/studio/edit", JSONObject().put("quest", quest).put("phrase", phrase), 45000)
                if (r.ok) {
                    val j = JSONObject(r.body)
                    if (j.optBoolean("changed", false)) fresh = j.getJSONObject("quest")
                    msg = j.optString("message").ifBlank { null }
                } else msg = r.error()
            } catch (e: Exception) { msg = "Нет связи с сервером 📡" }
            runOnUiThread {
                busy = false
                if (fresh != null) { history.addLast(snapshot); quest = fresh!!; fill(); cmd.setText("") }
                toast(msg ?: "Готово! ✨ Не забудь сохранить 💾")
            }
        }.start()
    }

    private fun save() {
        if (busy || gameId < 0) return
        readFields(); busy = true
        Thread {
            val msg = try {
                val r = Api.call(this, "PUT", "/games/$gameId", JSONObject().put("quest", quest), 90000)
                if (r.ok) "Сохранено! 🎉" else r.error()
            } catch (e: Exception) { "Нет связи с сервером 📡" }
            runOnUiThread { busy = false; toast(msg); loadMine() }
        }.start()
    }

    private fun undo() {
        if (history.isEmpty()) { toast("Нечего отменять 🙂"); return }
        quest = JSONObject(history.removeLast()); fill()
    }

    /** Скорость врагов меняется сразу, без сервера. Нужно нажать 💾, чтобы сохранить. */
    private fun changeSpeed(k: Double) {
        readFields()
        val before = quest.toString()
        val lv = quest.optJSONArray("levels") ?: return
        for (i in 0 until lv.length()) {
            val l = lv.getJSONObject(i)
            val e = l.optJSONObject("enemy") ?: JSONObject().also { l.put("enemy", it) }
            e.put("speed", Math.round((e.optDouble("speed", 1.0) * k).coerceIn(0.3, 3.0) * 100) / 100.0)
        }
        if (quest.toString() == before) { toast(if (k > 1) "Быстрее уже некуда 😅" else "Медленнее уже некуда 🙂"); return }
        history.addLast(before); showSpeed()
        toast(if (k > 1) "Стало быстрее 🚀 Не забудь 💾" else "Стало медленнее 🐢 Не забудь 💾")
    }

    private fun showSpeed() {
        val lv = quest.optJSONArray("levels") ?: return
        val avg = (0 until lv.length()).map { lv.getJSONObject(it).optJSONObject("enemy")?.optDouble("speed", 1.0) ?: 1.0 }.average()
        speedLabel.text = "×%.1f".format(avg)
    }

    // ---------- поля ----------
    private val boxes = mutableListOf<Pair<String, EditText>>()   // ключ -> поле; "levels.N" для сюжета уровня

    private fun fill() {
        fields.removeAllViews(); boxes.clear(); showSpeed()
        addBox("title", "📛 Название", quest.optString("title"), false)
        addBox("teaser", "📣 Описание для ленты", quest.optString("teaser"), true)
        addBox("intro", "🗺 Вступление", quest.optString("intro"), true)
        val lv = quest.optJSONArray("levels") ?: JSONArray()
        for (i in 0 until lv.length()) {
            val l = lv.getJSONObject(i)
            val hero = l.optJSONObject("hero")?.optString("emoji") ?: ""
            addBox("levels.$i", "🧩 Уровень ${i + 1} $hero — сюжет", l.optString("story"), true)
        }
        addBox("ending", "🏁 Финал", quest.optString("ending"), true)
    }

    private fun addBox(key: String, title: String, value: String, multi: Boolean) {
        fields.addView(label(title, 13f, true, t.textSecondary).apply { setPadding(0, p(12), 0, p(4)) })
        val e = input("", multi).apply { setText(value) }
        fields.addView(e); boxes.add(key to e)
    }

    private fun readFields() {
        for ((k, e) in boxes) {
            val v = e.text.toString().trim()
            if (k.startsWith("levels.")) quest.getJSONArray("levels").getJSONObject(k.substringAfter('.').toInt()).put("story", v)
            else quest.put(k, v)
        }
    }

    // ---------- мелкие помощники ----------
    private fun p(v: Int) = (v * d).toInt()
    private fun toast(s: String) = Popup.toast(this, s)

    private fun label(s: String, size: Float, bold: Boolean, color: Int) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); if (bold) typeface = Fonts.semibold(context)
    }

    private fun input(hint: String, multi: Boolean) = EditText(this).apply {
        this.hint = hint; textSize = 15f; setPadding(p(12), p(10), p(12), p(10))
        if (multi) { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE; minLines = 2 } else setSingleLine()
        AppTheme.styleLightInput(this, d)
    }

    private fun btn(text: String, cta: Boolean = false, tile: Int = 0, onClick: () -> Unit) = TextView(this).apply {
        this.text = text; textSize = 16f; typeface = Fonts.semibold(context); gravity = Gravity.CENTER
        setTextColor(if (cta) t.onCta else t.textPrimary)
        background = if (cta) AppTheme.gradientCta(t, d) else AppTheme.shape(t.bgBar, t.border, 1.5f, 16f, d)
        if (tile != 0) setBackgroundResource(tile)
        setOnClickListener { onClick() }
    }

    private fun chip(text: String, onClick: () -> Unit) = TextView(this).apply {
        this.text = text; textSize = 14f; typeface = Fonts.semibold(context); setTextColor(t.textPrimary)
        setPadding(p(14), p(10), p(14), p(10))
        background = AppTheme.shape(t.bgBar, t.border, 1.5f, 18f, d)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = p(8) }
        setOnClickListener { onClick() }
    }
}
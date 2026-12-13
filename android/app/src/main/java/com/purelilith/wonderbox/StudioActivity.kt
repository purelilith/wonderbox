package com.purelilith.wonderbox

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject

/**
 * Студия: выбрать свой квест, поменять название, описание и сюжет руками или голосом, сохранить.
 * Рядом с каждым текстовым полем есть 🎤. Вся вёрстка собирается в коде.
 * Картинка в заголовке: res/drawable-nodpi/ic_studio.png (замени файл, и она поменяется).
 * Картинка микрофона: res/drawable-nodpi/ic_mic.png (та же, что на главном экране).
 */
class StudioActivity : AppCompatActivity() {

    private val t by lazy { AppTheme.current(this) }
    private val d by lazy { resources.displayMetrics.density }

    private lateinit var scroll: ScrollView
    private lateinit var chips: LinearLayout
    private lateinit var editor: LinearLayout
    private lateinit var fields: LinearLayout
    private lateinit var cmd: EditText
    private lateinit var status: TextView
    private lateinit var speedLabel: TextView
    private lateinit var actionBar: LinearLayout

    private var gameId = -1
    private var quest = JSONObject()
    private val history = ArrayDeque<String>()
    private var busy = false
    private val chipViews = HashMap<Int, TextView>()
    private val boxes = mutableListOf<Pair<String, EditText>>()   // ключ -> поле; "levels.N" для сюжета уровня
    private var voiceTarget: EditText? = null

    private val voice = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val target = voiceTarget
        voiceTarget = null
        if (r.resultCode == Activity.RESULT_OK && target != null) {
            val text = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
            if (!text.isNullOrEmpty()) onVoice(target, text)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        setContentView(root)
        AppTheme.applyWallpaper(this)
        Ui.fitSystemBars(root)

        scroll = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(p(14), p(10), p(14), p(16)) }
        scroll.addView(col)

        // ---------- шапка: картинка + название ----------
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false; gravity = Gravity.CENTER_VERTICAL }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ic_studio)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Студия"
        }
        head.addView(logo, LinearLayout.LayoutParams(p(64), p(64)))
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(p(10), 0, 0, 0) }
        titles.addView(label("Студия", 30f, true, t.titleGold))
        titles.addView(label("Меняй свои квесты словами или голосом", 14f, false, t.textSecondary))
        head.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(head)
        logo.post { Anim.pop(logo, 0.4f, 700) }

        // ---------- мои квесты ----------
        col.addView(label("Мои квесты", 15f, true, t.textPrimary).apply { setPadding(p(2), p(14), 0, p(6)) })
        chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false }
        col.addView(HorizontalScrollView(this).apply { addView(chips); isHorizontalScrollBarEnabled = false })

        status = label("", 15f, false, t.textSecondary).apply {
            gravity = Gravity.CENTER
            setPadding(p(16), p(18), p(16), p(18))
            background = AppTheme.shape(t.bgBar, t.border, 1.5f, 20f, d)
            visibility = View.GONE
        }
        col.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = p(12) })

        editor = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        col.addView(editor)

        // ---------- карточка: что поменять (текст или голос) ----------
        val askCard = card()
        askCard.addView(sectionTitle("🪄", "Что поменять?"))
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false; gravity = Gravity.CENTER_VERTICAL }
        cmd = input("Например: сделай сюжет про космос", false).apply {
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_SEND || action == EditorInfo.IME_ACTION_DONE) { submitCommand(); true } else false
            }
        }
        bar.addView(cmd, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(mic(cmd, "Что поменять в квесте?"), LinearLayout.LayoutParams(p(52), p(52)).apply { leftMargin = p(8) })
        askCard.addView(bar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = p(8) })
        askCard.addView(label("Напиши и нажми ➤ на клавиатуре или просто скажи голосом 🎤", 12f, false, t.textSecondary).apply { setPadding(p(2), p(6), 0, p(2)) })

        val quick = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false; setPadding(0, p(8), 0, 0) }
        quick.addView(chip("🎲 Название и описание") { apply("Придумай новое весёлое название и короткое описание для ленты") })
        quick.addView(chip("📖 Новый сюжет") { apply("Придумай новый интересный сюжет для всех уровней, вступления и финала") })
        quick.addView(chip("🦸 Другие герои") { apply("Поменяй героя, врага и предмет на других, подходящих к сюжету") })
        askCard.addView(HorizontalScrollView(this).apply { addView(quick); isHorizontalScrollBarEnabled = false })
        editor.addView(askCard)

        // ---------- карточка: сложность ----------
        val speedCard = card()
        speedCard.addView(sectionTitle("⚡", "Сложность (скорость врагов)"))
        val sp = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false; gravity = Gravity.CENTER_VERTICAL }
        sp.addView(btn("🐢 Медленнее") { changeSpeed(0.8) }, LinearLayout.LayoutParams(0, p(50), 1f))
        speedLabel = label("", 18f, true, t.titleGold).apply { gravity = Gravity.CENTER }
        sp.addView(speedLabel, LinearLayout.LayoutParams(p(72), -2))
        sp.addView(btn("🚀 Быстрее") { changeSpeed(1.25) }, LinearLayout.LayoutParams(0, p(50), 1f))
        speedCard.addView(sp, LinearLayout.LayoutParams(-1, -2).apply { topMargin = p(8) })
        editor.addView(speedCard)

        // ---------- карточка: тексты ----------
        val textCard = card()
        textCard.addView(sectionTitle("📖", "Тексты квеста"))
        textCard.addView(label("Нажми 🎤 рядом с полем и скажи новый текст: он заменит старый", 12f, false, t.textSecondary).apply { setPadding(p(2), p(2), 0, 0) })
        fields = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        textCard.addView(fields)
        editor.addView(textCard)

        // ---------- нижняя панель действий: отмена и сохранить ----------
        actionBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false
            setPadding(p(8), p(8), p(8), p(8))
            background = AppTheme.shape(t.bgHud, t.border, 1.5f, 22f, d)
            visibility = View.GONE
        }
        actionBar.addView(btn("↩️ Отмена") { undo() }, LinearLayout.LayoutParams(0, p(52), 1f).apply { rightMargin = p(8) })
        actionBar.addView(btn("💾 Сохранить", cta = true) { save() }, LinearLayout.LayoutParams(0, p(52), 1.4f))
        root.addView(actionBar, LinearLayout.LayoutParams(-1, -2).apply { setMargins(p(12), p(6), p(12), 0) })

        val dock = FrameLayout(this)
        root.addView(dock, LinearLayout.LayoutParams(-1, -2))
        Dock.attach(this, dock, Dock.STUDIO)
    }

    override fun onResume() { super.onResume(); loadMine() }

    // ---------- голос ----------
    private fun startVoice(target: EditText, prompt: String) {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
        }
        voiceTarget = target
        try { voice.launch(i) } catch (e: Exception) { voiceTarget = null; toast("Голос не поддерживается на этом телефоне") }
    }

    /** Команда (верхнее поле) сразу выполняется, обычное поле просто получает новый текст. */
    private fun onVoice(target: EditText, text: String) {
        if (target === cmd) {
            cmd.setText(text)
            submitCommand()
        } else {
            readFields()
            history.addLast(quest.toString())          // чтобы «Отмена» вернула старый текст
            target.setText(text)
            target.setSelection(target.text.length)
            toast("Записано! Не забудь 💾")
        }
    }

    private fun submitCommand() {
        val phrase = cmd.text.toString().trim()
        if (phrase.isNotEmpty()) apply(phrase)
    }

    // ---------- сервер ----------
    private fun loadMine() {
        Thread {
            try {
                val r = Api.call(this, "GET", "/games?scope=mine&limit=50", null, 15000)
                if (r.code == 401) { runOnUiThread { Api.relogin(this) }; return@Thread }
                if (!r.ok) return@Thread
                val arr = JSONObject(r.body).getJSONArray("games")
                runOnUiThread {
                    chips.removeAllViews(); chipViews.clear()
                    if (arr.length() == 0) setStatus("Здесь появятся твои квесты.\nСоздай и опубликуй первый в Мастерской ✨")
                    else if (gameId < 0) setStatus("Выбери квест 👆")
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val id = o.getInt("id")
                        val c = chip("${o.optString("hero", "🙂")} ${o.getString("title")}") { open(id) }
                        chipViews[id] = c
                        chips.addView(c)
                    }
                    markSelected()
                }
            } catch (e: Exception) { runOnUiThread { setStatus("Нет связи с сервером 📡") } }
        }.start()
    }

    private fun open(id: Int) {
        setStatus("Загружаю...")
        Thread {
            try {
                val r = Api.call(this, "GET", "/games/$id", null, 15000)
                if (!r.ok) { runOnUiThread { setStatus(r.error()) }; return@Thread }
                val q = JSONObject(r.body).getJSONObject("game")
                runOnUiThread {
                    gameId = id; quest = q; history.clear()
                    setStatus("")
                    val first = editor.visibility != View.VISIBLE
                    editor.visibility = View.VISIBLE
                    actionBar.visibility = View.VISIBLE
                    fill(); markSelected()
                    if (first) { editor.alpha = 0f; editor.animate().alpha(1f).setDuration(300).start() }
                    scroll.post { scroll.smoothScrollTo(0, 0) }
                }
            } catch (e: Exception) { runOnUiThread { setStatus("Нет связи с сервером 📡") } }
        }.start()
    }

    /** Правка словами или голосом: сначала забираем ручные правки из полей, потом просим нейросеть. */
    private fun apply(phrase: String) {
        if (gameId < 0) { toast("Сначала выбери квест 👆"); return }
        if (busy) return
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
                val q = fresh
                if (q != null) { history.addLast(snapshot); quest = q; fill(); cmd.setText("") }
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
        if (gameId < 0) return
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

    /** Подпись, поле ввода и рядом 🎤 для голосового ввода. */
    private fun addBox(key: String, title: String, value: String, multi: Boolean) {
        fields.addView(label(title, 13f, true, t.textSecondary).apply { setPadding(p(2), p(14), 0, p(4)) })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false }
        val e = input("", multi).apply { setText(value) }
        row.addView(e, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(mic(e, "Скажи новый текст"), LinearLayout.LayoutParams(p(46), p(46)).apply { leftMargin = p(8); topMargin = p(2) })
        fields.addView(row)
        boxes.add(key to e)
    }

    private fun readFields() {
        for ((k, e) in boxes) {
            val v = e.text.toString().trim()
            if (k.startsWith("levels.")) quest.getJSONArray("levels").getJSONObject(k.substringAfter('.').toInt()).put("story", v)
            else quest.put(k, v)
        }
    }

    // ---------- вид ----------
    private fun p(v: Int) = (v * d).toInt()
    private fun toast(s: String) = Popup.toast(this, s)

    private fun setStatus(s: String) {
        status.text = s
        status.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun markSelected() {
        for ((id, v) in chipViews) styleChip(v, id == gameId)
    }

    private fun styleChip(v: TextView, selected: Boolean) {
        v.background = if (selected) AppTheme.gradientCta(t, d) else AppTheme.shape(t.bgBar, t.border, 1.5f, 18f, d)
        v.setTextColor(if (selected) t.onCta else t.textPrimary)
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(p(14), p(14), p(14), p(14))
        background = AppTheme.shape(t.bgBar, t.border, 1.5f, 22f, d)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = p(12) }
    }

    private fun sectionTitle(emoji: String, text: String) = label("$emoji  $text", 17f, true, t.titleGold)

    private fun label(s: String, size: Float, bold: Boolean, color: Int) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); if (bold) typeface = Fonts.semibold(context)
    }

    private fun input(hint: String, multi: Boolean) = EditText(this).apply {
        this.hint = hint; textSize = 15f; setPadding(p(14), p(12), p(14), p(12))
        if (multi) { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; minLines = 2; gravity = Gravity.TOP }
        else setSingleLine()
        AppTheme.styleLightInput(this, d)
    }

    /** Круглая синяя кнопка с микрофоном. Картинка: ic_mic.png. */
    private fun mic(target: EditText, prompt: String) = ImageView(this).apply {
        setImageResource(R.drawable.ic_mic)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setBackgroundResource(R.drawable.bg_tile_blue)
        setPadding(p(8), p(8), p(8), p(8))
        contentDescription = "Сказать голосом"
        Motion.press(this)
        setOnClickListener { startVoice(target, prompt) }
    }

    private fun btn(text: String, cta: Boolean = false, onClick: () -> Unit) = TextView(this).apply {
        this.text = text; textSize = 16f; typeface = Fonts.semibold(context); gravity = Gravity.CENTER
        setTextColor(if (cta) t.onCta else t.textPrimary)
        background = if (cta) AppTheme.gradientCta(t, d) else AppTheme.shape(t.bgScreen, t.border, 1.5f, 16f, d)
        Motion.press(this)
        setOnClickListener { onClick() }
    }

    private fun chip(text: String, onClick: () -> Unit) = TextView(this).apply {
        this.text = text; textSize = 14f; typeface = Fonts.semibold(context); setTextColor(t.textPrimary)
        setPadding(p(14), p(10), p(14), p(10))
        background = AppTheme.shape(t.bgBar, t.border, 1.5f, 18f, d)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = p(8) }
        Motion.press(this)
        setOnClickListener { onClick() }
    }
}

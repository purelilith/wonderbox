package com.purelilith.wonderbox

import android.animation.Animator
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * Квест как лента: предыстория -> (свайп вверх) игра -> победа -> (свайп) предыстория -> игра ... -> итог.
 * Страницы открываются по мере прохождения, поэтому перескочить уровень нельзя.
 */
class QuestActivity : AppCompatActivity() {

    private enum class T { STORY, GAME, ENDING }
    private class Page(val type: T, val level: Int)

    private val pages = mutableListOf<Page>()
    private val won = HashSet<Int>()
    private val webViews = mutableListOf<WebView>()
    private lateinit var pager: ViewPager2
    private lateinit var adapter: PagesAdapter
    private lateinit var dots: LinearLayout
    private lateinit var loadingBox: View
    private var quest = JSONObject()
    /** Ключ для открытых концовок: у неопубликованного квеста gameId = -1, и концовки разных квестов не должны смешиваться. */
    private val endId: Int get() = if (gameId >= 0) gameId else (quest.optString("title") + quest.optString("intro")).hashCode()
    private var gameId = -1
    private var liked = false
    private var saved = false
    private var likes = 0
    private var saves = 0
    private var finishData: JSONObject? = null

    // Режим автора: квест только что сделан ребёнком. Можно править уровень и отправлять в ленту.
    private var creator = false
    private lateinit var menuBtn: ImageView
    private var busy = false
    private val history = ArrayDeque<String>()      // снимки квеста для «Вернуть как было»
    private val voiceLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        resumeGame()
        if (r.resultCode == Activity.RESULT_OK) {
            r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
                ?.takeIf { it.isNotBlank() }?.let { editLevel(it) }
        }
    }

    // Развилки и статистика прохождения: от них зависят текст главы, сложность уровня и концовка
    private val chosen = HashMap<Int, Choice>()      // номер уровня -> выбранное действие
    private var fails = 0                            // сколько раз проиграл
    private var livesLost = 0                        // сколько жизней потеряно на выигранных уровнях
    private var closeCall = false                    // победа на последней жизни
    private var bonusPicks = 0                       // сколько раз выбрал «сокровища»
    private var badPicks = 0                         // сколько раз выбрал «плохой» путь (решает нейросеть)
    private var curStartLives = 3
    @Volatile private var statLives = -1             // жизней осталось в конце попытки (приходит из движка)
    private val levels: JSONArray get() = quest.getJSONArray("levels")

    private fun str(o: JSONObject, k: String): String = if (o.isNull(k)) "" else o.optString(k, "").takeIf { it != "null" } ?: ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_quest)
        val theme = AppTheme.current(this)
        val d = resources.displayMetrics.density
        val root = findViewById<View>(R.id.questRoot)
        AppTheme.applyWallpaper(this)
        Ui.fitSystemBars(root)
        loadingBox = findViewById(R.id.loadingBox)
        findViewById<TextView>(R.id.loadingText).setTextColor(theme.textPrimary)
        dots = findViewById(R.id.dots)
        findViewById<ImageView>(R.id.closeButton).apply {
            Ui.roundCorners(this, 24f)          // фото обрезается в кружок
            setOnClickListener { finish() }
        }
        findViewById<ImageView>(R.id.backButton).apply {
            Ui.roundCorners(this, 24f)
            // назад = на страницу выше (из игры к истории, из истории к прошлой игре). Вперёд по-прежнему только после победы.
            setOnClickListener { val p = pager.currentItem; if (p > 0) pager.setCurrentItem(p - 1, true) }
        }

        pager = findViewById(R.id.questPager)
        pager.orientation = ViewPager2.ORIENTATION_VERTICAL
        adapter = PagesAdapter()
        pager.adapter = adapter
        pager.setPageTransformer { page, pos ->
            val a = abs(pos).coerceAtMost(1f)
            page.alpha = 1f - 0.5f * a
            page.scaleX = 1f - 0.08f * a
            page.scaleY = 1f - 0.08f * a
        }
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                applyLock(); updateDots(); holderAt(position)?.onSelected()
                findViewById<View>(R.id.backButton).visibility = if (position > 0) View.VISIBLE else View.INVISIBLE
            }
        })
        loadingBox.visibility = View.VISIBLE
        pager.visibility = View.INVISIBLE

        creator = intent.getBooleanExtra("creator", false)
        menuBtn = findViewById(R.id.menuButton)
        Ui.roundCorners(menuBtn, 24f)
        menuBtn.setOnClickListener { if (creator) showMenu() else askRemix() }
        val raw = intent.getStringExtra("game_json")
        gameId = intent.getIntExtra("id", -1)
        if (raw != null) { quest = normalize(JSONObject(raw)); begin() } else fetch()
        intent.getStringExtra("notice")?.let { n -> window.decorView.post { toast(n) } }
    }

    private fun normalize(j: JSONObject): JSONObject {
        if ((j.optJSONArray("levels")?.length() ?: 0) > 0) return j
        return JSONObject().put("title", j.optString("title", "Игра")).put("levels", JSONArray().put(j))
    }

    private fun fetch() {
        Thread {
            var msg = ""
            var unauthorized = false
            try {
                val r = Api.call(this, "GET", "/games/$gameId", null, 15000)
                if (r.ok) {
                    val j = JSONObject(r.body)
                    quest = normalize(j.getJSONObject("game"))
                    liked = j.optBoolean("liked"); saved = j.optBoolean("saved")
                    likes = j.optInt("likes"); saves = j.optInt("saves")
                    try { Api.call(this, "POST", "/games/$gameId/start", null, 8000) } catch (e: Exception) { }
                } else { if (r.code == 401) unauthorized = true; msg = r.error() }
            } catch (e: Exception) { msg = "Нет связи с сервером 📡" }
            runOnUiThread {
                if (unauthorized) { Api.relogin(this); return@runOnUiThread }
                if (msg.isNotEmpty()) { findViewById<TextView>(R.id.loadingText).text = msg; findViewById<View>(R.id.loadingSpinner).visibility = View.GONE }
                else begin()
            }
        }.start()
    }

    private fun begin() {
        loadingBox.visibility = View.GONE
        updateMenuButton()
        pager.visibility = View.VISIBLE
        resetPages()
    }

    private fun resetPages() {
        won.clear(); finishData = null
        chosen.clear(); fails = 0; livesLost = 0; closeCall = false; bonusPicks = 0; badPicks = 0
        pages.clear()
        pages.add(Page(T.STORY, 0)); pages.add(Page(T.GAME, 0))
        adapter.notifyDataSetChanged()
        pager.setCurrentItem(0, false)
        applyLock(); updateDots()
    }

    /** На игре листать нельзя (пальцы заняты игрой). Откроется после победы. */
    private fun applyLock() {
        val p = pages.getOrNull(pager.currentItem)
        // нельзя листать: идёт игра или ещё не выбрана развилка перед главой
        val locked = p != null && ((p.type == T.GAME && p.level !in won) ||
            (p.type == T.STORY && p.level >= 1 && chosen[p.level] == null))
        pager.isUserInputEnabled = !locked
    }

    /** Уровень с учётом выбранного действия (оригинал не меняем). */
    private fun levelSpec(i: Int): JSONObject {
        val base = levels.getJSONObject(i)
        return chosen[i]?.apply(base) ?: base
    }

    private fun updateDots() {
        val theme = AppTheme.current(this)
        val d = resources.displayMetrics.density
        val n = levels.length()
        val cur = pages.getOrNull(pager.currentItem)
        dots.removeAllViews()
        for (i in 0 until n) {
            val done = i in won
            val here = cur != null && cur.level == i && cur.type != T.ENDING
            val size = ((if (here) 14 else 10) * d).toInt()
            dots.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(size, size).apply { setMargins((4 * d).toInt(), 0, (4 * d).toInt(), 0) }
                background = AppTheme.circle(if (done) theme.dotColor else if (here) theme.ctaEnd else Color.TRANSPARENT,
                    if (done) theme.dotColor else theme.border, 2f, d)
            })
        }
    }

    private fun holderAt(pos: Int): PageHolder? =
        ((pager.getChildAt(0) as? RecyclerView)?.findViewHolderForAdapterPosition(pos)) as? PageHolder

    private fun onLevelWon(level: Int) {
        if (!won.add(level)) return
        if (statLives >= 0) {
            livesLost += (curStartLives - statLives).coerceAtLeast(0)
            if (curStartLives > 1 && statLives <= 1) closeCall = true
        }
        val last = level + 1 >= levels.length()
        val exists = pages.any { if (last) it.type == T.ENDING else it.level == level + 1 }
        if (!exists) {
            if (!last) { pages.add(Page(T.STORY, level + 1)); pages.add(Page(T.GAME, level + 1)); adapter.notifyItemRangeInserted(pages.size - 2, 2) }
            else { pages.add(Page(T.ENDING, levels.length())); adapter.notifyItemInserted(pages.size - 1); sendFinish() }
        }
        applyLock(); updateDots()
        (holderAt(pager.currentItem) as? GameVH)?.showWin(last)
    }

    private fun sendFinish() {
        if (gameId < 0) return
        Thread {
            try {
                val r = Api.call(this, "POST", "/games/$gameId/finish", null, 10000)
                if (r.ok) runOnUiThread { finishData = JSONObject(r.body); (holderAt(pages.size - 1) as? EndVH)?.bindRewards() }
            } catch (e: Exception) { }
        }.start()
    }

    private fun react(kind: String, redraw: () -> Unit) {
        if (gameId < 0) return
        if (kind == "like") { liked = !liked; likes += if (liked) 1 else -1 } else { saved = !saved; saves += if (saved) 1 else -1 }
        redraw()
        Thread {
            var ok = false
            try { ok = Api.call(this, "POST", "/games/$gameId/$kind", null, 10000).ok } catch (e: Exception) { }
            if (!ok) runOnUiThread {
                if (kind == "like") { liked = !liked; likes += if (liked) 1 else -1 } else { saved = !saved; saves += if (saved) 1 else -1 }
                redraw(); toast("Не получилось, попробуй ещё раз 🙂")
            }
        }.start()
    }

    // ---------- режим автора: правки уровня и публикация ----------
    private fun toast(s: String) = Popup.toast(this, s)

    // ---------- пауза на время правок ----------
    // Счётчик, а не флажок: меню закрывается, а следом открывается окошко «Что поменять?». Игра стоит, пока открыто хоть одно.
    private var pauseDepth = 0
    private fun pauseGame() {
        pauseDepth++
        webViews.forEach { it.evaluateJavascript("window.pauseGame && pauseGame()", null) }
    }
    private fun resumeGame() {
        pauseDepth = (pauseDepth - 1).coerceAtLeast(0)
        if (pauseDepth == 0) webViews.forEach { it.evaluateJavascript("window.resumeGame && resumeGame()", null) }
    }

    /** Уровень, на котором сейчас ребёнок (для предыстории и игры это один и тот же номер). */
    private fun curLevel(): Int = (pages.getOrNull(pager.currentItem)?.level ?: 0).coerceAtMost(levels.length() - 1)

    /** После правки перерисовываем страницы: игра уровня запустится заново с новыми числами. */
    private fun refresh() {
        won.remove(curLevel())
        adapter.notifyDataSetChanged()
        applyLock(); updateDots()
        pager.post { holderAt(pager.currentItem)?.onSelected() }
    }

    /** ⚙️ у автора, 🔀 у чужого квеста (из ленты, избранного, профиля). Без квеста с сервера кнопки нет. */
    private fun updateMenuButton() {
        menuBtn.setImageResource(if (creator) R.drawable.btn_settings else R.drawable.btn_remix)
        menuBtn.contentDescription = if (creator) "Править квест" else "Переделать по-своему"
        menuBtn.visibility = if (creator || gameId >= 0) View.VISIBLE else View.INVISIBLE
    }

    /** Ремикс: делаем свою копию. Оригинал не меняется, лайки и прохождения копии отдельные, в ленту она уйдёт как квест автора-ремиксера. */
    private fun askRemix() {
        if (quest.optJSONArray("levels") == null) return
        Popup.show(this, "🔀 Переделать по-своему?",
            "Это будет твоя копия: меняй героев, сюжет и сложность, а потом отправь в ленту как свой квест. Оригинал не изменится.",
            listOf("Переделать" to {
                creator = true
                gameId = -1
                liked = false; saved = false; history.clear()
                updateMenuButton()
                adapter.notifyDataSetChanged()
                toast("Теперь это твоя копия 🔀 Нажми ⚙️, чтобы менять")
            }, "Не надо" to {}))
    }

    private fun showMenu() {
        val items = arrayOf("🐢 Сделать легче", "🚀 Сделать сложнее", "💬 Изменить словами", "🎤 Изменить голосом", "↩️ Вернуть как было", "📤 Отправить в ленту")
        val actions: List<Pair<String, () -> Unit>> = items.mapIndexed { i, label ->
            label to { when (i) { 0 -> tweak(false); 1 -> tweak(true); 2 -> askText(); 3 -> askVoice(); 4 -> undo(); else -> publish() } }
        }
        pauseGame()
        Popup.show(this, "⚙️ Что сделать с уровнем ${curLevel() + 1}?", buttons = actions + ("Закрыть" to {}),
            onDismiss = { resumeGame() })
    }

    /** Легче/сложнее: меняет числа сразу, без сервера и нейросети. */
    private fun tweak(harder: Boolean) {
        val snapshot = quest.toString()
        val l = levels.getJSONObject(curLevel())
        val enemy = l.optJSONObject("enemy") ?: JSONObject().also { l.put("enemy", it) }
        val d = if (harder) 1 else -1
        val k = if (harder) 1.25 else 0.8
        enemy.put("speed", Math.round((enemy.optDouble("speed", 1.0) * k).coerceIn(0.3, 3.0) * 100) / 100.0)
        enemy.put("count", (enemy.optInt("count", 3) + d).coerceIn(1, 8))
        l.put("lives", (l.optInt("lives", 3) - d).coerceIn(1, 9))
        l.put("goal", (l.optInt("goal", 10) + 2 * d).coerceIn(3, 50))
        if (quest.toString() == snapshot) { toast(if (harder) "Сложнее уже некуда 😅" else "Легче уже некуда 🙂"); return }
        history.addLast(snapshot)
        toast(if (harder) "Стало сложнее 🚀" else "Стало легче 🐢")
        refresh()
    }

    private fun undo() {
        if (history.isEmpty()) { toast("Нечего возвращать 🙂"); return }
        quest = JSONObject(history.removeLast())
        toast("Вернула как было ↩️")
        refresh()
    }

    private fun askText() {
        val input = EditText(this).apply { hint = "Например: другой враг"; setSingleLine() }
        pauseGame()
        Popup.show(this, "💬 Что поменять в этом уровне?", input = input, buttons = listOf(
            "Поменять" to { input.text.toString().trim().takeIf { it.isNotEmpty() }?.let { editLevel(it) }; Unit },
            "Отмена" to {}), onDismiss = { resumeGame() })
    }

    private fun askVoice() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Что поменять в игре?")
        }
        pauseGame()
        try { voiceLauncher.launch(i) } catch (e: Exception) { resumeGame(); toast("Голос не поддерживается на этом телефоне") }
    }

    /** Правка уровня через нейросеть (/edit). Сбои сети не роняют экран. */
    private fun editLevel(phrase: String) {
        if (busy) return
        busy = true
        toast("🔧 Меняю...")
        val snapshot = quest.toString()
        val at = curLevel()
        Thread {
            var fresh: JSONObject? = null
            var msg: String? = null
            var changed = true
            try {
                val r = Api.call(this, "POST", "/edit", JSONObject().put("game", levels.getJSONObject(at)).put("phrase", phrase), 40000)
                if (r.ok) {
                    val j = JSONObject(r.body)
                    fresh = j.getJSONObject("game"); changed = j.optBoolean("changed", true)
                    msg = j.optString("message").ifBlank { null }
                } else msg = r.error()
            } catch (e: Exception) { msg = "Нет связи с сервером 📡" }
            runOnUiThread {
                busy = false
                val nl = fresh
                if (nl != null && changed) {
                    history.addLast(snapshot)
                    val oldHero = levels.getJSONObject(at).optJSONObject("hero")?.optString("emoji")
                    levels.put(at, nl)
                    val newHero = nl.optJSONObject("hero")?.optString("emoji")
                    if (newHero != null && newHero != oldHero) {       // герой один на весь квест
                        for (i in 0 until levels.length()) if (i != at) levels.getJSONObject(i).optJSONObject("hero")?.put("emoji", newHero)
                    }
                    refresh()
                }
                toast(msg ?: "Готово! ✨")
            }
        }.start()
    }

    private fun publish() {
        if (busy) return
        busy = true
        toast("🔎 Проверяю рисунки...")
        Thread {
            val msg = try {
                val r = Api.call(this, "POST", "/games", JSONObject().put("quest", quest), 90000)
                if (r.ok) "Отправлено в ленту! 🎉" else r.error()
            } catch (e: Exception) { "Нет связи с сервером 📡" }
            runOnUiThread { busy = false; toast(msg) }
        }.start()
    }

    override fun finish() {
        setResult(RESULT_OK, Intent().putExtra("id", gameId).putExtra("liked", liked).putExtra("saved", saved)
            .putExtra("likes", likes).putExtra("saves", saves))
        super.finish()
    }

    override fun onDestroy() {
        webViews.forEach { (it.parent as? ViewGroup)?.removeView(it); it.destroy() }
        super.onDestroy()
    }

    // ---------- страницы ----------
    private interface PageHolder { fun onSelected() }

    inner class PagesAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = pages.size
        override fun getItemViewType(position: Int) = pages[position].type.ordinal
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inf = LayoutInflater.from(parent.context)
            return when (viewType) {
                T.STORY.ordinal -> StoryVH(inf.inflate(R.layout.page_story, parent, false))
                T.GAME.ordinal -> GameVH(inf.inflate(R.layout.page_game, parent, false))
                else -> EndVH(inf.inflate(R.layout.page_ending, parent, false))
            }
        }
        override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {
            val p = pages[position]
            when (h) { is StoryVH -> h.bind(p); is GameVH -> h.bind(p); is EndVH -> h.bind() }
        }
        override fun onViewAttachedToWindow(h: RecyclerView.ViewHolder) {
            if (h is GameVH) h.web.onResume()
            if (h is PageHolder && h.bindingAdapterPosition == pager.currentItem) h.onSelected()
        }
        override fun onViewDetachedFromWindow(h: RecyclerView.ViewHolder) { if (h is GameVH) h.web.onPause() }
    }

    private inner class StoryVH(v: View) : RecyclerView.ViewHolder(v), PageHolder {
        private val chapter: TextView = v.findViewById(R.id.chapterChip)
        private val hero: TextView = v.findViewById(R.id.heroEmoji)
        private val title: TextView = v.findViewById(R.id.storyTitle)
        private val text: TextView = v.findViewById(R.id.storyText)
        private val glow: View = v.findViewById(R.id.glow)
        private val arrow: View = v.findViewById(R.id.swipeArrow)
        private val label: TextView = v.findViewById(R.id.swipeLabel)
        private val choiceBox: View = v.findViewById(R.id.choiceBox)
        private val choiceHeader: TextView = v.findViewById(R.id.choiceHeader)
        private val choiceA: TextView = v.findViewById(R.id.choiceA)
        private val choiceB: TextView = v.findViewById(R.id.choiceB)
        private val choiceChip: TextView = v.findViewById(R.id.choiceChip)
        private var baseText = ""
        private var full = ""
        private var typed = false
        private var typing: Animator? = null
        private var anims = mutableListOf<Animator>()

        fun bind(p: Page) {
            val theme = AppTheme.current(this@QuestActivity)
            val d = resources.displayMetrics.density
            val lvl = levels.getJSONObject(p.level)
            val n = levels.length()
            typing?.cancel(); typed = false
            chapter.text = if (p.level == 0) "🗺 Начало" else "📖 Глава ${p.level + 1} из $n"
            chapter.background = AppTheme.shape(theme.bgBar, theme.border, 1.5f, 20f, d)
            chapter.setTextColor(theme.textSecondary)
            hero.text = lvl.optJSONObject("hero")?.optString("emoji").takeUnless { it.isNullOrBlank() } ?: "🙂"
            title.text = if (p.level == 0) str(quest, "title").ifBlank { "Квест" } else str(lvl, "title").ifBlank { "Дальше" }
            title.setTextColor(theme.titleGold)
            val story = str(lvl, "story")
            baseText = if (p.level == 0) listOf(str(quest, "intro"), story).filter { it.isNotBlank() }.joinToString("\n\n") else story.ifBlank { "Что же будет дальше?" }
            full = chosen[p.level]?.let { it.tone + "\n\n" + baseText } ?: baseText
            showChoice(p.level)
            text.setTextColor(theme.textPrimary)
            text.background = AppTheme.shape(theme.bgBar, theme.border, 1.5f, 22f, d)
            text.setPadding(Ui.dp(this@QuestActivity, 16f), Ui.dp(this@QuestActivity, 14f), Ui.dp(this@QuestActivity, 16f), Ui.dp(this@QuestActivity, 14f))
            text.text = full
            label.setTextColor(theme.textSecondary)
            val tint = Ui.parseColor(lvl.optString("background"), theme.border)
            glow.background = AppTheme.circle((tint and 0x00FFFFFF) or 0x33000000, Color.TRANSPARENT, 0.1f, d)
        }

        /** Перед главой (кроме первой) просим выбрать действие; после выбора показываем, что изменилось. */
        private fun showChoice(level: Int) {
            val theme = AppTheme.current(this@QuestActivity)
            val d = resources.displayMetrics.density
            val picked = chosen[level]
            val ask = level >= 1 && picked == null
            choiceBox.visibility = if (ask) View.VISIBLE else View.GONE
            arrow.visibility = if (ask) View.INVISIBLE else View.VISIBLE
            label.visibility = if (ask) View.INVISIBLE else View.VISIBLE
            choiceChip.visibility = if (picked != null) View.VISIBLE else View.GONE
            if (picked != null) {
                choiceChip.text = "${picked.emoji} ${picked.label}: ${picked.effect}"
                choiceChip.setTextColor(theme.textPrimary)
                choiceChip.background = AppTheme.shape(theme.bgBar, theme.border, 1.5f, 16f, d)
            }
            if (ask) {
                choiceHeader.setTextColor(theme.titleGold)
                val fork = Choices.forkFor(quest, level)        // развилку придумала нейросеть
                choiceHeader.text = fork.question
                for ((tv, c) in listOf(choiceA to fork.a, choiceB to fork.b)) {
                    tv.text = "${c.emoji} ${c.label}\n${c.effect}"
                    tv.setTextColor(theme.textPrimary)
                    tv.background = AppTheme.shape(theme.bgBar, theme.border, 1.5f, 18f, d)
                    tv.setOnClickListener { pick(level, c) }
                }
            }
        }

        private fun pick(level: Int, c: Choice) {
            chosen[level] = c
            if (c.bonus) bonusPicks++
            if (c.bad) badPicks++
            full = c.tone + "\n\n" + baseText
            typing?.cancel(); typed = true
            text.text = full
            showChoice(level)
            Anim.pop(choiceChip, 0.6f, 400)
            applyLock()            // свайп вверх теперь открыт
        }

        override fun onSelected() {
            if (anims.isEmpty()) { anims.add(Anim.bob(hero)); anims.add(Anim.bounce(arrow)) }
            if (typed) return
            typed = true
            Anim.pop(hero, 0.4f, 600)
            typing = Anim.typewriter(text, full)
        }
    }

    private inner class GameVH(v: View) : RecyclerView.ViewHolder(v), PageHolder {
        val web: WebView = v.findViewById(R.id.gameWeb)
        private val overlay: View = v.findViewById(R.id.winOverlay)
        private val winTitle: TextView = v.findViewById(R.id.winTitle)
        private val winArrow: View = v.findViewById(R.id.winArrow)
        private val winHint: TextView = v.findViewById(R.id.winHint)
        private var level = 0
        private var loaded = false
        private var started = false
        private var bounce: Animator? = null

        inner class Bridge {
            @JavascriptInterface
            fun onEnd(w: Boolean) { runOnUiThread { if (w) onLevelWon(level) else fails++ } }

            @JavascriptInterface
            fun onStats(lives: Int, score: Int) { statLives = lives }
        }

        init {
            web.settings.javaScriptEnabled = true
            Ui.lockDown(web)
            web.setBackgroundColor(Color.BLACK)
            web.addJavascriptInterface(Bridge(), "Android")
            web.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) { loaded = true; if (bindingAdapterPosition == pager.currentItem) startIfNeeded() }
            }
            web.loadUrl("file:///android_asset/index.html")
            webViews.add(web)
        }

        fun bind(p: Page) {
            level = p.level
            started = false
            overlay.visibility = View.GONE
            bounce?.cancel()
        }

        private fun startIfNeeded() {
            if (started || !loaded || level in won) return
            started = true
            val lv = levelSpec(level)
            curStartLives = lv.optInt("lives", 3)
            statLives = -1
            // рисунки лежат один раз на весь квест: подкладываем их в уровень перед запуском
            val spec = JSONObject(lv.toString()).apply { put("caption", level == 0); quest.optJSONObject("art")?.let { put("art", it) } }.toString()
            web.evaluateJavascript("startGame(JSON.parse(${JSONObject.quote(spec)}))", null)
        }

        fun showWin(last: Boolean) {
            winTitle.text = if (last) "🎉 Последний уровень пройден!" else "🎉 Уровень пройден!"
            winHint.text = if (last) "Свайпни вверх: тебя ждёт награда" else "Свайпни вверх: что будет дальше?"
            overlay.alpha = 0f
            overlay.visibility = View.VISIBLE
            overlay.animate().alpha(1f).setDuration(350).start()
            Anim.pop(winTitle, 0.6f, 500)
            bounce?.cancel()
            bounce = Anim.bounce(winArrow)
        }

        override fun onSelected() {
            if (level in won) { showWin(level + 1 >= levels.length()); winTitle.text = "✅ Уровень уже пройден" } else startIfNeeded()
        }
    }

    private inner class EndVH(v: View) : RecyclerView.ViewHolder(v), PageHolder {
        private val trophy: TextView = v.findViewById(R.id.trophy)
        private val endTitle: TextView = v.findViewById(R.id.endTitle)
        private val endText: TextView = v.findViewById(R.id.endText)
        private val rewardBox: View = v.findViewById(R.id.rewardBox)
        private val xpText: TextView = v.findViewById(R.id.xpText)
        private val levelText: TextView = v.findViewById(R.id.levelText)
        private val barFill: View = v.findViewById(R.id.barFill)
        private val barRest: View = v.findViewById(R.id.barRest)
        private val ach: LinearLayout = v.findViewById(R.id.achievementsBox)
        private val likeBtn: TextView = v.findViewById(R.id.likeButton)
        private val saveBtn: TextView = v.findViewById(R.id.saveButton)
        private val confetti: ConfettiView = v.findViewById(R.id.confetti)
        private var played = false

        fun bind() {
            val theme = AppTheme.current(this@QuestActivity)
            val d = resources.displayMetrics.density
            played = false
            // Концовка зависит от того, как шёл квест
            val e = Endings.pick(fails, livesLost, closeCall, bonusPicks, badPicks)
            Endings.unlock(this@QuestActivity, endId, e.key)
            trophy.text = e.emoji
            endTitle.text = e.title
            endTitle.setTextColor(theme.titleGold)
            endText.setTextColor(theme.textPrimary)
            endText.background = AppTheme.shape(theme.bgBar, theme.border, 1.5f, 22f, d)
            endText.setPadding(Ui.dp(this@QuestActivity, 16f), Ui.dp(this@QuestActivity, 14f), Ui.dp(this@QuestActivity, 16f), Ui.dp(this@QuestActivity, 14f))
            val tail = if (e.key == "bad") str(quest, "bad_ending").ifBlank { "Попробуй выбрать иначе, и всё получится!" }
                       else str(quest, "ending").ifBlank { "Ты прошёл весь путь до конца!" }
            endText.text = e.line + "\n\n" + tail
            itemView.findViewById<TextView>(R.id.endingsRow).apply {
                setTextColor(theme.textSecondary)
                text = Endings.summary(this@QuestActivity, endId)
            }
            rewardBox.background = AppTheme.shape(theme.bgBar, theme.border, 1.5f, 20f, d)
            xpText.setTextColor(theme.textPrimary); levelText.setTextColor(theme.textSecondary)
            barFill.background = AppTheme.shape(theme.ctaEnd, null, 0f, 7f, d)
            barRest.background = AppTheme.shape(theme.bgScreen, theme.border, 1f, 7f, d)
            val againBtn = itemView.findViewById<TextView>(R.id.againButton)
            val closeBtn = itemView.findViewById<TextView>(R.id.closeEndButton)
            for (b in listOf(likeBtn, saveBtn, againBtn)) { b.background = AppTheme.shape(theme.bgBar, theme.border, 1.5f, 18f, d); b.setTextColor(theme.textPrimary) }
            closeBtn.background = AppTheme.gradientCta(theme, d); closeBtn.setTextColor(theme.onCta)
            fun redraw() {
                likeBtn.text = Icons.label(this@QuestActivity, if (liked) Icons.LIKE_ON else Icons.LIKE, "$likes", 26f)
                saveBtn.text = Icons.label(this@QuestActivity, if (saved) Icons.SAVE_ON else Icons.SAVE, "$saves", 26f)
            }
            redraw()
            likeBtn.setOnClickListener { react("like") { redraw(); Anim.pop(likeBtn, 0.7f, 300) } }
            saveBtn.setOnClickListener { react("save") { redraw(); Anim.pop(saveBtn, 0.7f, 300) } }
            if (creator) {
                likeBtn.text = "📤 В ленту"; likeBtn.setOnClickListener { publish() }
                saveBtn.text = "⚙️ Править"; saveBtn.setOnClickListener { showMenu() }
            }
            againBtn.setOnClickListener { resetPages() }
            closeBtn.setOnClickListener { finish() }
            bindRewards()
        }

        fun bindRewards() {
            val j = finishData ?: return
            val p = j.optJSONObject("profile") ?: return
            rewardBox.visibility = View.VISIBLE
            xpText.text = if (j.optBoolean("first_time")) "✨ +${j.optInt("xp_gained")} опыта" else "Награду за этот квест ты уже получил(а)"
            val step = p.optInt("xp_step", 100); val inLevel = p.optInt("xp_in_level")
            levelText.text = (if (j.optBoolean("level_up")) "🎊 Новый уровень! " else "") + "Уровень ${p.optInt("level", 1)}  ·  $inLevel / $step"
            (barFill.layoutParams as LinearLayout.LayoutParams).weight = inLevel.toFloat().coerceAtLeast(0.01f)
            (barRest.layoutParams as LinearLayout.LayoutParams).weight = (step - inLevel).toFloat().coerceAtLeast(0.01f)
            barFill.requestLayout(); barRest.requestLayout()
            ach.removeAllViews()
            val theme = AppTheme.current(this@QuestActivity); val d = resources.displayMetrics.density
            val list = j.optJSONArray("new_achievements") ?: JSONArray()
            for (i in 0 until list.length()) {
                val a = list.getJSONObject(i)
                ach.addView(TextView(this@QuestActivity).apply {
                    text = "🏅 Награда: ${a.optString("icon")} ${a.optString("title")}"
                    textSize = 16f; typeface = Fonts.semibold(context); setTextColor(theme.onCta)
                    background = AppTheme.gradientCta(theme, d); setPadding((14 * d).toInt(), (8 * d).toInt(), (14 * d).toInt(), (8 * d).toInt())
                    layoutParams = LinearLayout.LayoutParams(-2, -2).apply { topMargin = (8 * d).toInt() }
                    alpha = 0f; animate().alpha(1f).setStartDelay(600L + i * 350L).setDuration(300).start(); postDelayed({ Anim.pop(this) }, 600L + i * 350L)
                })
            }
            Anim.pop(rewardBox, 0.9f, 500)
        }

        override fun onSelected() {
            if (played) return
            played = true
            Anim.pop(trophy, 0.2f, 900)
            Anim.typewriter(endText, endText.text.toString())
            confetti.post { confetti.start() }
            bindRewards()
        }
    }
}

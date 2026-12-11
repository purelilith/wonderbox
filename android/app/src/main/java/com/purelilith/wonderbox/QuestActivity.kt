package com.purelilith.wonderbox

import android.animation.Animator
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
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
    private var gameId = -1
    private var liked = false
    private var saved = false
    private var likes = 0
    private var saves = 0
    private var finishData: JSONObject? = null
    private val levels: JSONArray get() = quest.getJSONArray("levels")

    private fun str(o: JSONObject, k: String): String = if (o.isNull(k)) "" else o.optString(k, "").takeIf { it != "null" } ?: ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_quest)
        val theme = AppTheme.current(this)
        val d = resources.displayMetrics.density
        val root = findViewById<View>(R.id.questRoot)
        root.setBackgroundColor(theme.bgScreen)
        Ui.fitSystemBars(root)
        loadingBox = findViewById(R.id.loadingBox)
        findViewById<TextView>(R.id.loadingText).setTextColor(theme.textPrimary)
        dots = findViewById(R.id.dots)
        findViewById<TextView>(R.id.closeButton).apply {
            setTextColor(theme.textPrimary)
            background = AppTheme.circle(theme.bgBar, theme.border, 1.5f, d)
            setOnClickListener { finish() }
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
            override fun onPageSelected(position: Int) { applyLock(); updateDots(); holderAt(position)?.onSelected() }
        })
        loadingBox.visibility = View.VISIBLE
        pager.visibility = View.INVISIBLE

        val raw = intent.getStringExtra("game_json")
        gameId = intent.getIntExtra("id", -1)
        if (raw != null) { quest = normalize(JSONObject(raw)); begin() } else fetch()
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
        pager.visibility = View.VISIBLE
        resetPages()
    }

    private fun resetPages() {
        won.clear(); finishData = null
        pages.clear()
        pages.add(Page(T.STORY, 0)); pages.add(Page(T.GAME, 0))
        adapter.notifyDataSetChanged()
        pager.setCurrentItem(0, false)
        applyLock(); updateDots()
    }

    /** На игре листать нельзя (пальцы заняты игрой). Откроется после победы. */
    private fun applyLock() {
        val p = pages.getOrNull(pager.currentItem)
        pager.isUserInputEnabled = !(p != null && p.type == T.GAME && p.level !in won)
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
        val last = level + 1 >= levels.length()
        if (!last) { pages.add(Page(T.STORY, level + 1)); pages.add(Page(T.GAME, level + 1)); adapter.notifyItemRangeInserted(pages.size - 2, 2) }
        else { pages.add(Page(T.ENDING, levels.length())); adapter.notifyItemInserted(pages.size - 1); sendFinish() }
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
                redraw(); Toast.makeText(this, "Не получилось, попробуй ещё раз 🙂", Toast.LENGTH_SHORT).show()
            }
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
            full = if (p.level == 0) listOf(str(quest, "intro"), story).filter { it.isNotBlank() }.joinToString("\n\n") else story.ifBlank { "Что же будет дальше?" }
            text.setTextColor(theme.textPrimary)
            text.text = full
            label.setTextColor(theme.textSecondary)
            val tint = Ui.parseColor(lvl.optString("background"), theme.border)
            glow.background = AppTheme.circle((tint and 0x00FFFFFF) or 0x33000000, Color.TRANSPARENT, 0.1f, d)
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
        private val chip: TextView = v.findViewById(R.id.levelChip)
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
            fun onEnd(w: Boolean) { runOnUiThread { if (w) onLevelWon(level) } }
        }

        init {
            web.settings.javaScriptEnabled = true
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
            val d = resources.displayMetrics.density
            chip.background = AppTheme.shape(Color.parseColor("#99000000"), null, 0f, 14f, d)
            chip.text = "Уровень ${p.level + 1} из ${levels.length()}"
        }

        private fun startIfNeeded() {
            if (started || !loaded || level in won) return
            started = true
            val spec = levels.getJSONObject(level).toString()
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
            trophy.text = str(quest, "trophy").ifBlank { "🏆" }
            endTitle.setTextColor(theme.titleGold)
            endText.setTextColor(theme.textPrimary)
            endText.text = str(quest, "ending").ifBlank { "Ты прошёл весь путь до конца!" }
            rewardBox.background = AppTheme.shape(theme.bgBar, theme.border, 1.5f, 20f, d)
            xpText.setTextColor(theme.textPrimary); levelText.setTextColor(theme.textSecondary)
            barFill.background = AppTheme.shape(theme.ctaEnd, null, 0f, 7f, d)
            barRest.background = AppTheme.shape(theme.bgScreen, theme.border, 1f, 7f, d)
            val againBtn = itemView.findViewById<TextView>(R.id.againButton)
            val closeBtn = itemView.findViewById<TextView>(R.id.closeEndButton)
            for (b in listOf(likeBtn, saveBtn, againBtn)) { b.background = AppTheme.shape(theme.bgBar, theme.border, 1.5f, 18f, d); b.setTextColor(theme.textPrimary) }
            closeBtn.background = AppTheme.gradientCta(theme, d); closeBtn.setTextColor(theme.onCta)
            fun redraw() { likeBtn.text = if (liked) "❤️ $likes" else "🤍 $likes"; saveBtn.text = if (saved) "🔖 $saves" else "📑 $saves" }
            redraw()
            likeBtn.setOnClickListener { react("like") { redraw(); Anim.pop(likeBtn, 0.7f, 300) } }
            saveBtn.setOnClickListener { react("save") { redraw(); Anim.pop(saveBtn, 0.7f, 300) } }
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
                    textSize = 16f; typeface = android.graphics.Typeface.DEFAULT_BOLD; setTextColor(theme.onCta)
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

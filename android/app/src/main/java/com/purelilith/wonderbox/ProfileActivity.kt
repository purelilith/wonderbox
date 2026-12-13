package com.purelilith.wonderbox

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.json.JSONObject

/** Профиль: уровень и опыт, моя коллекция квестов, избранное, достижения. */
class ProfileActivity : AppCompatActivity() {

    private sealed class Row {
        class Game(val id: Int, val title: String, val hero: String, val levels: Int, val likes: Int, val saves: Int, val plays: Int, val author: String) : Row()
        class Ach(val icon: String, val title: String, val desc: String, val progress: Int, val goal: Int, val done: Boolean) : Row()
    }

    private val rows = mutableListOf<Row>()
    private lateinit var adapter: RowsAdapter
    private lateinit var emptyText: TextView
    private val tabs = listOf("🎮 Мои", "🔖 Избранное", "🏅 Награды")
    private var tab = 0
    private var achievements = listOf<Row.Ach>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_profile)
        val root = findViewById<View>(R.id.profileRoot)
        Ui.fitSystemBars(root)
        Dock.attach(this, findViewById(R.id.dockHost), Dock.PROFILE)
        emptyText = findViewById(R.id.emptyText)

        val list = findViewById<RecyclerView>(R.id.profileList)
        adapter = RowsAdapter()
        list.adapter = adapter
        val lm = GridLayoutManager(this, 2)
        lm.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int) = if (rows[position] is Row.Ach) 2 else 1
        }
        list.layoutManager = lm
        applyTheme()
        buildTabs()
    }

    override fun onResume() {
        super.onResume()
        loadProfile()      // после игры опыт и награды изменились
        loadTab()
    }

    private fun applyTheme() {
        val t = AppTheme.current(this); val d = resources.displayMetrics.density
        AppTheme.applyWallpaper(this)
        findViewById<View>(R.id.headerCard).background = AppTheme.shape(t.bgHud, t.border, 1.5f, 22f, d)
        findViewById<TextView>(R.id.profileAvatar).apply { text = Session.avatar(this@ProfileActivity); background = AppTheme.shape(t.lightFill, t.lightStroke, 2f, 18f, d) }
        findViewById<TextView>(R.id.profileNick).apply { text = Session.nickname(this@ProfileActivity); setTextColor(t.textPrimary) }
        findViewById<TextView>(R.id.levelBadge).apply { background = AppTheme.gradientCta(t, d); setTextColor(t.onCta) }
        findViewById<TextView>(R.id.xpLabel).setTextColor(t.textSecondary)
        findViewById<View>(R.id.xpFill).background = AppTheme.shape(t.ctaEnd, null, 0f, 7f, d)
        findViewById<View>(R.id.xpRest).background = AppTheme.shape(t.bgScreen, t.border, 1f, 7f, d)
        for (id in listOf(R.id.statPublished, R.id.statCompleted, R.id.statLikes)) findViewById<TextView>(id).setTextColor(t.textPrimary)
        emptyText.setTextColor(t.textSecondary)
    }

    private fun buildTabs() {
        val t = AppTheme.current(this); val d = resources.displayMetrics.density
        val box = findViewById<LinearLayout>(R.id.tabsRow)
        box.removeAllViews()
        tabs.forEachIndexed { i, label ->
            val on = i == tab
            box.addView(TextView(this).apply {
                text = when (i) {
                    0 -> android.text.SpannableStringBuilder(Icons.joystick(context, 20f)).append(" Мои")
                    1 -> Icons.label(context, Icons.SAVE_ON, "Избранное", 20f)
                    else -> label
                }; textSize = 15f; typeface = Fonts.semibold(context); gravity = android.view.Gravity.CENTER
                setTextColor(if (on) t.onCta else t.textSecondary)
                background = if (on) AppTheme.gradientCta(t, d) else AppTheme.shape(t.bgBar, t.border, 1.5f, 18f, d)
                layoutParams = LinearLayout.LayoutParams(0, (44 * d).toInt(), 1f).apply { setMargins((3 * d).toInt(), 0, (3 * d).toInt(), 0) }
                setOnClickListener { tab = i; buildTabs(); loadTab() }
            })
        }
    }

    private fun loadProfile() {
        Thread {
            try {
                val r = Api.call(this, "GET", "/me", null, 10000)
                if (r.code == 401) { runOnUiThread { Api.relogin(this) }; return@Thread }
                if (!r.ok) return@Thread
                val j = JSONObject(r.body)
                val ach = j.getJSONArray("achievements")
                val list = (0 until ach.length()).map {
                    val a = ach.getJSONObject(it)
                    Row.Ach(a.getString("icon"), a.getString("title"), a.getString("desc"), a.getInt("progress"), a.getInt("goal"), a.getBoolean("done"))
                }
                runOnUiThread {
                    achievements = list
                    val c = j.getJSONObject("counts")
                    val xp = j.getInt("xp_in_level"); val step = j.getInt("xp_step")
                    findViewById<TextView>(R.id.levelBadge).text = "Ур. ${j.getInt("level")}"
                    findViewById<TextView>(R.id.xpLabel).text = "$xp / $step опыта до следующего уровня"
                    (findViewById<View>(R.id.xpFill).layoutParams as LinearLayout.LayoutParams).weight = xp.toFloat().coerceAtLeast(0.01f)
                    (findViewById<View>(R.id.xpRest).layoutParams as LinearLayout.LayoutParams).weight = (step - xp).toFloat().coerceAtLeast(0.01f)
                    findViewById<View>(R.id.xpFill).requestLayout()
                    findViewById<TextView>(R.id.statPublished).text = android.text.SpannableStringBuilder(Icons.joystick(this)).append(" ${c.getInt("published")}\nсоздано")
                    findViewById<TextView>(R.id.statCompleted).text = android.text.SpannableStringBuilder(Icons.trophy(this)).append(" ${c.getInt("completed")}\nпройдено")
                    findViewById<TextView>(R.id.statLikes).text = Icons.label(this, Icons.LIKE_ON, "${c.getInt("likes_received")}\nлайков", 22f)
                    if (tab == 2) showRows(achievements)
                }
            } catch (e: Exception) { }
        }.start()
    }

    private fun loadTab() {
        if (tab == 2) { showRows(achievements); return }
        val scope = if (tab == 0) "mine" else "saved"
        Thread {
            try {
                val r = Api.call(this, "GET", "/games?scope=$scope&limit=50", null, 15000)
                if (!r.ok) return@Thread
                val arr = JSONObject(r.body).getJSONArray("games")
                val list = (0 until arr.length()).map {
                    val o = arr.getJSONObject(it)
                    Row.Game(o.getInt("id"), o.getString("title"), o.optString("hero", "🙂"), o.optInt("levels", 1), o.optInt("likes"), o.optInt("saves"), o.optInt("plays"), o.optString("author"))
                }
                runOnUiThread { if (tab != 2) showRows(list) }
            } catch (e: Exception) { runOnUiThread { emptyText.text = "Нет связи с сервером 📡"; emptyText.visibility = View.VISIBLE } }
        }.start()
    }

    private fun showRows(list: List<Row>) {
        rows.clear(); rows.addAll(list); adapter.notifyDataSetChanged()
        emptyText.text = when { list.isNotEmpty() -> ""; tab == 0 -> "Здесь будут твои квесты.\nПридумай и опубликуй первый! ✨"; else -> "Нажми 🔖 у квеста в ленте,\nи он появится здесь" }
        emptyText.visibility = if (emptyText.text.isEmpty()) View.GONE else View.VISIBLE
    }

    private inner class RowsAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = rows.size
        override fun getItemViewType(position: Int) = if (rows[position] is Row.Ach) 1 else 0
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inf = LayoutInflater.from(parent.context)
            val v = inf.inflate(if (viewType == 1) R.layout.item_achievement else R.layout.item_profile_game, parent, false)
            return object : RecyclerView.ViewHolder(v) {}
        }
        override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {
            val t = AppTheme.current(this@ProfileActivity); val d = resources.displayMetrics.density; val v = h.itemView
            when (val r = rows[position]) {
                is Row.Game -> {
                    AppTheme.styleCard(v, t, d)
                    v.findViewById<TextView>(R.id.cellHero).text = r.hero
                    v.findViewById<TextView>(R.id.cellTitle).apply { text = r.title; setTextColor(t.textPrimary) }
                    v.findViewById<TextView>(R.id.cellMeta).apply {
                        text = Icons.row(this@ProfileActivity, 16f, Icons.LIKE_ON to Ui.count(r.likes), Icons.SAVE_ON to Ui.count(r.saves), Icons.VIEWS to Ui.count(r.plays))
                        gravity = android.view.Gravity.CENTER
                        setTextColor(t.textSecondary)
                    }
                    v.setOnClickListener { startActivity(Intent(this@ProfileActivity, QuestActivity::class.java).putExtra("id", r.id)) }
                }
                is Row.Ach -> {
                    v.background = AppTheme.shape(if (r.done) t.bgHud else t.bgBar, if (r.done) t.ctaEnd else t.border, 1.5f, 18f, d)
                    v.alpha = if (r.done) 1f else 0.6f
                    v.findViewById<TextView>(R.id.achIcon).text = when {
                        !r.done -> "🔒"
                        r.icon == "🏆" -> Icons.trophy(this@ProfileActivity, 40f)
                        r.icon == "🎮" -> Icons.joystick(this@ProfileActivity, 40f)
                        else -> r.icon
                    }
                    v.findViewById<TextView>(R.id.achTitle).apply { text = r.title; setTextColor(t.textPrimary) }
                    v.findViewById<TextView>(R.id.achDesc).apply { text = if (r.done) r.desc else "${r.desc}  (${r.progress}/${r.goal})"; setTextColor(t.textSecondary) }
                }
            }
        }
    }
}

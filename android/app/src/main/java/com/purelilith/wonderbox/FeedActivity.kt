package com.purelilith.wonderbox

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import org.json.JSONObject
import kotlin.math.abs

/**
 * Лента как в TikTok: одна игра на весь экран, листаешь вверх. В карточке сам играет «кусочек геймплея»
 * (движок в демо-режиме), поверх короткая завлекалка от нейросети. Внизу автор, счётчики, лайк и избранное.
 * Нажал на карточку: квест открывается (QuestActivity).
 */
class FeedActivity : AppCompatActivity() {

    class Item(
        val id: Int, val title: String, val teaser: String, val hero: String,
        val author: String, val avatar: String, val levels: Int, val plays: Int,
        var likes: Int, var saves: Int, var liked: Boolean, var saved: Boolean,
        val preview: String,
    )

    private val items = mutableListOf<Item>()
    private lateinit var adapter: FeedAdapter
    private lateinit var pager: ViewPager2
    private lateinit var statusText: TextView
    private var loading = false
    private var exhausted = false
    private var seed = (1..999_999).random()          // новый порядок ленты при каждом обновлении
    private val holders = mutableListOf<FeedAdapter.VH>()

    /** Из квеста вернулись лайк/закладка: обновляем карточку. */
    private val questLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val d = r.data ?: return@registerForActivityResult
        val idx = items.indexOfFirst { it.id == d.getIntExtra("id", -1) }
        if (idx < 0) return@registerForActivityResult
        val item = items[idx]
        item.liked = d.getBooleanExtra("liked", item.liked)
        item.saved = d.getBooleanExtra("saved", item.saved)
        item.likes = d.getIntExtra("likes", item.likes)
        item.saves = d.getIntExtra("saves", item.saves)
        adapter.notifyItemChanged(idx)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_feed)
        val theme = AppTheme.current(this)

        val root = findViewById<View>(R.id.feedRoot)
        AppTheme.applyWallpaper(this)
        Ui.fitSystemBars(root)
        Dock.attach(this, findViewById(R.id.dockHost), Dock.FEED)

        statusText = findViewById(R.id.statusText)
        AppTheme.styleLabel(statusText, theme, secondary = true)
        findViewById<ImageView>(R.id.refreshButton).apply {
            Ui.roundCorners(this, 22f)          // любая картинка обрежется в кружок
            Motion.press(this)
            setOnClickListener { reload() }
        }

        pager = findViewById(R.id.feedPager)
        pager.orientation = ViewPager2.ORIENTATION_VERTICAL
        adapter = FeedAdapter()
        pager.adapter = adapter
        pager.setPageTransformer { page, pos ->          // соседняя карточка чуть бледнеет и уменьшается
            page.alpha = 1f - 0.35f * abs(pos).coerceAtMost(1f)
            val s = 1f - 0.05f * abs(pos).coerceAtMost(1f)
            page.scaleX = s
            page.scaleY = s
        }
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                if (position >= items.size - 3) load(false)   // подгружаем следующую порцию заранее
            }
        })
        reload()
    }

    override fun onDestroy() {
        holders.forEach { it.destroy() }
        super.onDestroy()
    }

    private fun reload() {
        exhausted = false
        seed = (1..999_999).random()
        load(true)
    }

    private fun load(fromStart: Boolean) {
        if (loading || (exhausted && !fromStart)) return
        loading = true
        if (fromStart) {
            statusText.text = "⏳"
            statusText.visibility = View.VISIBLE
        }
        val offset = if (fromStart) 0 else items.size
        Thread {
            val loaded = mutableListOf<Item>()
            var message = ""
            var unauthorized = false
            try {
                val r = Api.call(this, "GET", "/games?limit=20&offset=$offset&seed=$seed", null, 15000)
                if (r.ok) {
                    val arr = JSONObject(r.body).getJSONArray("games")
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        loaded.add(
                            Item(
                                id = o.getInt("id"), title = o.getString("title"), teaser = o.optString("teaser"),
                                hero = o.optString("hero", "🙂"), author = o.optString("author"), avatar = o.optString("avatar"),
                                levels = o.optInt("levels", 1), plays = o.optInt("plays"),
                                likes = o.optInt("likes"), saves = o.optInt("saves"),
                                liked = o.optBoolean("liked"), saved = o.optBoolean("saved"),
                                preview = o.getJSONObject("preview").toString(),
                            )
                        )
                    }
                } else {
                    if (r.code == 401) unauthorized = true
                    message = r.error()
                }
            } catch (e: Exception) {
                message = "Нет связи с сервером 📡"
            }
            runOnUiThread {
                loading = false
                if (unauthorized) { Api.relogin(this); return@runOnUiThread }
                if (fromStart) { items.clear(); adapter.notifyDataSetChanged(); pager.setCurrentItem(0, false) }
                if (loaded.isEmpty() && message.isEmpty()) exhausted = true
                val start = items.size
                items.addAll(loaded)
                adapter.notifyItemRangeInserted(start, loaded.size)
                statusText.text = when {
                    message.isNotBlank() && items.isEmpty() -> message
                    items.isEmpty() -> "Пока пусто. Придумай и опубликуй первый квест! 🎮"
                    else -> ""
                }
                statusText.visibility = if (statusText.text.isEmpty()) View.GONE else View.VISIBLE
            }
        }.start()
    }

    /** Лайк или закладка: сразу меняем на экране, потом сообщаем серверу; не получилось, возвращаем как было. */
    private fun toggle(item: Item, kind: String, redraw: () -> Unit) {
        fun flip() {
            if (kind == "like") { item.liked = !item.liked; item.likes += if (item.liked) 1 else -1 }
            else { item.saved = !item.saved; item.saves += if (item.saved) 1 else -1 }
        }
        flip(); redraw()
        Thread {
            var ok = false
            try { ok = Api.call(this, "POST", "/games/${item.id}/$kind", null, 10000).ok } catch (e: Exception) { }
            if (!ok) runOnUiThread {
                flip(); redraw()
                Popup.toast(this, "Не получилось, попробуй ещё раз 🙂")
            }
        }.start()
    }

    private fun openQuest(item: Item) {
        questLauncher.launch(Intent(this, QuestActivity::class.java).putExtra("id", item.id))
    }

    inner class FeedAdapter : RecyclerView.Adapter<FeedAdapter.VH>() {

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val card: FrameLayout = v.findViewById(R.id.cardFrame)
            val web: WebView = v.findViewById(R.id.previewWeb)
            val tap: View = v.findViewById(R.id.tapOverlay)
            val badge: TextView = v.findViewById(R.id.levelsBadge)
            val caption: View = v.findViewById(R.id.captionBox)
            val teaser: TextView = v.findViewById(R.id.teaserText)
            val hint: TextView = v.findViewById(R.id.playHint)
            val plays: TextView = v.findViewById(R.id.playsText)
            val saves: TextView = v.findViewById(R.id.savesText)
            val likes: TextView = v.findViewById(R.id.likesText)
            val avatar: TextView = v.findViewById(R.id.authorAvatar)
            val author: TextView = v.findViewById(R.id.authorName)
            val title: TextView = v.findViewById(R.id.gameTitle)
            val play: TextView = v.findViewById(R.id.playButton)

            var item: Item? = null
            private var loaded = false
            private var attached = false

            @SuppressLint("SetJavaScriptEnabled")
            fun setup() {
                Ui.roundCorners(card, 28f)
                web.settings.javaScriptEnabled = true
                Ui.lockDown(web)
                web.setBackgroundColor(Color.BLACK)
                web.isVerticalScrollBarEnabled = false
                web.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) { loaded = true; if (attached) runPreview() }
                }
                web.loadUrl("file:///android_asset/index.html")
                holders.add(this)
            }

            /** Запускает «кусочек геймплея» первого уровня: бот играет сам. */
            fun runPreview() {
                val spec = item?.preview ?: return
                web.evaluateJavascript("startDemo(JSON.parse(${JSONObject.quote(spec)}))", null)
            }

            fun onAttached() { attached = true; web.onResume(); if (loaded) runPreview() }
            fun onDetached() { attached = false; web.evaluateJavascript("window.stopGame && window.stopGame()", null); web.onPause() }
            fun destroy() { (web.parent as? ViewGroup)?.removeView(web); web.destroy() }
        }

        override fun getItemCount() = items.size
        override fun getItemId(position: Int) = items[position].id.toLong()
        init { setHasStableIds(true) }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val vh = VH(LayoutInflater.from(parent.context).inflate(R.layout.item_feed, parent, false))
            vh.setup()
            return vh
        }

        override fun onViewAttachedToWindow(holder: VH) = holder.onAttached()
        override fun onViewDetachedFromWindow(holder: VH) = holder.onDetached()

        override fun onBindViewHolder(h: VH, position: Int) {
            val item = items[position]
            val theme = AppTheme.current(this@FeedActivity)
            val d = resources.displayMetrics.density
            val changed = h.item?.id != item.id
            h.item = item

            h.badge.background = AppTheme.shape(Color.parseColor("#99000000"), null, 0f, 14f, d)
            h.badge.text = if (item.levels > 1) "🧩 ${item.levels} уровня" else "🎮 1 игра"
            h.teaser.text = item.teaser.ifBlank { item.title }
            h.hint.text = "👆 Нажми, чтобы играть"
            h.title.text = item.title
            h.title.setTextColor(theme.textPrimary)
            h.author.text = item.author
            h.author.setTextColor(theme.textSecondary)
            h.avatar.text = item.avatar
            h.avatar.background = AppTheme.shape(theme.lightFill, theme.lightStroke, 2f, 14f, d)
            h.play.background = AppTheme.gradientCta(theme, d)
            h.play.setTextColor(theme.onCta)

            h.plays.text = Icons.label(this@FeedActivity, Icons.VIEWS, Ui.count(item.plays), 22f)
            h.plays.setTextColor(theme.textSecondary)
            fun redraw() {
                h.likes.text = Icons.label(this@FeedActivity, if (item.liked) Icons.LIKE_ON else Icons.LIKE, Ui.count(item.likes), 24f)
                h.saves.text = Icons.label(this@FeedActivity, if (item.saved) Icons.SAVE_ON else Icons.SAVE, Ui.count(item.saves), 24f)
                h.likes.setTextColor(if (item.liked) theme.titleGold else theme.textPrimary)
                h.saves.setTextColor(if (item.saved) theme.titleGold else theme.textPrimary)
            }
            redraw()
            h.likes.setOnClickListener { toggle(item, "like") { redraw(); Anim.pop(h.likes, 0.7f, 300) } }
            h.saves.setOnClickListener { toggle(item, "save") { redraw(); Anim.pop(h.saves, 0.7f, 300) } }

            val open = View.OnClickListener { openQuest(item) }
            h.tap.setOnClickListener(open)
            h.play.setOnClickListener(open)
            if (changed && h.itemView.isAttachedToWindow) h.runPreview()
        }
    }
}

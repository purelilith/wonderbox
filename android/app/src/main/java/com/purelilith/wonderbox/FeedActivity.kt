package com.purelilith.wonderbox

import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject

class FeedActivity : AppCompatActivity() {

    class Item(
        val id: Int,
        val title: String,
        val hero: String,
        val thumb: String?,
        val author: String,
        val avatar: String
    )

    private val items = mutableListOf<Item>()
    private lateinit var adapter: BaseAdapter
    private lateinit var statusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_feed)

        val theme = AppTheme.current(this)
        val density = resources.displayMetrics.density

        findViewById<View>(R.id.feedRoot).setBackgroundColor(theme.bgScreen)
        findViewById<View>(R.id.feedHeader).background =
            AppTheme.shape(theme.bgHud, theme.border, 1.5f, 18f, density)
        AppTheme.styleLabel(findViewById(R.id.feedTitle), theme)

        val refreshBtn = findViewById<Button>(R.id.refreshButton)
        AppTheme.styleCtaButton(refreshBtn, theme, density)

        statusText = findViewById(R.id.statusText)
        AppTheme.styleLabel(statusText, theme, secondary = true)

        val list = findViewById<ListView>(R.id.gamesList)

        adapter = object : BaseAdapter() {
            override fun getCount() = items.size
            override fun getItem(position: Int): Any = items[position]
            override fun getItemId(position: Int): Long = items[position].id.toLong()

            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val v = convertView ?: layoutInflater.inflate(R.layout.item_game, parent, false)
                val currentTheme = AppTheme.current(this@FeedActivity)
                val d = resources.displayMetrics.density

                AppTheme.styleCard(v, currentTheme, d)
                val titleTv = v.findViewById<TextView>(R.id.gameTitle)
                val authorTv = v.findViewById<TextView>(R.id.gameAuthor)
                val badgeTv = v.findViewById<TextView>(R.id.gameBadge)
                AppTheme.styleLabel(titleTv, currentTheme)
                AppTheme.styleLabel(authorTv, currentTheme, secondary = true)
                badgeTv.background = AppTheme.gradientCta(currentTheme, d)
                badgeTv.setTextColor(currentTheme.onCta)

                val item = items[position]
                val heroEmoji = v.findViewById<TextView>(R.id.heroEmoji)
                val heroImage = v.findViewById<ImageView>(R.id.heroImage)

                if (item.thumb != null) {
                    val bytes = Base64.decode(item.thumb, Base64.DEFAULT)
                    heroImage.setImageBitmap(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
                    heroImage.visibility = View.VISIBLE
                    heroEmoji.visibility = View.GONE
                } else {
                    heroEmoji.text = item.hero
                    heroEmoji.visibility = View.VISIBLE
                    heroImage.visibility = View.GONE
                }
                titleTv.text = item.title
                authorTv.text = "${item.avatar} ${item.author}"
                return v
            }
        }
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> openGame(items[position].id) }

        refreshBtn.setOnClickListener { load() }
        load()
    }

    private fun load() {
        statusText.text = "⏳"
        statusText.visibility = View.VISIBLE
        Thread {
            val loaded = mutableListOf<Item>()
            var message = ""
            var unauthorized = false
            try {
                val r = Api.call(this, "GET", "/games?limit=30", null, 15000)
                if (r.ok) {
                    val arr = JSONObject(r.body).getJSONArray("games")
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        loaded.add(
                            Item(
                                o.getInt("id"),
                                o.getString("title"),
                                o.optString("hero", "🙂"),
                                if (o.isNull("thumb")) null else o.getString("thumb"),
                                o.optString("author"),
                                o.optString("avatar")
                            )
                        )
                    }
                } else {
                    if (r.code == 401) unauthorized = true
                    message = r.error()
                }
            } catch (e: Exception) {
                message = "Нет связи с сервером"
            }
            runOnUiThread {
                if (unauthorized) { Api.relogin(this); return@runOnUiThread }
                items.clear()
                items.addAll(loaded)
                adapter.notifyDataSetChanged()
                statusText.text = when {
                    message.isNotBlank() -> message
                    items.isEmpty() -> "Пока пусто. Опубликуй первую игру! 🎮"
                    else -> ""
                }
                statusText.visibility = if (statusText.text.isEmpty()) View.GONE else View.VISIBLE
            }
        }.start()
    }

    private fun openGame(id: Int) {
        Toast.makeText(this, "⏳", Toast.LENGTH_SHORT).show()
        Thread {
            var gameJson: String? = null
            var message = ""
            try {
                val r = Api.call(this, "GET", "/games/$id", null, 15000)
                if (r.ok) gameJson = JSONObject(r.body).getJSONObject("game").toString() else message = r.error()
            } catch (e: Exception) {
                message = "Нет связи с сервером"
            }
            runOnUiThread {
                if (gameJson != null) {
                    startActivity(
                        Intent(this, GameActivity::class.java)
                            .putExtra("game_json", gameJson)
                            .putExtra("editable", false)
                    )
                } else {
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }
}
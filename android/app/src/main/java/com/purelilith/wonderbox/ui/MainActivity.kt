package com.example.gamemaker   // замени на свой пакет

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import com.purelilith.wonderbox.R
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val webView = findViewById<WebView>(R.id.webView)
        webView.settings.javaScriptEnabled = true

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                val json = assets.open("stub_game.json").bufferedReader().use { it.readText() }
                view.evaluateJavascript("startGame(JSON.parse(${JSONObject.quote(json)}))", null)
            }
        }

        webView.loadUrl("file:///android_asset/index.html")
    }
}

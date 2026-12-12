package com.purelilith.wonderbox

import android.content.Context

/** Что телефон помнит: ник, зверя-аватар, "пропуск" (token), адрес сервера и выбранную тему. */
object Session {
    private const val PREFS = "wonderbox"
    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun token(ctx: Context): String? = prefs(ctx).getString("token", null)
    fun nickname(ctx: Context): String = prefs(ctx).getString("nickname", "") ?: ""
    fun avatar(ctx: Context): String = prefs(ctx).getString("avatar", "🦊") ?: "🦊"

    fun save(ctx: Context, token: String, nickname: String, avatar: String) {
        prefs(ctx).edit()
            .putString("token", token)
            .putString("nickname", nickname)
            .putString("avatar", avatar)
            .apply()
    }

    fun logout(ctx: Context) {
        prefs(ctx).edit().remove("token").remove("nickname").remove("avatar").apply()
    }

    // Свой адрес сервера можно задать только в отладочной сборке: в готовой приложении
    // никто не перенаправит ребёнка (и его пропуск) на чужой сервер.
    fun serverUrl(ctx: Context): String =
        if (!BuildConfig.DEBUG) Api.DEFAULT_URL
        else prefs(ctx).getString("server", Api.DEFAULT_URL) ?: Api.DEFAULT_URL

    fun setServerUrl(ctx: Context, url: String) {
        val clean = url.trim().trimEnd('/')
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) return
        if (clean != serverUrl(ctx)) logout(ctx)      // пропуск старого сервера новому не отдаём
        prefs(ctx).edit().putString("server", clean).apply()
    }

    fun themeKey(ctx: Context): String =
        prefs(ctx).getString("theme_key", AccentTheme.GREEN.key) ?: AccentTheme.GREEN.key

    fun setThemeKey(ctx: Context, key: String) {
        prefs(ctx).edit().putString("theme_key", key).apply()
    }
}
package com.purelilith.wonderbox

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.widget.EditText
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Все обращения к серверу идут через эту одну функцию. */
object Api {
    // Адрес по умолчанию. На демо его можно поменять в приложении: нажать и держать 🎮.
    val DEFAULT_URL: String = BuildConfig.SERVER_URL   // из local.properties, ребёнок ничего не вводит

    class Result(val code: Int, val body: String) {
        val ok: Boolean get() = code in 200..299

        /** Понятный текст ошибки: сервер кладёт его в поле "detail". */
        fun error(): String {
            val detail = try { JSONObject(body).opt("detail") } catch (e: Exception) { null }
            return if (detail is String) detail else "Что-то пошло не так, попробуй ещё раз"
        }
    }

    /** Сетевые сбои (нет связи, таймаут) бросают исключение; ответы сервера, даже ошибочные, возвращаются как Result. */
    fun call(
        ctx: Context,
        method: String,
        path: String,
        body: JSONObject? = null,
        timeoutMs: Int = 40000
    ): Result {
        val conn = URL(Session.serverUrl(ctx) + path).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.instanceFollowRedirects = false      // пропуск не должен уехать по переадресации
            conn.connectTimeout = 5000
            conn.readTimeout = timeoutMs
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            Session.token(ctx)?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            return Result(code, text)
        } finally {
            conn.disconnect()
        }
    }

    /** Сервер не узнал токен (например, база сброшена): забываем ник и открываем экран входа. */
    fun relogin(activity: Activity) {
        Session.logout(activity)
        activity.startActivity(
            Intent(activity, LoginActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
    }

    fun showServerDialog(activity: Activity) {
        if (!BuildConfig.DEBUG) return
        val input = EditText(activity).apply {
            setText(Session.serverUrl(activity))
            setSingleLine()
        }
        Popup.show(activity, "Адрес сервера", input = input, buttons = listOf(
            "OK" to { Session.setServerUrl(activity, input.text.toString()) },
            "Отмена" to {}
        ))
    }
}
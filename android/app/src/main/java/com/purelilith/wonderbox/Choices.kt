package com.purelilith.wonderbox

import android.content.Context
import org.json.JSONObject

/** Развилка перед главой: два коротких действия, которые слегка меняют СЛЕДУЮЩИЙ уровень и тон истории. */
class Choice(
    val emoji: String, val label: String, val tone: String, val effect: String,
    private val enemyCount: Int = 0, private val enemySpeed: Double = 1.0,
    private val goal: Int = 0, private val lives: Int = 0,
    val bonus: Boolean = false,           // «трофейный» выбор: считается для концовки «Сборщик трофеев»
    val bad: Boolean = false,             // путь к грустной концовке (так решила нейросеть)
) {
    /** Возвращает копию уровня с изменёнными врагами, целью и жизнями. Границы те же, что в schema.py и engine.js, иначе выбор мог урезать уровень сложнее. */
    fun apply(level: JSONObject): JSONObject {
        val l = JSONObject(level.toString())
        l.optJSONObject("enemy")?.let {
            it.put("count", (it.optInt("count", 3) + enemyCount).coerceIn(1, 8))
            it.put("speed", (it.optDouble("speed", 1.0) * enemySpeed).coerceIn(0.3, 3.0))
        }
        l.put("goal", (l.optInt("goal", 8) + goal).coerceIn(3, 50))
        l.put("lives", (l.optInt("lives", 3) + lives).coerceIn(1, 9))
        return l
    }
}

class Fork(val question: String, val a: Choice, val b: Choice)

object Choices {
    /** Нейросеть выбирает только название эффекта, а числа задаёт приложение: сломать игру нельзя. */
    private fun byEffect(key: String, emoji: String, label: String, tone: String, bad: Boolean): Choice = when (key) {
        "bold" -> Choice(emoji, label, tone, "Врагов больше, зато +1 жизнь и цель ближе", enemyCount = 1, enemySpeed = 1.15, goal = -1, lives = 1, bad = bad)
        "treasure" -> Choice(emoji, label, tone, "Нужно собрать больше, но это трофеи", goal = 2, bonus = true, bad = bad)
        "shield" -> Choice(emoji, label, tone, "+1 жизнь, враги медленнее", lives = 1, enemySpeed = 0.9, bad = bad)
        "risk" -> Choice(emoji, label, tone, "Враги быстрее, зато цель ближе", enemySpeed = 1.2, goal = -1, bad = bad)
        else -> Choice(emoji, label, tone, "Врагов меньше, но путь длиннее", enemyCount = -1, enemySpeed = 0.85, goal = 1, bad = bad)
    }

    private fun fromJson(o: JSONObject) = byEffect(
        o.optString("effect"), o.optString("emoji").ifBlank { "🙂" }, o.optString("label"), o.optString("tone"), o.optString("fate") == "bad",
    )

    /** Развилка перед уровнем level: придумана нейросетью; если её нет в квесте, берём готовую пару. */
    fun forkFor(quest: JSONObject, level: Int): Fork {
        val f = quest.optJSONArray("forks")?.optJSONObject(level - 1)
        val a = f?.optJSONObject("a")
        val b = f?.optJSONObject("b")
        if (f != null && a != null && b != null && a.optString("label").isNotBlank() && b.optString("label").isNotBlank()) {
            return Fork(f.optString("question").ifBlank { "Что делаем?" }, fromJson(a), fromJson(b))
        }
        val p = pairFor(level)
        return Fork("Что делаем?", p[0], p[1])
    }

    private val pairs = listOf(
        listOf(
            Choice("🤫", "Проскользнуть тихо", "Вы крадётесь на цыпочках…", "Врагов меньше, но путь длиннее", enemyCount = -1, enemySpeed = 0.85, goal = 1),
            Choice("🏃", "Пойти напрямик", "Вы мчитесь вперёд!", "Врагов больше, зато +1 жизнь и цель ближе", enemyCount = 1, enemySpeed = 1.15, goal = -1, lives = 1),
        ),
        listOf(
            Choice("🎁", "Собрать сокровища", "Вы заглядываете в каждый уголок…", "Нужно собрать больше, но это трофеи", goal = 2, bonus = true),
            Choice("🛡️", "Беречь силы", "Вы идёте осторожно и не рискуете.", "+1 жизнь, враги медленнее", lives = 1, enemySpeed = 0.9),
        ),
        listOf(
            Choice("🔍", "Осмотреться", "Вы замираете и слушаете…", "Врагов меньше, путь длиннее", enemyCount = -1, goal = 1),
            Choice("⚡", "Рискнуть", "Была не была!", "Враги быстрее, зато цель ближе", enemySpeed = 1.2, goal = -1),
        ),
    )

    /** Пара вариантов перед уровнем level (нумерация с 0; перед уровнем 0 развилки нет). */
    fun pairFor(level: Int): List<Choice> = pairs[(level - 1).coerceAtLeast(0) % pairs.size]
}

class Ending(val key: String, val emoji: String, val title: String, val line: String)

object Endings {
    val all = listOf(
        Ending("bad", "🌧️", "Грустная концовка", "Не всё получилось, но ты многому научился."),
        Ending("perfect", "🌟", "Идеальная концовка!", "Ни одной ошибки: ты настоящий мастер!"),
        Ending("close", "🧗", "На волосок от провала!", "Было страшно, но ты не сдался и победил!"),
        Ending("collector", "🧺", "Сборщик трофеев!", "Ты нашёл столько сокровищ, что хватит на всю жизнь!"),
        Ending("hero", "🏁", "Победа!", "Ты прошёл весь путь до конца."),
    )

    /** bad: неудачные выборы. perfect: без поражений и потерянных жизней и без «сокровищ» (иначе «Сборщик трофеев» было бы не открыть без ошибок). close: поражения или бой на последней жизни. collector: брал сокровища. */
    fun pick(fails: Int, livesLost: Int, closeCall: Boolean, bonusPicks: Int, badPicks: Int): Ending = all.first {
        when (it.key) {
            "bad" -> badPicks >= 2 || (badPicks >= 1 && (fails >= 2 || closeCall))
            "perfect" -> fails == 0 && livesLost == 0 && badPicks == 0 && bonusPicks == 0
            "close" -> fails >= 2 || closeCall
            "collector" -> bonusPicks >= 1
            else -> true
        }
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("endings", Context.MODE_PRIVATE)

    fun unlocked(ctx: Context, gameId: Int): Set<String> = prefs(ctx).getStringSet("g$gameId", emptySet()) ?: emptySet()

    fun unlock(ctx: Context, gameId: Int, key: String) {
        prefs(ctx).edit().putStringSet("g$gameId", unlocked(ctx, gameId) + key).apply()
    }

    /** «🌟 🔒 🧺 🔒  (2 из 4)» */
    fun summary(ctx: Context, gameId: Int): String {
        val got = unlocked(ctx, gameId)
        val row = all.joinToString(" ") { if (it.key in got) it.emoji else "🔒" }
        return if (got.size >= all.size) "Концовки: $row  Все открыты! 🎉" else "Концовки: $row  (${got.size} из ${all.size})\nПройди ещё раз и найди остальные!"
    }
}

"""Темы лежат в themes.json, а не в коде. Чтобы добавить тему, допишите запись в файл (см. README).
Файл читается при каждом обращении, поэтому новая тема появляется без перезапуска сервера.
Используется запасной генерацией, подбором героя и кнопками-подсказками в приложении (GET /themes)."""
import json
import os
import re

PATH = os.getenv("THEMES_PATH", os.path.join(os.path.dirname(os.path.abspath(__file__)), "themes.json"))

DEFAULT = dict(
    id="", hero="🐱", item="⭐", enemy="👾", bg="#87CEEB",
    intro="Твоё приключение начинается!",
    teaser="Приключение начинается. Что тебя ждёт?",
    ending="Ты прошёл весь путь до конца! Это было отличное приключение.",
    trophy="🏆",
    kinds=["collector", "jumper", "dodger"],
    stories=["Начало пути: собери всё нужное!", "Дорога сложнее: не поддавайся врагам!", "Финал! Ещё чуть-чуть до победы!"],
)


def load() -> dict:
    with open(PATH, encoding="utf-8") as f:
        return json.load(f)


def theme_for(prompt: str) -> dict:
    """Угадывает тему по словам. Слово ищется с начала слова: «победа» не считается едой."""
    t = prompt.lower().replace("ё", "е")
    for th in load()["themes"]:
        if any(re.search(r"\b" + re.escape(w), t) for w in th["words"]):
            return th
    return DEFAULT


def public_view() -> dict:
    """Что нужно приложению для кнопок-подсказок: темы, герои, цели."""
    data = load()
    return {
        "themes": [{"id": t["id"], "icon": t["icon"], "name": t["name"], "heroes": t["heroes"]} for t in data["themes"]],
        "goals": data["goals"],
    }

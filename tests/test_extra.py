"""Дополнительные проверки: ответы модели с ошибками, темы, лента-заготовка.
Запуск из корня репозитория:  pytest -q tests   (нужны backend/requirements-dev.txt)"""
import json
import os
import sys
import tempfile

os.environ.setdefault("DB_PATH", os.path.join(tempfile.mkdtemp(), "t2.db"))
sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "backend"))
import pytest
from fastapi.testclient import TestClient

import main
import moderation
import seed
import themes
from schema import GameSpec, Quest

main.REGISTER_LIMIT = 10_000
c = TestClient(main.app)
_n = [0]


def user():
    _n[0] += 1
    r = c.post("/register", json={"nickname": f"Extra{_n[0]}", "avatar": "🐼"})
    assert r.status_code == 200, r.text
    return {"Authorization": "Bearer " + r.json()["token"]}


class _Msg:
    def __init__(self, t):
        self.message = type("M", (), {"content": t})()


class _Reply:
    def __init__(self, t):
        self.choices = [_Msg(t)]


def fake_model(monkeypatch, answer):
    class Fake:
        def __init__(self, **kw): pass
        def __enter__(self): return self
        def __exit__(self, *a): return False
        def chat(self, chat): return _Reply(answer if isinstance(answer, str) else json.dumps(answer, ensure_ascii=False))
    monkeypatch.setattr(main, "GigaChat", Fake)
    monkeypatch.setattr(main, "CREDENTIALS", "fake")


def test_first_emoji_takes_one_emoji_and_drops_text():
    assert main.first_emoji("🐱🐟", "x") == "🐱"
    assert main.first_emoji("👩‍🚀 космонавт", "x") == "👩‍🚀"
    assert main.first_emoji("☄️", "x") == "☄️"
    assert main.first_emoji("Кот", "x") == "x" and main.first_emoji("t.me/abc", "x") == "x"
    assert main.first_emoji(None, "x") == "x"


def test_edit_repairs_model_numbers_instead_of_failing(monkeypatch):
    g = GameSpec(title="Игра", template="jumper", goal=10).model_dump()
    bad = dict(g, goal=99, story="и" * 500)
    bad["enemy"] = dict(g["enemy"], speed=9, emoji="Х")      # число за границей и буква вместо смайлика
    fake_model(monkeypatch, bad)
    r = c.post("/edit", json={"game": g, "phrase": "сделай хардкорнее"}, headers=user()).json()
    assert r["fallback"] is False and r["changed"]
    assert r["game"]["goal"] == 50 and r["game"]["enemy"]["speed"] == 3.0 and r["game"]["enemy"]["emoji"] == g["enemy"]["emoji"]


def test_edit_keeps_fields_the_model_forgot(monkeypatch):
    g = GameSpec(title="Игра", template="flyer", goal=7).model_dump()
    fake_model(monkeypatch, {"title": "Новое имя"})
    r = c.post("/edit", json={"game": g, "phrase": "переименуй"}, headers=user()).json()["game"]
    assert r["title"] == "Новое имя" and r["template"] == "flyer" and r["goal"] == 7


def test_edit_hides_bad_model_output(monkeypatch):
    g = GameSpec(title="Игра").model_dump()
    fake_model(monkeypatch, {"title": "пиши мне в telegram"})
    r = c.post("/edit", json={"game": g, "phrase": "переименуй"}, headers=user()).json()
    assert r["changed"] is False and r["game"]["title"] == "Игра" and r["message"]


def test_fallback_quests_for_different_ideas_have_different_stories(monkeypatch):
    def boom(p, d): raise RuntimeError
    monkeypatch.setattr(main, "ask_quest", boom)
    h = user()
    sea = c.post("/quest", json={"prompt": "про море и дельфинов"}, headers=h).json()
    dino = c.post("/quest", json={"prompt": "про динозавров"}, headers=h).json()
    assert sea["fallback"] and dino["fallback"]
    a, b = sea["game"], dino["game"]
    assert a["intro"] != b["intro"]
    assert [l["story"] for l in a["levels"]] != [l["story"] for l in b["levels"]]
    assert a["levels"][0]["hero"]["emoji"] != b["levels"][0]["hero"]["emoji"]


def test_word_matching_starts_at_word_beginning():
    assert themes.theme_for("мечтаю о победе")["id"] == ""      # «победа» не содержит слова «еда»
    assert themes.theme_for("игра про морковку")["id"] == ""    # «морковка» не море
    assert themes.theme_for("хочу про море")["id"] == "sea"


def test_themes_endpoint_and_adding_a_theme_without_code_changes(tmp_path, monkeypatch):
    view = c.get("/themes").json()
    assert len(view["themes"]) >= 6 and len(view["goals"]) >= 4 and view["themes"][0]["heroes"]
    data = themes.load()
    data["themes"].append({
        "id": "farm", "icon": "🐄", "name": "ферма", "words": ["ферм", "корова"], "hero": "🐄", "item": "🌽",
        "enemy": "🐀", "bg": "#E6EE9C", "heroes": [{"emoji": "🐄", "name": "корова"}],
        "intro": "На ферме пропал урожай.", "stories": ["Собери кукурузу.", "Перепрыгни грядки.", "Вернись в амбар."],
    })
    path = tmp_path / "themes.json"
    path.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
    monkeypatch.setattr(themes, "PATH", str(path))
    assert any(t["id"] == "farm" for t in c.get("/themes").json()["themes"])
    assert themes.theme_for("игра про ферму")["id"] == "farm"


def test_every_theme_is_clean_and_makes_a_valid_quest():
    data = themes.load()
    for t in data["themes"]:
        for e in [t["hero"], t["item"], t["enemy"]] + [h["emoji"] for h in t["heroes"]]:
            assert moderation.check_emoji(e), (t["id"], e)
        for text in [t["intro"], *t["stories"], *[h["name"] for h in t["heroes"]]]:
            assert moderation.check_text(text) is None, (t["id"], text)
        q = main.fallback_quest(t["words"][0], "normal")
        assert Quest.model_validate(q.model_dump()) and moderation.validate_quest(q) is None
    for goal in data["goals"]:
        assert moderation.check_text(goal["name"]) is None


def test_seed_fills_the_feed_once():
    h = user()
    assert seed.run() == 6 and seed.run() == 0
    feed = c.get("/games?limit=50", headers=h).json()["games"]
    assert len([g for g in feed if g["author"] == seed.NICK]) == 6
    first = c.get(f"/games/{feed[0]['id']}", headers=h).json()["game"]
    assert len(first["levels"]) == 3


def test_rate_limit_stops_spam(monkeypatch):
    def boom(p): raise RuntimeError("no model in tests")
    monkeypatch.setattr(main, "ask_model", boom)
    h = user()
    codes = [c.post("/generate", json={"prompt": "кот"}, headers=h).status_code for _ in range(12)]
    assert codes[:main.GEN_LIMIT] == [200] * main.GEN_LIMIT and 429 in codes[main.GEN_LIMIT:]


def test_game_is_not_available_without_login():
    assert c.get("/games/1").status_code == 401 and c.post("/quest", json={"prompt": "кот"}).status_code == 401


def _good_quest():
    lv = lambda i: {"template": "collector", "title": "Т", "story": f"Глава {i}", "goal": 6, "lives": 3,
                    "hero": {"emoji": "🐱"}, "collectible": {"emoji": "⭐"}, "enemy": {"emoji": "👾", "count": 2}}
    return {"title": "Тест", "intro": "Начало", "levels": [lv(i) for i in range(3)]}


def test_quest_retries_after_network_failure(monkeypatch):
    """Сбой сети или таймаут при первой попытке: сервер повторяет запрос, а не отдаёт запасной квест сразу."""
    calls = []

    class Flaky:
        def __init__(self, **kw): pass
        def __enter__(self): return self
        def __exit__(self, *a): return False
        def chat(self, chat):
            calls.append(1)
            if len(calls) == 1:
                raise TimeoutError("timeout")
            return _Reply(json.dumps(_good_quest(), ensure_ascii=False))
    monkeypatch.setattr(main, "GigaChat", Flaky)
    monkeypatch.setattr(main, "CREDENTIALS", "fake")
    r = c.post("/quest", json={"prompt": "кот"}, headers=user()).json()
    assert len(calls) == 2 and r["fallback"] is False and len(r["game"]["levels"]) == 3


def test_quest_gives_fallback_when_network_is_down_twice(monkeypatch):
    calls = []

    class Down:
        def __init__(self, **kw): pass
        def __enter__(self): return self
        def __exit__(self, *a): return False
        def chat(self, chat):
            calls.append(1)
            raise TimeoutError("timeout")
    monkeypatch.setattr(main, "GigaChat", Down)
    monkeypatch.setattr(main, "CREDENTIALS", "fake")
    r = c.post("/quest", json={"prompt": "кот"}, headers=user()).json()
    assert len(calls) == 2 and r["fallback"] is True and len(r["game"]["levels"]) == 3

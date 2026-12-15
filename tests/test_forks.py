"""Развилки от нейросети, грустная концовка, случайный порядок игр и перемешанная лента."""
import copy, os, sys, tempfile
os.environ["DB_PATH"] = os.path.join(tempfile.mkdtemp(), "forks.db")
sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "backend"))
from fastapi.testclient import TestClient
import main
from moderation import validate_quest

main.REGISTER_LIMIT = 10_000
main.PUBLISH_LIMIT = 10_000
c = TestClient(main.app)


def user(nick):
    r = c.post("/register", json={"nickname": nick, "avatar": "🦊"})
    return {"Authorization": "Bearer " + r.json()["token"]}


def raw_quest(**extra):
    lv = lambda i: {"template": "collector", "title": "Т", "story": f"Глава {i}", "goal": 6, "lives": 3,
                    "hero": {"emoji": "🐱"}, "collectible": {"emoji": "⭐"}, "enemy": {"emoji": "👾", "count": 2}}
    fork = {"question": "Куда пойдём?",
            "a": {"emoji": "🤫", "label": "Тихо", "tone": "Идём на цыпочках.", "effect": "calm", "fate": "good"},
            "b": {"emoji": "🏃", "label": "Напролом", "tone": "Бежим!", "effect": "bold", "fate": "bad"}}
    return {"title": "Тест", "intro": "Начало", "levels": [lv(i) for i in range(3)], "forks": [copy.deepcopy(fork), copy.deepcopy(fork)],
            "bad_ending": "Не вышло, но ты молодец.", **extra}


def test_forks_are_kept_cleaned_and_limited():
    q = main.coerce_quest(raw_quest())
    assert len(q["forks"]) == 2 and q["forks"][0]["b"]["fate"] == "bad" and q["bad_ending"]
    dirty = raw_quest()
    dirty["forks"][0]["a"]["effect"] = "взрыв"                   # чужой эффект -> безопасный по умолчанию
    dirty["forks"][1]["b"] = {"emoji": "x", "label": ""}          # битый вариант -> развилка обрезается
    dirty["forks"] += [copy.deepcopy(dirty["forks"][0]) for _ in range(5)]   # лишние отбрасываются
    got = main.coerce_quest(dirty)["forks"]
    assert len(got) == 1 and got[0]["a"]["effect"] == "calm"
    assert main.coerce_quest({"levels": raw_quest()["levels"], "forks": "мусор"})["forks"] == []
    assert main.Quest.model_validate(main.coerce_quest(raw_quest())).forks[0].a.label == "Тихо"


def test_templates_are_planned_by_server_and_never_reshuffled():
    kinds = ["flyer", "dodger", "jumper"]
    q = main.coerce_quest(raw_quest(), kinds)
    assert [l["template"] for l in q["levels"]] == kinds          # сюжет писался под эти механики: порядок не меняем
    assert q["levels"][1]["goal"] >= 15                           # dodger считает секунды, цель подогнана
    for _ in range(20):                                           # без плана: повторы убираются
        assert len({l["template"] for l in main.coerce_quest(raw_quest())["levels"]}) == 3


def test_sad_path_always_exists_and_has_text():
    r = raw_quest(bad_ending="")
    for f in r["forks"]:
        f["a"]["fate"] = f["b"]["fate"] = "good"                   # модель забыла про грустный путь
    q = main.coerce_quest(r)
    assert any(o["fate"] == "bad" for f in q["forks"] for o in (f["a"], f["b"]))
    assert q["bad_ending"]


def test_fallback_quest_has_matching_games_forks_and_sad_ending():
    for _ in range(10):
        q = main.fallback_quest("замок и дракончики", "normal")
        assert [l.template for l in q.levels] == ["collector", "jumper", "dodger"]   # «Проскачи» всегда jumper
        assert len(q.forks) == 2 and q.bad_ending
        assert any(o.fate == "bad" for f in q.forks for o in (f.a, f.b))
    assert main.kinds_for_stories({"stories": ["Собери кукурузу.", "Перепрыгни грядки.", "Вернись в амбар."]}) \
        == ["collector", "jumper", "dodger"]


def test_studio_edit_rewrites_forks_and_endings_but_keeps_mechanics(monkeypatch):
    import json, types

    class FakeGiga:
        def __init__(self, text): self.text, self.sent = text, None
        def __enter__(self): return self
        def __exit__(self, *a): return False
        def chat(self, chat):
            self.sent = chat
            return types.SimpleNamespace(choices=[types.SimpleNamespace(message=types.SimpleNamespace(content=self.text))])

    q = main.Quest.model_validate(main.coerce_quest(raw_quest(), ["collector", "jumper", "dodger"]))
    answer = {"title": "Пёс в лесу", "ending": "Пёс нашёл дом.", "bad_ending": "Пёс устал, но друзья рядом.",
              "levels": [{"hero": "🐶", "story": "Лови косточки.", "title": "Лес"}, {"hero": "🐶"}, {"hero": "🐶"}],
              "forks": [{"question": "Как перейти ручей?",
                         "a": {"label": "По камням", "tone": "Пёс скачет по камням.", "emoji": "🪨"},
                         "b": {"label": "", "tone": "Пёс бежит прямо."}},      # битая подпись: останется старая
                        "мусор"]}                                              # битая развилка: останется как была
    monkeypatch.setattr(main, "_client", lambda model, timeout: FakeGiga(json.dumps(answer, ensure_ascii=False)))
    new = main.ask_studio(q, "пусть герой будет собакой")
    assert all(l.hero.emoji == "🐶" for l in new.levels) and new.levels[0].story == "Лови косточки." and new.levels[0].title == "Лес"
    assert new.forks[0].question == "Как перейти ручей?" and new.forks[0].a.label == "По камням" and new.forks[0].a.tone == "Пёс скачет по камням."
    assert new.forks[0].b.label == "Напролом" and new.forks[0].b.tone == "Пёс бежит прямо."
    assert new.forks[1].question == q.forks[1].question and new.bad_ending == "Пёс устал, но друзья рядом."
    # механика осталась прежней: шаблоны, цели, effect и fate, стороны a и b
    assert [l.template for l in new.levels] == [l.template for l in q.levels] and [l.goal for l in new.levels] == [l.goal for l in q.levels]
    assert [(f.a.effect, f.a.fate, f.b.effect, f.b.fate) for f in new.forks] == [(f.a.effect, f.a.fate, f.b.effect, f.b.fate) for f in q.forks]
    assert validate_quest(new) is None


def _fork_json(question, **extra):
    import json
    o = lambda label, tone: {"emoji": "🙂", "label": label, "tone": tone, **extra}
    return json.dumps({"question": question, "a": o("Идти тихо", "Герой крадётся."), "b": o("Бежать смело", "Герой мчится.")}, ensure_ascii=False)


def test_fork_effect_and_fate_come_from_server_and_text_must_match_the_chapter(monkeypatch):
    lvl = {"story": "Перелети ущелье и облети камни, чтобы добраться до логова.", "item": "🍖", "enemy": "🪨"}
    answers = [_fork_json("Как скрыться от волка?"),                   # первый ответ не про эту главу: отброшен
               _fork_json("Как пересечь ущелье?", effect="calm", fate="bad")]   # модель сама пытается задать effect и fate
    monkeypatch.setattr(main, "_chat", lambda *a, **k: answers.pop(0))
    f = main.make_fork(1, "Лиса", "🦊", "Лиса идёт по лесу.", lvl, ("bold", "shield"), "b")
    assert f["question"] == "Как пересечь ущелье?" and not answers
    assert (f["a"]["effect"], f["b"]["effect"]) == ("bold", "shield")     # тип действий назначил сервер
    assert (f["a"]["fate"], f["b"]["fate"]) == ("good", "bad")            # и плохую сторону тоже


def test_fork_falls_back_when_model_is_off_topic_or_fails(monkeypatch):
    lvl = {"story": "Перелети ущелье и облети камни.", "item": "🍖", "enemy": "🪨"}
    monkeypatch.setattr(main, "_chat", lambda *a, **k: _fork_json("Как скрыться от волка?"))
    assert main.make_fork(1, "Лиса", "🦊", "", lvl, ("calm", "bold"), "a") == main.FALLBACK_FORKS[0]
    def boom(*a, **k): raise RuntimeError("нет модели")
    monkeypatch.setattr(main, "_chat", boom)
    assert main.make_fork(2, "Лиса", "🦊", "", lvl, ("calm", "bold"), "a") == main.FALLBACK_FORKS[1]
    monkeypatch.setattr(main, "_chat", lambda *a, **k: _fork_json("Как пересечь ущелье? убить всех"))
    assert main.make_fork(1, "Лиса", "🦊", "", lvl, ("calm", "bold"), "a") == main.FALLBACK_FORKS[0]   # текст не прошёл модерацию


def test_ask_quest_builds_outline_first_and_forks_from_finished_chapters(monkeypatch):
    import json
    stories = ["Лови падающие шишки для костра.", "Перепрыгни ручей по скользким камням.", "Продержись, пока гроза уходит за холм."]
    outline = {"title": "Лиса и костёр", "intro": "Лиса хочет согреть лес.", "ending": "Костёр горит.", "bad_ending": "Костёр погас, но все рядом.",
               "levels": [{"template": "collector", "story": t, "title": f"Глава {i}", "goal": 8, "hero": {"emoji": "🦊"},
                           "collectible": {"emoji": "🌰"}, "enemy": {"emoji": "🐛"}} for i, t in enumerate(stories)]}
    seen = []
    def fake_chat(system, user, temperature, max_tokens, timeout=30.0):
        seen.append(system)
        if system == main.SYSTEM_QUEST_PROMPT:
            return json.dumps(outline, ensure_ascii=False)
        return _fork_json("Как перейти ручей?" if "ручей" in user.split("Ситуация")[1] else "Как переждать грозу?")
    monkeypatch.setattr(main, "_chat", fake_chat)
    q = main.ask_quest("лиса и костёр", "normal")
    assert seen[0] == main.SYSTEM_QUEST_PROMPT and seen.count(main.FORK_PROMPT) == 2    # сначала сюжет, потом по запросу на развилку
    assert [f.question for f in q.forks] == ["Как перейти ручей?", "Как переждать грозу?"]
    assert all(sorted((f.a.fate, f.b.fate)) == ["bad", "good"] for f in q.forks)         # у каждой развилки один грустный путь
    pairs = [frozenset((f.a.effect, f.b.effect)) for f in q.forks]
    assert all(tuple(sorted(p)) in {tuple(sorted(x)) for x in main.FORK_PAIRS} for p in pairs) and pairs[0] != pairs[1]
    assert len({l.template for l in q.levels}) == 3 and q.bad_ending


def test_bad_fork_text_is_moderated():
    q = main.Quest.model_validate(main.coerce_quest(raw_quest()))
    assert validate_quest(q) is None
    for field, value in (("label", "пиши в telegram"), ("tone", "убить всех")):
        bad = main.Quest.model_validate(main.coerce_quest(raw_quest()))
        setattr(bad.forks[0].a, field, value)
        assert validate_quest(bad)
    bad = main.Quest.model_validate(main.coerce_quest(raw_quest(bad_ending="звони 89001234567")))
    assert validate_quest(bad)


def test_forks_survive_publish_and_open():
    h = user("ForkA")
    q = main.Quest.model_validate(main.coerce_quest(raw_quest()))
    gid = c.post("/games", json={"quest": q.model_dump()}, headers=h).json()["id"]
    got = c.get(f"/games/{gid}", headers=h).json()["game"]
    assert len(got["forks"]) == 2 and got["bad_ending"] == "Не вышло, но ты молодец."


def test_feed_shuffle_is_stable_per_seed_and_has_no_repeats():
    h = user("ForkB")
    for i in range(8):
        c.post("/games", json={"quest": main.fallback_quest("космос", "normal").model_dump()}, headers=h)
    ids = lambda seed, off: [g["id"] for g in c.get(f"/games?limit=4&offset={off}&seed={seed}", headers=h).json()["games"]]

    def pages(seed):                                         # листаем ленту до конца по 4 игры
        out, off = [], 0
        while part := ids(seed, off):
            out += part
            off += 4
        return out

    full = [g["id"] for g in c.get("/games?limit=50", headers=h).json()["games"]]
    a = pages(11)
    assert a == pages(11)                                    # один seed: тот же порядок
    assert len(set(a)) == len(a) == len(full) and set(a) == set(full)   # все игры ровно по разу
    assert any(pages(seed) != a for seed in range(12, 20))   # другой seed: другой порядок
    assert full == sorted(full, reverse=True)                # без seed: новые сверху, как раньше

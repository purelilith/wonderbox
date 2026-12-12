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


def test_levels_get_different_games_in_random_order():
    seen = set()
    for _ in range(40):
        kinds = [l["template"] for l in main.coerce_quest(raw_quest())["levels"]]
        assert len(set(kinds)) == 3                               # в одном квесте игры не повторяются
        seen.add(tuple(kinds))
    assert len(seen) > 3                                          # а порядок каждый раз разный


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

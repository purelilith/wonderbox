"""Лента, лайки, избранное, прохождение квеста, профиль. Запуск: pytest -q tests"""
import os, sys, tempfile
os.environ["DB_PATH"] = os.path.join(tempfile.mkdtemp(), "feed.db")
sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "backend"))
from fastapi.testclient import TestClient
import main
from moderation import validate_quest

main.REGISTER_LIMIT = 10_000
main.PUBLISH_LIMIT = 10_000
c = TestClient(main.app)


def user(nick, avatar="🦊"):
    r = c.post("/register", json={"nickname": nick, "avatar": avatar})
    assert r.status_code == 200, r.text
    return {"Authorization": "Bearer " + r.json()["token"]}


def publish(h, prompt="космос и ракета"):
    q = main.fallback_quest(prompt, "normal")
    r = c.post("/games", json={"quest": q.model_dump()}, headers=h)
    assert r.status_code == 200, r.text
    return r.json()["id"]


def test_fallback_quest_has_teaser_ending_and_trophy():
    q = main.fallback_quest("море и дельфины", "normal")
    assert q.teaser and q.ending and q.trophy
    assert q.teaser != main.fallback_quest("космос", "normal").teaser     # разные темы дают разные тексты


def test_feed_item_has_teaser_preview_and_counters():
    a, b = user("FeedA"), user("FeedB")
    gid = publish(a)
    item = next(x for x in c.get("/games", headers=b).json()["games"] if x["id"] == gid)
    assert item["teaser"] and item["levels"] == 3 and item["trophy"]
    assert item["preview"]["template"] in main.TEMPLATES and item["preview"]["hero"]["sprite"] is None
    assert (item["likes"], item["saves"], item["plays"], item["liked"], item["saved"]) == (0, 0, 0, False, False)


def test_like_and_save_toggle_and_scopes():
    a, b = user("FeedC"), user("FeedD")
    gid = publish(a)
    assert c.post(f"/games/{gid}/like", headers=b).json() == {"liked": True, "likes": 1}
    assert c.post(f"/games/{gid}/like", headers=b).json() == {"liked": False, "likes": 0}
    c.post(f"/games/{gid}/like", headers=b)
    assert c.post(f"/games/{gid}/save", headers=b).json() == {"saved": True, "saves": 1}
    item = next(x for x in c.get("/games", headers=b).json()["games"] if x["id"] == gid)
    assert item["liked"] and item["saved"]
    assert [x["id"] for x in c.get("/games?scope=saved", headers=b).json()["games"]] == [gid]
    assert c.get("/games?scope=saved", headers=a).json()["games"] == []
    assert [x["id"] for x in c.get("/games?scope=mine", headers=a).json()["games"]] == [gid]
    assert c.get("/games?scope=mine", headers=b).json()["games"] == []
    assert c.get("/games?scope=bad", headers=a).status_code == 400
    assert c.post("/games/9999/like", headers=a).status_code == 404


def test_finish_gives_xp_once_and_unlocks_achievements():
    a, b = user("FeedE"), user("FeedF")
    gid = publish(a)
    c.post(f"/games/{gid}/start", headers=b)
    r = c.post(f"/games/{gid}/finish", headers=b).json()
    assert r["first_time"] and r["xp_gained"] == 30                      # +30 за первое прохождение (+5 за открытие дали в start)
    again = c.post(f"/games/{gid}/finish", headers=b).json()
    assert not again["first_time"] and again["xp_gained"] == 0           # повтор награды не даёт
    me = c.get("/me", headers=b).json()
    assert me["counts"]["completed"] == 1 and me["level"] >= 1
    assert c.get("/me", headers=a).json()["counts"]["published"] == 1
    assert next(x for x in c.get("/me", headers=a).json()["achievements"] if x["id"] == "first_quest")["done"]


def test_level_grows_with_xp():
    h = user("FeedG")
    for i in range(3):
        publish(h)
    me = c.get("/me", headers=h).json()
    assert me["xp"] == 120 and me["level"] == 2 and me["xp_in_level"] == 20
    assert any(a["id"] == "author" and a["done"] for a in me["achievements"])


def test_bad_teaser_or_ending_is_not_published():
    h = user("FeedH")
    q = main.fallback_quest("космос", "normal")
    for field in ("teaser", "ending"):
        bad = q.model_copy(update={field: "пиши мне в telegram"})
        assert validate_quest(bad)
        assert c.post("/games", json={"quest": bad.model_dump()}, headers=h).status_code == 400
    bad = q.model_copy(update={"trophy": "ab"})
    assert validate_quest(bad)


def test_old_single_game_still_opens_as_quest():
    h = user("FeedI")
    gid = c.post("/games", json={"game": main.GameSpec(title="Старая").model_dump()}, headers=h).json()["id"]
    item = next(x for x in c.get("/games", headers=h).json()["games"] if x["id"] == gid)
    assert item["levels"] == 1
    assert len(c.get(f"/games/{gid}", headers=h).json()["game"]["levels"]) == 1


def test_model_without_teaser_gets_default_texts():
    q = main.Quest(title="Т", intro="Завязка истории", levels=[main.GameSpec()])
    main.fill_quest_texts(q)
    assert q.teaser == "Завязка истории" and q.ending

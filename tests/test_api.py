"""Запуск из backend/:  pip install pytest httpx && pytest -q ../tests  (DB во временном файле)"""
import os, sys, tempfile
os.environ["DB_PATH"] = os.path.join(tempfile.mkdtemp(), "t.db")
sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "backend"))
from fastapi.testclient import TestClient
import main
from schema import GameSpec

main.REGISTER_LIMIT = 10_000
c = TestClient(main.app)

def user(nick):
    r = c.post("/register", json={"nickname": nick, "avatar": "🦊"})
    assert r.status_code == 200, r.text
    return {"Authorization": "Bearer " + r.json()["token"]}

def test_register_rejects_contacts_and_duplicates():
    assert c.post("/register", json={"nickname": "a@b.ru"}).status_code == 400
    user("Kid1")
    assert c.post("/register", json={"nickname": "kid1"}).status_code == 409

def test_generator_failure_is_handled(monkeypatch):
    def boom(p): raise RuntimeError("down")
    monkeypatch.setattr(main, "ask_model", boom)
    r = c.post("/generate", json={"prompt": "космос"}, headers=user("Kid2"))
    assert r.status_code == 200 and r.json()["fallback"] is True

def test_two_prompts_two_games(monkeypatch):
    monkeypatch.setattr(main, "ask_model", lambda p: GameSpec(title=p, template="jumper" if "кот" in p else "dodger"))
    h = user("Kid3")
    a = c.post("/generate", json={"prompt": "кот"}, headers=h).json()["game"]
    b = c.post("/generate", json={"prompt": "ракета"}, headers=h).json()["game"]
    assert a["template"] != b["template"]

def test_edit_fallback_changes_difficulty(monkeypatch):
    def boom(s, p): raise RuntimeError
    monkeypatch.setattr(main, "ask_edit", boom)
    g = GameSpec().model_dump()
    r = c.post("/edit", json={"game": g, "phrase": "сделай сложнее"}, headers=user("Kid4")).json()
    assert r["changed"] and r["game"]["enemy"]["count"] == g["enemy"]["count"] + 1

def test_publish_and_other_user_sees_game():
    a, b = user("Kid5"), user("Kid6")
    gid = c.post("/games", json={"game": GameSpec(title="Моя").model_dump()}, headers=a).json()["id"]
    assert any(x["id"] == gid for x in c.get("/games", headers=b).json()["games"])
    assert c.get(f"/games/{gid}", headers=b).status_code == 200

def test_bad_content_not_published():
    h = user("Kid7")
    for t in ["пиши в telegram", "сайт vk.com", "убить всех", "звони 89001234567"]:
        assert c.post("/games", json={"game": GameSpec(title=t).model_dump()}, headers=h).status_code == 400

def test_requires_auth():
    assert c.get("/games").status_code == 401


# ---------- квесты ----------
def _fake_quest(prompt, difficulty):
    kinds = ["collector", "jumper", "dodger"]
    return main.Quest(title=prompt[:20], intro="Начало",
                      levels=[main.apply_difficulty(GameSpec(template=k, title=f"{prompt} {i}", story=f"Шаг {i}"), difficulty, i)
                              for i, k in enumerate(kinds)])

def test_quest_chain_and_difficulty(monkeypatch):
    monkeypatch.setattr(main, "ask_quest", _fake_quest)
    h = user("Kid8")
    easy = c.post("/quest", json={"prompt": "космос", "difficulty": "easy"}, headers=h).json()["game"]
    hard = c.post("/quest", json={"prompt": "космос", "difficulty": "hard"}, headers=h).json()["game"]
    assert len(easy["levels"]) == 3 and len({l["template"] for l in easy["levels"]}) == 3
    assert easy["levels"][0]["lives"] > hard["levels"][0]["lives"]
    assert hard["levels"][2]["goal"] > hard["levels"][0]["goal"]

def test_quest_fallback_and_publish_roundtrip(monkeypatch):
    def boom(p, d): raise RuntimeError
    monkeypatch.setattr(main, "ask_quest", boom)
    a, b = user("Kid9"), user("Kid10")
    r = c.post("/quest", json={"prompt": "пицца и динозавры"}, headers=a).json()
    assert r["fallback"] and len(r["game"]["levels"]) == 3
    gid = c.post("/games", json={"quest": r["game"]}, headers=a).json()["id"]
    got = c.get(f"/games/{gid}", headers=b).json()["game"]
    assert len(got["levels"]) == 3

def test_bad_story_blocks_quest_publish():
    q = {"title": "Ок", "levels": [GameSpec(story="пиши в telegram").model_dump()]}
    assert c.post("/games", json={"quest": q}, headers=user("Kid11")).status_code == 400

def test_old_single_game_is_served_as_quest():
    h = user("Kid12")
    gid = c.post("/games", json={"game": GameSpec(title="Старая").model_dump()}, headers=h).json()["id"]
    assert len(c.get(f"/games/{gid}", headers=h).json()["game"]["levels"]) == 1

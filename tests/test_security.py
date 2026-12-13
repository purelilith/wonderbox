"""Защита: модерация рисунков, размер запроса, токены, обход фильтра."""
import base64, io, os, sys, tempfile
os.environ.setdefault("DB_PATH", os.path.join(tempfile.mkdtemp(), "s.db"))
sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "backend"))
from fastapi.testclient import TestClient
from PIL import Image
import db, main
from moderation import check_text
from schema import GameSpec

c = TestClient(main.app)


def png(color):
    b = io.BytesIO(); Image.new("RGBA", (32, 32), color).save(b, "PNG")
    return "data:image/png;base64," + base64.b64encode(b.getvalue()).decode()


def user(nick):
    main.REGISTER_LIMIT = 10_000
    r = c.post("/register", json={"nickname": nick, "avatar": "🦊"})
    return {"Authorization": "Bearer " + r.json()["token"]}


def quest(color):
    return {"title": "Моя", "levels": [GameSpec().model_dump()], "art": {"enemy": png(color)}}


def test_drawings_are_moderated(monkeypatch):
    monkeypatch.setattr(main, "IMAGE_MODERATION", True)
    h = user("Sec1")
    for answer, code, color in (("НЕЛЬЗЯ", 400, "red"), ("не знаю", 400, "blue"), ("МОЖНО.", 200, "green")):
        monkeypatch.setattr(main, "_ask_vision", lambda *a, answer=answer: answer)
        assert c.post("/games", json={"quest": quest(color)}, headers=h).status_code == code

    def down(*a):
        raise RuntimeError("no network")
    monkeypatch.setattr(main, "_ask_vision", down)
    assert c.post("/games", json={"quest": quest("black")}, headers=h).status_code == 503


def test_body_limit_and_hashed_token():
    assert c.post("/register", content=b"x" * 3_000_000).status_code == 413
    token = user("Sec2")["Authorization"][7:]
    with db.conn() as con:
        assert con.execute("SELECT 1 FROM users WHERE token = ?", (token,)).fetchone() is None


def test_lookalike_letters():
    assert check_text("yбить")            # первая буква латинская
    assert check_text("космос и ракета") is None


BAD_PHRASES = ["пьем водку и курим сигареты", "зарезать ножом", "стрелять из автомата по людям", "голая тетя",
               "ПЬЁМ ВОДКУ", "нарисуй пиво", "дядя с сигаретой", "yбить всех", "голые люди на пляже"]
OK_PHRASES = ["курица и цыплята", "ножка стола", "пьеса про зайца", "виноград и гранат", "травка и цветы",
              "стрела и лук рыцаря", "игра про замок и дракона", "мечтаю о победе", "кот ловит рыбок", "голая ветка зимой",
              "игровой автоматический робот"]


def test_bad_phrases_are_blocked():
    for p in BAD_PHRASES:
        assert check_text(p), p


def test_harmless_phrases_are_not_blocked():
    for p in OK_PHRASES:
        assert check_text(p) is None, p

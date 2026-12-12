"""Хранилище на SQLite: один файл data.db рядом с сервером. Ставить ничего не нужно."""
import hashlib
import os
import secrets
import sqlite3
import time
from contextlib import contextmanager

DB_PATH = os.getenv("DB_PATH", os.path.join(os.path.dirname(os.path.abspath(__file__)), "data.db"))


@contextmanager
def conn():
    c = sqlite3.connect(DB_PATH)
    c.row_factory = sqlite3.Row
    try:
        yield c
        c.commit()
    finally:
        c.close()


def _hash(token: str) -> str:
    """В базе лежит только отпечаток: утечка файла не даст войти под чужим ником."""
    return "sha256:" + hashlib.sha256(token.encode()).hexdigest()


def init():
    with conn() as c:
        c.executescript(
            """
            CREATE TABLE IF NOT EXISTS users (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                nickname TEXT NOT NULL,
                nick_key TEXT NOT NULL UNIQUE,
                avatar TEXT NOT NULL,
                token TEXT NOT NULL UNIQUE,
                created_at REAL NOT NULL
            );
            CREATE TABLE IF NOT EXISTS games (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                user_id INTEGER NOT NULL,
                title TEXT NOT NULL,
                template TEXT NOT NULL,
                hero_emoji TEXT NOT NULL,
                spec TEXT NOT NULL,
                thumb TEXT,
                created_at REAL NOT NULL
            );
            CREATE TABLE IF NOT EXISTS likes (
                user_id INTEGER NOT NULL, game_id INTEGER NOT NULL,
                PRIMARY KEY (user_id, game_id)
            );
            CREATE TABLE IF NOT EXISTS saves (
                user_id INTEGER NOT NULL, game_id INTEGER NOT NULL,
                PRIMARY KEY (user_id, game_id)
            );
            -- один ребёнок = одна запись на квест: started (открыл) и done (прошёл до финала)
            CREATE TABLE IF NOT EXISTS plays (
                user_id INTEGER NOT NULL, game_id INTEGER NOT NULL,
                done INTEGER NOT NULL DEFAULT 0, started_at REAL NOT NULL,
                PRIMARY KEY (user_id, game_id)
            );
            """
        )
        # старые записи с открытыми токенами переводим в отпечатки (входить заново не нужно)
        for row in c.execute("SELECT id, token FROM users WHERE token NOT LIKE 'sha256:%'").fetchall():
            c.execute("UPDATE users SET token = ? WHERE id = ?", (_hash(row["token"]), row["id"]))


def create_user(nickname: str, avatar: str) -> str:
    token = secrets.token_urlsafe(24)
    try:
        with conn() as c:
            c.execute(
                "INSERT INTO users(nickname, nick_key, avatar, token, created_at) VALUES (?,?,?,?,?)",
                (nickname, nickname.lower().replace("ё", "е"), avatar, _hash(token), time.time()),
            )
    except sqlite3.IntegrityError:
        raise ValueError("taken")
    return token


def user_by_token(token: str):
    with conn() as c:
        return c.execute("SELECT * FROM users WHERE token = ?", (_hash(token),)).fetchone()


def add_game(user_id, title, template, hero_emoji, spec_json, thumb) -> int:
    with conn() as c:
        cur = c.execute(
            "INSERT INTO games(user_id, title, template, hero_emoji, spec, thumb, created_at) VALUES (?,?,?,?,?,?,?)",
            (user_id, title, template, hero_emoji, spec_json, thumb, time.time()),
        )
        return cur.lastrowid


def list_games(limit: int):
    with conn() as c:
        return c.execute(
            """SELECT g.id, g.title, g.template, g.hero_emoji, g.thumb, u.nickname, u.avatar
               FROM games g JOIN users u ON u.id = g.user_id
               ORDER BY g.id DESC LIMIT ?""",
            (limit,),
        ).fetchall()


def get_game(game_id: int):
    with conn() as c:
        return c.execute(
            """SELECT g.id, g.title, g.spec, u.nickname, u.avatar
               FROM games g JOIN users u ON u.id = g.user_id WHERE g.id = ?""",
            (game_id,),
        ).fetchone()


# ---------- лента, лайки, избранное, прохождения ----------
_COUNTS = """
    (SELECT COUNT(*) FROM likes l WHERE l.game_id = g.id) AS likes,
    (SELECT COUNT(*) FROM saves s WHERE s.game_id = g.id) AS saves,
    (SELECT COUNT(*) FROM plays p WHERE p.game_id = g.id) AS plays,
    EXISTS(SELECT 1 FROM likes l WHERE l.game_id = g.id AND l.user_id = :uid) AS liked,
    EXISTS(SELECT 1 FROM saves s WHERE s.game_id = g.id AND s.user_id = :uid) AS saved
"""


def feed(uid: int, scope: str, limit: int, offset: int, seed: int = 0):
    """scope: all (общая лента) | mine (мои игры) | saved (избранное)."""
    where = {"all": "1=1", "mine": "g.user_id = :uid",
             "saved": "g.id IN (SELECT game_id FROM saves WHERE user_id = :uid)"}[scope]
    # seed = 0: новые сверху; иначе «случайный» порядок, одинаковый для одного seed (страницы не повторяются)
    order = "g.id DESC" if seed == 0 or scope != "all" else "((g.id * ((:seed % 9973) + 1) * 2654435761 + :seed) % 1000003), g.id"
    with conn() as c:
        return c.execute(
            f"""SELECT g.id, g.title, g.template, g.hero_emoji, g.thumb, g.spec, u.nickname, u.avatar, {_COUNTS}
                FROM games g JOIN users u ON u.id = g.user_id
                WHERE {where} ORDER BY {order} LIMIT :limit OFFSET :offset""",
            {"uid": uid, "limit": limit, "offset": offset, "seed": seed},
        ).fetchall()


def game_detail(game_id: int, uid: int):
    with conn() as c:
        return c.execute(
            f"""SELECT g.id, g.title, g.spec, g.thumb, u.nickname, u.avatar, {_COUNTS}
                FROM games g JOIN users u ON u.id = g.user_id WHERE g.id = :gid""",
            {"uid": uid, "gid": game_id},
        ).fetchone()


def game_exists(game_id: int) -> bool:
    with conn() as c:
        return c.execute("SELECT 1 FROM games WHERE id = ?", (game_id,)).fetchone() is not None


def toggle(table: str, uid: int, game_id: int) -> bool:
    """Ставит/снимает лайк или закладку. Возвращает новое состояние (True = стоит)."""
    assert table in ("likes", "saves")
    with conn() as c:
        if c.execute(f"SELECT 1 FROM {table} WHERE user_id = ? AND game_id = ?", (uid, game_id)).fetchone():
            c.execute(f"DELETE FROM {table} WHERE user_id = ? AND game_id = ?", (uid, game_id))
            return False
        c.execute(f"INSERT INTO {table}(user_id, game_id) VALUES (?, ?)", (uid, game_id))
        return True


def count(table: str, game_id: int) -> int:
    assert table in ("likes", "saves", "plays")
    with conn() as c:
        return c.execute(f"SELECT COUNT(*) FROM {table} WHERE game_id = ?", (game_id,)).fetchone()[0]


def mark_started(uid: int, game_id: int) -> None:
    with conn() as c:
        c.execute("INSERT OR IGNORE INTO plays(user_id, game_id, done, started_at) VALUES (?,?,0,?)",
                  (uid, game_id, time.time()))


def mark_done(uid: int, game_id: int) -> bool:
    """True, если это ПЕРВОЕ прохождение этого квеста этим ребёнком (за повторы награды нет)."""
    mark_started(uid, game_id)
    with conn() as c:
        cur = c.execute("UPDATE plays SET done = 1 WHERE user_id = ? AND game_id = ? AND done = 0", (uid, game_id))
        return cur.rowcount > 0


def profile_counts(uid: int) -> dict:
    with conn() as c:
        one = lambda q: c.execute(q, (uid,)).fetchone()[0]
        return {
            "published": one("SELECT COUNT(*) FROM games WHERE user_id = ?"),
            "played": one("SELECT COUNT(*) FROM plays WHERE user_id = ?"),
            "completed": one("SELECT COUNT(*) FROM plays WHERE user_id = ? AND done = 1"),
            "saved": one("SELECT COUNT(*) FROM saves WHERE user_id = ?"),
            "likes_received": one("SELECT COUNT(*) FROM likes WHERE game_id IN (SELECT id FROM games WHERE user_id = ?)"),
        }


def update_game(game_id, user_id, title, template, hero_emoji, spec_json, thumb) -> bool:
    with conn() as c:
        cur = c.execute(
            "UPDATE games SET title=?, template=?, hero_emoji=?, spec=?, thumb=? WHERE id=? AND user_id=?",
            (title, template, hero_emoji, spec_json, thumb, game_id, user_id),
        )
        return cur.rowcount > 0
"""Хранилище на SQLite: один файл data.db рядом с сервером. Ставить ничего не нужно."""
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
            """
        )


def create_user(nickname: str, avatar: str) -> str:
    token = secrets.token_urlsafe(24)
    try:
        with conn() as c:
            c.execute(
                "INSERT INTO users(nickname, nick_key, avatar, token, created_at) VALUES (?,?,?,?,?)",
                (nickname, nickname.lower().replace("ё", "е"), avatar, token, time.time()),
            )
    except sqlite3.IntegrityError:
        raise ValueError("taken")
    return token


def user_by_token(token: str):
    with conn() as c:
        return c.execute("SELECT * FROM users WHERE token = ?", (token,)).fetchone()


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

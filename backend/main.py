import base64
import io
import json
import os
import random
import re
import threading
import time
from collections import defaultdict
from typing import Optional

from dotenv import load_dotenv
from fastapi import Depends, FastAPI, Header, HTTPException, Request
from fastapi.middleware.cors import CORSMiddleware
from gigachat import GigaChat
from gigachat.models import Chat, Messages, MessagesRole
from PIL import Image
from pydantic import BaseModel, Field

import db
from moderation import check_nickname, check_text, sprite_thumb, validate_spec
from prompts import SYSTEM_EDIT_PROMPT, SYSTEM_PROMPT
from schema import GameSpec

load_dotenv()

MODEL = os.getenv("GIGACHAT_MODEL", "GigaChat")
VISION_MODEL = os.getenv("GIGACHAT_VISION_MODEL", MODEL)
CREDENTIALS = os.getenv("GIGACHAT_CREDENTIALS")
SCOPE = os.getenv("GIGACHAT_SCOPE", "GIGACHAT_API_PERS")
USE_VISION = os.getenv("USE_VISION") == "1"   # по умолчанию выключено

GEN_LIMIT = int(os.getenv("GEN_LIMIT", "10"))          # генераций и правок в минуту на одного ребёнка
PUBLISH_LIMIT = int(os.getenv("PUBLISH_LIMIT", "5"))   # публикаций в минуту
REGISTER_LIMIT = int(os.getenv("REGISTER_LIMIT", "10"))  # регистраций в минуту с одного адреса

PNG_PREFIX = "data:image/png;base64,"
ANIMALS = ["🦊", "🐼", "🐸", "🐙", "🦄", "🐯", "🐵", "🐰", "🐶", "🐱", "🦁", "🐧"]

app = FastAPI(title="Game Maker API")
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["*"],
    allow_headers=["*"],
)

db.init()


# ---------- лимиты вызовов ----------
_hits = defaultdict(list)
_lock = threading.Lock()


def rate_limit(who, action: str, limit: int, window: int = 60):
    """Не больше `limit` действий за `window` секунд. Иначе ошибка 429."""
    key = f"{who}:{action}"
    now = time.time()
    with _lock:
        recent = [t for t in _hits[key] if now - t < window]
        if len(recent) >= limit:
            _hits[key] = recent
            raise HTTPException(429, "Ой, слишком быстро! Подожди минутку ⏳")
        recent.append(now)
        _hits[key] = recent


# ---------- вход по нику ----------
def current_user(authorization: Optional[str] = Header(None)):
    if not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(401, "Нужно войти")
    user = db.user_by_token(authorization[7:])
    if user is None:
        raise HTTPException(401, "Нужно войти заново")
    return user


class RegisterRequest(BaseModel):
    nickname: str = Field(..., max_length=32)
    avatar: str = Field("🦊", max_length=8)


@app.post("/register")
def register(req: RegisterRequest, request: Request):
    rate_limit(request.client.host if request.client else "?", "register", REGISTER_LIMIT)
    nick = req.nickname.strip()
    reason = check_nickname(nick)
    if reason:
        raise HTTPException(400, reason)
    if req.avatar not in ANIMALS:
        raise HTTPException(400, "Выбери зверя из списка 🐾")
    try:
        token = db.create_user(nick, req.avatar)
    except ValueError:
        raise HTTPException(409, "Этот ник уже занят, придумай другой")
    return {"token": token, "nickname": nick, "avatar": req.avatar}


# ---------- работа с моделью ----------
class GenerateRequest(BaseModel):
    prompt: str = Field("", max_length=200)
    sprite: Optional[str] = Field(None, max_length=300_000)  # рисунок героя (PNG data URL)


class EditRequest(BaseModel):
    game: GameSpec
    phrase: str = Field(..., max_length=200)


class GenerateResponse(BaseModel):
    game: GameSpec
    fallback: bool = False          # True, если модель не сработала
    message: Optional[str] = None   # понятное ребёнку сообщение
    changed: bool = True            # для /edit: изменилось ли что-то


def extract_json(text: str) -> dict:
    """Достаёт JSON из ответа модели, даже если она обернула его в ```."""
    text = re.sub(r"```(?:json)?", "", text).strip()
    start, end = text.find("{"), text.rfind("}")
    if start == -1 or end == -1:
        raise ValueError("в ответе нет JSON")
    return json.loads(text[start : end + 1])


def fallback_spec(prompt: str) -> GameSpec:
    title = prompt.strip()[:30] or "Моя игра"
    if check_text(title):
        title = "Моя игра"
    return GameSpec(
        template=random.choice(["collector", "jumper", "dodger", "flyer"]),
        title=title,
    )


def _client(model: str, timeout: float) -> GigaChat:
    if not CREDENTIALS:
        raise ValueError("Не задан GIGACHAT_CREDENTIALS в .env")
    return GigaChat(
        credentials=CREDENTIALS,
        scope=SCOPE,
        model=model,
        timeout=timeout,
        verify_ssl_certs=False,
    )


def _ask_spec(system_prompt: str, user_text: str) -> GameSpec:
    last_error: Optional[Exception] = None
    for attempt in range(2):  # одна повторная попытка, если модель выдала мусор
        with _client(MODEL, 20.0) as giga:
            reply = giga.chat(
                Chat(
                    messages=[
                        Messages(role=MessagesRole.SYSTEM, content=system_prompt),
                        Messages(role=MessagesRole.USER, content=user_text),
                    ],
                    temperature=0.7 if attempt == 0 else 0.2,
                    max_tokens=600,
                )
            )
        try:
            return GameSpec.model_validate(extract_json(reply.choices[0].message.content))
        except Exception as e:
            last_error = e
            print("bad model answer, attempt", attempt + 1, type(e).__name__)
    raise last_error or ValueError("model failed")


def ask_model(prompt: str) -> GameSpec:
    spec = _ask_spec(SYSTEM_PROMPT, prompt)
    spec.hero.sprite = None  # спрайт модель выдумывать не должна
    return spec


def ask_edit(spec: GameSpec, phrase: str) -> GameSpec:
    sprite = spec.hero.sprite
    clean = spec.model_copy(deep=True)
    clean.hero.sprite = None  # рисунок модели не отправляем: он тяжёлый и ей не нужен
    new = _ask_spec(SYSTEM_EDIT_PROMPT, f"Текущая игра:\n{clean.model_dump_json()}\n\nПросьба ребёнка: {phrase}")
    new.hero.sprite = sprite  # возвращаем рисунок на место
    return new


def simple_edit(spec: GameSpec, phrase: str):
    """Запасная правка без нейросети: понимает несколько простых слов."""
    t = phrase.lower()
    s = spec.model_copy(deep=True)
    harder = any(w in t for w in ("быстр", "сложн", "трудн", "хардкор", "жестч"))
    easier = any(w in t for w in ("медлен", "легч", "проще", "полегч", "легк"))
    if harder and not easier:
        s.enemy.speed = round(min(3.0, s.enemy.speed * 1.25), 2)
        s.enemy.count = min(8, s.enemy.count + 1)
        s.goal = min(50, s.goal + 2)
    elif easier and not harder:
        s.enemy.speed = round(max(0.3, s.enemy.speed * 0.8), 2)
        s.enemy.count = max(1, s.enemy.count - 1)
        s.goal = max(3, s.goal - 2)
    else:
        return spec, False
    return s, True


def describe_drawing(data_url: str) -> Optional[str]:
    """Спрашивает у модели, что нарисовано. Любая ошибка -> None (игра просто без описания)."""
    if not USE_VISION or not data_url.startswith(PNG_PREFIX):
        return None
    try:
        png = base64.b64decode(data_url[len(PNG_PREFIX):])
        img = Image.open(io.BytesIO(png)).convert("RGBA")
        white = Image.new("RGBA", img.size, "white")   # прозрачность -> белый фон
        white.alpha_composite(img)
        buf = io.BytesIO()
        white.convert("RGB").save(buf, format="JPEG", quality=85)

        with _client(VISION_MODEL, 30.0) as giga:
            uploaded = giga.upload_file(("hero.jpg", buf.getvalue(), "image/jpeg"))
            try:
                reply = giga.chat(
                    Chat(
                        messages=[
                            Messages(
                                role=MessagesRole.USER,
                                content="Что нарисовано на картинке? Ответь одним-двумя словами по-русски, "
                                        "например: дракон, кот, ракета.",
                                attachments=[uploaded.id_],
                            )
                        ],
                        temperature=0.2,
                        max_tokens=30,
                    )
                )
                text = reply.choices[0].message.content.strip()
            finally:
                try:
                    giga.delete_file(uploaded.id_)
                except Exception:
                    pass
        return text[:60] or None
    except Exception as e:
        print("vision failed:", type(e).__name__)
        return None


# ---------- маршруты ----------
@app.get("/health")
def health():
    return {"ok": True}


@app.post("/validate", response_model=GameSpec)
def validate(spec: GameSpec):
    return spec


@app.post("/generate", response_model=GenerateResponse)
def generate(req: GenerateRequest, user=Depends(current_user)):
    rate_limit(user["id"], "gen", GEN_LIMIT)
    prompt = req.prompt.strip()

    if prompt:
        reason = check_text(prompt)
        if reason:
            return GenerateResponse(game=fallback_spec(""), fallback=True, message=reason)

    if req.sprite:
        desc = describe_drawing(req.sprite)
        if desc and not check_text(desc):
            prompt = f"{prompt}. Герой игры: {desc}" if prompt else f"Игра про героя: {desc}"
        elif not prompt:
            prompt = "весёлая игра про моего героя"

    if not prompt:
        return GenerateResponse(game=fallback_spec(""), fallback=True, message="Расскажи, какую игру придумать 🙂")
    try:
        return GenerateResponse(game=ask_model(prompt), fallback=False)
    except Exception as e:
        print("generate failed:", type(e).__name__)  # только тип ошибки, без секретов
        return GenerateResponse(
            game=fallback_spec(prompt),
            fallback=True,
            message="Нейросеть задумалась, вот запасная игра. Можно попробовать ещё раз 🔁",
        )


@app.post("/edit", response_model=GenerateResponse)
def edit(req: EditRequest, user=Depends(current_user)):
    rate_limit(user["id"], "gen", GEN_LIMIT)
    phrase = req.phrase.strip()
    reason = check_text(phrase)
    if reason:
        return GenerateResponse(game=req.game, fallback=True, message=reason, changed=False)
    try:
        return GenerateResponse(game=ask_edit(req.game, phrase), fallback=False)
    except Exception as e:
        print("edit failed:", type(e).__name__)
        new, changed = simple_edit(req.game, phrase)
        message = "Нейросеть не ответила, я поменял сам 🔧" if changed else "Не получилось поменять. Скажи по-другому 🙂"
        return GenerateResponse(game=new, fallback=True, message=message, changed=changed)


class PublishRequest(BaseModel):
    game: GameSpec


@app.post("/games")
def publish(req: PublishRequest, user=Depends(current_user)):
    rate_limit(user["id"], "publish", PUBLISH_LIMIT)
    reason = validate_spec(req.game)
    if reason:
        raise HTTPException(400, reason)
    thumb = None
    if req.game.hero.sprite:
        try:
            thumb = sprite_thumb(req.game.hero.sprite)
        except ValueError:
            raise HTTPException(400, "Рисунок героя не подходит 🖍")
    game_id = db.add_game(
        user["id"], req.game.title, req.game.template, req.game.hero.emoji,
        req.game.model_dump_json(), thumb,
    )
    return {"id": game_id}


@app.get("/games")
def list_games(limit: int = 30, user=Depends(current_user)):
    rows = db.list_games(max(1, min(limit, 50)))
    return {
        "games": [
            {
                "id": r["id"], "title": r["title"], "template": r["template"],
                "hero": r["hero_emoji"], "thumb": r["thumb"],
                "author": r["nickname"], "avatar": r["avatar"],
            }
            for r in rows
        ]
    }


@app.get("/games/{game_id}")
def get_game(game_id: int, user=Depends(current_user)):
    row = db.get_game(game_id)
    if row is None:
        raise HTTPException(404, "Такой игры нет")
    return {
        "id": row["id"], "title": row["title"],
        "author": row["nickname"], "avatar": row["avatar"],
        "game": json.loads(row["spec"]),
    }

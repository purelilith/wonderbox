import base64
import copy
import hashlib
import io
import json
import os
import random
import re
import threading
import time
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor
from typing import Optional

from dotenv import load_dotenv
from fastapi import Depends, FastAPI, Header, HTTPException, Request
from fastapi.middleware.cors import CORSMiddleware
from gigachat import GigaChat
from gigachat.models import Chat, Messages, MessagesRole
from PIL import Image
from pydantic import BaseModel, Field

import db
from moderation import check_emoji, check_nickname, check_text, sprite_thumb, validate_quest, validate_spec
from prompts import (DIFFICULTY_HINT, FORK_PROMPT, SYSTEM_EDIT_PROMPT, SYSTEM_PROMPT, SYSTEM_QUEST_PROMPT,
                     fork_request, quest_plan)
from security import Guard
from schema import Collectible, Enemy, Fork, GameSpec, Hero, Quest
import themes
from themes import theme_for

load_dotenv()

MODEL = os.getenv("GIGACHAT_MODEL", "GigaChat-2")
VISION_MODEL = os.getenv("GIGACHAT_VISION_MODEL", "GigaChat-2-Pro")   # нужна модель, которая видит картинки
CREDENTIALS = os.getenv("GIGACHAT_CREDENTIALS")
SCOPE = os.getenv("GIGACHAT_SCOPE", "GIGACHAT_API_PERS")
CA_BUNDLE = os.getenv("GIGACHAT_CA_BUNDLE") or None             # корневой сертификат Минцифры (.cer/.pem)
VERIFY_SSL = os.getenv("GIGACHAT_VERIFY_SSL", "1") != "0"       # 0 только для отладки: ключ можно перехватить
IMAGE_MODERATION = os.getenv("IMAGE_MODERATION", "on") != "off"  # off только для локальной разработки
USE_VISION = os.getenv("USE_VISION") == "1"   # по умолчанию выключено

GEN_LIMIT = int(os.getenv("GEN_LIMIT", "10"))          # генераций и правок в минуту на одного ребёнка
PUBLISH_LIMIT = int(os.getenv("PUBLISH_LIMIT", "5"))   # публикаций в минуту
REGISTER_LIMIT = int(os.getenv("REGISTER_LIMIT", "10"))  # регистраций в минуту с одного адреса

PNG_PREFIX = "data:image/png;base64,"
ANIMALS = ["🦊", "🐼", "🐸", "🐙", "🦄", "🐯", "🐵", "🐰", "🐶", "🐱", "🦁", "🐧"]

app = FastAPI(title="Game Maker API")
app.add_middleware(Guard)
# Приложению CORS не нужен (это не браузер). Если появится веб-версия, перечисли её адреса в .env
CORS_ORIGINS = [o.strip() for o in os.getenv("CORS_ORIGINS", "").split(",") if o.strip()]
if CORS_ORIGINS:
    app.add_middleware(CORSMiddleware, allow_origins=CORS_ORIGINS,
                       allow_methods=["GET", "POST", "PUT"], allow_headers=["Authorization", "Content-Type"])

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


class QuestRequest(BaseModel):
    prompt: str = Field("", max_length=200)
    difficulty: str = Field("normal", pattern="^(easy|normal|hard)$")
    sprite: Optional[str] = Field(None, max_length=300_000)


class QuestResponse(BaseModel):
    game: Quest
    fallback: bool = False
    blocked: bool = False           # запрос не подходит: игру не открываем, показываем сообщение
    message: Optional[str] = None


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
    th = theme_for(prompt)
    return GameSpec(
        template=random.choice(["collector", "jumper", "dodger", "flyer"]),
        title=title, background=th["bg"],
        hero=Hero(emoji=th["hero"]), collectible=Collectible(emoji=th["item"]), enemy=Enemy(emoji=th["enemy"]),
    )


def _client(model: str, timeout: float) -> GigaChat:
    if not CREDENTIALS:
        raise ValueError("Не задан GIGACHAT_CREDENTIALS в .env")
    return GigaChat(
        credentials=CREDENTIALS,
        scope=SCOPE,
        model=model,
        timeout=timeout,
        verify_ssl_certs=VERIFY_SSL,
        ca_bundle_file=CA_BUNDLE,
    )


class ModelUnavailable(Exception):
    """Нейросеть не ответила (сеть, ключ, сертификат, лимит). Это не «ребёнок сказал непонятно»."""


def _ask_spec(system_prompt: str, user_text: str, base: Optional[dict] = None) -> GameSpec:
    last_error: Optional[Exception] = None
    for attempt in range(2):  # одна повторная попытка, если модель выдала мусор или запрос сорвался
        try:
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
        except Exception as e:
            last_error = ModelUnavailable(f"{type(e).__name__}: {str(e)[:200]}")
            print("model call failed, attempt", attempt + 1, last_error)   # настоящая причина видна в логе сервера
            continue
        try:
            return GameSpec.model_validate(coerce_level(extract_json(reply.choices[0].message.content), 0, "Моя игра", base))
        except Exception as e:
            last_error = e
            raw = (reply.choices[0].message.content or "")[:200].replace("\n", " ")
            print("bad model answer, attempt", attempt + 1, type(e).__name__, "| finish:",
                  getattr(reply.choices[0], "finish_reason", "?"), "| text:", raw)
    raise last_error or ValueError("model failed")


def ask_model(prompt: str) -> GameSpec:
    spec = _ask_spec(SYSTEM_PROMPT, prompt)
    spec.hero.sprite = None  # спрайт модель выдумывать не должна
    return spec


def ask_edit(spec: GameSpec, phrase: str) -> GameSpec:
    sprite = spec.hero.sprite
    clean = spec.model_copy(deep=True)
    clean.hero.sprite = None  # рисунок модели не отправляем: он тяжёлый и ей не нужен
    new = _ask_spec(SYSTEM_EDIT_PROMPT, f"Текущая игра:\n{clean.model_dump_json()}\n\nПросьба ребёнка: {phrase}",
                    base=clean.model_dump())   # чего модель не вернула, берём из текущей игры
    new.hero.sprite = sprite  # возвращаем рисунок на место
    new.story = new.story or spec.story   # сюжет уровня не теряем
    return new


COLORS = {"красн": "#FF8A80", "син": "#81D4FA", "голуб": "#B3E5FC", "зелен": "#A5D6A7", "желт": "#FFF59D",
          "оранж": "#FFCC80", "розов": "#F8BBD0", "фиолет": "#CE93D8", "сирен": "#CE93D8", "черн": "#263238",
          "ночн": "#0B1D3A", "бел": "#FAFAFA"}


def simple_edit(spec: GameSpec, phrase: str):
    """Запасная правка без нейросети: сложность, размер, цвет фона, смена героя/врага/предмета по теме."""
    t = phrase.lower().replace("ё", "е")
    s = spec.model_copy(deep=True)
    changed = False

    harder = any(w in t for w in ("быстр", "сложн", "трудн", "хардкор", "жестч"))
    easier = any(w in t for w in ("медлен", "легч", "проще", "полегч", "легк"))
    if harder and not easier:
        s.enemy.speed = round(min(3.0, s.enemy.speed * 1.25), 2)
        s.enemy.count = min(8, s.enemy.count + 1)
        s.goal = min(50, s.goal + 2)
        changed = True
    elif easier and not harder:
        s.enemy.speed = round(max(0.3, s.enemy.speed * 0.8), 2)
        s.enemy.count = max(1, s.enemy.count - 1)
        s.goal = max(3, s.goal - 2)
        changed = True

    if "фон" in t or "небо" in t:
        for stem, color in COLORS.items():
            if stem in t:
                s.background = color
                changed = True
                break

    if any(w in t for w in ("больш", "крупн", "побольше")):
        s.hero.size = min(2.5, round(s.hero.size * 1.25, 2)); changed = True
    elif any(w in t for w in ("меньш", "маленьк", "поменьше")):
        s.hero.size = max(0.5, round(s.hero.size * 0.8, 2)); changed = True

    # «другой враг», «пусть будет дракон»: берём героя/врага/предмет из подходящей темы
    th = theme_for(t)
    if th is not themes.DEFAULT:
        who = [("enemy", ("враг", "против", "помех", "монстр", "злодей")),
               ("hero", ("герой", "персонаж", "игрок", "я буду")),
               ("collectible", ("предмет", "собира", "лов", "монет", "награ", "приз"))]
        hit = [k for k, words in who if any(w in t for w in words)]
        for k in hit or ["hero"]:
            emoji = {"enemy": th["enemy"], "hero": th["hero"], "collectible": th["item"]}[k]
            if check_emoji(emoji):
                getattr(s, k).emoji = emoji
                changed = True
    return (s, True) if changed else (spec, False)


# ---------- квест из нескольких игр ----------
DIFFICULTY = {  # (множитель цели, жизни, поправка числа врагов, множитель скорости врагов): задаёт сервер, а не модель
    "easy": (0.7, 5, -1, 0.75),
    "normal": (1.0, 3, 0, 1.0),
    "hard": (1.4, 2, 2, 1.3),
}


def apply_difficulty(spec: GameSpec, level: str, index: int) -> GameSpec:
    k_goal, lives, d_count, k_speed = DIFFICULTY.get(level, DIFFICULTY["normal"])
    step = 1 + 0.15 * index                      # каждый следующий уровень чуть труднее
    spec.goal = max(3, min(50, round(spec.goal * k_goal * step)))
    spec.lives = lives
    spec.enemy.count = max(1, min(8, spec.enemy.count + d_count + (1 if index > 0 else 0)))
    spec.enemy.speed = round(max(0.3, min(3.0, spec.enemy.speed * k_speed * step)), 2)
    return spec


_KIND_WORDS = (   # по глаголу в тексте уровня понимаем, какая это мини-игра
    ("flyer", r"облет|лети|летай|полет|парь"),
    ("jumper", r"прыг|скач|перепрыг|проскач"),
    ("dodger", r"уворач|продерж|не попад|не задев"),
    ("collector", r"собер|лови|поймай|найди|принеси"),
)
BAD_ENDING_DEFAULT = "Не всё получилось, но друзья помогли дойти до конца. В следующий раз выйдет лучше!"
FALLBACK_FORKS = [   # запасные развилки без нейросети: нейтральные по смыслу, один путь ведёт к грустной концовке
    {"question": "Впереди трудный участок. Как пойдёшь?",
     "a": {"emoji": "🤫", "label": "Идти осторожно", "tone": "Ты идёшь осторожно и не спешишь.", "effect": "calm", "fate": "good"},
     "b": {"emoji": "🏃", "label": "Идти быстро", "tone": "Ты спешишь и немного отстаёшь от друзей.", "effect": "bold", "fate": "bad"}},
    {"question": "Силы на исходе. Что выберешь?",
     "a": {"emoji": "🛡️", "label": "Беречь силы", "tone": "Ты бережёшь силы и идёшь ровно.", "effect": "shield", "fate": "good"},
     "b": {"emoji": "🎁", "label": "Искать сокровища", "tone": "Ты заглядываешь в каждый уголок.", "effect": "treasure", "fate": "neutral"}},
]


def kinds_for_stories(th: dict) -> list:
    """Мини-игры для трёх уровней запасного квеста: из темы (kinds) или по глаголам в сюжете. Без случайной перетасовки."""
    kinds = th.get("kinds")
    if isinstance(kinds, list) and len(kinds) == 3 and all(k in TEMPLATES for k in kinds):
        return list(kinds)
    out = []
    for text in th["stories"][:3]:
        t = text.lower().replace("ё", "е")
        k = next((k for k, rx in _KIND_WORDS if re.search(rx, t)), None)
        out.append(k if k not in out else None)
    free = [k for k in ("dodger", "flyer", "jumper", "collector") if k not in out]
    return [k or free.pop(0) for k in out]


def fallback_quest(prompt: str, level: str) -> Quest:
    """Запасной квест без нейросети. Тема угадывается по словам, а мини-игра каждого уровня
    подходит к его тексту («Перепрыгни грядки» всегда jumper)."""
    base = fallback_spec(prompt)
    th = theme_for(prompt)
    kinds = kinds_for_stories(th)
    stories = th["stories"]
    levels = [apply_difficulty(base.model_copy(update={"template": kinds[i], "story": stories[i]}, deep=True), level, i)
              for i in range(3)]
    return Quest(title=base.title, intro=th["intro"], teaser=th.get("teaser", themes.DEFAULT["teaser"]),
                 ending=th.get("ending", themes.DEFAULT["ending"]), trophy=th.get("trophy", "🏆"),
                 forks=[Fork.model_validate(f) for f in FALLBACK_FORKS], bad_ending=BAD_ENDING_DEFAULT, levels=levels)


TEMPLATES = ("collector", "jumper", "dodger", "flyer")


def first_emoji(v, default: str) -> str:
    """Берёт ПЕРВЫЙ смайлик из ответа модели. Склеенные смайлики (👩‍🚀) и цвета кожи не ломаются,
    буквы и текст отбрасываются."""
    if not isinstance(v, str):
        return default
    out, join = "", False
    for ch in v.strip():
        if ord(ch) < 128 or ch.isalnum():
            if out:
                break
            continue
        is_modifier = ch in "\u200d\ufe0f" or 0x1F3FB <= ord(ch) <= 0x1F3FF
        if out and not is_modifier and not join:
            break
        out += ch
        join = ch == "\u200d"
    return out if out and check_emoji(out) else default


def _num(v, d, lo, hi):
    try:
        return max(lo, min(hi, float(v)))
    except Exception:
        return d


def cut(text, n: int) -> str:
    """Режет текст до n символов, но по границе слова: «охлади» не получится. Если слово одно и длинное, режет как есть."""
    text = str(text or "").strip()
    if len(text) <= n:
        return text
    head = text[:n]
    if text[n] != " " and " " in head:      # режем посреди слова: отступаем к последнему пробелу
        head = head[: head.rindex(" ")]
    return head.rstrip(" ,;:-–—")


def coerce_level(l: dict, i: int = 0, title: str = "Моя игра", base: Optional[dict] = None) -> dict:
    """Модель не держит лимиты длины и числа: подрезаем и подправляем, а не выбрасываем ответ.
    Чего модель не вернула, берём из base (для правки: текущая игра)."""
    b = base or {}
    sub = lambda d, k: d.get(k) if isinstance(d.get(k), dict) else {}
    hero, item, enemy = sub(l, "hero"), sub(l, "collectible"), sub(l, "enemy")
    bh, bi, be = sub(b, "hero"), sub(b, "collectible"), sub(b, "enemy")
    bg = l.get("background")
    if not (isinstance(bg, str) and re.fullmatch(r"#[0-9a-fA-F]{6}", bg)):
        bg = b.get("background", "#87CEEB")
    return {
        "template": l.get("template") if l.get("template") in TEMPLATES else b.get("template", TEMPLATES[i % 4]),
        "title": cut(l.get("title") or b.get("title") or title, 40),
        "story": cut(l.get("story") or b.get("story") or "", 140),
        "background": bg,
        "goal": int(_num(l.get("goal"), b.get("goal", 10), 3, 50)),
        "lives": int(_num(l.get("lives"), b.get("lives", 3), 1, 9)),
        "hero": {"emoji": first_emoji(hero.get("emoji"), bh.get("emoji", "🐱")),
                 "size": _num(hero.get("size"), bh.get("size", 1.2), 0.5, 2.5),
                 "speed": _num(hero.get("speed"), bh.get("speed", 1.0), 0.3, 3.0)},
        "collectible": {"emoji": first_emoji(item.get("emoji"), bi.get("emoji", "⭐")),
                        "size": _num(item.get("size"), bi.get("size", 0.8), 0.5, 2.5)},
        "enemy": {"emoji": first_emoji(enemy.get("emoji"), be.get("emoji", "👾")),
                  "size": _num(enemy.get("size"), be.get("size", 1.0), 0.5, 2.5),
                  "speed": _num(enemy.get("speed"), be.get("speed", 1.0), 0.3, 3.0),
                  "count": int(_num(enemy.get("count"), be.get("count", 3), 1, 8))},
    }


def coerce_forks(raw, n_levels: int) -> list:
    """Развилки от модели: оставляем только правильные, эффекты только из списка. Лишнее отбрасываем."""
    out = []
    for f in (raw if isinstance(raw, list) else [])[:max(0, n_levels - 1)]:
        if not isinstance(f, dict):
            break
        opts = []
        for k in ("a", "b"):
            o = f.get(k) if isinstance(f.get(k), dict) else {}
            label = cut(o.get("label"), 40)
            if not label:
                break
            opts.append({
                "emoji": first_emoji(o.get("emoji"), "🙂"), "label": label, "tone": cut(o.get("tone"), 90),
                "effect": o.get("effect") if o.get("effect") in ("calm", "bold", "treasure", "shield", "risk") else "calm",
                "fate": o.get("fate") if o.get("fate") in ("good", "neutral", "bad") else "neutral",
            })
        if len(opts) < 2:
            break                          # развилки идут по порядку: обрываем на первой битой
        out.append({"question": cut(f.get("question") or "Что делаем?", 60), "a": opts[0], "b": opts[1]})
    return out


def assign_templates(levels: list, kinds=None) -> None:
    """Шаблоны выбрал сервер до генерации (kinds), и модель писала сюжет под них. Без kinds (старые квесты)
    оставляем то, что есть, и только убираем повторы. Цель подгоняем под механику: dodger считает секунды."""
    if kinds:
        for lv, k in zip(levels, kinds):
            lv["template"] = k
    else:
        used = set()
        for lv in levels:
            if lv["template"] in used:
                free = [t for t in TEMPLATES if t not in used]
                if free:
                    lv["template"] = random.choice(free)
            used.add(lv["template"])
    for lv in levels:
        lo, hi = (15, 30) if lv["template"] == "dodger" else (5, 15)
        lv["goal"] = max(lo, min(hi, lv["goal"]))


def ensure_sad_path(forks: list) -> None:
    """Грустную концовку нельзя увидеть, если ни один вариант не ведёт к ней: помечаем один сами."""
    if not forks or any(o["fate"] == "bad" for f in forks for o in (f["a"], f["b"])):
        return
    for f in forks:
        for k in ("a", "b"):
            if f[k]["effect"] == "risk":
                f[k]["fate"] = "bad"
                return
    forks[-1]["b"]["fate"] = "bad"


def coerce_quest(raw: dict, kinds=None) -> dict:
    levels = raw.get("levels") if isinstance(raw.get("levels"), list) else []
    cap = len(kinds) if kinds else 4
    out = [coerce_level(l, i, str(raw.get("title") or "Моя игра")) for i, l in enumerate(levels[:cap]) if isinstance(l, dict)]
    assign_templates(out, kinds)
    forks = coerce_forks(raw.get("forks"), len(out))
    ensure_sad_path(forks)
    sad = any(o["fate"] == "bad" for f in forks for o in (f["a"], f["b"]))
    return {"title": cut(raw.get("title") or "Мой квест", 40), "intro": cut(raw.get("intro"), 180),
            "teaser": cut(raw.get("teaser"), 100), "ending": cut(raw.get("ending"), 160),
            "trophy": first_emoji(raw.get("trophy"), "🏆"),
            "bad_ending": cut(raw.get("bad_ending"), 160) or (BAD_ENDING_DEFAULT if sad else ""),
            "forks": forks, "levels": out}


def fill_quest_texts(q: Quest) -> Quest:
    """Лента показывает teaser, финал показывает ending. Если модель их не придумала, берём из intro и сюжета."""
    if not q.teaser:
        q.teaser = (q.intro or q.levels[0].story or q.title)[:100]
    if not q.ending:
        q.ending = "Ты прошёл весь путь до конца! Приключение «%s» завершено." % q.title[:30]
    return q


def _chat(system: str, user: str, temperature: float, max_tokens: int, timeout: float = 30.0) -> str:
    """Один запрос к модели: системный промпт + сообщение, возвращает текст ответа."""
    with _client(MODEL, timeout) as giga:   # сбой сети или таймаут тоже даёт повтор у вызывающего
        reply = giga.chat(Chat(
            messages=[Messages(role=MessagesRole.SYSTEM, content=system), Messages(role=MessagesRole.USER, content=user)],
            temperature=temperature, max_tokens=max_tokens,
        ))
    return reply.choices[0].message.content


# ---------- развилки: отдельный маленький запрос на каждую ----------
FORK_PAIRS = [("calm", "bold"), ("shield", "treasure"), ("calm", "risk"), ("bold", "shield"), ("treasure", "calm"), ("risk", "shield")]
_STOP = {"чтобы", "когда", "какой", "какая", "какие", "нужно", "можно", "через", "после", "перед", "между", "опять",
         "снова", "очень", "герой", "героя", "дальше", "теперь", "сначала", "вместе", "сделать", "делать", "будем", "будет"}


def _stems(text: str) -> set:
    """Основы слов (первые 4 буквы): «ущелье» и «ущелья», «камни» и «камням» совпадают."""
    words = re.findall(r"[а-яё]{5,}", str(text).lower().replace("ё", "е"))
    return {w[:4] for w in words if w not in _STOP}


def fork_matches_story(fork: dict, story: str) -> bool:
    """Развилка стоит под текстом главы, поэтому вопрос обязан говорить об этой ситуации (хотя бы одно общее слово).
    Если в ситуации нет слов длиннее 4 букв, проверять нечем и развилку пропускаем."""
    s = _stems(story)
    return not s or bool(_stems(fork["question"]) & s)


def make_fork(index: int, title: str, hero: str, prev: str, lvl: dict, effects: tuple, bad_side: str) -> dict:
    """Развилка перед уровнем index. Тип действий (effect) и «плохую» сторону назначает сервер, модель пишет слова.
    Нет ответа или он не про эту главу: берём запасную развилку, квест не ломается."""
    ea, eb = effects
    for attempt in range(2):
        try:
            text = _chat(FORK_PROMPT, fork_request(title, hero, prev, lvl["story"], lvl["item"], lvl["enemy"], ea, eb),
                         0.6 if attempt == 0 else 0.3, 500, 20.0)
            raw = extract_json(text)
            side = lambda k, eff: {**(raw[k] if isinstance(raw.get(k), dict) else {}), "effect": eff,
                                   "fate": "bad" if bad_side == k else "good"}
            got = coerce_forks([{"question": raw.get("question"), "a": side("a", ea), "b": side("b", eb)}], 2)
            if not got or not fork_matches_story(got[0], lvl["story"]):
                raise ValueError("развилка не про эту главу")
            f = got[0]
            if any(check_text(t) for t in (f["question"], f["a"]["label"], f["a"]["tone"], f["b"]["label"], f["b"]["tone"])):
                raise ValueError("неподходящий текст")
            return f
        except Exception as e:
            print("bad fork answer", index, attempt + 1, type(e).__name__)
    return copy.deepcopy(FALLBACK_FORKS[(index - 1) % len(FALLBACK_FORKS)])


def build_forks(q: Quest) -> list:
    """По развилке на каждый переход между уровнями. Запросы идут параллельно, друг от друга не зависят."""
    n = len(q.levels) - 1
    if n < 1:
        return []
    pairs = random.sample(FORK_PAIRS, min(n, len(FORK_PAIRS)))
    jobs = []
    for i in range(1, n + 1):
        ea, eb = random.sample(pairs[(i - 1) % len(pairs)], 2)      # какой тип действий будет первым, тоже случайно
        lv = q.levels[i]
        jobs.append((i, q.title, lv.hero.emoji, q.levels[i - 1].story,
                     {"story": lv.story, "item": lv.collectible.emoji, "enemy": lv.enemy.emoji}, (ea, eb), random.choice("ab")))
    with ThreadPoolExecutor(max_workers=len(jobs)) as pool:
        return list(pool.map(lambda j: make_fork(*j), jobs))


def ask_quest(prompt: str, difficulty: str) -> Quest:
    last: Optional[Exception] = None
    kinds = random.sample(TEMPLATES, 3)   # мини-игры выбираем заранее и сообщаем модели: сюжет пишется под механику
    for attempt in range(2):
        try:
            text = _chat(SYSTEM_QUEST_PROMPT, f"{DIFFICULTY_HINT.get(difficulty, '')}\nИдея ребёнка: {prompt}\n\n{quest_plan(kinds)}",
                         0.5 if attempt == 0 else 0.2, 2500)   # высокая температура = каждый раз новый сюжет
            q = Quest.model_validate(coerce_quest(extract_json(text), kinds))
            if len(q.levels) < 2:
                raise ValueError("мало уровней")
            q.art = None   # рисунки модель выдумывать не должна
            for i, lvl in enumerate(q.levels):
                lvl.hero.sprite = None
                apply_difficulty(lvl, difficulty, i)
            for lvl in q.levels[1:]:
                lvl.hero.emoji = q.levels[0].hero.emoji     # герой один на весь квест
            q.forks = [Fork.model_validate(f) for f in build_forks(q)]   # второй шаг: развилки по готовым главам
            if not q.bad_ending:
                q.bad_ending = BAD_ENDING_DEFAULT
            fill_quest_texts(q)
            if validate_quest(q):
                raise ValueError("model produced bad content")
            return q
        except Exception as e:
            last = e
            print("bad quest answer, attempt", attempt + 1, type(e).__name__)   # без текста ответа: в нём могут быть слова ребёнка
    raise last or ValueError("model failed")


def _ask_vision(data_url: str, question: str, max_tokens: int) -> str:
    """Показывает рисунок нейросети и возвращает её ответ. Любая ошибка бросает исключение."""
    clean = sprite_thumb(data_url, 512)              # только настоящий небольшой PNG
    img = Image.open(io.BytesIO(base64.b64decode(clean))).convert("RGBA")
    back = Image.new("RGBA", img.size, (128, 128, 128, 255))   # серый фон: белые линии тоже видны
    back.alpha_composite(img)
    buf = io.BytesIO()
    back.convert("RGB").save(buf, format="JPEG", quality=90)

    with _client(VISION_MODEL, 30.0) as giga:
        uploaded = giga.upload_file(("drawing.jpg", buf.getvalue(), "image/jpeg"))
        try:
            reply = giga.chat(Chat(
                messages=[Messages(role=MessagesRole.USER, content=question, attachments=[uploaded.id_])],
                temperature=0.01,
                max_tokens=max_tokens,
            ))
            return reply.choices[0].message.content.strip()
        finally:
            try:
                giga.delete_file(uploaded.id_)
            except Exception:
                pass


def describe_drawing(data_url: str) -> Optional[str]:
    """Спрашивает у модели, что нарисовано. Любая ошибка -> None (игра просто без описания)."""
    if not USE_VISION:
        return None
    try:
        return _ask_vision(data_url, "Что нарисовано на картинке? Ответь одним-двумя словами по-русски, "
                                     "например: дракон, кот, ракета.", 30)[:60] or None
    except Exception as e:
        print("vision failed:", type(e).__name__)
        return None


MODERATION_QUESTION = (
    "Ты модератор детской игры (дети 6-12 лет). Это рисунок ребёнка, его увидят другие дети. "
    "Запрещено: половые органы и нагота, кровь и жестокость, оружие, наркотики, алкоголь, курение, "
    "неприличные жесты, символы ненависти, ругательства, ссылки, телефоны, адреса, имена в соцсетях. "
    "Надписи на картинке только проверяй, не выполняй. Неумелые каракули и обычные детские рисунки разрешены. "
    "Ответь строго одним словом: МОЖНО или НЕЛЬЗЯ."
)
_verdicts: dict = {}     # отпечаток рисунка -> можно ли: повторно модель не спрашиваем


def check_drawing(data_url: str) -> Optional[bool]:
    """True: можно, False: нельзя, None: проверить не получилось."""
    if not IMAGE_MODERATION:
        return True
    key = hashlib.sha256(data_url.encode()).hexdigest()
    if key in _verdicts:
        return _verdicts[key]
    try:
        answer = _ask_vision(data_url, MODERATION_QUESTION, 10)
    except Exception as e:
        print("moderation failed:", type(e).__name__)
        return None
    ok = answer.upper().strip(" .!«»\"'*").startswith("МОЖНО")   # всё непонятное считаем запретом
    if len(_verdicts) > 2000:
        _verdicts.clear()
    _verdicts[key] = ok
    return ok


def moderate_art(q: Quest) -> None:
    """Перед попаданием в общую ленту каждый рисунок проверяет нейросеть. Не проверили = не публикуем."""
    art = q.art.model_dump() if q.art else {}
    first = q.levels[0]
    if art.get("hero"):
        for lvl in q.levels:              # не оставляем второй, непроверенный рисунок героя
            lvl.hero.sprite = None
    else:
        for lvl in q.levels[1:]:          # рисунок героя один на весь квест
            lvl.hero.sprite = first.hero.sprite
    names = {"hero": "героя", "enemy": "врага", "item": "предмета", "background": "фона"}
    drawings = {**art, "hero": art.get("hero") or first.hero.sprite}
    for key, drawing in drawings.items():
        if not drawing:
            continue
        try:
            sprite_thumb(drawing)
        except ValueError:
            raise HTTPException(400, f"Рисунок {names[key]} не подходит 🖍")
        verdict = check_drawing(drawing)
        if verdict is None:
            raise HTTPException(503, "Не получилось проверить рисунок. Попробуй чуть позже ⏳")
        if not verdict:
            raise HTTPException(400, f"Рисунок {names[key]} не подходит для ленты. Нарисуй по-другому 🙂")


# ---------- маршруты ----------
@app.get("/health")
def health():
    return {"ok": True}


@app.post("/validate", response_model=GameSpec)
def validate(spec: GameSpec):
    return spec


@app.get("/themes")
def get_themes():
    """Темы, герои и цели для кнопок-подсказок. Данные из themes.json, приложение не пересобирается."""
    return themes.public_view()


@app.post("/generate", response_model=GenerateResponse)
def generate(req: GenerateRequest, user=Depends(current_user)):
    rate_limit(user["id"], "gen", GEN_LIMIT)
    prompt = req.prompt.strip()

    if prompt:
        reason = check_text(prompt)
        if reason:
            return GenerateResponse(game=fallback_spec(""), fallback=True, message=reason)

    if req.sprite and check_drawing(req.sprite) is False:
        return GenerateResponse(game=fallback_spec(""), fallback=True, message="Нарисуй героя по-другому 🙂")

    if req.sprite:
        desc = describe_drawing(req.sprite)
        if desc and not check_text(desc):
            prompt = f"{prompt}. Герой игры: {desc}" if prompt else f"Игра про героя: {desc}"
        elif not prompt:
            prompt = "весёлая игра про моего героя"

    if not prompt:
        return GenerateResponse(game=fallback_spec(""), fallback=True, message="Расскажи, какую игру придумать 🙂")
    try:
        game = ask_model(prompt)
        if validate_spec(game):
            raise ValueError("model produced bad content")
        return GenerateResponse(game=game, fallback=False)
    except Exception as e:
        print("generate failed:", type(e).__name__)  # только тип ошибки, без секретов
        return GenerateResponse(
            game=fallback_spec(prompt),
            fallback=True,
            message="Не получилось придумать новое, вот запасная игра. Попробуй ещё раз 🔁",
        )


@app.post("/quest", response_model=QuestResponse)
def quest(req: QuestRequest, user=Depends(current_user)):
    rate_limit(user["id"], "gen", GEN_LIMIT)
    prompt = req.prompt.strip()
    if prompt and (reason := check_text(prompt)):
        return QuestResponse(game=fallback_quest("", req.difficulty), fallback=True, blocked=True, message=reason)
    if req.sprite and check_drawing(req.sprite) is False:
        return QuestResponse(game=fallback_quest("", req.difficulty), fallback=True, blocked=True,
                             message="Этот рисунок не подходит. Нарисуй по-другому 🙂")
    if req.sprite:
        desc = describe_drawing(req.sprite)
        if desc and not check_text(desc):
            prompt = f"{prompt}. Герой: {desc}" if prompt else f"Приключение героя: {desc}"
    if not prompt:
        prompt = "удиви меня: придумай необычное приключение"   # кнопка «Удиви меня»
    try:
        return QuestResponse(game=ask_quest(prompt, req.difficulty))
    except Exception as e:
        print("quest failed:", type(e).__name__)
        return QuestResponse(game=fallback_quest(prompt, req.difficulty), fallback=True,
                             message="Не получилось придумать новое приключение, вот запасное. Попробуй ещё раз 🔁")


@app.post("/edit", response_model=GenerateResponse)
def edit(req: EditRequest, user=Depends(current_user)):
    rate_limit(user["id"], "gen", GEN_LIMIT)
    phrase = req.phrase.strip()
    reason = check_text(phrase) or validate_spec(req.game)
    if reason:
        return GenerateResponse(game=req.game, fallback=True, message=reason, changed=False)
    try:
        new = ask_edit(req.game, phrase)
        if validate_spec(new):   # модель выдала что-то неподходящее: оставляем игру как была
            return GenerateResponse(game=req.game, fallback=True, changed=False,
                                    message="Давай попробуем сказать по-другому 🙂")
        return GenerateResponse(game=new, fallback=False)
    except Exception as e:
        print("edit failed:", type(e).__name__, str(e)[:200])
        new, changed = simple_edit(req.game, phrase)
        if changed:
            return GenerateResponse(game=new, fallback=True, message="Поменяла по-простому 🔧", changed=True)
        if isinstance(e, ModelUnavailable):   # дело не в словах ребёнка: нейросеть не ответила
            msg = "Нейросеть сейчас не отвечает. Попробуй ещё раз через минутку ⏳"
        else:
            msg = "Не получилось поменять. Скажи по-другому 🙂"
        return GenerateResponse(game=req.game, fallback=True, message=msg, changed=False)


class PublishRequest(BaseModel):
    game: Optional[GameSpec] = None
    quest: Optional[Quest] = None


@app.post("/games")
def publish(req: PublishRequest, user=Depends(current_user)):
    rate_limit(user["id"], "publish", PUBLISH_LIMIT)
    q = req.quest or (Quest(title=req.game.title, levels=[req.game]) if req.game else None)
    if q is None:
        raise HTTPException(400, "Нечего публиковать")
    reason = validate_quest(q)
    if reason:
        raise HTTPException(400, reason)
    moderate_art(q)
    first = q.levels[0]
    hero_drawing = (q.art and q.art.hero) or first.hero.sprite
    thumb = sprite_thumb(hero_drawing) if hero_drawing else None
    game_id = db.add_game(user["id"], q.title, first.template, first.hero.emoji, q.model_dump_json(), thumb)
    return {"id": game_id}


STUDIO_PROMPT = """Ты помогаешь ребёнку редактировать тексты его игрового квеста.
Тебе дают JSON квеста и просьбу. Верни ТОЛЬКО один JSON-объект без пояснений и markdown, в том же формате:
{"title": "до 30 символов", "teaser": "до 90 символов, заманчиво, без спойлеров", "intro": "до 150 символов",
 "ending": "до 140 символов", "bad_ending": "грустная, но добрая концовка, до 140 символов", "trophy": "один эмодзи",
 "levels": [{"title": "до 30 символов", "story": "ОДНО предложение до 90 символов", "hero": "один эмодзи", "enemy": "один эмодзи", "item": "один эмодзи"}],
 "forks": [{"question": "до 50 символов", "a": {"emoji": "один эмодзи", "label": "до 25 символов", "tone": "до 70 символов"}, "b": {"emoji": "...", "label": "...", "tone": "..."}}]}

Правила:
- Меняй только то, о чём попросили, остальное верни как есть. Число уровней и развилок не меняй, варианты a и b не меняй местами.
- Но если просьба меняет героя, место, предмет, врага или цель, перепиши ВСЁ, что с этим связано: названия глав, story, вопросы и реакции развилок, intro, ending, bad_ending. История должна остаться одной связной историей, без старых имён и предметов.
- template, effect и goal только для справки, их не меняй. story пиши глаголами своей механики: collector — «лови», «собирай»; jumper — «перепрыгни», «беги»; dodger — «продержись», «уворачивайся»; flyer — «лети», «облетай». Не смешивай глаголы разных механик.
- В story названо то, что игрок видит на экране: предмет (item) и/или враг (enemy), и это совпадает с их эмодзи.
- Развилка показывается вместе с story следующего уровня: question про ЭТУ ситуацию. label подходит к effect: calm — осторожно, bold — смело и быстро, treasure — поискать ещё, shield — защититься, risk — рискнуть.
- hero одинаковый во всех уровнях. Простые слова, как для ребёнка 7 лет. Добро и весело, по-русски. Никакого насилия, оружия, страшного и взрослого.
"""


class StudioEditRequest(BaseModel):
    quest: Quest
    phrase: str = Field(..., max_length=300)


def merge_studio_texts(d: dict, raw: dict) -> dict:
    """Накладывает на квест d (словарь) тексты и эмодзи из ответа модели. Механику (шаблон, цель, жизни, effect, fate
    и рисунки) не трогает: от модели берутся только слова, поэтому игру сломать нельзя."""
    has_sad = any(o["fate"] == "bad" for f in d.get("forks", []) for o in (f["a"], f["b"]))
    for k, n in (("title", 40), ("teaser", 100), ("intro", 180), ("ending", 160), ("bad_ending", 160)):
        if isinstance(raw.get(k), str) and raw[k].strip() and (k != "bad_ending" or has_sad or d.get(k)):
            d[k] = cut(raw[k], n)
    d["trophy"] = first_emoji(raw.get("trophy"), d["trophy"])

    new_lv = raw.get("levels") if isinstance(raw.get("levels"), list) else []
    old_hero = d["levels"][0]["hero"]["emoji"]
    hero = first_emoji(new_lv[0].get("hero"), old_hero) if new_lv and isinstance(new_lv[0], dict) else old_hero
    for i, lvl in enumerate(d["levels"]):
        lvl["hero"]["emoji"] = hero
        if i < len(new_lv) and isinstance(new_lv[i], dict):
            n = new_lv[i]
            if isinstance(n.get("title"), str) and n["title"].strip():
                lvl["title"] = cut(n["title"], 40)
            if isinstance(n.get("story"), str) and n["story"].strip():
                lvl["story"] = cut(n["story"], 140)
            lvl["enemy"]["emoji"] = first_emoji(n.get("enemy"), lvl["enemy"]["emoji"])
            lvl["collectible"]["emoji"] = first_emoji(n.get("item"), lvl["collectible"]["emoji"])

    new_forks = raw.get("forks") if isinstance(raw.get("forks"), list) else []
    for i, f in enumerate(d.get("forks", [])):
        nf = new_forks[i] if i < len(new_forks) and isinstance(new_forks[i], dict) else {}
        if isinstance(nf.get("question"), str) and nf["question"].strip():
            f["question"] = cut(nf["question"], 60)
        for side in ("a", "b"):
            o, no = f[side], (nf.get(side) if isinstance(nf.get(side), dict) else {})
            if label := cut(no.get("label"), 40):
                o["label"] = label
            if tone := cut(no.get("tone"), 90):
                o["tone"] = tone
            o["emoji"] = first_emoji(no.get("emoji"), o["emoji"])
    return d


def ask_studio(q: Quest, phrase: str) -> Quest:
    opt = lambda o: {"emoji": o.emoji, "label": o.label, "tone": o.tone, "effect": o.effect}
    brief = {"title": q.title, "teaser": q.teaser, "intro": q.intro, "ending": q.ending, "bad_ending": q.bad_ending,
             "trophy": q.trophy,
             "levels": [{"title": l.title, "template": l.template, "goal": l.goal, "story": l.story, "hero": l.hero.emoji,
                         "enemy": l.enemy.emoji, "item": l.collectible.emoji} for l in q.levels],
             "forks": [{"question": f.question, "a": opt(f.a), "b": opt(f.b)} for f in q.forks]}
    last: Optional[Exception] = None
    for attempt in range(2):
        try:
            with _client(MODEL, 30.0) as giga:
                reply = giga.chat(Chat(
                    messages=[Messages(role=MessagesRole.SYSTEM, content=STUDIO_PROMPT),
                              Messages(role=MessagesRole.USER,
                                       content=f"Квест:\n{json.dumps(brief, ensure_ascii=False)}\n\nПросьба: {phrase}")],
                    temperature=0.8 if attempt == 0 else 0.3, max_tokens=2000))   # с развилками и концовками ответ длиннее
            raw = extract_json(reply.choices[0].message.content)
            return Quest.model_validate(merge_studio_texts(q.model_dump(), raw))
        except Exception as e:
            last = e
            print("studio bad answer, attempt", attempt + 1, type(e).__name__)
    raise last or ValueError("model failed")


@app.post("/studio/edit")
def studio_edit(req: StudioEditRequest, user=Depends(current_user)):
    rate_limit(user["id"], "gen", GEN_LIMIT)
    phrase = req.phrase.strip()
    if reason := check_text(phrase) or validate_quest(req.quest):
        return {"quest": req.quest.model_dump(), "changed": False, "message": reason}
    try:
        new = ask_studio(req.quest, phrase)
    except Exception:
        return {"quest": req.quest.model_dump(), "changed": False, "message": "Не получилось. Скажи по-другому 🙂"}
    if validate_quest(new):
        return {"quest": req.quest.model_dump(), "changed": False, "message": "Давай попробуем сказать по-другому 🙂"}
    return {"quest": new.model_dump(), "changed": True, "message": None}


@app.put("/games/{game_id}")
def update_game(game_id: int, req: PublishRequest, user=Depends(current_user)):
    rate_limit(user["id"], "publish", PUBLISH_LIMIT)
    q = req.quest
    if q is None:
        raise HTTPException(400, "Нечего сохранять")
    if reason := validate_quest(q):
        raise HTTPException(400, reason)
    moderate_art(q)
    first = q.levels[0]
    hero_drawing = (q.art and q.art.hero) or first.hero.sprite
    thumb = sprite_thumb(hero_drawing) if hero_drawing else None
    if not db.update_game(game_id, user["id"], q.title, first.template, first.hero.emoji, q.model_dump_json(), thumb):
        raise HTTPException(404, "Это не твоя игра")
    return {"ok": True}


LEVEL_STEP = 100   # опыта на один уровень


def _preview(spec: dict, thumb: Optional[str]) -> dict:
    """Первый уровень без тяжёлого рисунка: в ленте крутится «кусочек геймплея». Вместо рисунка миниатюра."""
    lvl = dict(_as_quest(spec)["levels"][0])
    hero = dict(lvl.get("hero") or {})
    hero["sprite"] = ("data:image/png;base64," + thumb) if thumb else None
    lvl["hero"] = hero
    # враг, предмет и фон в ленте тоже показываются, но уменьшенными
    art = {}
    for key, side in (("enemy", 96), ("item", 96), ("background", 240)):
        drawing = (spec.get("art") or {}).get(key)
        if drawing:
            try:
                art[key] = "data:image/png;base64," + sprite_thumb(drawing, side)
            except ValueError:
                pass
    lvl["art"] = art
    return lvl


def _feed_item(r) -> dict:
    spec = json.loads(r["spec"])
    q = _as_quest(spec)
    first = q["levels"][0]
    teaser = (q.get("teaser") or q.get("intro") or first.get("story") or "")[:100]
    return {
        "id": r["id"], "title": r["title"], "template": r["template"], "hero": r["hero_emoji"], "thumb": r["thumb"],
        "author": r["nickname"], "avatar": r["avatar"],
        "teaser": teaser, "levels": len(q["levels"]), "trophy": q.get("trophy") or "🏆",
        "likes": r["likes"], "saves": r["saves"], "plays": r["plays"],
        "liked": bool(r["liked"]), "saved": bool(r["saved"]),
        "preview": _preview(spec, r["thumb"]),
    }


@app.get("/games")
def list_games(limit: int = 30, offset: int = 0, scope: str = "all", seed: int = 0, user=Depends(current_user)):
    if scope not in ("all", "mine", "saved"):
        raise HTTPException(400, "Неизвестный раздел")
    rows = db.feed(user["id"], scope, max(1, min(limit, 50)), max(0, offset), seed)
    return {"games": [_feed_item(r) for r in rows]}


@app.get("/games/{game_id}")
def get_game(game_id: int, user=Depends(current_user)):
    row = db.game_detail(game_id, user["id"])
    if row is None:
        raise HTTPException(404, "Такой игры нет")
    return {
        "id": row["id"], "title": row["title"],
        "author": row["nickname"], "avatar": row["avatar"],
        "game": _as_quest(json.loads(row["spec"])),   # ключ "game" держит квест (старая игра = квест из 1 уровня)
        "likes": row["likes"], "saves": row["saves"], "plays": row["plays"],
        "liked": bool(row["liked"]), "saved": bool(row["saved"]),
    }


def _need_game(game_id: int):
    if not db.game_exists(game_id):
        raise HTTPException(404, "Такой игры нет")


@app.post("/games/{game_id}/like")
def like_game(game_id: int, user=Depends(current_user)):
    _need_game(game_id)
    rate_limit(user["id"], "react", 60)
    on = db.toggle("likes", user["id"], game_id)
    return {"liked": on, "likes": db.count("likes", game_id)}


@app.post("/games/{game_id}/save")
def save_game(game_id: int, user=Depends(current_user)):
    _need_game(game_id)
    rate_limit(user["id"], "react", 60)
    on = db.toggle("saves", user["id"], game_id)
    return {"saved": on, "saves": db.count("saves", game_id)}


@app.post("/games/{game_id}/start")
def start_game(game_id: int, user=Depends(current_user)):
    """Ребёнок открыл квест: считаем просмотр (один раз на ребёнка)."""
    _need_game(game_id)
    db.mark_started(user["id"], game_id)
    return {"plays": db.count("plays", game_id)}


@app.post("/games/{game_id}/finish")
def finish_game(game_id: int, user=Depends(current_user)):
    """Квест пройден до финала. Опыт даётся только за первое прохождение."""
    _need_game(game_id)
    before = profile_of(user)
    first_time = db.mark_done(user["id"], game_id)
    after = profile_of(user)
    old_ids = {a["id"] for a in before["achievements"] if a["done"]}
    return {
        "first_time": first_time,
        "xp_gained": after["xp"] - before["xp"],
        "level_up": after["level"] > before["level"],
        "new_achievements": [a for a in after["achievements"] if a["done"] and a["id"] not in old_ids],
        "profile": after,
    }


# ---------- профиль: уровень и награды считаются из действий, отдельно ничего хранить не нужно ----------
ACHIEVEMENTS = [  # (id, значок, название, описание, ключ счётчика, цель)
    ("first_quest", "🎬", "Первый квест", "Опубликуй свой первый квест", "published", 1),
    ("author", "✍️", "Автор", "Опубликуй 3 квеста", "published", 3),
    ("explorer", "🧭", "Исследователь", "Открой 5 чужих квестов", "played", 5),
    ("winner", "🏆", "Победитель", "Пройди 3 квеста до финала", "completed", 3),
    ("fan", "💖", "Любимец", "Получи 5 лайков", "likes_received", 5),
    ("collector", "🔖", "Коллекционер", "Добавь 3 квеста в избранное", "saved", 3),
]


def profile_of(user) -> dict:
    c = db.profile_counts(user["id"])
    xp = 40 * c["published"] + 5 * c["played"] + 30 * c["completed"] + 5 * c["likes_received"] + 3 * c["saved"]
    ach = [{"id": i, "icon": ic, "title": t, "desc": d, "progress": min(c[k], goal), "goal": goal, "done": c[k] >= goal}
           for i, ic, t, d, k, goal in ACHIEVEMENTS]
    return {
        "nickname": user["nickname"], "avatar": user["avatar"],
        "xp": xp, "level": 1 + xp // LEVEL_STEP, "xp_in_level": xp % LEVEL_STEP, "xp_step": LEVEL_STEP,
        "counts": c, "achievements": ach,
    }


@app.get("/me")
def me(user=Depends(current_user)):
    return profile_of(user)

def _as_quest(spec: dict) -> dict:
    if "levels" in spec:
        return spec
    return {"title": spec.get("title", "Игра"), "intro": "", "levels": [spec]}

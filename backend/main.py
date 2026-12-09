import json
import os
import random
import re

from dotenv import load_dotenv
from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware
from gigachat import GigaChat
from gigachat.models import Chat, Messages, MessagesRole
from pydantic import BaseModel, Field

from prompts import BLOCKLIST, SYSTEM_PROMPT
from schema import GameSpec

load_dotenv()

MODEL = os.getenv("GIGACHAT_MODEL", "GigaChat")
CREDENTIALS = os.getenv("GIGACHAT_CREDENTIALS")
SCOPE = os.getenv("GIGACHAT_SCOPE", "GIGACHAT_API_PERS")

app = FastAPI(title="Game Maker API")
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["*"],
    allow_headers=["*"],
)


class GenerateRequest(BaseModel):
    prompt: str = Field(..., max_length=200)


class GenerateResponse(BaseModel):
    game: GameSpec
    fallback: bool  # True, если модель не сработала и взят запасной шаблон


def is_allowed(prompt: str) -> bool:
    text = prompt.lower()
    return not any(bad in text for bad in BLOCKLIST)


def extract_json(text: str) -> dict:
    """Достаёт JSON из ответа модели, даже если она обернула его в ```."""
    text = re.sub(r"```(?:json)?", "", text).strip()
    start, end = text.find("{"), text.rfind("}")
    if start == -1 or end == -1:
        raise ValueError("в ответе нет JSON")
    return json.loads(text[start : end + 1])


def fallback_spec(prompt: str) -> GameSpec:
    title = prompt.strip()[:30] or "Моя игра"
    return GameSpec(
        template=random.choice(["collector", "jumper", "dodger", "flyer"]),
        title=title,
    )


def ask_model(prompt: str) -> GameSpec:
    if not CREDENTIALS:
        raise ValueError("Не задан GIGACHAT_CREDENTIALS в .env")

    with GigaChat(
        credentials=CREDENTIALS,
        scope=SCOPE,
        model=MODEL,
        timeout=20.0,
        verify_ssl_certs=False,
    ) as giga:
        reply = giga.chat(
            Chat(
                messages=[
                    Messages(role=MessagesRole.SYSTEM, content=SYSTEM_PROMPT),
                    Messages(role=MessagesRole.USER, content=prompt),
                ],
                temperature=0.7,
                max_tokens=600,
            )
        )

    text = reply.choices[0].message.content
    spec = GameSpec.model_validate(extract_json(text))  # проверка схемы
    spec.hero.sprite = None  # спрайт модель выдумывать не должна
    return spec


@app.get("/health")
def health():
    return {"ok": True}


@app.post("/validate", response_model=GameSpec)
def validate(spec: GameSpec):
    return spec


@app.post("/generate", response_model=GenerateResponse)
def generate(req: GenerateRequest):
    prompt = req.prompt.strip()
    if not prompt or not is_allowed(prompt):
        return GenerateResponse(game=fallback_spec(""), fallback=True)
    try:
        return GenerateResponse(game=ask_model(prompt), fallback=False)
    except Exception as e:
        print("generate failed:", type(e).__name__)  # выведет только тип ошибки без секретов
        return GenerateResponse(game=fallback_spec(prompt), fallback=True)


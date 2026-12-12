from typing import Literal, Optional
from pydantic import BaseModel, Field, field_validator


class Hero(BaseModel):
    emoji: str = Field("🐱", max_length=8)
    sprite: Optional[str] = None
    size: float = Field(1.0, ge=0.5, le=2.5)
    speed: float = Field(1.0, ge=0.3, le=3.0)

    @field_validator("sprite")
    @classmethod
    def sprite_must_be_small_png(cls, v):
        if v is None:
            return v
        if not v.startswith("data:image/png;base64,") or len(v) > 300_000:
            raise ValueError("sprite must be a small PNG data URL")
        return v


class Collectible(BaseModel):
    emoji: str = Field("⭐", max_length=8)
    size: float = Field(1.0, ge=0.5, le=2.5)


class Enemy(BaseModel):
    emoji: str = Field("👾", max_length=8)
    size: float = Field(1.0, ge=0.5, le=2.5)
    speed: float = Field(1.0, ge=0.3, le=3.0)
    count: int = Field(3, ge=1, le=8)


class GameSpec(BaseModel):
    template: Literal["collector", "jumper", "dodger", "flyer"] = "collector"
    title: str = Field("Моя игра", max_length=40)
    background: str = Field("#87CEEB", pattern=r"^#[0-9a-fA-F]{6}$")
    goal: int = Field(10, ge=3, le=50)
    lives: int = Field(3, ge=1, le=9)
    hero: Hero = Hero()
    collectible: Collectible = Collectible()
    enemy: Enemy = Enemy()
    story: str = Field("", max_length=140)   # сюжетная задача уровня, показывается перед стартом


class ForkOption(BaseModel):
    """Один из двух вариантов действия. effect из фиксированного списка: числа считает приложение, не модель."""
    emoji: str = Field("🙂", max_length=8)
    label: str = Field(..., max_length=40)
    tone: str = Field("", max_length=90)            # фраза в начале следующей главы
    effect: Literal["calm", "bold", "treasure", "shield", "risk"] = "calm"
    fate: Literal["good", "neutral", "bad"] = "neutral"   # bad: путь к грустной (но доброй) концовке


class Fork(BaseModel):
    """Развилка перед главой: ребёнок выбирает одно из двух действий."""
    question: str = Field("Что делаем?", max_length=60)
    a: ForkOption
    b: ForkOption


class Art(BaseModel):
    """Рисунки ребёнка, общие для всех уровней квеста."""
    hero: Optional[str] = None
    enemy: Optional[str] = None
    item: Optional[str] = None
    background: Optional[str] = None

    @field_validator("hero", "enemy", "item", "background")
    @classmethod
    def small_png(cls, v):
        if v is not None and (not v.startswith("data:image/png;base64,") or len(v) > 150_000):
            raise ValueError("art must be a small PNG data URL")
        return v


class Quest(BaseModel):
    """Цепочка из 2-4 мини-игр: прошёл одну — открылась следующая."""
    title: str = Field("Мой квест", max_length=40)
    intro: str = Field("", max_length=180)
    teaser: str = Field("", max_length=100)   # одна заманчивая фраза для ленты (без спойлеров)
    ending: str = Field("", max_length=160)   # итог квеста: ради чего всё было
    trophy: str = Field("🏆", max_length=8)   # эмодзи-награда на финальном экране
    forks: list[Fork] = Field(default_factory=list, max_length=3)   # развилка i стоит перед уровнем i+1
    bad_ending: str = Field("", max_length=160)                      # грустная концовка при неудачных выборах
    levels: list[GameSpec] = Field(min_length=1, max_length=4)
    art: Optional[Art] = None

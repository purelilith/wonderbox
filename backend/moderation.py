"""Проверка содержания: ники, тексты, смайлики, рисунки.
Правила простые и нужны для демо; список можно расширять."""
import base64
import io
import re
import unicodedata
from typing import Optional

from PIL import Image

from schema import GameSpec, Quest

# Слова-основы, которые нельзя. \b = "начало слова", чтобы "кровать" не считалась "кровью".
BAD_PATTERNS = [
    # насилие и взрослые темы
    r"\bубий", r"\bубит", r"\bубью", r"\bкров(ь|и\b|ью|ав|оточ|оп)", r"\bсекс", r"\bпорн",
    r"\bнаркот", r"\bсуицид", r"\bсамоубий", r"\bоруж", r"\bтеррор", r"\bнасил",
    r"\bрасстрел", r"\bвзрыв", r"\bтруп", r"\bпистолет",
    # убийство, холодное и огнестрельное оружие (основы слов; «ножка», «стрела» и «гранат» не задеваем)
    r"\bзаре[жз]", r"\bпореж", r"\bотруб", r"\bзадуш", r"\bудуш", r"\bпоубива",
    r"\bнож(ом|ами|ей|ик\w*|и|а|у)?\b", r"\bкинжал", r"\bтесак"
    r"\bавтомат(ом|ов|ы|а|у|е)?\b", r"\bпулем", r"\bвинтовк", r"\bснайпер", r"\bкалашник",
    r"\bстрел\w*[^.!?]{0,30}\bлюд", r"\bпо\s+людям",
    # алкоголь, табак, наркотики
    r"\bводк", r"\bпиво\b", r"\bпива\b", r"\bбухл", r"\bбухат", r"\bалкогол", r"\bпьян", r"\bнапив", r"\bсамогон",
    r"\bвиск(и|арь)\b", r"\bконьяк", r"\bтекил", r"\bпье(м|шь|т)\b", r"\bвыпив",
    r"\bсигарет", r"\bсигар\b", r"\bтабак", r"\bкури(м|ть|л|шь|т)\b", r"\bкурят\b", r"\bвейп", r"\bкальян",
    r"\bмарихуан", r"\bгашиш", r"\bгероин", r"\bкокаин",
    # нагота и взрослые темы
    r"\bгол(ая|ую|ой|ые|ых|ый|ого)\s+(тет|дев|жен|баб|мужик|дяд|пацан|мальчик|парен|человек|люд)",
    r"\bнаг(ая|ую|ой|ые|ых|ие|ого)\b", r"\bголышом", r"\bобнажен", r"\bраздет", r"\bэротик", r"\bстриптиз",
    r"\bпроститут", r"\bинтим",
    # взрослые игры и франшизы
    r"\bгта", r"\bgta", r"\bмортал", r"mortal\s*kombat", r"call\s*of\s*duty", r"\bколда\b", r"resident\s*evil", r"\bфнаф", r"\bfnaf",
    # мат
    r"\bху[йеёя]", r"пизд", r"\bбля", r"\bеб(ан|ат|ал|ну|ли)", r"\bсук(а|и|у)\b",
    r"\bговн", r"\bдерьм", r"\bмуда[кч]", r"\bпидор", r"\bшлюх", r"\bдроч", r"\bзалуп",
    # английские
    r"\bfuck", r"\bshit", r"\bbitch", r"\bporn", r"\bsex\b", r"\bkill\b",
]
BAD_RE = [re.compile(p) for p in BAD_PATTERNS]

# Названия мессенджеров и соцсетей: ребёнка могут увести общаться за пределы платформы
CONTACT_WORDS = [
    "телеграм", "telegram", "whatsapp", "ватсап", "вотсап", "вацап", "дискорд", "discord",
    "инстаграм", "instagram", "вконтакте", "snapchat", "тикток", "tiktok",
]

URL_RE = re.compile(
    r"(https?://|www\.|\b[\w-]+\.(?:ru|ру|com|net|org|me|io|su|рф|ly|gg|tv|xyz|info|bit|app|dev)\b)",
    re.I,
)

# Неподходящие смайлики (по одному символу)
BAD_EMOJI = set("🔫🔪🗡💣🩸💩🍆🍑🔞🚬🍺🍷🍻💊🖕")

NICK_RE = re.compile(r"^[A-Za-zА-Яа-яЁё0-9_]{3,16}$")


def _normalize(text: str) -> str:
    text = unicodedata.normalize("NFKC", text).lower().replace("ё", "е")
    # убираем невидимые символы, которыми обходят фильтры
    return "".join(ch for ch in text if unicodedata.category(ch) != "Cf")


# латинские буквы, похожие на русские: ими обходят фильтр
LOOKALIKE = str.maketrans("aeopcxykmtb3", "аеорсхукмтвз")


def check_text(text: str) -> Optional[str]:
    """Возвращает причину отказа (дружелюбную) или None, если всё в порядке."""
    t = _normalize(text)
    if URL_RE.search(t) or "@" in t:
        return "Ссылки и контакты нельзя 🙅"
    if sum(ch.isdigit() for ch in t) >= 7:
        return "Номера телефонов нельзя 🙅"
    if any(w in t for w in CONTACT_WORDS):
        return "Названия мессенджеров нельзя 🙅"
    # слова, где смешаны русские и латинские буквы, проверяем ещё и «по-русски»
    mixed = " ".join(w.translate(LOOKALIKE) for w in t.split() if re.search("[а-я]", w))
    if any(r.search(t) or r.search(mixed) for r in BAD_RE):
        return "Давай придумаем что-нибудь добрее 🙂"
    return None


def check_nickname(nick: str) -> Optional[str]:
    if not NICK_RE.match(nick):
        return "Ник: от 3 до 16 букв или цифр, без пробелов"
    return check_text(nick)


def check_emoji(value: str) -> bool:
    """Смайлик = только не-буквы и не-ASCII. Так в поле не спрячется текст или ссылка."""
    if not value:
        return False
    for ch in value:
        if ord(ch) < 128 or ch.isalnum() or ch in BAD_EMOJI:
            return False
    return True


def validate_spec(spec: GameSpec) -> Optional[str]:
    reason = check_text(spec.title) or (check_text(spec.story) if spec.story else None)
    if reason:
        return reason
    for e in (spec.hero.emoji, spec.collectible.emoji, spec.enemy.emoji):
        if not check_emoji(e):
            return "Здесь должны быть настоящие смайлики 🙂"
    return None


def sprite_thumb(data_url: str, side: int = 96) -> str:
    """Проверяет, что рисунок это настоящий небольшой PNG, и делает миниатюру 96x96 (base64).
    Если что-то не так, бросает ValueError."""
    prefix = "data:image/png;base64,"
    if not data_url.startswith(prefix):
        raise ValueError("not a png data url")
    try:
        raw = base64.b64decode(data_url[len(prefix):], validate=True)
        img = Image.open(io.BytesIO(raw), formats=["PNG"])
        if img.width > 512 or img.height > 512:   # размер проверяем до распаковки картинки
            raise ValueError("bad image size")
        img.verify()                       # файл не повреждён
        img = Image.open(io.BytesIO(raw))  # verify() портит объект, открываем заново
        if img.format != "PNG" or img.width > 512 or img.height > 512:
            raise ValueError("bad image size")
        thumb = img.convert("RGBA")
        thumb.thumbnail((side, side))
        out = io.BytesIO()
        thumb.save(out, format="PNG")
        return base64.b64encode(out.getvalue()).decode()
    except ValueError:
        raise
    except Exception as e:
        raise ValueError("bad image") from e

def validate_quest(q: Quest) -> Optional[str]:
    """Название, вступление и каждый уровень (сюжет, эмодзи) проходят те же правила."""
    for text in (q.title, q.intro, q.teaser, q.ending):
        if text and (r := check_text(text)):
            return r
    texts = [q.bad_ending]
    for f in q.forks:
        texts += [f.question, f.a.label, f.a.tone, f.b.label, f.b.tone]
        if not (check_emoji(f.a.emoji) and check_emoji(f.b.emoji)):
            return "Здесь должны быть настоящие смайлики 🙂"
    for text in texts:
        if text and (r := check_text(text)):
            return r
    if q.trophy and not check_emoji(q.trophy):
        return "Здесь должны быть настоящие смайлики 🙂"
    for lvl in q.levels:
        if r := validate_spec(lvl):
            return r
    return None

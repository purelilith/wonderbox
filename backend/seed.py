"""Кладёт в ленту 6 готовых квестов от автора "Команда", чтобы на демо лента не была пустой.
Не требует ключа GigaChat. Запуск один раз:  cd backend && python seed.py"""
import db
import main
from moderation import validate_quest

NICK = "Команда"
PROMPTS = ["Космос и ракета", "Море и дельфины", "Магия и волшебник", "Динозавры в долине", "Пицца и конфеты", "Замок и рыцарь"]


def run() -> int:
    db.init()
    with db.conn() as c:
        if c.execute("SELECT id FROM users WHERE nick_key = ?", (NICK.lower(),)).fetchone():
            print("Стартовые квесты уже есть в ленте, пропускаем")
            return 0
    user = db.user_by_token(db.create_user(NICK, "🐼"))
    for prompt in PROMPTS:
        quest = main.fallback_quest(prompt, "normal")
        problem = validate_quest(quest)
        assert problem is None, f"{prompt}: {problem}"
        first = quest.levels[0]
        db.add_game(user["id"], quest.title, first.template, first.hero.emoji, quest.model_dump_json(), None)
        print("добавлен:", quest.title)
    return len(PROMPTS)


if __name__ == "__main__":
    run()

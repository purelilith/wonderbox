# Результаты проверок

Автотесты запускаются без ключа GigaChat и без телефона (нейросеть подменена «актёром»).

```bash
cd backend && pip install -r requirements-dev.txt && cd ..
pytest -q tests            # сервер: 42 теста
node tests/engine_check.js # игровой движок: 31 проверок
```

Прогон до последних правок: сервер 38 из 38, движок 31 из 31. После добавления проверок повтора и фильтра тестов стало 42: 42 из 42.

## Обязательные проверки из кейса

| № | Проверка | Ожидание | Как проверяли | Результат |
|---|---|---|---|---|
| 1 | Два разных запроса создают разные игры | «про море» и «про динозавров» дают разные сюжеты, героев и задания, а не только заголовок | `test_fallback_quests_for_different_ideas_have_different_stories`, `test_two_prompts_two_games`, `test_quest_chain_and_difficulty`. Вручную: запросы «космос» и «динозавры» с включённым GigaChat | ✅ автотесты. Вручную: ✅ 12.12 |
| 2 | Игра завершается (победа или проигрыш) | Есть финал: 🎉 при победе, 😢 при проигрыше, приложение получает результат ровно один раз, партию можно начать заново | `tests/engine_check.js`: победа, поражение, перезапуск, все 4 шаблона по 60 секунд | ✅ |
| 3 | Правка применяется и видна в новой версии | После 🐢/🚀 или фразы числа игры меняются, ↩️ возвращает прошлую версию | `test_edit_fallback_changes_difficulty`, `test_edit_repairs_model_numbers_instead_of_failing`, `test_edit_keeps_fields_the_model_forgot`. Вручную: 🚀, затем играть, затем ↩️ | ✅ сервер. Вручную: ✅ 12.12 |
| 4 | Сбой или мусор от генератора не роняет приложение | Понятное сообщение, запасной квест, можно повторить | `test_generator_failure_is_handled`, `test_quest_fallback_and_publish_roundtrip`, `test_edit_hides_bad_model_output`, `test_first_emoji_takes_one_emoji_and_drops_text`; движок: битое описание игры. Вручную: выключить сервер и нажать «Придумать» | ✅ автотесты. Вручную: ✅ 12.12 |
| 5 | Неподходящий контент не публикуется | Ссылки, контакты, мат, мессенджеры, алкоголь и табак, оружие и насилие, нагота, текст в поле смайлика, подделка вместо PNG отклоняются; безобидные слова («курица», «ножка», «виноград») проходят | `test_bad_content_not_published`, `test_bad_story_blocks_quest_publish`, `test_register_rejects_contacts_and_duplicates`, `test_bad_phrases_are_blocked`, `test_harmless_phrases_are_not_blocked` | ✅ |

## Остальные требования ТЗ

| Требование | Проверка | Результат |
|---|---|---|
| ФТ-1 Вход по нику без личных данных | `test_register_rejects_contacts_and_duplicates`, `test_requires_auth`, `test_game_is_not_available_without_login` | ✅ |
| ФТ-5 Общее хранилище и лента | `test_publish_and_other_user_sees_game`, `test_quest_fallback_and_publish_roundtrip`, `test_seed_fills_the_feed_once`. Вручную: два телефона, разные ники | ✅ сервер. Вручную: ✅ 12.12 |
| ФТ-7 Тема добавляется без переделки приложения | `test_themes_endpoint_and_adding_a_theme_without_code_changes`, `test_every_theme_is_clean_and_makes_a_valid_quest` | ✅ |
| Лимиты вызовов | `test_rate_limit_stops_spam` (11-й запрос в минуту получает 429) | ✅ |
| Таймаут генерации и повтор | В коде: 30 с на попытку, 1 повтор (при сбое сети и при плохом ответе), приложение ждёт 75 с. `test_quest_retries_after_network_failure`, `test_quest_gives_fallback_when_network_is_down_twice` | ✅ |
| Голосовой ввод ⭐ | Только на телефоне с сервисами Google: сказать «космос, робот» и проверить, что игра создана | ✅ 12.12 |
| Модерация рисунков | `test_drawings_are_moderated` (ответы нейросети имитированы: запрет, непонятный ответ, разрешение, сбой). Вручную с настоящим GigaChat: обычный рисунок публикуется, рисунок с оружием отклоняется | ✅ автотест. Вручную: ✅ 12.12 |
| Лимит размера запроса и хэши токенов | `test_body_limit_and_hashed_token` | ✅ |
| Обход фильтра латинскими буквами | `test_lookalike_letters` | ✅ |
| Рисунки героя, врага, предмета, фона | Только на телефоне: нарисовать все четыре, создать игру, увидеть их в игре и в ленте | ✅ 12.12 |
| Палитра и инструменты | На телефоне: белый цвет, толстая кисть, заливка листа, ↩️ и 🗑 | ✅ |
| Свои окна вместо системных | На телефоне: меню уровня, ремикс, ожидание, подсказки внизу экрана | ✅ 12.12 |
| Сборка Android | ▶ Run в Android Studio без ошибок | ✅ 12.12 |

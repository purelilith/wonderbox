# Результаты проверок

Автотесты запускаются без ключа GigaChat и без телефона (нейросеть подменена «актёром»).

```bash
cd backend && pip install -r requirements-dev.txt && cd ..
pytest -q tests            # сервер: 22 теста
node tests/engine_check.js # игровой движок: 10 проверок
```

Последний прогон: сервер **22 из 22**, движок **10 из 10**.

## Обязательные проверки из кейса

| № | Проверка | Ожидание | Как проверяли | Результат |
|---|---|---|---|---|
| 1 | Два разных запроса создают разные игры | «про море» и «про динозавров» дают разные сюжеты, героев и задания, а не только заголовок | `test_fallback_quests_for_different_ideas_have_different_stories`, `test_two_prompts_two_games`, `test_quest_chain_and_difficulty`. Вручную: запросы «космос» и «динозавры» с включённым GigaChat | ✅ автотесты. Вручную: ☐ |
| 2 | Игра завершается (победа или проигрыш) | Есть финал: 🎉 при победе, 😢 при проигрыше, приложение получает результат ровно один раз, партию можно начать заново | `tests/engine_check.js`: победа, поражение, перезапуск, все 4 шаблона по 60 секунд | ✅ |
| 3 | Правка применяется и видна в новой версии | После 🐢/🚀 или фразы числа игры меняются, ↩️ возвращает прошлую версию | `test_edit_fallback_changes_difficulty`, `test_edit_repairs_model_numbers_instead_of_failing`, `test_edit_keeps_fields_the_model_forgot`. Вручную: 🚀, затем играть, затем ↩️ | ✅ сервер. Вручную: ☐ |
| 4 | Сбой или мусор от генератора не роняет приложение | Понятное сообщение, запасной квест, можно повторить | `test_generator_failure_is_handled`, `test_quest_fallback_and_publish_roundtrip`, `test_edit_hides_bad_model_output`, `test_first_emoji_takes_one_emoji_and_drops_text`; движок: битое описание игры. Вручную: выключить сервер и нажать «Придумать» | ✅ автотесты. Вручную: ☐ |
| 5 | Неподходящий контент не публикуется | Ссылки, контакты, мат, мессенджеры, текст в поле смайлика, подделка вместо PNG отклоняются | `test_bad_content_not_published`, `test_bad_story_blocks_quest_publish`, `test_register_rejects_contacts_and_duplicates` | ✅ |

## Остальные требования ТЗ

| Требование | Проверка | Результат |
|---|---|---|
| ФТ-1 Вход по нику без личных данных | `test_register_rejects_contacts_and_duplicates`, `test_requires_auth`, `test_game_is_not_available_without_login` | ✅ |
| ФТ-5 Общее хранилище и лента | `test_publish_and_other_user_sees_game`, `test_quest_fallback_and_publish_roundtrip`, `test_seed_fills_the_feed_once`. Вручную: два телефона, разные ники | ✅ сервер. Вручную: ☐ |
| ФТ-7 Тема добавляется без переделки приложения | `test_themes_endpoint_and_adding_a_theme_without_code_changes`, `test_every_theme_is_clean_and_makes_a_valid_quest` | ✅ |
| Лимиты вызовов | `test_rate_limit_stops_spam` (11-й запрос в минуту получает 429) | ✅ |
| Таймаут генерации и повтор | В коде: 30 с на попытку, 1 повтор, приложение ждёт 75 с. Отдельным автотестом не покрыто | ☐ вручную |
| Голосовой ввод ⭐ | Только на телефоне с сервисами Google: сказать «космос, робот» и проверить, что игра создана | ☐ вручную |
| Рисунок героя | Только на телефоне: нарисовать, создать игру, увидеть рисунок в игре и в ленте | ☐ вручную |

☐ = заполнить после прогона на устройствах (✅ или ❌ и дата).

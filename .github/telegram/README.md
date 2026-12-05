# Публикация релизов в Telegram

При каждом релизе (push в `main`/`master` с ключом подписи или ручной запуск с «Опубликовать релиз»)
GitHub Actions после публикации релиза отправляет пост в канал **@noxis_iptv**.

## Что в посте

- один или два скриншота (альбом) с подписью:
  - **Noxis IPTV <версия>**
  - до 4 пунктов «что нового» из `about_changes` (`app/src/main/res/values/strings.xml`)
  - ссылка на сайт
- кнопки **⬇ Скачать APK** (релиз на GitHub) и **Подробнее** (сайт).

## Скриншоты

Лежат в этой папке: `shot-1.jpg` и `shot-2.jpg`.
Замените их на актуальные (например, из `Noxis-IPTV-WEB/assets/screenshots/`), если хотите обновить вид поста.

## Настройка (один раз)

1. В Telegram у **@BotFather**: `/newbot` → имя и username → получите токен.
2. Добавьте бота в канал **@noxis_iptv** администратором с правом «Публиковать сообщения».
3. В GitHub: **Settings → Secrets and variables → Actions → New repository secret**:
   - `TELEGRAM_BOT_TOKEN` — токен из шага 1;
   - `TELEGRAM_CHAT_ID` — `@noxis_iptv` (или числовой id канала вида `-100…`).
4. Если канал станет супергруппой с темами — добавьте `TELEGRAM_THREAD_ID` с id темы.

Без секретов сборка не падает: шаг просто пропускается с предупреждением.

## Проверка без релиза

Локально можно собрать текст поста, не отправляя его:

```bash
python3 -c "import importlib.util as u; s=u.spec_from_file_location('t','.github/scripts/telegram_release.py'); m=u.module_from_spec(s); s.loader.exec_module(m); print(m.version_name(), m.version_changes(m.version_name()))"
```

Тестовая отправка (нужны переменные окружения и `RELEASE_TAG`):

```bash
TELEGRAM_BOT_TOKEN=... TELEGRAM_CHAT_ID=@noxis_iptv RELEASE_TAG=v1 python3 .github/scripts/telegram_release.py
```

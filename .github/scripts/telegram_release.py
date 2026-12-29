#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Публикация нового релиза в Telegram-канале.

Запускается из GitHub Actions после шага softprops/action-gh-release.
Берёт версию из build.gradle.kts, текст изменений из values/strings.xml
(строка about_changes), отправляет до двух скриншотов с короткой подписью
и кнопками "Скачать APK" / "Подробнее".

Зависимости: только стандартная библиотека Python 3.
Нужны переменные окружения:
  TELEGRAM_BOT_TOKEN — токен бота из @BotFather
  TELEGRAM_CHAT_ID   — @имя_канала (или id канала, например -100...)
  TELEGRAM_THREAD_ID — (необязательно) id темы в супергруппе
  RELEASE_TAG        — тег релиза, например v1123 (для ссылок)
"""

import json
import os
import re
import sys
import urllib.error
import urllib.request
import uuid

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
GRADLE = os.path.join(ROOT, "app", "build.gradle.kts")
STRINGS = os.path.join(ROOT, "app", "src", "main", "res", "values", "strings.xml")
# Скриншоты к посту — свои картинки в репозитории
SCREENSHOTS = [
    os.path.join(ROOT, ".github", "telegram", "shot-1.jpg"),
    os.path.join(ROOT, ".github", "telegram", "shot-2.jpg"),
]
REPO_URL = "https://github.com/Ronis759/Noxis-IPTV"
WEB_URL = "https://ronis759.github.io/Noxis-IPTV-WEB/"
CAPTION_LIMIT = 1000   # Telegram: подпись к фото до 1024 символов


def die(msg: str) -> None:
    print("ОШИБКА: " + msg, file=sys.stderr)
    sys.exit(1)


def read(path: str) -> str:
    with open(path, encoding="utf-8") as f:
        return f.read()


def version_name() -> str:
    m = re.search(r'versionName\s*=\s*"([^"]+)"', read(GRADLE))
    if not m:
        die("не найден versionName в build.gradle.kts")
    return m.group(1)


def unescape_xml(s: str) -> str:
    return (s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
             .replace("&quot;", '"').replace("&apos;", "'"))


def about_changes() -> str:
    """Текст из строки about_changes (первый пункт — изменения текущей версии)."""
    xml = read(STRINGS)
    m = re.search(r'<string name="about_changes">(.*?)</string>', xml, re.S)
    if not m:
        return ""
    text = unescape_xml(m.group(1)).replace("\\n", "\n").replace("\\t", "\t")
    # оставляем только первый блок до первого перевода строки: в нём изменения текущей версии
    lines = [ln.strip() for ln in text.splitlines() if ln.strip()]
    return lines[0] if lines else text.strip()


def version_changes(ver: str) -> list[str]:
    """
    Пункты изменений именно версии [ver]: в about_changes каждая версия — свой блок,
    начиная с «• Версия X: …». Берём блок текущей версии, если он есть, иначе первый.
    """
    block = about_changes()
    if not block:
        return []
    m = re.search(rf"Версия\s+{re.escape(ver)}\s*:\s*", block)
    if not m:
        return short_changes(block)
    tail = block[m.end():]
    # следующий блок другой версии («2.9.35:» или «• Версия 2.9.35:») — конец текущего
    cut = re.search(r"•\s*Версия\s+\d|(?<=[.;:]\s)\d+\.\d+\.\d+\s*:", tail)
    if cut:
        tail = tail[: cut.start()]
    return short_changes("•" + tail) or [tail.strip()]


def short_changes(text: str, limit_lines: int = 4) -> list[str]:
    """Разбивает первый блок по «•» и берёт первые limit_lines пунктов."""
    parts = [p.strip() for p in re.split(r"•", text) if p.strip()]
    return parts[:limit_lines]


def esc(s: str) -> str:
    """Экранирование для parse_mode=HTML."""
    return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")


def api(method: str, payload: dict | None = None, files: dict | None = None) -> dict:
    token = os.environ.get("TELEGRAM_BOT_TOKEN", "").strip()
    if not token:
        die("не задан TELEGRAM_BOT_TOKEN")
    url = f"https://api.telegram.org/bot{token}/{method}"
    if files:
        boundary = "----NoxisBoundary" + uuid.uuid4().hex
        body = bytearray()
        for name, value in (payload or {}).items():
            body += f"--{boundary}\r\n".encode()
            body += f'Content-Disposition: form-data; name="{name}"\r\n\r\n'.encode()
            body += str(value).encode() + b"\r\n"
        for name, path in files.items():
            fname = os.path.basename(path)
            with open(path, "rb") as f:
                data = f.read()
            body += f"--{boundary}\r\n".encode()
            body += f'Content-Disposition: form-data; name="{name}"; filename="{fname}"\r\n'.encode()
            body += b"Content-Type: image/jpeg\r\n\r\n"
            body += data + b"\r\n"
        body += f"--{boundary}--\r\n".encode()
        req = urllib.request.Request(url, data=bytes(body), method="POST",
                                     headers={"Content-Type": f"multipart/form-data; boundary={boundary}"})
    else:
        data = json.dumps(payload or {}, ensure_ascii=False).encode("utf-8")
        req = urllib.request.Request(url, data=data, method="POST",
                                     headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            return json.loads(r.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        die(f"Telegram ответил {e.code}: {e.read().decode('utf-8', 'replace')}")
    except Exception as e:  # noqa: BLE001
        die(f"нет связи с Telegram: {e}")
    return {}


def main() -> None:
    ver = version_name()
    tag = os.environ.get("RELEASE_TAG", "").strip()
    if not tag:
        die("не задан RELEASE_TAG")
    changes = version_changes(ver) or ["Обновление приложения."]

    release_url = f"{REPO_URL}/releases/tag/{tag}"
    lines = [f"<b>Noxis IPTV {esc(ver)}</b>", ""]
    for c in changes:
        lines.append("• " + esc(c))
    lines += ["", f'<a href="{WEB_URL}">Сайт с инструкцией</a>']
    caption = "\n".join(lines)
    if len(caption) > CAPTION_LIMIT:
        caption = caption[: CAPTION_LIMIT - 3].rsplit("\n", 1)[0] + "…"
    buttons_text = "Скачать обновление или посмотреть на сайте:"

    chat_id = os.environ.get("TELEGRAM_CHAT_ID", "").strip()
    if not chat_id:
        die("не задан TELEGRAM_CHAT_ID")
    thread = os.environ.get("TELEGRAM_THREAD_ID", "").strip()
    extra = {"message_thread_id": thread} if thread else {}
    buttons = json.dumps({
        "inline_keyboard": [[
            {"text": "⬇ Скачать APK", "url": release_url},
            {"text": "Подробнее", "url": WEB_URL},
        ]]
    }, ensure_ascii=False)

    photos = [p for p in SCREENSHOTS if os.path.exists(p)]
    if not photos:
        res = api("sendMessage", {"chat_id": chat_id, "text": caption, "parse_mode": "HTML",
                                  "disable_web_page_preview": True, "reply_markup": buttons, **extra})
        print("Опубликовано сообщение:", res.get("result", {}).get("message_id"))
        return

    if len(photos) == 1:
        res = api("sendPhoto", {"chat_id": chat_id, "caption": caption, "parse_mode": "HTML",
                                "reply_markup": buttons, **extra}, files={"photo": photos[0]})
        print("Опубликован пост с фото:", res.get("result", {}).get("message_id"))
        return

    # два фото одним альбомом: подпись — на первом
    media = [{"type": "photo", "media": "attach://photo0", "caption": caption, "parse_mode": "HTML"}]
    files = {}
    for i, p in enumerate(photos):
        media.append({"type": "photo", "media": f"attach://photo{i}"})
        files[f"photo{i}"] = p
    res = api("sendMediaGroup", {"chat_id": chat_id, "media": json.dumps(media, ensure_ascii=False), **extra},
              files=files)
    ids = [m.get("message_id") for m in res.get("result", [])]
    print("Опубликован альбом:", ids)
    # кнопки к альбому Telegram не прикрепляет — ставим их отдельным ответом на альбом
    if ids:
        api("sendMessage", {
            "chat_id": chat_id, "text": esc(buttons_text),
            "disable_web_page_preview": True, "reply_markup": buttons,
            "reply_to_message_id": ids[0], "allow_sending_without_reply": True, **extra,
        })


if __name__ == "__main__":
    main()

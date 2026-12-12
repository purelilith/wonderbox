"""Копирует движок (engine/) и список тем (backend/themes.json) в assets Android-приложения.
Запуск из корня репозитория:  python tools/sync_engine.py"""
import pathlib
import shutil

root = pathlib.Path(__file__).resolve().parent.parent
dst = root / "android" / "app" / "src" / "main" / "assets"
dst.mkdir(parents=True, exist_ok=True)

for f in (root / "engine").iterdir():
    if f.suffix in {".html", ".js", ".json", ".png"}:
        shutil.copy2(f, dst / f.name)
        print("copied", f.name)

# Темы нужны приложению как запасной список, пока сервер недоступен
shutil.copy2(root / "backend" / "themes.json", dst / "themes.json")
print("copied themes.json")

fonts = root / "engine" / "fonts"
if fonts.exists():
    shutil.copytree(fonts, dst / "fonts", dirs_exist_ok=True)
    print("copied fonts")

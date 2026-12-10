"""Копирует движок из engine/ в assets Android-приложения.
Запуск из корня репозитория:  python tools/sync_engine.py"""
import pathlib
import shutil

root = pathlib.Path(__file__).resolve().parent.parent
src = root / "engine"
dst = root / "android" / "app" / "src" / "main" / "assets"
dst.mkdir(parents=True, exist_ok=True)

for f in src.iterdir():
    if f.suffix in {".html", ".js", ".json"}:
        shutil.copy2(f, dst / f.name)
        print("copied", f.name)

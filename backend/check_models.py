"""Показывает, какие модели GigaChat доступны именно твоему ключу.
Запуск (из папки backend, с активированным venv):  python check_models.py
Имя из списка впиши в .env:  GIGACHAT_MODEL=...   (например GigaChat-2)"""
import os
from dotenv import load_dotenv
from gigachat import GigaChat

load_dotenv()
with GigaChat(credentials=os.getenv("GIGACHAT_CREDENTIALS"), scope=os.getenv("GIGACHAT_SCOPE", "GIGACHAT_API_PERS"),
              ca_bundle_file=os.getenv("GIGACHAT_CA_BUNDLE") or None,
              verify_ssl_certs=os.getenv("GIGACHAT_VERIFY_SSL", "1") != "0") as giga:
    for m in giga.get_models().data:
        print(m.id_)

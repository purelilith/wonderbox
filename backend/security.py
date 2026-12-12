"""Общая защита сервера: лимит размера запроса и частоты обращений с одного адреса."""
import json
import time
from collections import deque

MAX_BODY = 2_000_000     # байт: квест с рисунками заметно меньше
IP_LIMIT = 600           # запросов в минуту с одного адреса (класс за одним Wi-Fi тоже поместится)


class Guard:
    def __init__(self, app):
        self.app = app
        self.hits = {}
        self.swept = time.monotonic()

    def _too_often(self, ip: str) -> bool:
        now = time.monotonic()
        if now - self.swept > 60:                      # забываем старые адреса, чтобы память не росла
            self.hits = {k: v for k, v in self.hits.items() if v and now - v[-1] < 60}
            self.swept = now
        q = self.hits.setdefault(ip, deque())
        while q and now - q[0] > 60:
            q.popleft()
        if len(q) >= IP_LIMIT:
            return True
        q.append(now)
        return False

    async def _reject(self, send, code: int, text: str):
        body = json.dumps({"detail": text}, ensure_ascii=False).encode()
        await send({"type": "http.response.start", "status": code,
                    "headers": [(b"content-type", b"application/json; charset=utf-8")]})
        await send({"type": "http.response.body", "body": body})

    async def __call__(self, scope, receive, send):
        if scope["type"] != "http":
            return await self.app(scope, receive, send)
        ip = (scope.get("client") or ("?",))[0]
        if self._too_often(ip):
            return await self._reject(send, 429, "Ой, слишком быстро! Подожди минутку ⏳")
        # читаем тело сами и обрываем, как только оно превысило лимит
        body, more = bytearray(), True
        while more:
            message = await receive()
            if message["type"] == "http.disconnect":
                return
            body += message.get("body", b"")
            more = message.get("more_body", False)
            if len(body) > MAX_BODY:
                return await self._reject(send, 413, "Слишком большой запрос")
        sent = False

        async def replay():
            nonlocal sent
            if sent:
                return await receive()
            sent = True
            return {"type": "http.request", "body": bytes(body), "more_body": False}

        async def send_safe(message):
            if message["type"] == "http.response.start":
                message["headers"] = list(message.get("headers", [])) + [
                    (b"x-content-type-options", b"nosniff"), (b"cache-control", b"no-store")]
            await send(message)

        await self.app(scope, replay, send_safe)

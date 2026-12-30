"""Gemini Developer API. Converte SSE em eventos independentes de provedor."""
import json
import logging
import os
import re
from collections.abc import AsyncIterator

import httpx

from narrative import Request, instructions, user_content

log = logging.getLogger("uvicorn.error")
ALTERNATIVE = "gemini-3.6-flash"
DEFAULT_MODEL = "gemini-3.8-flash"
BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models"


def failure(code: str, message: str, retryable: bool = False) -> dict:
    return {"error": message, "code": code, "retryable": retryable}


def http_failure(status: int) -> dict:
    log.warning("Gemini HTTP %s", status)
    if status in (400, 401, 403):
        return failure("AUTH", "A inteligência artificial não pôde autenticar a solicitação.")
    if status == 404:
        return failure("MODEL", "Este modelo está indisponível. Escolha outro nas configurações.")
    if status == 503:
        return failure("UNAVAILABLE", "A inteligência artificial está temporariamente indisponível. Tente novamente em alguns instantes.", True)
    if status == 429:
        return failure("QUOTA", "O limite de utilização da inteligência artificial foi atingido. Aguarde antes de tentar novamente.", True)
    return failure("HTTP", f"Gemini retornou HTTP {status}.", status >= 500)


async def packets(response: httpx.Response) -> AsyncIterator[dict]:
    data = []
    async for line in response.aiter_lines():
        if line.startswith("data:"):
            data.append(line[5:].lstrip())
        elif not line and data:
            yield json.loads("\n".join(data))
            data.clear()
    if data:
        yield json.loads("\n".join(data))


class Gemini:
    def __init__(self, transport: httpx.AsyncBaseTransport | None = None):
        self.transport = transport

    async def stream(self, request: Request) -> AsyncIterator[dict]:
        key = os.getenv("GEMINI_API_KEY", "").strip()
        if not key:
            yield failure("MISSING_KEY", "A inteligência artificial ainda não está configurada.")
            return
        if os.getenv("GEMINI_FREE_TIER_CONFIRMED") != "1":
            yield failure("FREE_TIER", "A modalidade gratuita ainda não está confirmada.")
            return
        model = ALTERNATIVE if request.model == "Gemini 3.6 Flash" else os.getenv("GEMINI_MODEL", DEFAULT_MODEL).strip()
        if not re.fullmatch(r"gemini-[a-z0-9.-]+", model):
            yield failure("MODEL", "Verifique GEMINI_MODEL no servidor.")
            return

        log.info("Gemini modelo=%s modo=%s tarefa=%s", model, request.narrative, request.mode)
        payload = {
            "systemInstruction": {"parts": [{"text": instructions(request)}]},
            "contents": [{"role": "user", "parts": [{"text": user_content(request)}]}],
            "generationConfig": {"maxOutputTokens": min(65536, max(4096, request.words * 4 + 2048))}
        }
        usage = {}
        finish = None
        has_text = False
        try:
            async with httpx.AsyncClient(transport=self.transport, timeout=httpx.Timeout(90, connect=8),
                                         follow_redirects=False) as client:
                async with client.stream("POST", f"{BASE_URL}/{model}:streamGenerateContent",
                                         params={"alt": "sse"}, headers={"x-goog-api-key": key},
                                         json=payload) as response:
                    if response.status_code != 200:
                        yield http_failure(response.status_code)
                        return
                    async for packet in packets(response):
                        if "error" in packet:
                            yield http_failure(packet["error"].get("code", 500))
                            return
                        if packet.get("promptFeedback", {}).get("blockReason"):
                            yield failure("BLOCKED", "O Gemini bloqueou a solicitação.")
                            return
                        usage.update(packet.get("usageMetadata", {}))
                        for candidate in packet.get("candidates", []):
                            reason = candidate.get("finishReason")
                            if reason and reason != "STOP":
                                if reason == "MAX_TOKENS":
                                    yield failure("TOKEN_LIMIT", "Limite de tokens atingido. Texto parcial preservado.")
                                else:
                                    yield failure("BLOCKED", "Resposta bloqueada ou interrompida pelo Gemini.")
                                return
                            if finish:
                                yield failure("INCOMPLETE", "O Gemini enviou dados após o encerramento.")
                                return
                            for part in candidate.get("content", {}).get("parts", []):
                                text = part.get("text", "")
                                if text and not part.get("thought"):
                                    has_text |= bool(text.strip())
                                    yield {"text": text}
                            finish = reason
            if finish != "STOP":
                yield failure("INCOMPLETE", "Conexão encerrada antes da conclusão.", True)
            elif not has_text:
                yield failure("EMPTY", "O Gemini retornou uma resposta vazia.")
            else:
                yield {"input": int(usage.get("promptTokenCount", 0)),
                       "output": int(usage.get("candidatesTokenCount", 0)) + int(usage.get("thoughtsTokenCount", 0))}
        except httpx.TimeoutException:
            log.warning("Gemini timeout")
            yield failure("TIMEOUT", "A inteligência artificial demorou para responder. Tente novamente.", True)
        except httpx.HTTPError as exc:
            log.warning("Gemini transporte: %s", type(exc).__name__)
            yield failure("CONNECTION", "Não foi possível conectar à inteligência artificial. Tente novamente.", True)
        except (ValueError, TypeError, AttributeError, KeyError):
            yield failure("INCOMPLETE", "Resposta inválida do Gemini.", True)
